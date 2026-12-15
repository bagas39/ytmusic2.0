package com.bagas39.ytmusic2.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiViewModelTest {

    @Test
    fun noArgConstructor_initializesStateFlowWithDefaultUiState() {
        val viewModel = PlayerUiViewModel()

        assertEquals(PlayerUiState(), viewModel.uiState.value)
        assertEquals(PlayerUiState(), viewModel.currentState)
    }

    @Test
    fun updateState_publishesImmutableSnapshotsAndPreservesOverlayStackRules() {
        val viewModel = PlayerUiViewModel()

        val afterMenu = viewModel.updateState { showOverlay(PlayerOverlay.CONTROL_MENU) }
        assertTrue(afterMenu.isControlMenuSheetVisible)
        assertEquals(afterMenu, viewModel.uiState.value)

        val afterAmbient = viewModel.updateState { showOverlay(PlayerOverlay.AMBIENT_MODE) }
        assertFalse(afterAmbient.isControlMenuSheetVisible)
        assertTrue(afterAmbient.isAmbientModeVisible)
        assertEquals(afterAmbient, viewModel.uiState.value)

        val dismissed = viewModel.updateStateAndReturn { dismissTopOverlay() }
        assertTrue(dismissed)
        assertEquals(PlayerOverlay.NONE, viewModel.currentState.activeOverlay)
        assertEquals(PlayerOverlay.NONE, viewModel.uiState.value.activeOverlay)
    }

    @Test
    fun updateStateAndReturn_updatesOfflineSeekProgressInStateFlow() {
        val viewModel = PlayerUiViewModel()

        viewModel.updateState { showOfflinePlayer("Starlight", 240_000) }
        val seekTargetMs = viewModel.updateStateAndReturn { stepOfflineSeek(15_000) }

        assertEquals(15_000, seekTargetMs)
        assertEquals(15_000, viewModel.uiState.value.offlineCurrentMs)
        assertTrue(viewModel.uiState.value.offlineVisible)
    }
}
