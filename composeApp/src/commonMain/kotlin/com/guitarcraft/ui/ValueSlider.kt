package com.guitarcraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
    /** Thin track and small handle, for rows lower than the Material handle (44 dp). */
    compact: Boolean = false,
) {
    val state = remember(valueRange) { SliderState(value.coerceIn(valueRange), 0, valueRange) }
    SideEffect { state.value = value.coerceIn(valueRange) }
    if (compact) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Slider(
                state = state,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                modifier = modifier,
                enabled = enabled,
                colors = colors,
                thumb = { Box(Modifier.size(5.dp, 16.dp).background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(2.dp))) },
                track = { SliderDefaults.Track(it, Modifier.height(4.dp), colors = colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp) },
            )
        }
        return
    }
    Slider(state = state, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, modifier = modifier, enabled = enabled, colors = colors)
}
