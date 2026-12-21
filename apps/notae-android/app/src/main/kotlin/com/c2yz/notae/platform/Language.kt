package com.c2yz.notae.platform

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import com.c2yz.notae.core.Action
import androidx.core.os.LocaleListCompat

/**
 * Notae's per-app language through AppCompat, on every API level: `""` follows the system,
 * otherwise a language tag (`en`, `pl`). Below API 33 AppCompat stores the choice itself
 * (`autoStoreLocales` in the manifest).
 */
fun setAppLanguage(tag: String) {
    AppCompatDelegate.setApplicationLocales(
        if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
    )
}

/** The per-app language set with [setAppLanguage]; `""` when Notae follows the system. */
fun appLanguage(): String {
    val locales = AppCompatDelegate.getApplicationLocales()
    return if (locales.isEmpty) "" else locales[0]?.toLanguageTag().orEmpty()
}

/**
 * Tells the core the language the system gives Notae, now and whenever it changes (#225): while the language setting
 * follows the system, the core shows the library's section and tag names in English unless it is Polish.
 */
@Composable
fun ReportSystemLanguage(onAction: (Action) -> Unit) {
    val tag = LocalConfiguration.current.locales[0].toLanguageTag()
    val action by rememberUpdatedState(onAction)
    LaunchedEffect(tag) { action(Action.SetSystemLanguage(tag)) }
}
