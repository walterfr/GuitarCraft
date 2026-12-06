package com.guitarcraft.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily

@Composable
actual fun rememberSmuflFontFamily(): FontFamily? {
    val assets = LocalContext.current.assets
    return remember(assets) {
        runCatching {
            FontFamily(Font(path = "fonts/Bravura.otf", assetManager = assets))
        }.getOrNull()
    }
}
