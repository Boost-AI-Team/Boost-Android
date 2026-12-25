package nanbin.boost.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Applies the Boost design system. Dark mode follows the system setting, so
 * the app renders in the MD3 dark scheme without an in-app switch.
 */
@Composable
fun BoostAndroidTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: String = "mono",
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            WindowCompat.getInsetsController(activity.window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    val colors = when (accent) {
        "amber" -> if (darkTheme) BoostDarkColors else BoostLightColors
        "teal" -> if (darkTheme) BoostTealDarkColors else BoostTealLightColors
        "indigo" -> if (darkTheme) BoostIndigoDarkColors else BoostIndigoLightColors
        else -> if (darkTheme) BoostMonoDarkColors else BoostMonoLightColors
    }
    MaterialTheme(
        colorScheme = colors,
        typography = BoostTypography,
        shapes = BoostShapes,
        content = content,
    )
}

/** Unwraps the Activity that hosts the composition. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
