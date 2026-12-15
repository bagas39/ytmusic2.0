package com.bagas39.ytmusic2.ui.view

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds reactive UI and overlay state backed by [PlayerUiStateStore] across configuration changes.
 */
class PlayerUiViewModel(initialState: PlayerUiState) : ViewModel() {

    constructor() : this(PlayerUiState())

    private val stateLock = Any()
    private val stateStore = PlayerUiStateStore(initialState)
    private val _uiState = MutableStateFlow(stateStore.state)

    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    val currentState: PlayerUiState
        get() = _uiState.value

    internal fun updateState(block: PlayerUiStateStore.() -> Unit): PlayerUiState =
        synchronized(stateLock) {
            stateStore.block()
            stateStore.state.also { next ->
                _uiState.value = next
            }
        }

    internal fun <T> updateStateAndReturn(block: PlayerUiStateStore.() -> T): T =
        synchronized(stateLock) {
            val result = stateStore.block()
            _uiState.value = stateStore.state
            result
        }
}
