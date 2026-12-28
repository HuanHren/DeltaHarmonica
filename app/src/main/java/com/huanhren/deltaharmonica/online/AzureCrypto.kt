package com.huanhren.deltaharmonica.online

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object AzureCrypto {
    const val VERSION = "aes-256-gcm-v1"
    const val MAX_PACKET = OnlineLibraryProtocol.MAX_PAYLOAD_CHARS * 3 / 4 + 94
    private val magic = "DHENC1".toByteArray()

    class Exchange {
        private val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        private val publicKey = pair.public as ECPublicKey
        private fun coordinate(n: BigInteger): ByteArray {
            val bytes = n.toByteArray()
            val size = minOf(32, bytes.size)
            return bytes.copyInto(ByteArray(32), 32 - size, bytes.size - size)
        }
        private val point = byteArrayOf(4) + coordinate(publicKey.w.affineX) + coordinate(publicKey.w.affineY)
        val encoded: String = Base64.getUrlEncoder().withoutPadding().encodeToString(point)

        fun derive(encodedPeer: String): ByteArray {
            require(encodedPeer.length == 87)
            val peer = Base64.getUrlDecoder().decode(encodedPeer)
            require(peer.size == 65 && peer[0] == 4.toByte() &&
                Base64.getUrlEncoder().withoutPadding().encodeToString(peer) == encodedPeer)
            val params = publicKey.params
            val p = ECPoint(BigInteger(1, peer.copyOfRange(1, 33)), BigInteger(1, peer.copyOfRange(33, 65)))
            val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(p, params))
            val secret = KeyAgreement.getInstance("ECDH").run {
                init(pair.private)
                doPhase(key, true)
                generateSecret()
            }
            try {
                require(secret.size in 1..32)
                val salt = MessageDigest.getInstance("SHA-256").digest(point + peer)
                val padded = secret.copyInto(ByteArray(32), 32 - secret.size)
                return try { hkdf(padded, salt, "dh-library session key v1".toByteArray()) }
                finally { padded.fill(0) }
            } finally { secret.fill(0) }
        }
    }

    // v1 uses exactly one SHA-256 expansion block.
    internal fun hkdf(input: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        fun mac(key: ByteArray, value: ByteArray) = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(value)
        }
        val prk = mac(salt, input)
        return try { mac(prk, info + 1.toByte()) } finally { prk.fill(0) }
    }

    fun open(session: AzureSession, scoreId: String, body: ByteArray): ByteArray {
        require(body.size in 95..MAX_PACKET && body.copyOfRange(0, 6).contentEquals(magic))
        fun decrypt(key: ByteArray, offset: Int, end: Int, label: String) =
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, body, offset, 12))
                updateAAD("dh-library-$label-v1|$scoreId|${session.id}".toByteArray())
                doFinal(body, offset + 12, end - offset - 12)
            }
        val dek = decrypt(session.key, 6, 66, "dek-wrap")
        return try {
            require(dek.size == 32)
            decrypt(dek, 66, body.size, "content")
        } finally { dek.fill(0) }
    }
}
