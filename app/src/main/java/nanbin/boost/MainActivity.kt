package nanbin.boost

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import nanbin.boost.ui.BoostApp
import nanbin.boost.ui.theme.BoostAndroidTheme

class MainActivity : ComponentActivity() {
    /** A file handed to Boost by the system ("Open with Boost" / "Share to Boost"). */
    private val incomingFile = mutableStateOf<IncomingFile?>(null)

    private data class IncomingFile(val uri: Uri, val token: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        handleIncomingIntent(intent)
        val container = (application as BoostApp).container
        setContent {
            val themeMode by container.settingsStore.themeModeFlow.collectAsState(initial = "system")
            val accentMode by container.settingsStore.accentModeFlow.collectAsState(initial = "mono")
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            val external = incomingFile.value
            BoostAndroidTheme(darkTheme = darkTheme, accent = accentMode) {
                BoostApp(
                    externalFileUri = external?.uri,
                    externalFileToken = external?.token ?: 0L,
                    onExternalFileConsumed = { incomingFile.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    /**
     * The app is registered as an "Open with" / "Share to" target for any local
     * file. It only accepts content:// and file:// documents; a share carrying
     * plain text (no stream) is ignored.
     */
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                // A shared *file* arrives as EXTRA_STREAM (any MIME type, including
                // text/plain for .txt files). A text-only share has no stream, so
                // it falls through to null and is ignored.
                @Suppress("DEPRECATION")
                var stream: Uri? = intent.getParcelableExtra(Intent.EXTRA_STREAM)
                if (stream == null) stream = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                stream
            }
            else -> null
        }
        if (uri == null) return
        if (uri.scheme != "content" && uri.scheme != "file") return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // A fresh token lets the same file opened twice trigger the chooser again.
        incomingFile.value = IncomingFile(uri, System.nanoTime())
    }
}
