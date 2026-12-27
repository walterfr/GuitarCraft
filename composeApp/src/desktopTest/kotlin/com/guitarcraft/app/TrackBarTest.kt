package com.guitarcraft.app

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.guitarcraft.i18n.I18n
import com.guitarcraft.io.gp7.Gp7Writer
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.Marker
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import com.guitarcraft.ui.toggleTrackVisible
import com.guitarcraft.ui.trackBarColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Bar 2 of every track is empty; the others hold four quarter notes. */
internal fun trackBarScore(names: List<String>, barCount: Int, colors: List<Int> = emptyList(), sections: Map<Int, String> = emptyMap()): Score = Score(
    tempo = 100,
    masterBars = List(barCount) { MasterBar(it, marker = sections[it]?.let { t -> Marker(t, 0x60A5FA) }) },
    tracks = names.mapIndexed { t, name ->
        Track(
            index = t,
            name = name,
            isPercussion = false,
            strings = listOf(64, 59, 55, 50, 45, 40),
            channel = t + 1,
            colorRgb = colors.getOrElse(t) { 0 },
            bars = List(barCount) { b ->
                val notes = List(4) { i -> Beat(notes = if ((b + t * 3) % 7 == 1) emptyList() else listOf(Note(1 + (b + i + t) % 6, (b + i) % 12)), isRest = (b + t * 3) % 7 == 1) }
                Bar(b, listOf(Voice(notes)))
            },
        )
    },
)

@OptIn(ExperimentalTestApi::class)
class TrackBarTest {
    private val names = listOf("Lead", "Rhythm", "Bass")

