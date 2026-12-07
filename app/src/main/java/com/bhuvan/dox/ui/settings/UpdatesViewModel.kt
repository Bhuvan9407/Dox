package com.bhuvan.dox.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bhuvan.dox.data.ReleaseInfo
import com.bhuvan.dox.data.SettingsRepository
import com.bhuvan.dox.data.UpdateRepository
import com.bhuvan.dox.data.toUserMessage
import com.bhuvan.dox.util.appVersionName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the "Check for updates" row is currently showing. */
sealed interface CheckState {
    data object Idle : CheckState
    data object Checking : CheckState
    data object UpToDate : CheckState
    data class Available(val release: ReleaseInfo) : CheckState
    data class Failed(val message: String) : CheckState
}

data class UpdatesUiState(
    val check: CheckState = CheckState.Idle,
    val releases: List<ReleaseInfo> = emptyList(),
    val releasesLoading: Boolean = false,
    val releasesError: String? = null,
)

/** One instance is shared by the whole app (created in DoxApp) so the launch check and the Updates screen agree. */
class UpdatesViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    val currentVersion: String = application.appVersionName()

    val autoCheck: StateFlow<Boolean> = settingsRepository.settings
        .map { it.autoCheckUpdates }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _state = MutableStateFlow(UpdatesUiState())
    val state: StateFlow<UpdatesUiState> = _state.asStateFlow()

    /** Set when the automatic check at app start finds a newer version. */
    private val _launchPrompt = MutableStateFlow<ReleaseInfo?>(null)
    val launchPrompt: StateFlow<ReleaseInfo?> = _launchPrompt.asStateFlow()

    private var launchChecked = false

    fun setAutoCheck(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoCheckUpdates(enabled) }
    }

    fun dismissLaunchPrompt() {
        _launchPrompt.value = null
    }

    /** Runs once per app start, only if the "Automatically check" switch is on. */
    fun checkOnLaunch() {
        if (launchChecked) return
        launchChecked = true
        viewModelScope.launch {
            if (!settingsRepository.settings.first().autoCheckUpdates) return@launch
            UpdateRepository.fetchReleases().onSuccess { list ->
                _state.update { it.copy(releases = list) }
                val latest = list.firstOrNull { !it.prerelease }
                if (latest != null && UpdateRepository.isNewer(latest.tag, currentVersion)) {
                    _launchPrompt.value = latest
                }
            }
        }
    }

    /** Loads the release notes shown in the Changelogs section. */
    fun loadChangelogs() {
        val current = _state.value
        if (current.releasesLoading || current.releases.isNotEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(releasesLoading = true, releasesError = null) }
            UpdateRepository.fetchReleases()
                .onSuccess { list -> _state.update { it.copy(releases = list, releasesLoading = false) } }
                .onFailure { e -> _state.update { it.copy(releasesLoading = false, releasesError = e.toUserMessage()) } }
        }
    }

    /** The "Check for updates" button. */
    fun checkForUpdates() {
        if (_state.value.check == CheckState.Checking) return
        viewModelScope.launch {
            _state.update { it.copy(check = CheckState.Checking) }
            UpdateRepository.fetchReleases()
                .onSuccess { list ->
                    val latest = list.firstOrNull { !it.prerelease }
                    val result = if (latest != null && UpdateRepository.isNewer(latest.tag, currentVersion)) {
                        CheckState.Available(latest)
                    } else {
                        CheckState.UpToDate
                    }
                    _state.update { it.copy(check = result, releases = list, releasesError = null) }
                }
                .onFailure { e ->
                    _state.update { it.copy(check = CheckState.Failed(e.toUserMessage())) }
                }
        }
    }
}
