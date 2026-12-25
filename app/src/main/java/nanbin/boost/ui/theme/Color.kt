package nanbin.boost.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Brand core: the amber-orange of the Boost mark on an ink surface.
val BoostOrange = Color(0xFFE8750C)
val BoostOrangeDeep = Color(0xFF8B5000)
val BoostAmber = Color(0xFFFFB870)
val BoostCream = Color(0xFFF7F5F0)

// Ink neutrals, dark scheme.
val Ink900 = Color(0xFF0E1012)
val Ink850 = Color(0xFF16191C)
val Ink800 = Color(0xFF1A1E21)
val Ink750 = Color(0xFF24282B)
val Ink700 = Color(0xFF2F3336)
val Ink600 = Color(0xFF41474C)

val Paper = Color(0xFFFBF8F3)
val PaperDim = Color(0xFFF0EDE7)
val PaperEdge = Color(0xFFE4E1DB)

val Teal = Color(0xFF52DBC2)
val Danger = Color(0xFFBA1A1A)

/**
 * Material 3 dark scheme. The brand tone lives in primary, the teal in
 * secondary, and every surface role follows the MD3 elevation ladder so
 * cards, sheets and menus stay distinguishable without hard coded colors.
 */
val BoostDarkColors = darkColorScheme(
    primary = BoostAmber,
    onPrimary = Color(0xFF4A2500),
    primaryContainer = Color(0xFF6B3800),
    onPrimaryContainer = Color(0xFFFFDCBE),
    inversePrimary = BoostOrangeDeep,
    secondary = Teal,
    onSecondary = Color(0xFF003830),
    secondaryContainer = Color(0xFF005046),
    onSecondaryContainer = Color(0xFF6FF8DE),
    tertiary = Color(0xFFD0BCFF),
    onTertiary = Color(0xFF381E72),
    tertiaryContainer = Color(0xFF4F378B),
    onTertiaryContainer = Color(0xFFEADDFF),
    background = Ink900,
    onBackground = Color(0xFFE3E2E0),
    surface = Ink900,
    onSurface = Color(0xFFE3E2E0),
    surfaceVariant = Ink600,
    onSurfaceVariant = Color(0xFFC1C7CE),
    surfaceTint = BoostAmber,
    inverseSurface = Color(0xFFE3E2E0),
    inverseOnSurface = Color(0xFF2E3133),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8B9198),
    outlineVariant = Ink600,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF090B0D),
    surfaceContainerLow = Ink850,
    surfaceContainer = Ink800,
    surfaceContainerHigh = Ink750,
    surfaceContainerHighest = Ink700,
)

/** Material 3 light scheme, the same brand hues over a warm paper surface. */
val BoostLightColors = lightColorScheme(
    primary = BoostOrangeDeep,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDCBE),
    onPrimaryContainer = Color(0xFF2B1600),
    inversePrimary = BoostAmber,
    secondary = Color(0xFF006A5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF6FF8DE),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFF5D5C71),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE3DFFF),
    onTertiaryContainer = Color(0xFF1A192C),
    background = Paper,
    onBackground = Color(0xFF1A1C1E),
    surface = Paper,
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = PaperDim,
    onSurfaceVariant = Color(0xFF454A4F),
    surfaceTint = BoostOrangeDeep,
    inverseSurface = Color(0xFF2F3133),
    inverseOnSurface = Color(0xFFF0F1F3),
    error = Danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF75797E),
    outlineVariant = Color(0xFFC5C6CA),
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2EC),
    surfaceContainer = PaperDim,
    surfaceContainerHigh = Color(0xFFEAE7E1),
    surfaceContainerHighest = PaperEdge,
)

