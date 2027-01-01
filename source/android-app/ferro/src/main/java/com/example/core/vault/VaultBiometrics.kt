package com.example.core.vault

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Fingerprint unlocking. It is tied to a key that Android destroys when a new fingerprint is added, so someone who
 * knows the phone's password cannot add their own finger and open the Vault.
 */
object VaultBiometrics {
    private const val KEY = "ferro_vault_biometric"

    fun isAvailable(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            context.getSystemService(BiometricManager::class.java)
                ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        else -> false
    }

    /** Trusts the fingerprints registered now. Call only after the passcode was accepted. */
    fun enroll(): Boolean = runCatching {
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true)
                    .setInvalidatedByBiometricEnrollment(true)
                    .build()
            )
        }.generateKey()
    }.isSuccess

    private fun cipher(): Cipher? = runCatching {
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(KEY, null) as SecretKey
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }.getOrNull()

    /** False when the fingerprints changed or none were trusted: the passcode is needed. */
    fun isTrusted(): Boolean = cipher() != null

    @SuppressLint("MissingPermission")
    fun prompt(context: Context, title: String, cancel: String, onSuccess: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val cipher = cipher() ?: return
        BiometricPrompt.Builder(context)
            .setTitle(title)
            .setNegativeButton(cancel, context.mainExecutor) { _, _ -> }
            .build()
            .authenticate(
                BiometricPrompt.CryptoObject(cipher), CancellationSignal(), context.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val proven = runCatching { result.cryptoObject?.cipher?.doFinal(ByteArray(16)) }.getOrNull() != null
                        if (proven) onSuccess()
                    }
                }
            )
    }
}
