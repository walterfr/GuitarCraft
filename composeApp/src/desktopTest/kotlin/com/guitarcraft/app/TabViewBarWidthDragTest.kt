package com.guitarcraft.app

import com.guitarcraft.i18n.I18n
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.guitarcraft.layout.ScoreLayoutEngine
import com.guitarcraft.model.Bar
import com.guitarcraft.model.Beat
import com.guitarcraft.model.MasterBar
import com.guitarcraft.model.Note
import com.guitarcraft.model.Score
import com.guitarcraft.model.Track
import com.guitarcraft.model.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TabViewBarWidthDragTest {
    init { I18n.language = "pt" } // these tests look nodes up by pt-BR text

    @Test
    fun touchDragOnBarlineHandleWidensTheBarAfterSwitchingModeOn() = runComposeUiTest {
        // Ten bars of four quarter-note scale steps, built in code (composeApp tests cannot see core's generated fixtures).
        val bars = List(10) { b ->
            Bar(b, listOf(Voice(List(4) { j -> Beat(notes = listOf(Note(string = 1 + (b + j) % 6, fret = (b * 2 + j * 3) % 12))) })))
        }
        val score = Score(
            tempo = 100,
            masterBars = List(10) { MasterBar(index = it) },
            tracks = listOf(Track(index = 0, name = "Guitar", isPercussion = false, strings = listOf(64, 59, 55, 50, 45, 40), bars = bars)),
        )
        val track = score.tracks.first()
        val bar0 = ScoreLayoutEngine(maxSystemWidth = 920f).layout(score, track).systems.first().bars.first()
        var committed: Pair<Int, Float>? = null
        // Starts off, like the app: the mode is switched on after the first composition.
        val design = mutableStateOf(false)
        setContent {
            TabView(
                score = score,
                track = track,
                modifier = Modifier.size(1200.dp, 900.dp),
                autoScroll = false,
                onCellTap = { _, _, _ -> },
                onRangeStart = { _, _, _ -> },
                onRangeExtend = { _, _ -> },
                designMode = design.value,
                onBarWidthScale = { bi, s -> committed = bi to s },
            )
        }
        design.value = true
        waitForIdle()
        onRoot().performTouchInput {
            // 12dp box padding + 16dp left margin; y lands inside the first system's staff.
            val x = (12f + 16f + bar0.x + bar0.width).dp.toPx()
            val y = 90.dp.toPx()
            swipe(Offset(x, y), Offset(x + 120.dp.toPx(), y), durationMillis = 400)
        }
        waitForIdle()
        val (bi, scale) = committed ?: error("drag on the bar-1 handle did not commit a width")
        assertEquals(0, bi)
        assertTrue(scale > 1f, "scale=$scale")
    }
}
