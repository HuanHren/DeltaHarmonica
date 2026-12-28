package com.huanhren.deltaharmonica

import com.huanhren.deltaharmonica.online.AzureCrypto
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.*

// One synthetic note, four requests. This server exists only in the isolated test APK.
internal class AzureLoopback : Closeable {
    private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 10_000 }
    val url = "http://127.0.0.1:${listener.localPort}/v1"
    private lateinit var sessionKey: ByteArray

    private fun exchange(body: String): String {
        val json = Json.parseToJsonElement(body).jsonObject
        check(json.getValue("installationToken").jsonPrimitive.content == "fixture-install")
        val client = Base64.getUrlDecoder().decode(json.getValue("clientPublicKey").jsonPrimitive.content)
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val der = pair.public.encoded
        val server = der.takeLast(65).toByteArray()
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der.copyOf(der.size - 65) + client))
        val secret = KeyAgreement.getInstance("ECDH").run { init(pair.private); doPhase(key, true); generateSecret() }
        val salt = MessageDigest.getInstance("SHA-256").digest(client + server)
        sessionKey = AzureCrypto.hkdf(secret, salt, "dh-library session key v1".toByteArray())
        val pub = Base64.getUrlEncoder().withoutPadding().encodeToString(server)
        return """{"accessToken":"fixture","sessionId":"test","installationId":"inst","expiresIn":3600,"serverPublicKey":"$pub","encryption":"aes-256-gcm-v1","dailyDownloadQuota":50}"""
    }

    private fun content(): ByteArray {
        val note = Base64.getUrlDecoder().decode("c3HzCGZ8wMzAyPAglpGBhQXEYLYBAA")
        val dek = ByteArray(32).also(SecureRandom()::nextBytes)
        fun seal(key: ByteArray, bytes: ByteArray, label: String) = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            updateAAD("dh-library-$label-v1|song_1|test".toByteArray())
            iv + doFinal(bytes)
        }
        return "DHENC1".toByteArray() + seal(sessionKey, dek, "dek-wrap") + seal(dek, note, "content")
    }

    fun serve() {
        val requests = listOf("POST /v1/installations", "POST /v1/sessions/exchange",
            "GET /v1/scores/song_1", "GET /v1/scores/song_1/content")
        for ((index, expected) in requests.withIndex()) listener.accept().use { socket ->
            socket.soTimeout = 5000
            val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            check(input.readLine() == "$expected HTTP/1.1")
            val headers = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }.take(64)
                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            if (index >= 2) check(headers["authorization"] == "Bearer fixture")
            val size = headers["content-length"]?.toInt() ?: 0
            require(size in 0..4096)
            val body = CharArray(size) { input.read().toChar() }.concatToString()
            val result = when (index) {
                0 -> """{"installationToken":"fixture-install"}""".toByteArray()
                1 -> exchange(body).toByteArray()
                2 -> """{"score":{"id":"song_1","title":"Test","composer":"","uploader":"","avatar":"","tags":[],"difficulty":1,"bpm":120,"durationMs":500,"noteCount":1,"updatedAt":10,"downloadCount":5,"playCount":123,"likeCount":9,"likedByMe":false}}""".toByteArray()
                else -> content()
            }
            val encryption = if (index == 3) "x-dh-encryption: aes-256-gcm-v1\r\n" else ""
            val head = "HTTP/1.1 200 OK\r\nContent-Length: ${result.size}\r\n${encryption}Connection: close\r\n\r\n"
            socket.getOutputStream().write(head.toByteArray() + result)
        }
    }

    override fun close() = listener.close()
}
