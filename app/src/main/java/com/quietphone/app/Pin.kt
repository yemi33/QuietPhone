package com.quietphone.app

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object Pin {
    fun create(pin: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return hex(salt) + ":" + hex(hash(pin, salt))
    }
    fun matches(pin: String, stored: String): Boolean {
        val (s, h) = stored.split(':')
        val salt = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return MessageDigest.isEqual(hex(hash(pin, salt)).toByteArray(), h.toByteArray())
    }
    private fun hash(pin: String, salt: ByteArray) = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 60_000, 256)).encoded
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
