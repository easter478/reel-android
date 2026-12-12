package com.reel.player.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts saved share passwords with an AES-256-GCM key that lives in the Android Keystore
 * (hardware-backed on most phones). Passwords are never written in plain text.
 */
object SecretBox {
    private const val ALIAS = "reel-secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    /**
     * Big data (cached playlists) uses envelope encryption: a random AES-256 data key, itself sealed by the
     * Keystore key and kept in prefs, encrypts the bytes in software (Keystore is too slow for megabytes).
     */
    private var dataKey: SecretKey? = null
    private fun dataKey(): SecretKey {
        dataKey?.let { return it }
        val sp = com.reel.player.ReelApp.app.getSharedPreferences("secrets", android.content.Context.MODE_PRIVATE)
        val raw = open(sp.getString("dk", "") ?: "").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }
            ?: ByteArray(32).also { java.security.SecureRandom().nextBytes(it); sp.edit().putString("dk", seal(Base64.encodeToString(it, Base64.NO_WRAP))).apply() }
        return javax.crypto.spec.SecretKeySpec(raw, "AES").also { dataKey = it }
    }

    /** The software data key (sealed by the Keystore) for streaming encryption of big files. */
    fun streamKey(): SecretKey = dataKey()

    fun sealBytes(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, dataKey(), GCMParameterSpec(128, iv))
        return iv + c.doFinal(plain)
    }

    fun openBytes(sealed: ByteArray): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, dataKey(), GCMParameterSpec(128, sealed, 0, 12))
        c.doFinal(sealed, 12, sealed.size - 12)
    }.getOrNull()

    fun open(sealed: String): String {
        if (sealed.isEmpty()) return ""
        return runCatching {
            val raw = Base64.decode(sealed, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
            String(c.doFinal(raw, 12, raw.size - 12))
        }.getOrDefault("")
    }
}
