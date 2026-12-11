package io.github.xnick417x.hatch.data

import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretCipherTest {
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun encryptsAndDecryptsWithoutKeepingPlainText() {
        val key = newKey()
        val cipher = AesGcmSecretCipher { key }
        val sealed = cipher.encrypt("hunter2 é")
        assertTrue(AesGcmSecretCipher.isEncrypted(sealed))
        assertFalse(sealed.contains("hunter2"))
        assertNotEquals(sealed, cipher.encrypt("hunter2 é"))
        assertEquals("hunter2 é", cipher.decrypt(sealed))
    }

    @Test
    fun leavesEmptyAloneAndSealsTextThatLooksSealed() {
        val key = newKey()
        val cipher = AesGcmSecretCipher { key }
        assertEquals("", cipher.encrypt(""))
        val tricky = "enc1:not-really-sealed"
        assertEquals(tricky, cipher.decrypt(cipher.encrypt(tricky)))
    }

    @Test
    fun readsPlainPasswordsFromOlderVersions() {
        val key = newKey()
        assertEquals("old-plain", AesGcmSecretCipher { key }.decrypt("old-plain"))
    }

    @Test
    fun reportsValuesItCannotDecrypt() {
        val sealed = AesGcmSecretCipher { newKey() }.encrypt("pw")
        val other = AesGcmSecretCipher { newKey() }
        assertNull(other.decrypt(sealed))
        assertNull(other.decrypt(AesGcmSecretCipher.PREFIX + "not-base64!"))
        assertNull(other.decrypt(AesGcmSecretCipher.UNSEALED))
        val tampered = sealed.dropLast(2) + if (sealed.endsWith("AA")) "BB" else "AA"
        assertNull(AesGcmSecretCipher { newKey() }.decrypt(tampered))
    }
}
