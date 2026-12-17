package com.c2yz.notae

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LauncherIconTest {
    @Test
    fun the_app_uses_the_notae_launcher_icon() {
        val app = RuntimeEnvironment.getApplication()
        val icon = app.applicationInfo.icon
        assertEquals("mipmap/ic_launcher", if (icon == 0) "none" else app.resources.getResourceName(icon).substringAfter(':'))
    }

    /** The name under the icon is written with the ligature (#204); the package stays com.c2yz.notae. */
    @Test
    fun the_launcher_label_is_notae_with_the_ligature() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals("Notæ", app.applicationInfo.loadLabel(app.packageManager).toString())
        assertEquals("com.c2yz.notae", app.packageName)
    }

    /** Every text the app shows writes the name Notæ (#204); only what a screen reader reads keeps the word Notae. */
    @Test
    fun every_shown_string_writes_notae_with_the_ligature() {
        for (locale in listOf("en", "pl")) {
            val app = RuntimeEnvironment.getApplication()
            val config = android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(locale)) }
            val res = app.createConfigurationContext(config).resources
            val plain = R.string::class.java.fields
                .filter { it.name != "brand_name_spoken" }
                .map { it.name to res.getString(it.getInt(null)) }
                .filter { (_, text) -> "Notae" in text }
            assertEquals("$locale strings that still say Notae", emptyList<Pair<String, String>>(), plain)
        }
        assertEquals("Welcome to Notæ", RuntimeEnvironment.getApplication().getString(R.string.setup_welcome_title))
    }
}
