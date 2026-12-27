package nl.jarvis.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tokens and API keys, encrypted with a key that never leaves the Android Keystore. */
class Secrets(c: Context) {
    private val prefs = c.getSharedPreferences("kluis", Context.MODE_PRIVATE)
    private val key: SecretKey by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()); generateKey()
        }
    }
    operator fun set(name: String, value: String?) {
        if (value.isNullOrEmpty()) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key); c.updateAAD(name.toByteArray())
        prefs.edit().putString(name, Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP)).apply()
    }
    /** Null when absent or when the Keystore key was lost (for example after restoring to another phone). */
    operator fun get(name: String): String? {
        val b = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        return try { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 0, 12)); c.updateAAD(name.toByteArray()); String(c.doFinal(b, 12, b.size - 12)) } catch (e: Exception) { null }
    }
    /** Every stored secret, only to check that none of them is about to leave the phone. */
    fun values(): List<String> = prefs.all.keys.mapNotNull { this[it] }
    fun has(name: String) = prefs.contains(name)
    companion object { private const val ALIAS = "jarvis-kluis" }
}
