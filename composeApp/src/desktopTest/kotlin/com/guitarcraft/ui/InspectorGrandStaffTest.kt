package com.guitarcraft.ui

import com.guitarcraft.i18n.I18n
import androidx.compose.ui.test.ExperimentalTestApi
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
class InspectorGrandStaffTest {
    init { I18n.language = "pt" } // these tests look nodes up by pt-BR text

    @Test
    fun chipRequestsTheOppositeOfTheTrackFlag() = runComposeUiTest {
        val requests = mutableListOf<Boolean>()
        val track = Track(index = 0, name = "Piano", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), grandStaff = true)
        val score = Score(masterBars = listOf(MasterBar(0)), tracks = listOf(track))
        setContent {
            InspectorPanel(
                score = score, track = track, cursor = ScoreCursor(), lightPaperTheme = false,
                onTogglePaperTheme = {}, onUpdateSong = { _, _, _, _ -> },
                onUpdateMasterBar = { _, _, _, _, _, _ -> },
                onAddTrack = { _, _, _, _ -> }, onDuplicateTrack = {}, onDeleteTrack = {},
                onUpdateTrack = { _, _, _, _, _ -> },
                onTransposeTrack = {}, onTransposeScore = {}, onClose = {},
                onGrandStaff = { requests += it },
            )
        }
        onNodeWithText("Faixa").performClick()
        waitForIdle()
        onNodeWithText("Pauta dupla (piano)").performScrollTo().performClick()
        assertEquals(listOf(false), requests)
    }
}
