package com.sociallens.ai.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sociallens.ai.BuildConfig
import com.sociallens.ai.R
import com.sociallens.ai.data.AppSettings
import com.sociallens.ai.data.ServerUrl
import com.sociallens.ai.data.ThemeMode
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.PlatformStatusList
import com.sociallens.ai.ui.components.errorText
import com.sociallens.ai.ui.components.toast
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val connection by viewModel.connection.collectAsStateWithLifecycle()

    Scaffold(topBar = { AppTopBar(stringResource(R.string.settings_title), onBack) }) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 640.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                ServerSection(settings, connection, viewModel::connect)
                MatchingSection(settings, viewModel::update)
                ThemeSection(settings, viewModel::update)
                PrivacySection(settings, viewModel::update)
                (connection as? Connection.Connected)?.let {
                    Section(R.string.settings_platforms) { PlatformStatusList(it.platforms) }
                }
                Help(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
            }
        }
    }
}

@Composable
private fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
private fun Help(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ServerSection(
    settings: AppSettings,
    connection: Connection,
    onConnect: (String, String) -> Unit,
) {
    var address by rememberSaveable { mutableStateOf(settings.serverUrl) }
    val apiKey = rememberTextFieldState(settings.apiKey)
    Section(R.string.settings_server) {
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            modifier = Modifier.fillMaxWidth().testTag("server_address"),
            label = { Text(stringResource(R.string.settings_server_label)) },
            placeholder = { Text(stringResource(R.string.settings_server_placeholder)) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedSecureTextField(
            state = apiKey,
            modifier = Modifier.fillMaxWidth().testTag("server_key"),
            label = { Text(stringResource(R.string.settings_key_label)) },
            shape = MaterialTheme.shapes.medium,
        )
        Button(
            onClick = { onConnect(address, apiKey.text.toString()) },
            Modifier.fillMaxWidth().testTag("server_connect"),
            enabled = address.isNotBlank() && connection != Connection.Checking,
        ) {
            Text(
                stringResource(
                    if (connection == Connection.Checking) {
                        R.string.settings_connecting
                    } else {
                        R.string.settings_connect
                    },
                ),
            )
        }
        when (connection) {
            Connection.Unknown, Connection.Checking -> Unit
            is Connection.Connected ->
                Text(stringResource(R.string.settings_connected, connection.version))
            is Connection.Failed ->
                Text(errorText(connection.error), color = MaterialTheme.colorScheme.error)
            is Connection.InvalidUrl -> Text(
                stringResource(
                    if (connection.reason == ServerUrl.InsecurePublic) {
                        R.string.settings_url_insecure
                    } else {
                        R.string.settings_url_invalid
                    },
                ),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun MatchingSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    Section(R.string.settings_matching) {
        Text(
            stringResource(R.string.settings_similar, (settings.similarThreshold * 100).roundToInt()),
        )
        Slider(
            value = settings.similarThreshold,
            // Rounded to whole percent, so the value shown is exactly the value used.
            onValueChange = { value ->
                onUpdate { it.copy(similarThreshold = (value * 100).roundToInt() / 100f) }
            },
            modifier = Modifier.testTag("similar_slider"),
            valueRange = 0.5f..0.95f,
        )
        Help(stringResource(R.string.settings_similar_help))
        Text(stringResource(R.string.settings_exact, settings.exactMaxDistance))
        Slider(
            value = settings.exactMaxDistance.toFloat(),
            onValueChange = { value -> onUpdate { it.copy(exactMaxDistance = value.roundToInt()) } },
            valueRange = 0f..16f,
            steps = 15,
        )
        Help(stringResource(R.string.settings_exact_help))
        TextButton(
            onClick = {
                onUpdate {
                    it.copy(
                        similarThreshold = AppSettings.DEFAULT_SIMILAR_THRESHOLD,
                        exactMaxDistance = AppSettings.DEFAULT_EXACT_MAX_DISTANCE,
                    )
                }
            },
        ) { Text(stringResource(R.string.settings_reset)) }
    }
}

@Composable
private fun ThemeSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    Section(R.string.settings_theme) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = settings.theme == mode,
                    onClick = { onUpdate { it.copy(theme = mode) } },
                    shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                ) {
                    Text(
                        stringResource(
                            when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            },
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacySection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    Section(R.string.settings_privacy) {
        Toggle(
            settings.saveHistory,
            R.string.settings_save_history,
            R.string.settings_save_history_help,
        ) { save -> onUpdate { it.copy(saveHistory = save) } }
        Toggle(
            settings.aiAssist == true,
            R.string.settings_ai,
            R.string.settings_ai_help,
        ) { use -> onUpdate { it.copy(aiAssist = use) } }
        OutlinedButton(
            onClick = {
                onUpdate { it.copy(consentedServer = "", aiAssist = null) }
                context.toast(R.string.settings_revoked)
            },
            enabled = settings.hasUploadConsent,
        ) { Text(stringResource(R.string.settings_revoke)) }
    }
}

@Composable
private fun Toggle(checked: Boolean, title: Int, help: Int, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title))
            Help(stringResource(help))
        }
        Switch(checked, onCheckedChange = null)
    }
}
