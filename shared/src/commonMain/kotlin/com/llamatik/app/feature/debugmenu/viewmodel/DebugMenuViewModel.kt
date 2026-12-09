package com.llamatik.app.feature.debugmenu.viewmodel

import cafe.adriel.voyager.core.model.ScreenModel
import com.llamatik.app.feature.agent.AgentFeatureFlags
import com.llamatik.app.feature.debugmenu.repositories.GlobalAppSettingsRepository
import com.llamatik.app.localization.AvailableLanguages
import com.llamatik.app.platform.Environment
import com.llamatik.sdk.agent.web.WebSearchProviderId
import com.llamatik.sdk.agent.web.WebSearchSettings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

class DebugMenuViewModel(
    private val globalAppSettingsRepository: GlobalAppSettingsRepository,
    private val agentFeatureFlags: AgentFeatureFlags,
    private val webSearchSettings: WebSearchSettings,
) : ScreenModel {
    private val _state = MutableStateFlow(
        DebugMenuState(
            currentEnvironment = globalAppSettingsRepository.getCurrentEnvironment(),
            currentLanguage = globalAppSettingsRepository.getCurrentLanguage(),
            isMockedContentChecked = globalAppSettingsRepository.isMockedContentEnabled(),
            isMockedUserChecked = globalAppSettingsRepository.isMockedUserEnabled(),
            isAgentEnabled = agentFeatureFlags.isAgentEnabled(),
            webSearchEnabled = webSearchSettings.enabled,
            webSearchProvider = webSearchSettings.provider,
            braveApiKey = webSearchSettings.braveApiKey,
        )
    )
    val state = _state.asStateFlow()
    private val _sideEffects = Channel<DebugMenuSideEffects>()
    val sideEffects: Flow<DebugMenuSideEffects> = _sideEffects.receiveAsFlow()

    fun onSelectedEnvironment(environment: Environment) {
        _state.value = _state.value.copy(currentEnvironment = environment)
        globalAppSettingsRepository.setSelectedEnvironment(environment)
    }

    fun onSelectedLanguage(language: AvailableLanguages) {
        _state.value = _state.value.copy(currentLanguage = language)
        globalAppSettingsRepository.setSelectedLanguage(language)
    }

    fun onMockedContentCheckChanged(checked: Boolean) {
        _state.value = _state.value.copy(isMockedContentChecked = checked)
        globalAppSettingsRepository.setMockedContentCheckStatus(checked)
    }

    fun onAgentEnabledChanged(enabled: Boolean) {
        _state.value = _state.value.copy(isAgentEnabled = enabled)
        agentFeatureFlags.setAgentEnabled(enabled)
    }

    fun onWebSearchEnabledChanged(enabled: Boolean) {
        // Turning it off also forgets the "always allow" given in the chat.
        webSearchSettings.enabled = enabled
        _state.value = _state.value.copy(webSearchEnabled = enabled)
    }

    fun onWebSearchProviderChanged(provider: WebSearchProviderId) {
        webSearchSettings.provider = provider
        _state.value = _state.value.copy(webSearchProvider = provider)
    }

    fun onBraveApiKeyChanged(key: String) {
        webSearchSettings.braveApiKey = key
        _state.value = _state.value.copy(braveApiKey = webSearchSettings.braveApiKey)
    }
}

data class DebugMenuState(
    val currentEnvironment: Environment,
    val currentLanguage: AvailableLanguages,
    val isMockedContentChecked: Boolean,
    val isMockedUserChecked: Boolean,
    val isAgentEnabled: Boolean = false,
    val webSearchEnabled: Boolean = false,
    val webSearchProvider: WebSearchProviderId = WebSearchProviderId.DUCKDUCKGO,
    val braveApiKey: String = "",
)

sealed class DebugMenuSideEffects {
    data object Initial : DebugMenuSideEffects()
}
