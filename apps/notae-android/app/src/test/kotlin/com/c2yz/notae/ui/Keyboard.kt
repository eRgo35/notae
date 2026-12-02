package com.c2yz.notae.ui

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.junit4.ComposeTestRule

/** What the focused text field in [view] asks of the soft keyboard: its input type and its action key. */
fun ComposeTestRule.editorInfo(view: View): EditorInfo = EditorInfo().also { info -> runOnIdle { view.onCreateInputConnection(info) } }
