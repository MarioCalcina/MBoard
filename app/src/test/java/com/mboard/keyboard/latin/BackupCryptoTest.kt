// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin

import com.mboard.keyboard.latin.utils.BackupCrypto
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupCryptoTest {
    private val content = Random(42).nextBytes(200_000) // larger than the decryption buffer

    private fun encrypt(password: String, data: ByteArray = content): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.encryptingStream(out, BackupCrypto.newKey(password.toCharArray(), 1000)).use { it.write(data) }
        return out.toByteArray()
    }

    private fun decrypt(password: String, encrypted: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.decrypt(ByteArrayInputStream(encrypted), password.toCharArray(), out)
        return out.toByteArray()
    }

    @Test fun keyDerivationMatchesJavaPbkdf2() {
        val salt = Random(1).nextBytes(16)
        for (password in listOf("a", "contraseña segura €😀", "x".repeat(100))) { // also longer than the HMAC block size
            val expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(password.toCharArray(), salt, 1234, 256)).encoded
            assertContentEquals(expected, BackupCrypto.deriveKey(password.toCharArray(), salt, 1234))
        }
    }

    @Test fun roundTrip() {
        val encrypted = encrypt("contraseña")
        assertTrue(BackupCrypto.isEncrypted(encrypted.copyOf(BackupCrypto.MAGIC_LENGTH)))
        assertContentEquals(content, decrypt("contraseña", encrypted))
        assertContentEquals(ByteArray(0), decrypt("pw", encrypt("pw", ByteArray(0))))
    }

    @Test fun samePasswordGivesDifferentFiles() {
        assertFalse(encrypt("pw").contentEquals(encrypt("pw")))
    }

    @Test fun wrongPasswordFails() {
        assertFailsWith<BackupCrypto.WrongPasswordException> { decrypt("Contraseña", encrypt("contraseña")) }
        assertFailsWith<BackupCrypto.WrongPasswordException> { decrypt("", encrypt("contraseña")) }
    }

    @Test fun modifiedFileFails() {
        val encrypted = encrypt("pw")
        for (position in listOf(10, 20, 30, encrypted.size / 2, encrypted.size - 1)) { // iterations, salt, iv, content, tag
            val modified = encrypted.copyOf().also { it[position] = (it[position] + 1).toByte() }
            assertFailsWith<IOException> { decrypt("pw", modified) }
        }
        assertFailsWith<IOException> { decrypt("pw", encrypted.copyOf(encrypted.size - 5)) }
    }

    @Test fun zipIsNotEncrypted() {
        assertFalse(BackupCrypto.isEncrypted(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0, 0, 0, 0)))
        assertFalse(BackupCrypto.isEncrypted(ByteArray(3)))
    }
}
