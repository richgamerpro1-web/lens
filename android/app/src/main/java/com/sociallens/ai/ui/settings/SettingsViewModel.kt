package com.sociallens.ai.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.data.AppSettings
import com.sociallens.ai.data.ServerUrl
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.PlatformStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Connection {
    data object Unknown : Connection
    data object Checking : Connection
    data class Connected(val version: String, val platforms: List<PlatformStatus>) : Connection
    data class Failed(val error: ApiException) : Connection
    data class InvalidUrl(val reason: ServerUrl) : Connection
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val settings: StateFlow<AppSettings> = container.settings.settings
    private val _connection = MutableStateFlow<Connection>(Connection.Unknown)
    val connection: StateFlow<Connection> = _connection.asStateFlow()
    private var check: Job? = null

    init {
        if (settings.value.isConfigured) checkConnection()
    }

    fun update(change: (AppSettings) -> AppSettings) = container.settings.update(change)

    fun connect(address: String, apiKey: String) {
        when (val server = ServerUrl.parse(address)) {
            is ServerUrl.Valid -> {
                update {
                    // Another server may use other AIs, so the user is asked again.
                    val aiAssist = it.aiAssist.takeIf { _ -> it.serverUrl == server.url }
                    it.copy(serverUrl = server.url, apiKey = apiKey.trim(), aiAssist = aiAssist)
                }
                checkConnection()
            }
            else -> _connection.value = Connection.InvalidUrl(server)
        }
    }

    private fun checkConnection() {
        check?.cancel()
        _connection.value = Connection.Checking
        check = viewModelScope.launch {
            _connection.value = try {
                val health = container.api.health()
                // Unlike /health, this call also proves that the API key is right.
                Connection.Connected(health.version, container.api.platforms())
            } catch (error: ApiException) {
                Connection.Failed(error)
            }
        }
    }
}
