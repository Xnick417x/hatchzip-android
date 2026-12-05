package io.github.xnick417x.hatch.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Turns a saved password into text that is safe to store, and back.
interface SecretCipher {
    fun encrypt(plain: String): String

    // Null when a stored value can't be decrypted, for example because its key is gone.
    fun decrypt(stored: String): String?
}

// AES-256-GCM with a random IV per value, stored as "enc1:" + Base64(IV + ciphertext + tag).
class AesGcmSecretCipher(private val key: () -> SecretKey) : SecretCipher {
    override fun encrypt(plain: String): String {
        // Always sealed, even text that looks sealed already: a password may really start with the prefix.
        if (plain.isEmpty()) return plain
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(sealed)
    }

    override fun decrypt(stored: String): String? {
        // Versions before 0.1.13 saved passwords as plain text; they read as they are until rewritten.
        if (!isEncrypted(stored)) return stored
        return runCatching {
            val sealed = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
            require(sealed.size > IV_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        const val PREFIX = "enc1:"

        // Saved in place of a password that could not be encrypted; it never decrypts, so the user is asked again.
        const val UNSEALED = PREFIX
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)
    }
}

// The key lives in Android Keystore and never leaves it: StrongBox when the phone has a separate security chip, the TEE otherwise.
object KeystoreSecretKey {
    private const val ALIAS = "hatch_saved_passwords"
    @Volatile private var cached: SecretKey? = null

    fun get(): SecretKey = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    private fun load(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }
}
