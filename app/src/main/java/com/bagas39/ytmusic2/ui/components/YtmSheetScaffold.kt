package com.bagas39.ytmusic2.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.ui.theme.rememberIsAndroidTv
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YtmSheetScaffold(
    visible: Boolean,
    onDismiss: () -> Unit,
    initialFocusRequester: FocusRequester,
    maxHeightFraction: Float? = 0.86f,
    dragHandleColor: Color = YtmPalette.ControlBorder,
    fillContentMaxSize: Boolean = false,
    applyImePadding: Boolean = false,
    onShown: () -> Unit = {},
    onHidden: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    var isRendered by remember { mutableStateOf(visible) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isTvMode = rememberIsAndroidTv()

    LaunchedEffect(visible) {
        if (visible) {
            onShown()
            val wasAlreadyRendered = isRendered
            isRendered = true
            if (wasAlreadyRendered && (!sheetState.isVisible || sheetState.targetValue == SheetValue.Hidden)) {
                try {
                    sheetState.show()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
        } else if (isRendered) {
            try {
                if (sheetState.isVisible) {
                    sheetState.hide()
                }
                isRendered = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                isRendered = false
            }
        }
    }

    LaunchedEffect(visible, isRendered, isTvMode) {
        if (visible && isRendered) {
            if (isTvMode) {
                delay(150L)
                try {
                    initialFocusRequester.requestFocus()
                } catch (_: Exception) {}
            }
        } else if (!visible && !isRendered) {
            onHidden()
        }
    }

    if (!visible && !isRendered) return

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = YtmPalette.SheetBg,
        contentColor = YtmPalette.TextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = dragHandleColor,
                    shape = RoundedCornerShape(2.dp),
                    modifier = Modifier.size(width = 36.dp, height = 4.dp)
                ) {}
            }
        },
        modifier = Modifier.onPreviewKeyEvent { keyEvent ->
            if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                onDismiss()
                true
            } else {
                false
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (maxHeightFraction != null) {
                        Modifier.fillMaxHeight(maxHeightFraction)
                    } else {
                        Modifier
                    }
                )
                .navigationBarsPadding()
                .then(
                    if (applyImePadding) {
                        Modifier.imePadding()
                    } else {
                        Modifier
                    }
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .then(
                        if (fillContentMaxSize) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.fillMaxWidth()
                        }
                    ),
                content = content
            )
        }
    }
}
