package com.example.core.vault

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Every five wrong tries in a row cost a wait, and each wait is longer than the last, up to an hour. */
object LockoutPolicy {
    const val TRIES = 5
    private val WAITS_MS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)

    fun remainingMs(failures: Int, lastFailureAt: Long, now: Long): Long {
        if (failures == 0 || failures % TRIES != 0) return 0L
        val wait = WAITS_MS[(failures / TRIES - 1).coerceIn(WAITS_MS.indices)]
        return (lastFailureAt + wait - now).coerceIn(0L, wait)
    }
}

object PasscodeRules {
    const val LENGTH = 6
    // No 0/O or 1/I/L, which are easy to misread on paper
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    fun isPasscode(text: String) = text.length == LENGTH && text.all { it in '0'..'9' }

    fun newRecoveryCode(random: SecureRandom = SecureRandom()): String =
        (1..12).map { ALPHABET[random.nextInt(ALPHABET.length)] }.chunked(4).joinToString("-") { it.joinToString("") }

    fun normalizeRecovery(text: String) = text.uppercase().filter { it.isLetterOrDigit() }
}

/** The Vault's own passcode and recovery code. Only salted hashes are stored. Call off the main thread. */
class VaultLock(
    context: Context,
    private val boot: () -> Int = { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0) },
    /** Time since the phone started, which nobody can change in the settings. */
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    private val prefs = context.getSharedPreferences("vault_lock", Context.MODE_PRIVATE)

    val isSet: Boolean get() = prefs.contains("passcode")

    /** The owner removed the passcode on purpose: the Vault still hides its videos but opens without asking. */
    val isRemoved: Boolean get() = !isSet && prefs.getBoolean("removed", false)
    var useBiometrics: Boolean
        get() = prefs.getBoolean("biometrics", false)
        set(value) = prefs.edit().putBoolean("biometrics", value).apply()

    fun waitMs(): Long {
        // That time starts again with the phone, so a wait that was running then starts again too
        if (prefs.getInt("failures", 0) > 0 && prefs.getInt("failedBoot", -1) != boot()) {
            prefs.edit().putLong("failedAt", clock()).putInt("failedBoot", boot()).commit()
        }
        return LockoutPolicy.remainingMs(prefs.getInt("failures", 0), prefs.getLong("failedAt", 0L), clock())
    }

    /** Saves a new passcode and returns the new recovery code, which is shown once. */
    fun set(passcode: String): String {
        require(PasscodeRules.isPasscode(passcode))
        val recovery = PasscodeRules.newRecoveryCode()
        check(
            prefs.edit()
                .putString("passcode", hash(passcode))
                .putString("recovery", hash(PasscodeRules.normalizeRecovery(recovery)))
                .remove("failures").remove("failedAt").remove("removed")
                .commit()
        )
        return recovery
    }

    fun remove() {
        check(prefs.edit().clear().putBoolean("removed", true).commit())
    }

    fun tryPasscode(text: String) = attempt("passcode", text)
    fun tryRecovery(text: String) = attempt("recovery", PasscodeRules.normalizeRecovery(text))

    private fun attempt(key: String, text: String): Boolean {
        if (waitMs() > 0L) return false
        val (salt, expected) = prefs.getString(key, null)?.split(':') ?: return false
        val ok = MessageDigest.isEqual(derive(text, Base64.decode(salt, Base64.NO_WRAP)), Base64.decode(expected, Base64.NO_WRAP))
        val edit = prefs.edit()
        if (ok) edit.remove("failures").remove("failedAt")
        else edit.putInt("failures", prefs.getInt("failures", 0) + 1).putLong("failedAt", clock()).putInt("failedBoot", boot())
        edit.commit() // Written at once, so killing the app does not give back the tries
        return ok
    }

    private fun hash(text: String): String {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        return Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(derive(text, salt), Base64.NO_WRAP)
    }

    private fun derive(text: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(text.toCharArray(), salt, 150_000, 256)).encoded
}
