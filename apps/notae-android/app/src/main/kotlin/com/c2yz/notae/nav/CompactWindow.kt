package com.c2yz.notae.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import com.c2yz.notae.core.Action
import com.c2yz.notae.ui.components.COMPACT_WIDTH

/**
 * Tells the core whether the window is under [COMPACT_WIDTH] wide, now and whenever that changes (#207): until a layout
 * is chosen in ⋮ › View, the core makes the library's Relaxed from 600 dp wide and Normal below.
 */
@Composable
fun ReportCompactWindow(onAction: (Action) -> Unit) {
    val compact = LocalConfiguration.current.screenWidthDp < COMPACT_WIDTH.value
    val action by rememberUpdatedState(onAction)
    LaunchedEffect(compact) { action(Action.SetCompactWindow(compact)) }
}
