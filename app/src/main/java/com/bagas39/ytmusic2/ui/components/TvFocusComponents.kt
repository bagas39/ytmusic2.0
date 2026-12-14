package com.bagas39.ytmusic2.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bagas39.ytmusic2.ui.theme.YtmPalette

@Composable
internal fun rememberTvFocusState(): MutableState<Boolean> =
    remember { mutableStateOf(false) }

internal fun Modifier.trackTvFocus(
    isTvMode: Boolean,
    onFocusedChanged: (Boolean) -> Unit
): Modifier = onFocusChanged { onFocusedChanged(isTvMode && it.hasFocus) }

internal fun Modifier.tvFocusBorder(
    isFocused: Boolean,
    shape: Shape = RoundedCornerShape(10.dp),
    width: Dp = 1.5.dp,
    color: Color = YtmPalette.FocusRing
): Modifier = if (isFocused) border(width, color, shape) else this
