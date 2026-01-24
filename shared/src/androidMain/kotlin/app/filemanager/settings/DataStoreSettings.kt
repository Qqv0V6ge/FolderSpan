package app.filemanager.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "secure_settings")

class DataStoreSettings(private val context: Context, private val aead: Aead) : Settings {
    private val dataStore = context.dataStore

    private fun encrypt(plaintext: String): String {
        val encrypted = aead.encrypt(plaintext.toByteArray(), null)
        return android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP)
    }

    private fun decrypt(ciphertext: String): String {
        val encrypted = android.util.Base64.decode(ciphertext, android.util.Base64.NO_WRAP)
        val decrypted = aead.decrypt(encrypted, null)
        return String(decrypted)
    }

    override fun clear() {
        runBlocking {
            dataStore.edit { item ->  item.clear() }
        }
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        return getString(key, defaultValue.toString()).toBoolean()
    }

    override fun getBooleanOrNull(key: String): Boolean? {
        return getStringOrNull(key)?.toBoolean()
    }

    override fun getDouble(key: String, defaultValue: Double): Double {
        return getString(key, defaultValue.toString()).toDouble()
    }

    override fun getDoubleOrNull(key: String): Double? {
        return getStringOrNull(key)?.toDouble()
    }

    override fun getFloat(key: String, defaultValue: Float): Float {
        return getString(key, defaultValue.toString()).toFloat()
    }

    override fun getFloatOrNull(key: String): Float? {
        return getStringOrNull(key)?.toFloat()
    }

    override fun getInt(key: String, defaultValue: Int): Int {
        return getString(key, defaultValue.toString()).toInt()
    }

    override fun getIntOrNull(key: String): Int? {
        return getStringOrNull(key)?.toInt()
    }

    override fun getLong(key: String, defaultValue: Long): Long {
        return getString(key, defaultValue.toString()).toLong()
    }

    override fun getLongOrNull(key: String): Long? {
        return getStringOrNull(key)?.toLong()
    }

    override fun getString(key: String, defaultValue: String): String {
        return runBlocking {
            val prefKey = stringPreferencesKey(key)
            dataStore.data.map { preferences ->
                preferences[prefKey]?.let { item ->  decrypt(item) } ?: defaultValue
            }.first()
        }
    }

    override fun getStringOrNull(key: String): String? {
        return runBlocking {
            val prefKey = stringPreferencesKey(key)
            dataStore.data.map { preferences ->
                preferences[prefKey]?.let { item ->  decrypt(item) }
            }.first()
        }
    }

    override fun hasKey(key: String): Boolean {
        return runBlocking {
            val prefKey = stringPreferencesKey(key)
            dataStore.data.map { preferences ->
                preferences.contains(prefKey)
            }.first()
        }
    }

    override fun putBoolean(key: String, value: Boolean) {
        putString(key, value.toString())
    }

    override fun putDouble(key: String, value: Double) {
        putString(key, value.toString())
    }

    override fun putFloat(key: String, value: Float) {
        putString(key, value.toString())
    }

    override fun putInt(key: String, value: Int) {
        putString(key, value.toString())
    }

    override fun putLong(key: String, value: Long) {
        putString(key, value.toString())
    }

    override fun putString(key: String, value: String) {
        runBlocking {
            val prefKey = stringPreferencesKey(key)
            dataStore.edit { preferences ->
                preferences[prefKey] = encrypt(value)
            }
        }
    }

    override fun remove(key: String) {
        runBlocking {
            val prefKey = stringPreferencesKey(key)
            dataStore.edit { preferences ->
                preferences.remove(prefKey)
            }
        }
    }

    override val keys: Set<String>
        get() = runBlocking {
            dataStore.data.map { preferences ->
                preferences.asMap().keys.map { item ->  item.name }.toSet()
            }.first()
        }

    override val size: Int
        get() = runBlocking {
            dataStore.data.map { preferences ->
                preferences.asMap().size
            }.first()
        }
}
