// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.latin.utils

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password encryption for backup files.
 *
 * File format: [MAGIC] | iterations (int) | salt (16 bytes) | IV (12 bytes) | AES-256-GCM ciphertext and tag.
 * The whole header is authenticated as associated data, so it can't be modified without decryption failing.
 * The key is derived with PBKDF2-HMAC-SHA256, implemented here so the result is the same on every Android version
 * (the system's PBKDF2WithHmacSHA256 only exists from API 26).
 */
object BackupCrypto {
    private val MAGIC = "MBOARDE1".toByteArray(Charsets.US_ASCII)
    const val DEFAULT_ITERATIONS = 600_000
    private const val MAX_ITERATIONS = 10_000_000
    private const val SALT_LENGTH = 16
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128
    private const val KEY_LENGTH = 32

    /** Thrown when the password is wrong, or the file was modified or is incomplete. */
    class WrongPasswordException : IOException("wrong password or damaged file")

    /** Key for writing one encrypted backup; derive it with [newKey], which is slow (about a second). */
    class EncryptionKey internal constructor(internal val iterations: Int, internal val salt: ByteArray, internal val key: ByteArray)

    /** Whether a file starting with [start] is an encrypted backup; reading [MAGIC_LENGTH] bytes is enough. */
    fun isEncrypted(start: ByteArray) = start.size >= MAGIC.size && MAGIC.indices.all { start[it] == MAGIC[it] }

    val MAGIC_LENGTH get() = MAGIC.size

    fun newKey(password: CharArray, iterations: Int = DEFAULT_ITERATIONS): EncryptionKey {
        require(password.isNotEmpty()) { "empty password" }
        val salt = ByteArray(SALT_LENGTH).also { SecureRandom().nextBytes(it) }
        return EncryptionKey(iterations, salt, deriveKey(password, salt, iterations))
    }

    /** Returns a stream that encrypts everything written to it into [out]. Closing it writes the tag and closes [out]. */
    fun encryptingStream(out: OutputStream, key: EncryptionKey): OutputStream {
        val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }
        val header = header(key.iterations, key.salt, iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        out.write(header)
        return CipherOutputStream(out, cipher)
    }

    /**
     * Decrypts [input], which must start with the header, into [out].
     * The content is only verified at the very end, so on any exception everything written to [out] must be discarded.
     */
    fun decrypt(input: InputStream, password: CharArray, out: OutputStream) {
        val data = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        data.readFully(magic)
        if (!isEncrypted(magic)) throw IOException("not an encrypted backup")
        val iterations = data.readInt()
        if (iterations !in 1..MAX_ITERATIONS) throw WrongPasswordException()
        val salt = ByteArray(SALT_LENGTH).also { data.readFully(it) }
        val iv = ByteArray(IV_LENGTH).also { data.readFully(it) }
        if (password.isEmpty()) throw WrongPasswordException()

        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        key.fill(0)
        cipher.updateAAD(header(iterations, salt, iv))
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val read = data.read(buffer)
                if (read < 0) break
                cipher.update(buffer, 0, read)?.let { out.write(it) }
            }
            out.write(cipher.doFinal())
        } catch (_: AEADBadTagException) {
            throw WrongPasswordException()
        }
    }

    private fun header(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray =
        ByteBuffer.allocate(MAGIC.size + 4 + salt.size + iv.size).put(MAGIC).putInt(iterations).put(salt).put(iv).array()

    /** PBKDF2-HMAC-SHA256 with a 32 byte output (a single block), password encoded as UTF-8 */
    internal fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(password))
        val passwordBytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        if (encoded.hasArray()) encoded.array().fill(0)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
            mac.update(salt)
            mac.update(byteArrayOf(0, 0, 0, 1))
            val u = mac.doFinal()
            val result = u.copyOf(KEY_LENGTH)
            repeat(iterations - 1) {
                mac.update(u)
                mac.doFinal(u, 0)
                for (i in result.indices) result[i] = (result[i].toInt() xor u[i].toInt()).toByte()
            }
            return result
        } finally {
            passwordBytes.fill(0)
        }
    }
}
