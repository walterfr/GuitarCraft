package com.guitarcraft.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily

@Composable
expect fun rememberSmuflFontFamily(): FontFamily?

object SmuflGlyphs {
    const val G_CLEF = "\uE050"
    const val F_CLEF = "\uE062"
    const val PERCUSSION_CLEF = "\uE069"

    const val NOTEHEAD_WHOLE = "\uE0A2"
    const val NOTEHEAD_HALF = "\uE0A3"
    const val NOTEHEAD_BLACK = "\uE0A4"
    const val NOTEHEAD_X = "\uE0A9"

    const val SHARP = "\uE262"
    const val FLAT = "\uE260"
    const val NATURAL = "\uE261"

    const val REST_WHOLE = "\uE4E3"
    const val REST_HALF = "\uE4E4"
    const val REST_QUARTER = "\uE4E5"
    const val REST_EIGHTH = "\uE4E6"
    const val REST_16TH = "\uE4E7"
    const val REST_32ND = "\uE4E8"
    const val REST_64TH = "\uE4E9"

    const val FLAG_8TH_UP = "\uE240"
    const val FLAG_8TH_DOWN = "\uE241"
    const val FLAG_16TH_UP = "\uE242"
    const val FLAG_16TH_DOWN = "\uE243"
    const val FLAG_32ND_UP = "\uE244"
    const val FLAG_32ND_DOWN = "\uE245"
    const val FLAG_64TH_UP = "\uE246"
    const val FLAG_64TH_DOWN = "\uE247"

    const val NOTE_WHOLE = "\uE1D2"
    const val NOTE_HALF = "\uE1D3"
    const val NOTE_QUARTER = "\uE1D5"
    const val NOTE_8TH = "\uE1D7"
    const val NOTE_16TH = "\uE1D9"
    const val NOTE_32ND = "\uE1DB"
    const val NOTE_64TH = "\uE1DD"
    const val AUGMENTATION_DOT = "\uE1E7"
    const val TUPLET_3 = "\uE883"

    const val STACCATO = "\uE4A2"
    const val ACCENT = "\uE4A0"
    const val MARCATO = "\uE4AC"

    const val DYNAMIC_PPP = "\uE52A"
    const val DYNAMIC_PP = "\uE52B"
    const val DYNAMIC_P = "\uE520"
    const val DYNAMIC_MP = "\uE52C"
    const val DYNAMIC_MF = "\uE52D"
    const val DYNAMIC_F = "\uE522"
    const val DYNAMIC_FF = "\uE52F"
    const val DYNAMIC_FFF = "\uE530"

    /** Glyph of a dynamic mark by its name (see [com.guitarcraft.model.dynamicName]). */
    fun dynamic(name: String): String = when (name) {
        "ppp" -> DYNAMIC_PPP
        "pp" -> DYNAMIC_PP
        "p" -> DYNAMIC_P
        "mp" -> DYNAMIC_MP
        "mf" -> DYNAMIC_MF
        "f" -> DYNAMIC_F
        "ff" -> DYNAMIC_FF
        else -> DYNAMIC_FFF
    }

    const val PICK_DOWN = "\uE610"
    const val PICK_UP = "\uE612"
    const val TRILL = "\uE566"
}
