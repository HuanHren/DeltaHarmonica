package com.huanhren.deltaharmonica.online

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface InstallationStore {
    /** Missing or unusable records return null. Temporary failures must leave the record alone. */
    fun read(): String?
    fun write(token: String)
}

/** Only the anonymous installation is persistent. Access tokens stay in memory. */
internal class DrHydraInstallation(private val file: File) : InstallationStore {
    private val alias = "dr-hydra-installation-v1"

    private fun existingKey(): SecretKey? {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return try {
            keys.getKey(alias, null) as? SecretKey
        } catch (_: UnrecoverableKeyException) {
            null
        }
    }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    override fun read(): String? = storage {
        val target = AtomicFile(file)
        val record = try {
            target.openRead()
        } catch (e: java.io.FileNotFoundException) {
            if (!file.exists()) return@storage null
            throw e
        }
        // Never create a key on read. A new key cannot open a previous installation.
        val data = record.use { input ->
            if (input.channel.size() !in 29L..8220L) return@storage null
            input.readBytes()
        }
        if (data.size !in 29..8220) return@storage null
        val key = existingKey() ?: return@storage null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
            cipher.doFinal(data, 12, data.size - 12).toString(Charsets.UTF_8)
                .takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } }
        } catch (_: KeyPermanentlyInvalidatedException) {
            null
        } catch (_: BadPaddingException) {
            // Includes AEADBadTagException. Never use unauthenticated data.
            null
        } catch (_: IllegalBlockSizeException) {
            null
        }
    }

    override fun write(token: String) = storage {
        fun encryptor(key: SecretKey) = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
        }
        val cipher = try {
            encryptor(existingKey() ?: newKey())
        } catch (_: KeyPermanentlyInvalidatedException) {
            encryptor(newKey())
        }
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
    } catch (error: Exception) {
        if (error !is GeneralSecurityException && error !is IOException &&
            error !is ProviderException && error !is SecurityException) throw error
        throw OnlineLibraryException(OnlineLibraryException.Kind.INSTALLATION_STORAGE,
            "暂时无法访问设备安全存储，请解锁设备后重试", error)
    }
}
