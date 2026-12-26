package nanbin.boost.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "boost_settings")

/** Non sensitive preferences. Secrets live in the Keystore backed store. */
class SettingsStore(private val context: Context) {
    suspend fun lastHubId(): String? = context.dataStore.data.first()[KEY_LAST_HUB]

    suspend fun setLastHubId(hubId: String) {
        context.dataStore.edit { it[KEY_LAST_HUB] = hubId }
    }

    suspend fun deviceName(): String = context.dataStore.data.first()[KEY_DEVICE_NAME] ?: ""

    suspend fun setDeviceName(name: String) {
        context.dataStore.edit { it[KEY_DEVICE_NAME] = name }
    }

    /** "system", "light" or "dark". */
    val themeModeFlow: Flow<String> = context.dataStore.data.map { it[KEY_THEME_MODE] ?: "system" }

    suspend fun themeMode(): String = context.dataStore.data.first()[KEY_THEME_MODE] ?: "system"

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[KEY_THEME_MODE] = if (mode == "light" || mode == "dark") mode else "system" }
    }

    /** Collapse reasoning/tool/intermediate process in chat, default on. */
    val collapseDetailsFlow: Flow<Boolean> = context.dataStore.data.map { it[KEY_COLLAPSE_DETAILS] ?: true }

    suspend fun collapseDetails(): Boolean = context.dataStore.data.first()[KEY_COLLAPSE_DETAILS] ?: true

    suspend fun setCollapseDetails(value: Boolean) {
        context.dataStore.edit { it[KEY_COLLAPSE_DETAILS] = value }
    }

    /** Theme accent: "mono" (black/white default), "amber", "teal" or "indigo". */
    val accentModeFlow: Flow<String> = context.dataStore.data.map { it[KEY_ACCENT_MODE] ?: "mono" }

    suspend fun accentMode(): String = context.dataStore.data.first()[KEY_ACCENT_MODE] ?: "mono"

    suspend fun setAccentMode(mode: String) {
        context.dataStore.edit {
            it[KEY_ACCENT_MODE] = if (mode in setOf("amber", "teal", "indigo")) mode else "mono"
        }
    }

    /** Default for incoming file offers: false = Downloads flat, true = keep relative directory. */
    val fileKeepDirectoryFlow: Flow<Boolean> = context.dataStore.data.map { it[KEY_FILE_KEEP_DIRECTORY] ?: false }

    suspend fun fileKeepDirectory(): Boolean = context.dataStore.data.first()[KEY_FILE_KEEP_DIRECTORY] ?: false

    suspend fun setFileKeepDirectory(value: Boolean) {
        context.dataStore.edit { it[KEY_FILE_KEEP_DIRECTORY] = value }
    }

    /** Whether the phone posts system notifications for desktop activity (default on). */
    val notificationsEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[KEY_NOTIFICATIONS_ENABLED] ?: true }

    suspend fun notificationsEnabled(): Boolean = context.dataStore.data.first()[KEY_NOTIFICATIONS_ENABLED] ?: true

    suspend fun setNotificationsEnabled(value: Boolean) {
        context.dataStore.edit { it[KEY_NOTIFICATIONS_ENABLED] = value }
    }

    /** Cursor of the last pulled notification for one hub; -1 = never pulled (bootstrap only). */
    suspend fun notificationCursor(hubId: String): Long =
        context.dataStore.data.first()[longPreferencesKey("notif_cursor_" + hubId)] ?: -1L

    suspend fun setNotificationCursor(hubId: String, cursor: Long) {
        context.dataStore.edit { it[longPreferencesKey("notif_cursor_" + hubId)] = cursor }
    }

    private companion object {
        val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val KEY_LAST_HUB = stringPreferencesKey("last_hub_id")
        val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_COLLAPSE_DETAILS = booleanPreferencesKey("collapse_details")
        val KEY_ACCENT_MODE = stringPreferencesKey("accent_mode")
        val KEY_FILE_KEEP_DIRECTORY = booleanPreferencesKey("file_keep_directory")
    }
}
