package com.huanhren.deltaharmonica.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.huanhren.deltaharmonica.online.OnlineSource
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val SongLibraryItem.protectedSong get() = online?.source == OnlineSource.AZURE.key

private const val ALIAS = "azure-offline-v1"

@Synchronized private fun offlineKey(create: Boolean): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    check(create && !keys.containsAlias(ALIAS)) { "Azure 离线密钥不可用，请重新下载" }
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256).build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(spec)
        generateKey()
    }
}

class AzureSongStorage internal constructor(private val key: (Boolean) -> SecretKey = ::offlineKey) {
    internal fun seal(item: SongLibraryItem, kind: String, bytes: ByteArray): ByteArray {
        if (!item.protectedSong) return bytes
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key(true))
            require(iv.size == 12)
            updateAAD(aad(item, kind))
            byteArrayOf(1) + iv + doFinal(bytes)
        }
    }

    internal fun open(item: SongLibraryItem, kind: String, record: ByteArray): ByteArray {
        if (!item.protectedSong) return record
        require(record.size > 29 && record[0] == 1.toByte())
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, record, 1, 12))
            updateAAD(aad(item, kind))
            doFinal(record, 13, record.size - 13)
        }
    }

    private fun aad(item: SongLibraryItem, kind: String) =
        "$ALIAS|${item.id}|${item.online?.remoteId}|$kind".toByteArray()
}
