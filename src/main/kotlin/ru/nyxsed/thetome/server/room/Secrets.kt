package ru.nyxsed.thetome.server.room

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object Secrets {
    /** No 0/O, 1/I/L: the code is read aloud and typed by hand. */
    const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val CODE_LENGTH = 5

    private const val ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    private val random = SecureRandom()

    fun roomCode(): String = randomString(CODE_ALPHABET, CODE_LENGTH)

    fun playerId(): String = "p_" + randomString(ID_ALPHABET, 10)

    fun token(prefix: String): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).toHexString()

    fun matches(token: String, hash: String): Boolean =
        MessageDigest.isEqual(hash(token).toByteArray(), hash.toByteArray())

    private fun randomString(alphabet: String, length: Int): String =
        buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
}
