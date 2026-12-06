package com.tryliner.mobile.core.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore AES-256-GCM encrypted file store — native 1:1 equivalent of
 * Electron `safeStorage` (`electron/auth-session-store.ts`).
 */
class EncryptedSessionStore(
    context: Context,
    private val keyAlias: String = "liner_auth_session_aes_gcm_v1",
) {
    private val authDir = File(context.filesDir, "auth").apply { mkdirs() }

    fun read(fileName: String): String? {
        val file = File(authDir, fileName)
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readBytes()
            if (raw.size < 16) return null
            val buffer = ByteBuffer.wrap(raw)
            val ivLen = buffer.int
            if (ivLen !in 12..32 || raw.size <= 4 + ivLen) return null
            val iv = ByteArray(ivLen)
            buffer.get(iv)
            val ciphertext = ByteArray(buffer.remaining())
            buffer.get(ciphertext)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    fun write(fileName: String, plaintext: String?) {
        val file = File(authDir, fileName)
        if (plaintext == null) {
            file.delete()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val payload = ByteBuffer.allocate(4 + iv.size + ciphertext.size)
            .putInt(iv.size)
            .put(iv)
            .put(ciphertext)
            .array()

        val temp = File(authDir, "$fileName.tmp")
        temp.writeBytes(payload)
        if (!temp.renameTo(file)) {
            file.writeBytes(payload)
            temp.delete()
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        const val LINER_SESSION_FILE = "session.json.enc"
        const val YOUTUBE_SESSION_FILE = "youtube-session.json.enc"
    }
}
