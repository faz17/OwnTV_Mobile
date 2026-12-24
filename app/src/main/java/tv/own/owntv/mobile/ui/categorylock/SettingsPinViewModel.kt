package tv.own.owntv.mobile.ui.categorylock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tv.own.owntv.core.settings.SettingsPinLock
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.settings.activeSettingsPinLock

/** The active profile's Settings lock, and Settings › App › Settings lock's changes to it. */
class SettingsPinViewModel(private val settings: SettingsRepository) : ViewModel() {

    // Start on first use and keep the active profile's lock current for this owner.
    // The per-visit unlock remains exclusively in SettingsPinSession.
    val lock: StateFlow<SettingsPinLock> by lazy {
        settings.activeSettingsPinLock().stateIn(viewModelScope, SharingStarted.Eagerly, SettingsPinLock())
    }

    /** A new PIN turns the lock on (or changes it); null turns it off. */
    fun setPin(pin: String?) = edit { settings.setSettingsLockPin(it, pin) }

    fun setLockMenus(enabled: Boolean) = edit { settings.setSettingsLockMenus(it, enabled) }

    private fun edit(block: suspend (Long) -> Unit) {
        val pid = lock.value.profileId
        if (pid < 0) return
        viewModelScope.launch { block(pid) }
    }
}
