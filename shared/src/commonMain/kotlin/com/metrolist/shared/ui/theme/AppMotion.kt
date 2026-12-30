package com.metrolist.shared.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.metrolist.shared.settings.Settings

/** Applies the animation setting to every animation in a window whose recomposer has this in its context. */
object AppMotionDurationScale : MotionDurationScale {
    override val scaleFactor: Float get() = Settings.shared.motionScale
}

@Immutable
private data class AppMotion(
    val scale: Float = 1f,
    val reduced: Boolean = false,
)

// The default serves crash recovery, which must not read settings.
private val LocalAppMotion = staticCompositionLocalOf { AppMotion() }

/** Lets components under an app theme read the animation setting. */
@Composable
fun AppMotionProvider(content: @Composable () -> Unit) {
    val motion = AppMotion(Settings.shared.motionScale, Settings.shared.reducesMotion)
    CompositionLocalProvider(LocalAppMotion provides motion, content = content)
}

/** The duration scale of this window's animations, or the app's own where the window system cannot pass one to Compose. */
@Composable
fun rememberMotionDurationScale(): Float =
    rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: LocalAppMotion.current.scale

/** Whether movement, resizing and looping decoration should stop. */
@Composable
fun rememberReducedMotion(): Boolean = LocalAppMotion.current.reduced

/** The expressive scheme, without movement when motion is reduced. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun rememberAppMotionScheme(): MotionScheme {
    val reduced = Settings.shared.reducesMotion
    // Compose already scales every spec in windows that have a duration scale.
    val scale = if (rememberCoroutineScope().coroutineContext[MotionDurationScale] == null) Settings.shared.motionScale else 1f
    return remember(reduced, scale) {
        val base = MotionScheme.expressive()
        if (reduced || scale != 1f) AccessibleMotionScheme(base, reduced, scale) else base
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private class AccessibleMotionScheme(
    private val base: MotionScheme,
    private val reduced: Boolean,
    private val scale: Float,
) : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spatial(base.defaultSpatialSpec())

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = spatial(base.fastSpatialSpec())

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = spatial(base.slowSpatialSpec())

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = scaled(base.defaultEffectsSpec())

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = scaled(base.fastEffectsSpec())

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = scaled(base.slowEffectsSpec())

    private fun <T> spatial(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (reduced) snap() else scaled(spec)

    // A spring's duration falls with the square root of its stiffness.
    private fun <T> scaled(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        when {
            scale <= 0f -> snap()
            scale == 1f || spec !is SpringSpec<T> -> spec
            else -> spring(spec.dampingRatio, spec.stiffness / (scale * scale), spec.visibilityThreshold)
        }
}

/**
 * [spec], or no animation when motion is reduced. For animations that move, resize or scale content with their own spec;
 * the motion scheme's spatial specs already do this.
 */
fun <T> spatialMotion(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (Settings.shared.reducesMotion) snap() else spec

/** Compose's default spec for expanding, shrinking and resizing, without movement when motion is reduced. */
fun resizeMotion(): FiniteAnimationSpec<IntSize> =
    spatialMotion(spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntSize.VisibilityThreshold))

/** Compose's default spec for sliding, without movement when motion is reduced. */
fun slideMotion(): FiniteAnimationSpec<IntOffset> =
    spatialMotion(spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold))

/** Compose's default spec for scaling a whole element in or out, without movement when motion is reduced. */
fun scaleMotion(): FiniteAnimationSpec<Float> = spatialMotion(spring(stiffness = Spring.StiffnessMediumLow))
