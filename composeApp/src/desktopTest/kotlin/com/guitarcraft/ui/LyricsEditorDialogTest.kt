package com.guitarcraft.ui

import com.guitarcraft.i18n.I18n
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.guitarcraft.model.LyricLine
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class LyricsEditorDialogTest {
    init { I18n.language = "pt" } // these tests look nodes up by pt-BR text

    @Test
    fun saveStoresZeroBasedStartBarAndDropsBlankLines() = runComposeUiTest {
        var saved: List<LyricLine>? = null
        setContent { LyricsEditorDialog("Guitar", emptyList(), onApply = { saved = it }, onDismiss = {}) }

        val fields = onAllNodes(hasSetTextAction())
        // first row: bar field holds "1" by default; set it to 5 and type text. Other rows stay blank.
        val bar = fields[0]
        bar.performTextClearance()
        bar.performTextInput("5")
        fields[1].performTextInput("  la la  ")
        onNodeWithText("Salvar").performClick()
        waitForIdle()

        // The blanks before the first syllable skip notes; those after the last mean nothing.
        assertEquals(listOf(LyricLine(4, "  la la")), saved)
    }
}
