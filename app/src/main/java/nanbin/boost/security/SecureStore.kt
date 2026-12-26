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
    /** v2.4.0: the paired computer's system avatar (data URL), empty when it has none. */
    val avatar: String = "",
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

    /**
     * v2.4.0: remember the system avatar reported by the computer's health RPC.
     * Returns true when the stored copy changed. A missing/empty value keeps the
     * previous picture (an older host simply does not send one).
     */
    fun updateHubAvatar(hubId: String, avatarDataUrl: String): Boolean {
        val record = hub(hubId) ?: return false
        if (avatarDataUrl.isEmpty() || avatarDataUrl == record.avatar) return false
        if (!avatarDataUrl.startsWith("data:image/") || avatarDataUrl.length > MAX_AVATAR_CHARS) return false
        saveHub(record.copy(avatar = avatarDataUrl))
        return true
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
        private const val MAX_AVATAR_CHARS = 1_000_000
    }
}
