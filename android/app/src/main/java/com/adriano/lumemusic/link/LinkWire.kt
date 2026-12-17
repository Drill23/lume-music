package com.adriano.lumemusic.link

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** CryptoKit combined format, authenticated separately for each direction. */
internal object LinkWire {
    fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    fun seal(value: String, secret: String, purpose: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(digest(secret), "AES"))
        require(c.iv.size == 12)
        c.updateAAD(purpose.toByteArray())
        return Base64.getEncoder().encodeToString(c.iv + c.doFinal(value.toByteArray()))
    }
    fun open(value: String, secret: String, purpose: String): String {
        val bytes = Base64.getDecoder().decode(value)
        require(bytes.size >= 28)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(digest(secret), "AES"), GCMParameterSpec(128, bytes, 0, 12))
        c.updateAAD(purpose.toByteArray())
        return String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }
}
