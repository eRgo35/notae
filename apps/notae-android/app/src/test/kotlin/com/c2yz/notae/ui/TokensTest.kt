package com.c2yz.notae.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.animation.core.TweenSpec
import com.c2yz.notae.ui.theme.NotaeMotion
import com.c2yz.notae.ui.theme.TokenColors
import com.c2yz.notae.ui.theme.Tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The [Tokens] keep 0.3.0's `Theme` and `Motion` values, written out here as that theme defined them. */
class TokensTest {
    /** Each colour's (light, dark) value in 0.3.0. */
    private val colours: Map<String, Triple<(TokenColors) -> Color, Long, Long>> = mapOf(
        "background" to Triple({ it.background }, 0xF3F3F5, 0x000000),
        "card" to Triple({ it.card }, 0xFFFFFF, 0x17171A),
        "field" to Triple({ it.field }, 0xEBEBEF, 0x26262B),
        "foreground" to Triple({ it.foreground }, 0x111114, 0xF2F2F4),
        "muted" to Triple({ it.muted }, 0x6E6E73, 0xA1A1A8),
        "divider" to Triple({ it.divider }, 0xE6E6EA, 0x2A2A2E),
        "accent" to Triple({ it.accent }, 0x2F6FEB, 0x5B9BFF),
        "accentText" to Triple({ it.accentText }, 0x1A4FB8, 0x5B9BFF),
        "onAccent" to Triple({ it.onAccent }, 0xFFFFFF, 0x06142E),
        "accentSoft" to Triple({ it.accentSoft }, 0xE6EEFE, 0x1C2C4A),
        "onAccentSoft" to Triple({ it.onAccentSoft }, 0x1A4FB8, 0xB9D2FF),
        "error" to Triple({ it.error }, 0xC62828, 0xFF8A80),
        "paper" to Triple({ it.paper }, 0xFFFFFF, 0xE4E4E8),
        "paperEdge" to Triple({ it.paperEdge }, 0xE3E3E8, 0x2A2A2E),
        // 0.6.1's: the details' info card on a tablet, and a page not drawn yet.
        "well" to Triple({ it.well }, 0xF3F3F5, 0x222226),
        "pageBlank" to Triple({ it.pageBlank }, 0xFFFFFF, 0x26262B),
        // 0.15.0's: a field's hint, darker than muted in light so it reads at 4.5:1 on the field.
        "placeholder" to Triple({ it.placeholder }, 0x636368, 0xA1A1A8),
        // 0.16.0's: a dialog's card, raised in dark, as One UI does.
        "dialog" to Triple({ it.dialog }, 0xFFFFFF, 0x2C2C31),
        // 0.22.0's: a segmented control's selected segment, raised above its track in dark too.
        "segment" to Triple({ it.segment }, 0xFFFFFF, 0x45454C),
    )

    private fun argb(rgb: Long) = (0xFF000000L or rgb).toInt()

    @Test
    fun tokens_keep_the_0_3_0_theme() {
        for ((name, entry) in colours) {
            val (colour, light, dark) = entry
            assertEquals("$name light", argb(light), colour(Tokens.light).toArgb())
            assertEquals("$name dark", argb(dark), colour(Tokens.dark).toArgb())
        }
        assertEquals(120, Tokens.motionShortMillis)
        assertEquals(220, Tokens.motionMediumMillis)
        assertEquals(24f, Tokens.motionShift.value)
    }

    @Test
    fun a_selected_segment_stands_out_from_its_track_in_dark() {
        fun contrast(a: Color, b: Color): Float {
            val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (light + 0.05f) / (dark + 0.05f)
        }
        // The card is darker than the field in dark; the segment is lighter, and clearer than light's white on its field.
        val dark = contrast(Tokens.dark.segment, Tokens.dark.field)
        assertTrue("dark segment $dark", dark >= 1.5f && Tokens.dark.segment.luminance() > Tokens.dark.field.luminance())
        assertTrue(dark > contrast(Tokens.light.segment, Tokens.light.field))
    }

    @Test
    fun a_fields_placeholder_meets_aa_on_the_field() {
        fun contrast(a: Color, b: Color): Float {
            val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (light + 0.05f) / (dark + 0.05f)
        }
        for (scheme in listOf(Tokens.light, Tokens.dark)) {
            val ratio = contrast(scheme.placeholder, scheme.field)
            assertTrue("placeholder on field is $ratio:1", ratio >= 4.5f)
        }
    }

    @Test
    fun motion_specs_use_the_tokens() {
        assertEquals(120, (NotaeMotion.short<Float>() as TweenSpec).durationMillis)
        assertEquals(220, (NotaeMotion.medium<Float>() as TweenSpec).durationMillis)
    }

    @Test
    fun longMotionIs300() {
        assertEquals(300, (NotaeMotion.long<Float>() as TweenSpec).durationMillis)
    }
}