    private fun app(test: ComposeUiTest.() -> Unit) {
        val saved = I18n.language
        try {
            I18n.language = "en"
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    GuitarCraftApp(initialFile = LoadedScoreFile("t.gp", Gp7Writer().write(trackBarScore(names, 24))), onRequestOpenFile = {})
                }
                waitForIdle()
                onRoot().performKeyInput { pressKey(Key.F8) }
                waitForIdle()
                test()
            }
        } finally {
            I18n.language = saved
        }
    }

    private fun ComposeUiTest.cell(track: String, bar: Int, rest: String = "Has notes") = onNodeWithContentDescription("$track, Bar $bar, $rest")

    private fun ComposeUiTest.dragCells(from: Int, to: Int) {
        cell("Bass", from).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(((to - from) * 24).dp.toPx() / 2, 0f))
            moveBy(Offset(((to - from) * 24).dp.toPx() / 2, 0f))
            release()
        }
        waitForIdle()
    }

    /** The number of beats the editor has selected, as its copy message tells. */
    private fun ComposeUiTest.assertCopies(beats: Int) {
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        waitForIdle()
        onNodeWithText("$beats beat(s) copied", substring = true).assertExists()
    }

    @Test
    fun dragOverCellsSelectsWholeBarsInBothDirections() = app {
        dragCells(11, 13)
        assertCopies(12)
        cell("Bass", 13).assertIsSelected()
        cell("Bass", 14).assertIsNotSelected()
        cell("Lead", 11).assertIsNotSelected()
        dragCells(7, 4)
        assertCopies(16)
        cell("Bass", 5).assertIsSelected()
        cell("Bass", 11).assertIsNotSelected()
    }

    @Test
    fun thePlayheadMovesWhileAScoreJustOpenedPlays() {
        val saved = I18n.language
        try {
            I18n.language = "en"
            // Rests only: it plays in silence.
            val track = Track(
                index = 0,
                name = "Rests",
                isPercussion = false,
                strings = listOf(64, 59, 55, 50, 45, 40),
                bars = List(4) { b -> Bar(b, listOf(Voice(List(4) { Beat(isRest = true) }))) },
            )
            val score = Score(tempo = 240, masterBars = List(4) { MasterBar(it) }, tracks = listOf(track))
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    GuitarCraftApp(initialFile = LoadedScoreFile("t.gp", Gp7Writer().write(score)), onRequestOpenFile = {})
                }
                waitForIdle()
                onNodeWithText("Bar 1/4", substring = true).assertExists()
                onRoot().performKeyInput { pressKey(Key.Spacebar) }
                waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Bar 2/4", substring = true).fetchSemanticsNodes().isNotEmpty() }
            }
        } finally {
            I18n.language = saved
        }
    }

    @Test
    fun clickGoesToTheBarAndDoubleClickSelectsIt() = app {
        cell("Rhythm", 7).performMouseInput { click() }
        waitForIdle()
        cell("Rhythm", 7, "Has notes, Current").assertIsNotSelected()
        mainClock.advanceTimeBy(1000)
        cell("Bass", 11).performMouseInput { click(); advanceEventTime(80); click() }
        waitForIdle()
        cell("Bass", 11, "Has notes, Current").assertIsSelected()
        assertCopies(4)
    }

    @Test
    fun touchLongPressSelectsAndSwipeDoesNot() = app {
        cell("Lead", 4).performTouchInput { longClick() }
        waitForIdle()
        cell("Lead", 4, "Has notes, Current").assertIsSelected()
        // A plain swipe neither selects nor moves.
        cell("Bass", 12).performTouchInput { swipe(center, center - Offset(200f, 0f)) }
        waitForIdle()
        cell("Lead", 4, "Has notes, Current").assertIsSelected()
    }

    @Test
    fun eyesHideTracksButNeverTheLastOne() = app {
        fun eye(name: String) = onNodeWithContentDescription("Show in score: $name")
        eye("Lead").assertIsOn()
        eye("Bass").assertIsOff()
        onNodeWithContentDescription("Multitrack View (Score)").performClick()
        waitForIdle()
        eye("Bass").assertIsOn()
        eye("Lead").performClick()
        waitForIdle()
        // The nearest visible track is now the current one.
        cell("Rhythm", 1, "Has notes, Current").assertExists()
        eye("Bass").performClick()
        waitForIdle()
        eye("Rhythm").assertIsOn().assertIsNotEnabled()
        // Making a hidden track current shows it.
        cell("Bass", 4).performMouseInput { click() }
        waitForIdle()
        eye("Bass").assertIsOn()
        eye("Lead").assertIsOff()
    }

    @Test
    fun keyboardMovesOverTheCellsAndExtendsTheSelection() = app {
        cell("Lead", 6).performMouseInput { click() }
        waitForIdle()
        onNodeWithContentDescription("Bars of each track").requestFocus()
        onNodeWithContentDescription("Bars of each track").performKeyInput {
            pressKey(Key.DirectionDown)
            withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) }
        }
        waitForIdle()
        cell("Rhythm", 7).assertIsSelected()
        cell("Rhythm", 8).assertIsNotSelected()
    }

    @Test
    fun hiddenTrackLeavesTheScoreAndTheOthersKeepTheirIndex() = runComposeUiTest {
        val score = trackBarScore(names, 2)
        val hidden = mutableStateOf(emptySet<Int>())
        val hits = LinkedHashSet<Int>()
        setContent {
            TabView(
                score = score,
                track = score.tracks[0],
                modifier = Modifier.size(1200.dp, 900.dp),
                showAllTracks = true,
                hiddenTracks = hidden.value,
                onTrackHit = { hits += it },
                onCellTap = { _, _, _ -> },
            )
        }
        fun tapDown(): List<Int> {
            hits.clear()
            for (y in 40..700 step 20) onRoot().performTouchInput { click(Offset(300.dp.toPx(), y.dp.toPx())) }
            waitForIdle()
            return hits.toList()
        }
        assertEquals(listOf(0, 1, 2), tapDown())
        hidden.value = setOf(1)
        waitForIdle()
        assertEquals(listOf(0, 2), tapDown())
    }

    @Test
    fun scoreDragThatStartsOnAnotherTrackSelectsThere() = runComposeUiTest {
        val score = trackBarScore(names, 12)
        val current = mutableStateOf(0)
        val extended = ArrayList<Int>()
        setContent {
            TabView(
                score = score,
                track = score.tracks[current.value],
                modifier = Modifier.size(1200.dp, 900.dp),
                showAllTracks = true,
                hiddenTracks = setOf(1),
                onTrackHit = { current.value = it },
                onCellTap = { _, _, _ -> },
                onRangeStart = { _, _, _ -> },
                onRangeExtend = { bar, _ -> extended += bar },
            )
        }
        onRoot().performMouseInput {
            moveTo(Offset(200.dp.toPx(), 300.dp.toPx()))
            press()
            moveBy(Offset(30.dp.toPx(), 0f))
        }
        waitForIdle()
        assertEquals(2, current.value)
        onRoot().performMouseInput {
            moveTo(Offset(800.dp.toPx(), 300.dp.toPx()))
            release()
        }
        waitForIdle()
        assertTrue(extended.any { it > 0 }, "the drag stopped when the current track changed: $extended")
    }

    @Test
    fun hidingTheCurrentTrackPicksTheNearestVisibleOne() {
        assertEquals(setOf(2) to 3, toggleTrackVisible(2, current = 2, hidden = emptySet(), trackCount = 4))
        assertEquals(setOf(2, 3) to 1, toggleTrackVisible(3, current = 3, hidden = setOf(2), trackCount = 4))
        assertEquals(setOf(0) to 1, toggleTrackVisible(1, current = 1, hidden = setOf(0), trackCount = 2))
    }

    @Test
    fun blackTracksGetDifferentPaletteColours() {
        assertNotEquals(trackBarColor(0, 0), trackBarColor(0, 1))
        assertEquals(trackBarColor(0, 1), trackBarColor(0x101010, 1))
        assertEquals(trackBarColor(0xFF0000, 0), trackBarColor(0xFF0000, 1))
    }
}
