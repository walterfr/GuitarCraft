package com.guitarcraft.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font

@Composable
actual fun rememberSmuflFontFamily(): FontFamily? = remember {
    runCatching {
        FontFamily(Font(resource = "fonts/Bravura.otf"))
    }.getOrNull()
}
