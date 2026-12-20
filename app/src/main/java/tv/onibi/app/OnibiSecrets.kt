package tv.onibi.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class OnibiSecrets(context: Context) {
    private val preferences = context.getSharedPreferences("onibi_accounts", Context.MODE_PRIVATE)

    fun read(name: String): String? = synchronized(lock) {
        val encoded = preferences.getString(name, null) ?: return@synchronized null
        decode(name,encoded)
    }

    fun decode(name: String, encoded: String): String? = synchronized(lock) {
        runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            require(payload.size >= IV_LENGTH + TAG_LENGTH / 8)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_LENGTH, payload.copyOf(IV_LENGTH)))
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(payload, IV_LENGTH, payload.size - IV_LENGTH), Charsets.UTF_8)
        }.getOrNull()
    }

    fun encode(name: String, value: String): String = synchronized(lock) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (_: Exception) {
            throw ServiceError("Couldn’t save this connection in the device’s secure storage.")
        }
    }

    fun write(name: String, value: String?) = synchronized(lock) {
        val stored = value?.let { encode(name,it) }
        if (!preferences.edit().putString(name, stored).commit()) {
            throw ServiceError("Couldn’t save this connection on the device.")
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        val lock = Any()
        const val KEY_ALIAS = "tv.onibi.app.service_accounts"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_LENGTH = 128
    }
}
