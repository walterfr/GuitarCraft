package com.guitarcraft.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ValueSliderTest {
    @Test
    fun sliderFollowsExternalValueChanges() = runComposeUiTest {
        val value = mutableStateOf(0.2f)
        setContent { ValueSlider(value = value.value, onValueChange = {}) }
        fun progress() = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

        assertEquals(0.2f, progress(), 0.001f)
        value.value = 0.8f
        waitForIdle()
        assertEquals(0.8f, progress(), 0.001f)
    }
}
