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
}
