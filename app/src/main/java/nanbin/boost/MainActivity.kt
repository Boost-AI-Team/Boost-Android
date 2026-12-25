package nanbin.boost

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import nanbin.boost.ui.BoostApp
import nanbin.boost.ui.theme.BoostAndroidTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        val container = (application as BoostApp).container
        setContent {
            val themeMode by container.settingsStore.themeModeFlow.collectAsState(initial = "system")
            val accentMode by container.settingsStore.accentModeFlow.collectAsState(initial = "mono")
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }
            BoostAndroidTheme(darkTheme = darkTheme, accent = accentMode) {
                BoostApp()
            }
        }
    }
}