/** Default black/white palette, matching the monochrome Boost mark. */
val BoostMonoDarkColors = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Ink750,
    onPrimaryContainer = Color(0xFFF4F4F4),
    inversePrimary = Color(0xFFBDBDBD),
    secondary = Color(0xFFBDBDBD),
    onSecondary = Color(0xFF1A1A1A),
    secondaryContainer = Ink700,
    onSecondaryContainer = Color(0xFFE8E8E8),
    tertiary = Color(0xFFD0D0D0),
    onTertiary = Color(0xFF1C1C1C),
    tertiaryContainer = Ink700,
    onTertiaryContainer = Color(0xFFE9E9E9),
    background = Ink900,
    onBackground = Color(0xFFF1F1F1),
    surface = Ink900,
    onSurface = Color(0xFFF1F1F1),
    surfaceVariant = Ink700,
    onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceTint = Color(0xFFFFFFFF),
    inverseSurface = Color(0xFFEDEDED),
    inverseOnSurface = Ink900,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF9A9A9A),
    outlineVariant = Ink600,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF070707),
    surfaceContainerLow = Ink850,
    surfaceContainer = Ink800,
    surfaceContainerHigh = Ink750,
    surfaceContainerHighest = Ink700,
)

val BoostMonoLightColors = lightColorScheme(
    primary = Color(0xFF000000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE8E8E8),
    onPrimaryContainer = Color(0xFF101010),
    inversePrimary = Color(0xFFD0D0D0),
    secondary = Color(0xFF4F4F4F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0E0E0),
    onSecondaryContainer = Color(0xFF1B1B1B),
    tertiary = Color(0xFF5C5C5C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE5E5E5),
    onTertiaryContainer = Color(0xFF1D1D1D),
    background = Color(0xFFF7F7F7),
    onBackground = Color(0xFF141414),
    surface = Color(0xFFF7F7F7),
    onSurface = Color(0xFF141414),
    surfaceVariant = Color(0xFFE9E9E9),
    onSurfaceVariant = Color(0xFF474747),
    surfaceTint = Color(0xFF000000),
    inverseSurface = Color(0xFF303030),
    inverseOnSurface = Color(0xFFF1F1F1),
    error = Danger,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF707070),
    outlineVariant = Color(0xFFC6C6C6),
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F1F1),
    surfaceContainer = Color(0xFFEBEBEB),
    surfaceContainerHigh = Color(0xFFE5E5E5),
    surfaceContainerHighest = Color(0xFFDFDFDF),
)

val BoostTealDarkColors = BoostMonoDarkColors.copy(
    primary = Teal, onPrimary = Color(0xFF003830), primaryContainer = Color(0xFF005046),
    onPrimaryContainer = Color(0xFF6FF8DE), secondary = Color(0xFF9AD5CA), onSecondary = Color(0xFF023731),
    secondaryContainer = Color(0xFF1B4E47), onSecondaryContainer = Color(0xFFB6F2E7), surfaceTint = Teal,
)

val BoostTealLightColors = BoostMonoLightColors.copy(
    primary = Color(0xFF006A5E), onPrimary = Color.White, primaryContainer = Color(0xFF6FF8DE),
    onPrimaryContainer = Color(0xFF00201C), secondary = Color(0xFF4A635F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDE8E2), onSecondaryContainer = Color(0xFF06201C), surfaceTint = Color(0xFF006A5E),
)

val BoostIndigoDarkColors = BoostMonoDarkColors.copy(
    primary = Color(0xFFB8C4FF), onPrimary = Color(0xFF182A6A), primaryContainer = Color(0xFF30458A),
    onPrimaryContainer = Color(0xFFDDE1FF), secondary = Color(0xFFBEC6DC), onSecondary = Color(0xFF283141),
    secondaryContainer = Color(0xFF3E4759), onSecondaryContainer = Color(0xFFDAE2F9), surfaceTint = Color(0xFFB8C4FF),
)

val BoostIndigoLightColors = BoostMonoLightColors.copy(
    primary = Color(0xFF3F5AAE), onPrimary = Color.White, primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF00164B), secondary = Color(0xFF555F71), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E2F8), onSecondaryContainer = Color(0xFF121C2B), surfaceTint = Color(0xFF3F5AAE),
)
