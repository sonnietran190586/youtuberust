package com.example.core

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The sites the owner can sign in to. yt-dlp then reads their pages as the owner. */
enum class SiteAccount(
    val label: String,
    val loginUrl: String,
    /** The page whose cookies are kept, and nothing else: a Google sign-in keeps only YouTube's own. */
    val siteUrl: String,
    /** All there once the sign-in is complete. */
    val sessionCookies: List<String>,
    private val linkHosts: List<String>,
    private val extraLoginHosts: List<String> = emptyList(),
    val experimental: Boolean = false
) {
    YOUTUBE(
        "YouTube",
        "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true&continue=" +
            "https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Dm%26next%3D%252F",
        "https://www.youtube.com/", listOf("__Secure-3PAPISID", "LOGIN_INFO"),
        listOf("youtube.com", "youtu.be"), listOf("google.com")
    ),
    INSTAGRAM(
        "Instagram", "https://www.instagram.com/accounts/login/", "https://www.instagram.com/",
        listOf("sessionid"), listOf("instagram.com"), listOf("facebook.com")
    ),
    FACEBOOK(
        "Facebook", "https://m.facebook.com/login/", "https://www.facebook.com/",
        listOf("xs", "c_user"), listOf("facebook.com", "fb.watch", "fb.com")
    ),
    THREADS(
        "Threads", "https://www.threads.com/login", "https://www.threads.com/",
        listOf("sessionid"), listOf("threads.com", "threads.net"), listOf("instagram.com", "facebook.com"),
        experimental = true
    );

    fun isSignedIn(cookies: Map<String, String>): Boolean = sessionCookies.all { !cookies[it].isNullOrEmpty() }

    val cookieHost: String get() = hostOf(siteUrl)!!

    /** The sign-in page may only go to the site itself and to the company that signs its users in. */
    fun mayOpen(url: String): Boolean {
        val host = hostOf(url)?.takeIf { url.startsWith("https://", ignoreCase = true) } ?: return false
        return (linkHosts + extraLoginHosts).any { host.isUnder(it) } ||
            // Google passes through the accounts page of the owner's own country
            this == YOUTUBE && Regex("accounts\\.google(\\.[a-z]{2,3}){1,2}").matches(host)
    }

    companion object {
        fun forLink(url: String): SiteAccount? = hostOf(url)?.let { host -> entries.firstOrNull { a -> a.linkHosts.any { host.isUnder(it) } } }

        private fun String.isUnder(domain: String) = this == domain || endsWith(".$domain")

        private fun hostOf(url: String): String? = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()
    }
}

object SiteCookies {
    /** "a=1; b=2" as a page's cookies are read, to names and values. */
    fun parse(header: String?): Map<String, String> = header.orEmpty().split(';').mapNotNull { part ->
        val name = part.substringBefore('=', "").trim()
        val value = part.substringAfter('=').trim()
        if (name.isEmpty() || (name + value).any { it.isISOControl() }) null else name to value
    }.toMap()

    /** The cookie file format that yt-dlp reads. */
    fun toFile(host: String, cookies: Map<String, String>, expiresAtSec: Long): String = buildString {
        append("# Netscape HTTP Cookie File\n")
        cookies.forEach { (name, value) ->
            // A name that starts so belongs to exactly one host
            val domain = if (name.startsWith("__Host-")) "$host\tFALSE" else ".${host.removePrefix("www.")}\tTRUE"
            append("$domain\t/\tTRUE\t$expiresAtSec\t$name\t$value\n")
        }
    }

    /** Names and values only, to see whether a session is still in the file. */
    fun fromFile(text: String): Map<String, String> = text.lines()
        .map { it.removePrefix("#HttpOnly_").split('\t') }
        .filter { it.size == 7 }
        .associate { it[5] to it[6] }

    private val SIGN_IN = Regex("sign in to confirm|login required|log ?in |--cookies|empty media response|login page", RegexOption.IGNORE_CASE)

    fun asksForSignIn(error: String?): Boolean = error != null && SIGN_IN.containsMatchIn(error)
}

/** Keeps each sign-in as one cookie file in the app's private folder, which no backup carries. */
object SiteAccounts {
    private var dir: File? = null
    private val _signedIn = MutableStateFlow<Set<SiteAccount>>(emptySet())
    val signedIn = _signedIn.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (dir != null) return
        dir = File(context.noBackupFilesDir, "accounts").apply { mkdirs() }
        // Copies that a killed app left
        dir?.listFiles { f -> f.name.endsWith(COPY) }?.forEach { it.delete() }
        refresh()
    }

    private fun refresh() { _signedIn.value = SiteAccount.entries.filter { file(it)?.exists() == true }.toSet() }

    private fun file(account: SiteAccount) = dir?.let { File(it, "${account.name.lowercase()}.txt") }

    @Synchronized
    fun save(account: SiteAccount, cookies: Map<String, String>): Boolean {
        val target = file(account) ?: return false
        if (!account.isSignedIn(cookies)) return false
        val copy = File(target.path + COPY)
        val saved = runCatching {
            copy.writeText(SiteCookies.toFile(account.cookieHost, cookies, System.currentTimeMillis() / 1000 + ONE_YEAR_SEC))
            copy.replace(target)
        }.isSuccess
        if (!saved) copy.delete()
        refresh()
        return saved
    }

    @Synchronized
    fun signOut(account: SiteAccount) {
        file(account)?.delete()
        refresh()
    }

    /**
     * Runs [block] with a copy of the cookie file. yt-dlp writes back what the site renewed, and a run that was
     * stopped halfway must not leave the owner signed out.
     */
    fun <T> withCookies(account: SiteAccount, block: (File) -> T): T? {
        if (account == SiteAccount.YOUTUBE) return withYouTubePageCookies(block)
        val copy = synchronized(this) {
            val source = file(account)?.takeIf { it.exists() } ?: return null
            File(dir, UUID.randomUUID().toString() + COPY).also { source.copyTo(it) }
        }
        try {
            return block(copy).also { keep(account, copy) }
        } finally {
            copy.delete()
        }
    }

    /** YouTube is signed in on the web page of the app, which also renews that session: nothing is written back. */
    fun isSignedIn(account: SiteAccount): Boolean =
        if (account == SiteAccount.YOUTUBE) account.isSignedIn(HqHost.app?.youTubeCookies().orEmpty()) else account in signedIn.value

    private fun <T> withYouTubePageCookies(block: (File) -> T): T? {
        val cookies = HqHost.app?.youTubeCookies().orEmpty()
        if (!SiteAccount.YOUTUBE.isSignedIn(cookies)) return null
        val copy = File(dir ?: return null, UUID.randomUUID().toString() + COPY)
        try {
            copy.writeText(SiteCookies.toFile(SiteAccount.YOUTUBE.cookieHost, cookies, System.currentTimeMillis() / 1000 + ONE_YEAR_SEC))
            return block(copy)
        } finally {
            copy.delete()
        }
    }

    @Synchronized
    private fun keep(account: SiteAccount, copy: File) {
        val target = file(account) ?: return
        // Signed out in the meantime: stay signed out
        val renewed = runCatching { SiteCookies.fromFile(copy.readText()) }.getOrDefault(emptyMap())
        if (target.exists() && account.isSignedIn(renewed)) runCatching { copy.replace(target) }
    }

    private fun File.replace(target: File) { Files.move(toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }

    private const val COPY = ".part"
    private const val ONE_YEAR_SEC = 365L * 24 * 3600
}
