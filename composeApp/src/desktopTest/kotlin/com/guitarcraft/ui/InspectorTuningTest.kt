package com.guitarcraft.ui

import com.guitarcraft.i18n.I18n
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.guitarcraft.edit.ScoreCursor
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class InspectorTuningTest {
    init { I18n.language = "pt" } // these tests look nodes up by pt-BR text

    // ukulele-style re-entrant tuning: string 4 (G4=67) is higher than string 3 (C4=60)
    private val reEntrant = listOf(69, 64, 60, 67)

    private fun runInspector(block: androidx.compose.ui.test.ComposeUiTest.(MutableList<List<Int>>) -> Unit) = runComposeUiTest {
        val updates = mutableListOf<List<Int>>()
        val track = Track(index = 0, name = "Uke", isPercussion = false, strings = reEntrant)
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
        setContent {
            InspectorPanel(
                score = score, track = track, cursor = ScoreCursor(), lightPaperTheme = false,
                onTogglePaperTheme = {}, onUpdateSong = { _, _, _, _ -> },
                onUpdateMasterBar = { _, _, _, _, _, _ -> },
                onAddTrack = { _, _, _, _ -> }, onDuplicateTrack = {}, onDeleteTrack = {},
                onUpdateTrack = { _, strings, _, _, _ -> strings?.let { updates += it } },
                onTransposeTrack = {}, onTransposeScore = {}, onClose = {},
            )
        }
        onNodeWithText("Faixa").performClick()
        waitForIdle()
        block(updates)
    }

    @Test
    fun addAndRemoveStringChangeLengthWithoutReorderingStrings() = runInspector { updates ->
        onNodeWithText("+ corda").performClick()
        onNodeWithText("− corda").performClick()
        assertEquals(5, updates[0].size)
        assertEquals(reEntrant, updates[0].take(4))
        assertEquals(reEntrant.dropLast(1), updates[1])
    }

    @Test
    fun pitchStepEditsOnlyThatStringAndKeepsIndexOrder() = runInspector { updates ->
        onAllNodesWithText("+").onLast().performScrollTo().performClick() // last "+" = string 4 row (capo has an earlier one) (G4) up one semitone
        assertEquals(listOf(69, 64, 60, 68), updates.single())
    }
}
