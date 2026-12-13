package com.youtuberust.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ExecutorService

object AppUpdater {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/sonnietran190586/youtuberust/releases/latest"
    private const val PREFS_NAME = "youtuberust_prefs"
    private const val KEY_LAST_CHECK_MS = "updater_last_check_ms"
    private const val KEY_SKIPPED_TAG = "updater_skipped_tag"
    private const val CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L
    private const val MAX_APK_BYTES = 100L * 1024L * 1024L
    private const val MAX_API_JSON_BYTES = 512 * 1024
    private const val UPDATE_APK_FILE_NAME = "YoutubeRust-update.apk"

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val changelog: String,
        val apkUrl: String,
        val apkName: String,
        val expectedSize: Long,
        val expectedSha256: String
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var checkingInFlight = false
    @Volatile
    private var pendingInstallApk: File? = null
    @Volatile
    private var awaitingInstallPermission = false
    private var activeDialog: AlertDialog? = null

    fun installedVersionName(context: Context): String {
        return runCatching {
            @Suppress("DEPRECATION")
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            pi.versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    fun checkOnStartup(activity: Activity, ioExecutor: ExecutorService) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        if (System.currentTimeMillis() - lastCheck < CHECK_COOLDOWN_MS) return
        checkInternal(activity, ioExecutor, manual = false)
    }

    fun checkManual(activity: Activity, ioExecutor: ExecutorService) {
        Toast.makeText(
            activity,
            AppLang.t(activity, "Đang kiểm tra cập nhật…", "Checking for updates…"),
            Toast.LENGTH_SHORT
        ).show()
        checkInternal(activity, ioExecutor, manual = true)
    }

    fun resumePendingInstallIfPermitted(activity: Activity) {
        if (!awaitingInstallPermission) return
        val apk = pendingInstallApk ?: run {
            awaitingInstallPermission = false
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            awaitingInstallPermission = false
            pendingInstallApk = null
            if (apk.exists()) {
                launchPackageInstaller(activity, apk)
            }
        }
    }

    private fun checkInternal(activity: Activity, ioExecutor: ExecutorService, manual: Boolean) {
        if (checkingInFlight) return
        checkingInFlight = true
        ioExecutor.execute {
            try {
                val release = fetchLatestRelease()
                val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

                if (release == null) {
                    if (manual) {
                        mainHandler.post {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(
                                    activity,
                                    AppLang.t(activity, "Không thể kiểm tra cập nhật lúc này.", "Unable to check for updates right now."),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    return@execute
                }

                val currentVer = installedVersionName(activity)
                val isNewer = compareVersions(release.versionName, currentVer) > 0
                val skippedTag = prefs.getString(KEY_SKIPPED_TAG, "") ?: ""

                if (!isNewer) {
                    if (manual) {
                        mainHandler.post {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(
                                    activity,
                                    AppLang.t(
                                        activity,
                                        "Bạn đang dùng phiên bản mới nhất (v$currentVer)",
                                        "You are on the latest version (v$currentVer)"
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                    return@execute
                }

                if (!manual && skippedTag == release.tagName) {
                    return@execute
                }

                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showUpdateDialog(activity, release, ioExecutor)
                    }
                }
            } finally {
                checkingInFlight = false
            }
        }
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        return runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "YoutubeRust-Android")
            }
            val body = try {
                if (conn.responseCode !in 200..299) return null
                if (conn.contentLengthLong > MAX_API_JSON_BYTES) return null
                conn.inputStream.use { input ->
                    val buf = ByteArray(8192)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val r = input.read(buf)
                        if (r == -1) break
                        total += r
                        if (total > MAX_API_JSON_BYTES) return null
                        out.write(buf, 0, r)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            } finally {
                conn.disconnect()
            }
            val json = JSONObject(body)
            if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                return null
            }
            val tagName = json.optString("tag_name", "").trim()
            val versionName = tagName.removePrefix("v").removePrefix("V").trim()
            if (versionName.isEmpty()) return null

            val assets = json.optJSONArray("assets") ?: return null
            var apkUrl = ""
            var apkName = ""
            var expectedSize = 0L
            var expectedSha256 = ""
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                val url = a.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && isTrustedDownloadUrl(url)) {
                    apkUrl = url
                    apkName = name
                    expectedSize = a.optLong("size", 0L)
                    val digest = a.optString("digest", "").trim()
                    if (digest.startsWith("sha256:", ignoreCase = true)) {
                        expectedSha256 = digest.substringAfter(":").trim().lowercase()
                    }
                    break
                }
            }
            if (apkUrl.isEmpty()) return null

            val rawBody = json.optString("body", "").trim()
            val cleanNotes = rawBody
                .replace(Regex("^#+\\s*", RegexOption.MULTILINE), "")
                .trim()
                .ifBlank { "YoutubeRust $tagName" }

            ReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                changelog = cleanNotes,
                apkUrl = apkUrl,
                apkName = apkName,
                expectedSize = expectedSize,
                expectedSha256 = expectedSha256
            )
        }.getOrNull()
    }

