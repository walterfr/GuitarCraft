package com.guitarcraft.i18n

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrTest {
    @Test
    fun translationTableHasNoBlankValues() {
        assertTrue(ptBR.isNotEmpty())
        ptBR.forEach { (en, pt) ->
            assertTrue(en.isNotBlank() && pt.isNotBlank(), "blank entry: '$en' -> '$pt'")
        }
    }

    @Test
    fun fallsBackToEnglishKeyAndTranslatesWhenForced() {
        val saved = I18n.language
        try {
            I18n.language = "pt"
            assertEquals("Salvar", tr("Save"))
            assertEquals("Faixa 3", tr("Track %1", 3))
            assertEquals("Not in any table 7", tr("Not in any table %1", 7))
            I18n.language = "en"
            assertEquals("Save", tr("Save"))
        } finally {
            I18n.language = saved
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun switchingLanguageRedrawsOpenScreen() = runComposeUiTest {
        val saved = I18n.language
        try {
            I18n.language = "en"
            setContent { Text(tr("Save")) }
            onNodeWithText("Save").assertExists()
            I18n.language = "pt"
            waitForIdle()
            onNodeWithText("Salvar").assertExists()
        } finally {
            I18n.language = saved
        }
    }
}
