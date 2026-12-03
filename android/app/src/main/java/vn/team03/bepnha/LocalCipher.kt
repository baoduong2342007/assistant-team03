package vn.team03.bepnha

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface StorageCipher {
    fun encrypt(plain: String): String
    fun decrypt(encoded: String): String?
}

class AesGcmCipher(private val keyProvider: () -> SecretKey) : StorageCipher {
    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Android Keystore requires the provider to generate a fresh IV for encryption.
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected AES-GCM IV length" }
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val encrypted = cipher.doFinal(bytes)
        check(encrypted.size - bytes.size == TAG_BITS / Byte.SIZE_BITS) { "Unexpected AES-GCM tag length" }
        return PREFIX + Base64.getEncoder().encodeToString(iv + encrypted)
    }

    override fun decrypt(encoded: String): String? {
        if (!encoded.startsWith(PREFIX)) return null
        return try {
            val bytes = Base64.getDecoder().decode(encoded.substring(PREFIX.length))
            if (bytes.size < IV_BYTES + TAG_BITS / Byte.SIZE_BITS) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider(), iv)
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).toString(Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFIX = "enc:v1:"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

object LocalCipher {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "bep_nha_local_storage_v1"
    private val cipher = AesGcmCipher(::secretKey)
    private val storage = object : StorageCipher {
        override fun encrypt(plain: String): String = try {
            cipher.encrypt(plain)
        } catch (error: GeneralSecurityException) {
            throw encryptionFailure(error)
        } catch (error: ProviderException) {
            throw encryptionFailure(error)
        }

        override fun decrypt(encoded: String): String? = cipher.decrypt(encoded).also { plain ->
            if (plain == null && BuildConfig.DEBUG) Log.w("BepNhaStorage", "Could not decrypt local data")
        }
    }

    @JvmStatic fun default(): StorageCipher = storage
    @JvmStatic fun encryptString(plain: String): String = storage.encrypt(plain)
    @JvmStatic fun decryptString(encoded: String): String? = storage.decrypt(encoded)

    private fun encryptionFailure(error: Exception): IllegalStateException {
        if (BuildConfig.DEBUG) Log.w("BepNhaStorage", "Could not encrypt local data")
        return IllegalStateException("Could not encrypt local data", error)
    }

    @Synchronized
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE)
        try {
            keyStore.load(null)
        } catch (error: IOException) {
            throw KeyStoreException("Could not load Android Keystore", error)
        }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }
}
