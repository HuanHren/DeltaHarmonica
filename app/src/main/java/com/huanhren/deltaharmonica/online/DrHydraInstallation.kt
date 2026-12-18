package com.huanhren.deltaharmonica.online

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only the anonymous installation is persistent. Access tokens stay in memory. */
internal class DrHydraInstallation(private val file: File) {
    private val alias = "dr-hydra-installation-v1"

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    fun read(): String? = storage {
        if (!file.exists()) return@storage null
        val data = AtomicFile(file).readFully()
        if (data.size !in 29..8220) throw IOException("Invalid installation record")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        cipher.doFinal(data, 12, data.size - 12).toString(Charsets.UTF_8)
    }

    fun write(token: String) = storage {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(token.toByteArray())
        val target = AtomicFile(file)
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (error: IOException) {
            target.failWrite(stream)
            throw error
        }
    }

    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (error: GeneralSecurityException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.UNAUTHORIZED, "无法使用曲库安装凭据", error)
    } catch (error: IOException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.UNAUTHORIZED, "无法存取曲库安装凭据", error)
    }
}
