package com.guitarcraft.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Value-driven slider on the Compose 1.13 [SliderState] API: the caller owns [value]
 * (playback position, volume, BPM...) and the state is re-synced to it on every composition.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
) {
    val state = remember(valueRange) { SliderState(value.coerceIn(valueRange), 0, valueRange) }
    SideEffect { state.value = value.coerceIn(valueRange) }
    Slider(state = state, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, modifier = modifier, enabled = enabled, colors = colors)
}
