package app.larmu.server

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Server-side secrets handling: random tokens, one-way hashes and AES-GCM for FCM tokens and receipt secrets (PRD 5.3 토큰 암호화). */
object Crypto {
    private val random = SecureRandom()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

    /** 256-bit URL-safe token (sessions) or 128-bit (invites, PRD 8 초대 128비트). */
    fun token(bytes: Int = 32): String = urlEncoder.encodeToString(randomBytes(bytes))

    fun sha256Hex(text: String): String = hex(MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()))

    fun hmac(key: ByteArray, text: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(text.encodeToByteArray())

    fun hmacHex(key: ByteArray, text: String): String = hex(hmac(key, text))

    /** Truncated keyed reference for audit/journal rows: stable per subject, not reversible without the key. */
    fun ref(key: ByteArray, text: String): String = hmacHex(key, text).take(24)

    fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.encodeToByteArray(), b.encodeToByteArray())

    /** AES-GCM with a random nonce; [aad] binds the ciphertext to its row so it cannot be moved to another one. */
    fun encrypt(key: ByteArray, plain: String, aad: ByteArray? = null): ByteArray {
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)) }
        aad?.let { cipher.updateAAD(it) }
        return nonce + cipher.doFinal(plain.encodeToByteArray())
    }

    fun decrypt(key: ByteArray, data: ByteArray, aad: ByteArray? = null): String {
        require(data.size > 12) { "ciphertext too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        }
        aad?.let { cipher.updateAAD(it) }
        return cipher.doFinal(data.copyOfRange(12, data.size)).decodeToString()
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
}
