package xendroid.compose.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small secrets the player types in (the SteamGridDB API key), kept encrypted on the device:
 * AES-GCM with a key that lives in the Android Keystore and never leaves it, so the stored text
 * is useless anywhere else. They sit in their own preferences file, [FILE], which Android's own
 * backup and device transfer leave out (res/xml/backup_rules.xml, data_extraction_rules.xml);
 * the experience's export leaves them out too. A value that can no longer be read (the Keystore
 * key gone, say after a restore) is dropped, and the player types it again.
 */
object SecretStore {
    /** The preferences file the secrets are kept in, excluded from backups by name. */
    const val FILE = "secrets"
    private const val KEY_ALIAS = "xendroid_secrets"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    /** The secret [name], or null if there is none (or it can no longer be read). */
    fun get(context: Context, name: String): String? {
        val stored = prefs(context).getString(name, null) ?: return null
        return try {
            val (iv, data) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w("SecretStore", "A stored secret could not be read; dropping it")
            prefs(context).edit().remove(name).apply()
            null
        }
    }

    /** Keeps [value] as the secret [name], encrypted; a blank value removes it. */
    fun set(context: Context, name: String, value: String?) {
        if (value.isNullOrBlank()) { prefs(context).edit().remove(name).apply(); return }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val data = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val text = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP)
            prefs(context).edit().putString(name, text).apply()
        } catch (e: Exception) {
            // Never fall back to keeping it in the clear.
            Log.w("SecretStore", "Could not encrypt a secret; it was not saved")
        }
    }
}
