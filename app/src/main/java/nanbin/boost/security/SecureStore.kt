package nanbin.boost.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * A paired computer.
 *
 * The permanent token lives in a Keystore backed EncryptedSharedPreferences,
 * so it never exists as plain text on disk and never leaves the device.
 */
@Serializable
data class HubRecord(
    val hubId: String = "",
    val hubName: String = "",
    val host: String = "",
    val port: Int = 18396,
    val scheme: String = "http",
    val token: String = "",
    val pairedAt: Long = 0L,
)

class SecureStore(context: Context) {
    private val prefs: android.content.SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            context,
            "boost_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    /** This phone's stable identity, generated on first launch. */
    val deviceId: String
        get() {
            val existing = prefs.getString(KEY_DEVICE_ID, null)
            if (existing != null) return existing
            val generated = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
            return generated
        }

    fun saveHub(record: HubRecord) {
        prefs.edit().putString(key(record.hubId), Json.encodeToString(HubRecord.serializer(), record)).apply()
    }

    fun hub(hubId: String): HubRecord? {
        val raw = prefs.getString(key(hubId), null) ?: return null
        return runCatching { Json.decodeFromString(HubRecord.serializer(), raw) }.getOrNull()
    }

    fun hubs(): List<HubRecord> {
        val all = prefs.all.keys.filter { it.startsWith(KEY_PREFIX) }
        return all.mapNotNull { hub(it.removePrefix(KEY_PREFIX)) }
            .sortedByDescending { it.pairedAt }
    }

    fun token(hubId: String): String? = hub(hubId)?.token

    fun removeHub(hubId: String) {
        prefs.edit().remove(key(hubId)).apply()
    }

    fun setDisplayName(name: String) {
        prefs.edit().putString(KEY_DISPLAY_NAME, name).apply()
    }

    fun displayName(): String = prefs.getString(KEY_DISPLAY_NAME, "") ?: ""

    private fun key(hubId: String) = KEY_PREFIX + hubId

    companion object {
        private const val KEY_PREFIX = "hub:"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DISPLAY_NAME = "display_name"
    }
}
