package nanbin.boost.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Material 3 motion tokens: the spec duration ramp, the three easing curves
 * and the spring presets used for spatial (shape) and effects (color) changes.
 */
object BoostMotion {
    // Duration ramp.
    const val Short1 = 50
    const val Short2 = 100
    const val Short3 = 150
    const val Short4 = 200
    const val Medium1 = 250
    const val Medium2 = 300
    const val Medium3 = 350
    const val Medium4 = 400
    const val Long1 = 450
    const val Long2 = 500
    const val Long3 = 550
    const val Long4 = 600
    const val ExtraLong = 700

    // Easing curves.
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Spatial motion for elements that change size or position. */
    fun <T> spatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = 700f)

    /** Fast spatial motion for small, frequent changes. */
    fun <T> fastSpatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = 1400f)

    /** Slow spatial motion for large surfaces. */
    fun <T> slowSpatial(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = 300f)

    /** Effects motion for color and alpha changes. */
    fun <T> effects(durationMillis: Int = Medium2): FiniteAnimationSpec<T> =
        tween(durationMillis = durationMillis, easing = Emphasized)

    /** Fast effects motion, used for press and ripple style feedback. */
    fun <T> fastEffects(): FiniteAnimationSpec<T> =
        tween(durationMillis = Short4, easing = EmphasizedAccelerate)

    /** A spring that settles without overshoot, for toggles and chips. */
    fun <T> snappy(): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
}
