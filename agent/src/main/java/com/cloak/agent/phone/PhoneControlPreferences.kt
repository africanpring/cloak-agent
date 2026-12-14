package com.cloak.agent.phone

import com.cloak.agent.data.local.dao.PreferenceDao
import com.cloak.agent.data.local.entity.UserPreferenceEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app-wide pause switch for phone control. Stored in user_preferences so no
 * schema change is needed, and kept in memory so screen tools answer instantly.
 */
class PhoneControlPreferences(
    private val dao: PreferenceDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    suspend fun load() {
        _paused.value = runCatching { dao.get(KEY)?.value == "true" }.getOrDefault(false)
    }

    suspend fun setPaused(paused: Boolean) {
        dao.put(UserPreferenceEntity(key = KEY, value = paused.toString(), updatedAt = clock()))
        _paused.value = paused
    }

    companion object {
        const val KEY = "phone_control_paused"
    }
}
