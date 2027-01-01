package com.example.core

import android.content.Context
import android.system.Os
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore

/**
 * mpv brings its own TLS and cannot read Android's certificate store, so the phone's certificates are written to
 * one file for it. Without them it could not tell the real server from someone on the same Wi-Fi.
 */
object TrustedCertificates {
    private const val MAX_AGE_MS = 7 * 24 * 3600 * 1000L

    /** Rust reads FERRO_CA_FILE when it creates a player. Call off the main thread. */
    @Synchronized
    fun prepare(context: Context) {
        runCatching {
            val file = File(context.noBackupFilesDir, "trusted_certificates.pem")
            if (file.length() == 0L || System.currentTimeMillis() - file.lastModified() !in 0..MAX_AGE_MS) {
                val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
                val part = File(file.path + ".part")
                part.bufferedWriter().use { out ->
                    // "user:" entries are added by hand or by another app; Android itself does not trust them for apps
                    store.aliases().asSequence().filter { it.startsWith("system:") }.forEach { alias ->
                        val der = store.getCertificate(alias).encoded
                        out.write("-----BEGIN CERTIFICATE-----\n${Base64.encodeToString(der, Base64.DEFAULT)}-----END CERTIFICATE-----\n")
                    }
                }
                check(part.renameTo(file)) { "Could not save the certificates" }
            }
            Os.setenv("FERRO_CA_FILE", file.path, true)
        }.onFailure { Log.w("FerroMpv", "No certificates for mpv; HTTPS streams will not open", it) }
    }
}
