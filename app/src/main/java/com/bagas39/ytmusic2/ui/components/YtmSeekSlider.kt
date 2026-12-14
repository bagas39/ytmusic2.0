package com.bagas39.ytmusic2.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.ui.theme.rememberIsAndroidTv

@Composable
internal fun YtmSeekSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onStepBackward: () -> Unit,
    onStepForward: () -> Unit,
    modifier: Modifier = Modifier,
    sliderModifier: Modifier = Modifier,
    colors: SliderColors = SliderDefaults.colors(
        thumbColor = YtmPalette.AccentTextOnDark,
        activeTrackColor = YtmPalette.CrimsonPrimary,
        inactiveTrackColor = YtmPalette.ControlSurface
    ),
    focusRingColor: Color = YtmPalette.FocusRing
) {
    val isTvMode = rememberIsAndroidTv()
    var isSeekFocused by rememberTvFocusState()

    Box(
        modifier = modifier.tvFocusBorder(
            isFocused = isTvMode && isSeekFocused,
            shape = RoundedCornerShape(10.dp),
            width = 1.5.dp,
            color = focusRingColor
        ),
        contentAlignment = Alignment.Center
    ) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            colors = colors,
            modifier = sliderModifier
                .fillMaxWidth()
                .trackTvFocus(isTvMode) { isSeekFocused = it }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) {
                        return@onPreviewKeyEvent false
                    }
                    when (keyEvent.key) {
                        Key.DirectionLeft -> {
                            onStepBackward()
                            true
                        }
                        Key.DirectionRight -> {
                            onStepForward()
                            true
                        }
                        else -> false
                    }
                }
        )
    }
}
