package com.cloak.agent.phone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Drives the visible "agent is controlling the phone" indicator. Screen tools
 * switch it on while they act and off when they finish.
 */
class PhoneControlMonitor {

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _lastAction = MutableStateFlow<String?>(null)
    val lastAction: StateFlow<String?> = _lastAction.asStateFlow()

    fun begin(action: String) {
        _lastAction.value = action
        _active.value = true
    }

    fun end() {
        _active.value = false
    }
}