    private fun isTrustedDownloadUrl(urlStr: String): Boolean {
        if (!urlStr.startsWith("https://")) return false
        val host = runCatching { Uri.parse(urlStr).host?.lowercase() }.getOrNull() ?: return false
        return host == "github.com" ||
            host == "objects.githubusercontent.com" ||
            host == "release-assets.githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    fun compareVersions(remote: String, local: String): Int {
        val rParts = remote.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val lParts = local.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
        val n = maxOf(rParts.size, lParts.size)
        for (i in 0 until n) {
            val rv = rParts.getOrElse(i) { 0 }
            val lv = lParts.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    private fun dp(context: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    private fun showUpdateDialog(activity: Activity, release: ReleaseInfo, ioExecutor: ExecutorService) {
        activeDialog?.dismiss()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20f), dp(activity, 20f), dp(activity, 20f), dp(activity, 12f))
            background = GradientDrawable().apply {
                setColor(0xFF18181B.toInt())
                cornerRadius = dp(activity, 16f).toFloat()
            }
        }

        val titleView = TextView(activity).apply {
            text = AppLang.t(
                activity,
                "Có bản cập nhật mới (${release.tagName})",
                "New update available (${release.tagName})"
            )
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val subView = TextView(activity).apply {
            text = AppLang.t(
                activity,
                "Phiên bản hiện tại: v${installedVersionName(activity)}",
                "Installed version: v${installedVersionName(activity)}"
            )
            setTextColor(0xFFA1A1AA.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(activity, 4f), 0, dp(activity, 12f))
        }

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                height = dp(activity, 170f)
            }
        }
        val notesView = TextView(activity).apply {
            text = release.changelog
            setTextColor(0xFFE4E4E7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(dp(activity, 3f).toFloat(), 1.0f)
        }
        scroll.addView(notesView)

        val progressBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(activity, 14f), 0, dp(activity, 6f))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = false
        }
        val progressText = TextView(activity).apply {
            text = AppLang.t(activity, "Đang chuẩn bị tải… 0%", "Preparing download… 0%")
            setTextColor(0xFFD4D4D8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(activity, 6f), 0, 0)
        }
        progressBox.addView(progressBar)
        progressBox.addView(progressText)

        root.addView(titleView)
        root.addView(subView)
        root.addView(scroll)
        root.addView(progressBox)

        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(root)
            .setCancelable(true)
            .setPositiveButton(AppLang.t(activity, "Cập nhật ngay", "Update now"), null)
            .setNegativeButton(AppLang.t(activity, "Để sau", "Later")) { d, _ -> d.dismiss() }
            .setNeutralButton(AppLang.t(activity, "Bỏ qua bản này", "Skip this version")) { d, _ ->
                activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SKIPPED_TAG, release.tagName)
                    .apply()
                d.dismiss()
            }
            .create()

        dlg.setOnShowListener {
            val posBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            val negBtn = dlg.getButton(AlertDialog.BUTTON_NEGATIVE)
            val neuBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
            posBtn?.setTextColor(0xFFF25C22.toInt())
            negBtn?.setTextColor(0xFFD4D4D8.toInt())
            neuBtn?.setTextColor(0xFF9CA3AF.toInt())

            posBtn?.setOnClickListener {
                posBtn.isEnabled = false
                neuBtn?.visibility = View.GONE
                negBtn?.text = AppLang.t(activity, "Ẩn", "Hide")
                progressBox.visibility = View.VISIBLE
                startDownloadAndInstall(activity, release, ioExecutor, progressBar, progressText, dlg)
            }
        }
        activeDialog = dlg
        dlg.show()
    }

    private fun startDownloadAndInstall(
        activity: Activity,
        release: ReleaseInfo,
        ioExecutor: ExecutorService,
        progressBar: ProgressBar,
        progressText: TextView,
        dlg: AlertDialog
    ) {
        ioExecutor.execute {
            val dir = File(activity.cacheDir, "apk_updates").apply { mkdirs() }
            dir.listFiles()?.forEach { old -> if (old.isFile) old.delete() }
            val tmpFile = File(dir, "update.apk.tmp")
            val outFile = File(dir, UPDATE_APK_FILE_NAME)

            val ok = downloadApkWithProgress(release, tmpFile) { pct ->
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        progressBar.progress = pct
                        progressText.text = AppLang.t(
                            activity,
                            "Đang tải bản cập nhật… $pct%",
                            "Downloading update… $pct%"
                        )
                    }
                }
            }

            if (!ok || !tmpFile.exists()) {
                tmpFile.delete()
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        progressText.text = AppLang.t(
                            activity,
                            "Tải thất bại. Vui lòng thử lại sau.",
                            "Download failed. Please try again later."
                        )
                        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                    }
                }
                return@execute
            }

            if (outFile.exists()) outFile.delete()
            tmpFile.renameTo(outFile)

            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                dlg.dismiss()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
                    pendingInstallApk = outFile
                    awaitingInstallPermission = true
                    Toast.makeText(
                        activity,
                        AppLang.t(
                            activity,
                            "Hãy bật \"Cho phép từ nguồn này\" để cài đặt bản cập nhật",
                            "Enable \"Allow from this source\" to install the update"
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                    val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${activity.packageName}")
                    }
                    runCatching { activity.startActivity(permIntent) }
                } else {
                    launchPackageInstaller(activity, outFile)
                }
            }
        }
    }

    private fun downloadApkWithProgress(
        release: ReleaseInfo,
        destFile: File,
        onProgress: (Int) -> Unit
    ): Boolean {
        return runCatching {
            var url = release.apkUrl
            var conn: HttpURLConnection? = null
            for (hop in 0..5) {
                if (!isTrustedDownloadUrl(url)) return false
                val c = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 20000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "YoutubeRust-Android")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    c.disconnect()
                    if (loc.isBlank()) return false
                    url = URL(URL(url), loc).toString()
                    continue
                }
                conn = c
                break
            }
            val activeConn = conn ?: return false
            try {
                if (activeConn.responseCode !in 200..299) return false
                if (release.expectedSize > MAX_APK_BYTES || activeConn.contentLengthLong > MAX_APK_BYTES) return false
                val total = activeConn.contentLengthLong.takeIf { it > 0L } ?: release.expectedSize
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastPct = -1
                activeConn.inputStream.use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) return false
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
                if (downloaded < 1024L * 1024L) return false
                if (release.expectedSize > 0L && downloaded != release.expectedSize) return false
                if (release.expectedSha256.isNotEmpty()) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (actualSha != release.expectedSha256) return false
                }
                true
            } finally {
                activeConn.disconnect()
            }
        }.getOrDefault(false)
    }

    private fun launchPackageInstaller(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { activity.startActivity(intent) }
    }
}
