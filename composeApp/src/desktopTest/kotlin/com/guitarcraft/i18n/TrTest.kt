package com.guitarcraft.i18n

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
}
