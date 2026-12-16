package com.c2yz.notae.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationEventState

/** The visibility of the overlay being drawn, which [ModalSurface] animates its scrim and card by; none outside one. */
internal val LocalOverlayScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** How far the back gesture has gone, 0 to 1, for the dialog or sheet it would close; read while drawing. */
val LocalBackProgress = compositionLocalOf<() -> Float> { { 0f } }

/** The back gesture's progress on [state], 0 when no gesture is under way. */
fun backProgress(state: NavigationEventState<*>): () -> Float = {
    (state.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent?.progress ?: 0f
}

/**
 * Whether a screen is closing something of its own on Back (a ⋮ sheet, a note editor), for the shell's own back handler
 * to stand aside meanwhile ([ClaimBack]): Back closes the innermost thing first, whichever handler registered last.
 */
class BackClaims {
    private val claims = mutableStateListOf<Any>()

    /** Whether any screen claims Back now. */
    val any: Boolean get() = claims.isNotEmpty()

    internal fun add(claim: Any) {
        claims += claim
    }

    internal fun remove(claim: Any) {
        claims -= claim
    }
}

/** The shell's [BackClaims]; none outside the shell (a screen alone in a test). */
val LocalBackClaims = staticCompositionLocalOf<BackClaims?> { null }

/** Claims Back for this screen's own handler while [claimed], so the shell's handler leaves Back to it ([BackClaims]). */
@Composable
fun ClaimBack(claimed: Boolean) {
    val claims = LocalBackClaims.current ?: return
    if (claimed) {
        DisposableEffect(claims) {
            val claim = Any()
            claims.add(claim)
            onDispose { claims.remove(claim) }
        }
    }
}

/**
 * Draws the dialog or sheet [content] for [value] while it is set, animating in when it arrives and out when it goes
 * ([ModalSurface] animates its own scrim and card). An overlay already open when this first composes shows at once.
 */
@Composable
fun <T : Any> AnimatedOverlay(value: T?, content: @Composable (T) -> Unit) =
    AnimatedPresence(value, EnterTransition.None, ExitTransition.None, overlay = true, content = content)

/**
 * Draws [content] for [value] while it is set, with [enter] when it arrives and [exit] when it goes. While it goes, the
 * last value stays on screen, but it is gone for TalkBack at once and takes no touches or keys, so nothing acts on it
 * twice.
 */
@Composable
fun <T : Any> AnimatedPresence(
    value: T?,
    enter: EnterTransition,
    exit: ExitTransition,
    modifier: Modifier = Modifier,
    overlay: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    val last = remember { Last<T>() }
    // Remembered before anything is shown: an AnimatedVisibility first composed already visible would not animate, so
    // the first opening would show at once. Only a value set when this first composes does.
    val visibility = remember { MutableTransitionState(value != null) }
    visibility.targetState = value != null
    if (value != null) {
        // Reopened while it was still going: start afresh (no leftover drag, and the focus requested again).
        if (last.closed) last.opened++
        last.closed = false
        last.value = value
    } else {
        last.closed = true
    }
    val shown = last.value ?: return
    val closing = value == null
    AnimatedVisibility(visibility, modifier = modifier, enter = enter, exit = exit) {
        CompositionLocalProvider(LocalOverlayScope provides if (overlay) this else null) {
            Box(if (closing) Modifier.closed() else Modifier) {
                key(last.opened) { content(shown) }
            }
        }
    }
}

/** The value last shown, and how often it opened again; not state, since a new value always comes with a recomposition. */
private class Last<T : Any> {
    var value: T? = null
    var closed = false
    var opened = 0
}

/** Gone for TalkBack, touches, keys and focus: a closing overlay, or the screens under a full-screen one (the tour). */
internal fun Modifier.closed(): Modifier = clearAndSetSemantics { }
    .pointerInput(Unit) { swallowTouches() }
    .onPreviewKeyEvent { true }
    .focusProperties { canFocus = false }

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.swallowTouches() {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/**
 * Keeps a card at the size the back gesture left it while it animates away: once the gesture commits the system
 * reports no progress, and the card would otherwise jump back to full size before it goes.
 */
internal class BackHold {
    private var held = 0f

    fun read(progress: Float, closing: Boolean): Float {
        if (!closing) held = progress
        return held
    }
}

/**
 * [Arrangement.spacedBy] [gap], except that the gap after an item is never taller than the item: an [AnimatedPresence]
 * closing or opening between other items takes its gap with it, instead of the gap jumping at the end.
 */
internal fun collapsingGaps(gap: Dp): Arrangement.Vertical = object : Arrangement.Vertical {
    override val spacing = gap

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val px = gap.roundToPx()
        var y = 0
        sizes.forEachIndexed { index, size ->
            outPositions[index] = y
            y += size + minOf(px, size)
        }
    }
}
