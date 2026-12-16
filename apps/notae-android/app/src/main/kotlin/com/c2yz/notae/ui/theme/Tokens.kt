package com.c2yz.notae.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** The colours of 0.3.0's `Theme` for one scheme, under the same names in camelCase. */
data class TokenColors(
    val background: Color,
    val card: Color,
    val field: Color,
    val foreground: Color,
    val muted: Color,
    val divider: Color,
    val accent: Color,
    /** Accent for text on neutral backgrounds; plain `accent` is 4.1:1 on the light background. */
    val accentText: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val onAccentSoft: Color,
    val error: Color,
    val paper: Color,
    val paperEdge: Color,
    /** A set's text note, from the favorites mockup; 0.3.0 never drew notes, so these have no `Theme` twin. */
    val note: Color,
    val onNote: Color,
    /** A panel sunk into a card, as the details' info card on a tablet; one step darker than the card, also in dark. */
    val well: Color,
    /** A page whose thumbnail is not drawn: blank paper in light, a quiet field in dark instead of a bright slab. */
    val pageBlank: Color,
    /** A field's hint: [muted] is 4.27:1 on the light field, this is 5.0:1; dark's muted already passes. */
    val placeholder: Color,
    /** The card of a dialog or sheet: lighter than [card] in dark, as One UI raises a surface, so it stands out from the cards behind. */
    val dialog: Color,
    /** The veil behind a dialog or sheet; stronger in dark, where 40% black on near-black barely shows. */
    val scrim: Color,
    /** A segmented control's selected segment on its [field] track: the card in light, a raised grey in dark, where the card is darker than the track. */
    val segment: Color,
)

/**
 * 0.3.0's `Theme` and `Motion` tokens; `TokensTest` keeps them.
 * [TokenColors.note] and [TokenColors.onNote] are Compose's own (text notes were never built in 0.3.0), as are
 * [TokenColors.well] and [TokenColors.pageBlank] (0.6.1's dark-mode fixes), and [TokenColors.placeholder] (0.15.0's hint contrast).
 */
object Tokens {
    val light = TokenColors(
        background = Color(0xFFF3F3F5),
        card = Color(0xFFFFFFFF),
        field = Color(0xFFEBEBEF),
        foreground = Color(0xFF111114),
        muted = Color(0xFF6E6E73),
        divider = Color(0xFFE6E6EA),
        accent = Color(0xFF2F6FEB),
        accentText = Color(0xFF1A4FB8),
        onAccent = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFE6EEFE),
        onAccentSoft = Color(0xFF1A4FB8),
        error = Color(0xFFC62828),
        paper = Color(0xFFFFFFFF),
        paperEdge = Color(0xFFE3E3E8),
        note = Color(0xFFFFF4E0),
        onNote = Color(0xFF6B3A00),
        well = Color(0xFFF3F3F5),
        pageBlank = Color(0xFFFFFFFF),
        placeholder = Color(0xFF636368),
        dialog = Color(0xFFFFFFFF),
        scrim = Color(0x66000000),
        segment = Color(0xFFFFFFFF),
    )

    val dark = TokenColors(
        background = Color(0xFF000000),
        card = Color(0xFF17171A),
        field = Color(0xFF26262B),
        foreground = Color(0xFFF2F2F4),
        muted = Color(0xFFA1A1A8),
        divider = Color(0xFF2A2A2E),
        accent = Color(0xFF5B9BFF),
        accentText = Color(0xFF5B9BFF),
        onAccent = Color(0xFF06142E),
        accentSoft = Color(0xFF1C2C4A),
        onAccentSoft = Color(0xFFB9D2FF),
        error = Color(0xFFFF8A80),
        paper = Color(0xFFE4E4E8),
        paperEdge = Color(0xFF2A2A2E),
        note = Color(0xFF3A2A12),
        onNote = Color(0xFFFFD9A0),
        well = Color(0xFF222226),
        pageBlank = Color(0xFF26262B),
        placeholder = Color(0xFFA1A1A8),
        dialog = Color(0xFF2C2C31),
        scrim = Color(0x99000000),
        segment = Color(0xFF45454C),
    )

    /** 0.3.0's `Theme.motion-short` / `motion-medium` with animations enabled. */
    const val motionShortMillis = 120
    const val motionMediumMillis = 220

    /** A screen sliding the full width of the window. */
    const val motionLongMillis = 300

    /** 0.3.0's `Motion.shift`: how far a view slides while it enters or leaves. */
    val motionShift = 24.dp
}
