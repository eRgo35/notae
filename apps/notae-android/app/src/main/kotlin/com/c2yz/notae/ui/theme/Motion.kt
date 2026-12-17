package com.c2yz.notae.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween

/**
 * The app's motion, on 0.3.0's durations: [short] for state changes (a colour, a fade), [medium] for things that move
 * (a sheet, a pane), [long] for a screen. Compose scales both by the system's animator duration scale.
 */
object NotaeMotion {
    /** One UI's basic path interpolator: quick out of the gate, then a gradual settle (developer.samsung.com/one-ui/motion). */
    val emphasized: Easing = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)

    fun <T> short(): FiniteAnimationSpec<T> = tween(Tokens.motionShortMillis, easing = FastOutSlowInEasing)

    fun <T> medium(): FiniteAnimationSpec<T> = tween(Tokens.motionMediumMillis, easing = emphasized)

    /** A whole screen sliding across the window. */
    fun <T> long(): FiniteAnimationSpec<T> = tween(Tokens.motionLongMillis, easing = emphasized)
}
