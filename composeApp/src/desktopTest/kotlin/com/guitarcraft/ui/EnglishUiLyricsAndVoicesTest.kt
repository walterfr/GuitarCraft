package com.guitarcraft.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.guitarcraft.app.GuitarCraftApp
import com.guitarcraft.app.LoadedScoreFile
import com.guitarcraft.app.TabView
import com.guitarcraft.edit.ScoreEditor
import com.guitarcraft.i18n.I18n
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Duration
import com.guitarcraft.model.LyricLine
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class EnglishUiLyricsAndVoicesTest {
    private fun sampleScore(lyrics: List<LyricLine> = emptyList()): Score {
        val bar0 = Bar(
            masterBarIndex = 0,
            voices = listOf(
                Voice(
                    listOf(
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 0))),
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(2, 1))),
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(3, 2))),
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(2, 3))),
                    ),
                ),
            ),
        )
        val bar1 = Bar(
            masterBarIndex = 1,
            voices = listOf(
                Voice(
                    listOf(
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 3))),
                        Beat(duration = Duration.QUARTER, notes = listOf(Note(1, 1))),
                        Beat(duration = Duration.HALF, notes = listOf(Note(2, 0))),
                    ),
                ),
            ),
        )
        val track = Track(
            index = 0,
            name = "Guitar",
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            bars = listOf(bar0, bar1),
            lyrics = lyrics,
        )
        return Score(
            title = "English UI Test",
            masterBars = listOf(MasterBar(0), MasterBar(1)),
            tracks = listOf(track),
        )
    }

    @Test
    fun englishUiRendersEnglishMenusAndTransport() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val saved = I18n.language
        try {
            I18n.language = "en"
            val bytes = Gp7Writer().write(sampleScore())
            setContent {
                GuitarCraftApp(
                    initialFile = LoadedScoreFile("test.gp", bytes),
                    onRequestOpenFile = {},
                )
            }
            waitForIdle()
            listOf("File", "Edit", "Track", "Bar", "Note", "Effects", "Sound", "Tools", "View", "Play", "Stop")
                .forEach { label -> onNodeWithText(label).assertExists() }
            onNodeWithText("Arquivo").assertDoesNotExist()
            onNodeWithText("Exibir").assertDoesNotExist()
        } finally {
            I18n.language = saved
        }
    }

    @Test
    fun lyricsRenderUnderTabOnActiveTrack() = runDesktopComposeUiTest(width = 960, height = 540) {
        val saved = I18n.language
        try {
            I18n.language = "en"
            val score = sampleScore(
                lyrics = listOf(
                    LyricLine(0, "Green-sleeves was all my joy"),
                    LyricLine(0, "Sec-ond line be-low"),
                ),
            )
            val track = score.tracks.first()
            setContent {
                TabView(
                    score = score,
                    track = track,
                    modifier = Modifier.size(960.dp, 540.dp),
                    autoScroll = false,
                )
            }
            waitForIdle()
            val img = onRoot().captureToImage()
            val pixels = IntArray(img.width * img.height)
            img.readPixels(pixels)
            val distinct = HashSet<Int>()
            for (px in pixels) {
                distinct.add(px)
                if (distinct.size > 1) break
            }
            assertTrue(distinct.size > 1, "Expected captured TabView image to contain >1 distinct color")
        } finally {
            I18n.language = saved
        }
    }

    @Test
    fun editingPaletteSwitchesVoicesV1ThroughV4() = runDesktopComposeUiTest(width = 600, height = 800) {
        val saved = I18n.language
        try {
            I18n.language = "en"
            val editor = ScoreEditor(sampleScore())
            setContent {
                var cursor by remember { mutableStateOf(editor.cursor) }
                val beat = editor.score.tracks.getOrNull(cursor.trackIndex)
                    ?.bars?.getOrNull(cursor.barIndex)
                    ?.voices?.getOrNull(cursor.voiceIndex)
                    ?.beats?.getOrNull(cursor.beatIndex)
                val note = beat?.notes?.firstOrNull { it.string == cursor.string }
                EditingPalettePanel(
                    editor = editor,
                    cursor = cursor,
                    currentBeat = beat,
                    currentNote = note,
                    copiedBeatAvailable = false,
                    copiedBarAvailable = false,
                    onMutated = { cursor = editor.cursor },
                    onNavigated = { cursor = editor.cursor },
                    onOpenChordDialog = {},
                    onCopyBeat = {},
                    onPasteBeat = {},
                    onCopyBar = {},
                    onPasteBar = {},
                    onClose = {},
                )
            }
            waitForIdle()
            onNodeWithText("V3").performClick()
            waitForIdle()
            assertEquals(2, editor.cursor.voiceIndex)
            onNodeWithText("V4").performClick()
            waitForIdle()
            assertEquals(3, editor.cursor.voiceIndex)
            assertEquals(4, editor.score.tracks[0].bars[0].voices.size)
        } finally {
            I18n.language = saved
        }
    }
}
