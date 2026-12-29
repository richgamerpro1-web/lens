package com.sociallens.ai.ui.home

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.sociallens.ai.R
import com.sociallens.ai.data.PostLink
import com.sociallens.ai.data.db.SearchEntity
import com.sociallens.ai.ui.components.AppLocale
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.ImagePickerButtons
import com.sociallens.ai.ui.components.Thumbnail
import com.sociallens.ai.ui.components.errorText
import java.io.File
import java.text.NumberFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    sharedImage: Uri?,
    onSharedImageUsed: () -> Unit,
    onOpenResults: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()

    LaunchedEffect(sharedImage) {
        if (sharedImage != null) {
            viewModel.pick(sharedImage)
            onSharedImageUsed()
        }
    }
    LaunchedEffect(viewModel) { viewModel.finished.collect(onOpenResults) }
    LifecycleResumeEffect(settings.serverUrl, settings.apiKey) {
        viewModel.refreshStats()
        onPauseOrDispose { }
    }

    if (state.askConsent) {
        ConsentDialog(
            settings.serverUrl, state.aiProviders, viewModel::acceptConsent, viewModel::declineConsent,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(Modifier.size(30.dp))
                        Text(stringResource(R.string.app_name), Modifier.padding(start = 10.dp))
                    }
                },
                actions = {
                    IconAction(R.drawable.ic_settings, R.string.settings_title, onOpenSettings)
                },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.home_headline),
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (!settings.isConfigured) ConnectCard(onOpenSettings)
                QueryField(state, settings.aiAssist == true, viewModel::setQuery, viewModel::search)
                Preview(state.image, state.preparing, viewModel::clearImage)
                ImagePickerButtons(
                    viewModel.cameraDirectory,
                    enabled = !state.searching && !state.preparing,
                    onPicked = viewModel::pick,
                )
                SearchArea(state, settings.aiAssist == true, viewModel::search)
                Statistics(state, viewModel::refreshStats)
                Recent(recent, onOpenResults, onOpenHistory)
            }
        }
    }
}

/** The frame takes the text colour, because the app theme can differ from the system theme. */
@Composable
private fun Logo(modifier: Modifier) {
    Box(modifier) {
        Icon(painterResource(R.drawable.logo_frame), contentDescription = null)
        Image(painterResource(R.drawable.logo_lens), contentDescription = null)
    }
}

/** Asks before anything leaves the phone. Using outside AIs is a separate, equal choice. */
@Composable
private fun ConsentDialog(
    serverUrl: String,
    aiProviders: List<String>,
    onAccept: (withAi: Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.consent_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.consent_text, serverUrl))
                if (aiProviders.isNotEmpty()) {
                    Text(stringResource(R.string.consent_ai, aiProviders.joinToString()))
                }
            }
        },
        confirmButton = {
            if (aiProviders.isEmpty()) {
                TextButton(onClick = { onAccept(null) }) {
                    Text(stringResource(R.string.consent_accept))
                }
            } else {
                TextButton(onClick = { onAccept(false) }) {
                    Text(stringResource(R.string.consent_without_ai))
                }
                TextButton(onClick = { onAccept(true) }) {
                    Text(stringResource(R.string.consent_with_ai))
                }
            }
        },
        dismissButton = {
            TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun ConnectCard(onOpenSettings: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                stringResource(R.string.home_connect_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.home_connect_text),
                Modifier.padding(top = 4.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onOpenSettings) { Text(stringResource(R.string.home_connect_action)) }
        }
    }
}

@Composable
private fun QueryField(
    state: HomeState,
    aiAssist: Boolean,
    onChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = state.query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().testTag("query_field"),
        enabled = !state.searching,
        label = { Text(stringResource(R.string.home_query_label)) },
        placeholder = { Text(stringResource(R.string.home_query_placeholder)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_image_search), null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconAction(R.drawable.ic_close, R.string.home_query_clear, { onChange("") })
            }
        },
        isError = state.linkInvalid,
        supportingText = when {
            state.linkInvalid -> stringResource(R.string.home_link_invalid)
            state.keywords != null || state.livePlatforms.isEmpty() -> null
            state.image != null && aiAssist && state.aiProviders.isNotEmpty() ->
                stringResource(R.string.home_query_help_ai)
            else -> stringResource(
                R.string.home_query_help, state.livePlatforms.joinToString { it.label },
            )
        }?.let { { Text(it) } },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(
            imeAction = ImeAction.Search,
        ),
        keyboardActions = KeyboardActions(onSearch = {
            focus.clearFocus()
            onSearch()
        }),
    )
}

@Composable
private fun Preview(image: File?, preparing: Boolean, onClear: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().height(if (image == null) 104.dp else 240.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            when {
                preparing -> CircularProgressIndicator()
                image != null -> {
                    AsyncImage(
                        model = image,
                        contentDescription = stringResource(R.string.home_preview),
                        modifier = Modifier.fillMaxSize().testTag("preview"),
                        contentScale = ContentScale.Fit,
                    )
                    Surface(
                        Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    ) { IconAction(R.drawable.ic_close, R.string.action_remove_image, onClear) }
                }
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        painterResource(R.drawable.ic_gallery),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.home_preview_empty),
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** On a small screen this sits below the fold, so it scrolls into view when it matters. */
@Composable
private fun SearchArea(state: HomeState, aiAssist: Boolean, onSearch: () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(state.image, state.error) {
        if (state.image != null || state.error != null) {
            withFrameNanos { } // The error or the taller preview must be laid out first.
            requester.bringIntoView()
        }
    }
    Column(
        Modifier.bringIntoViewRequester(requester),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SearchButton(state, aiAssist, onSearch)
        state.error?.let { ErrorBanner(errorText(it)) }
    }
}

@Composable
private fun SearchButton(state: HomeState, aiAssist: Boolean, onSearch: () -> Unit) {
    Button(
        onSearch,
        Modifier.fillMaxWidth().height(52.dp).testTag("search_button"),
        enabled = state.canSearch,
    ) {
        if (state.searching) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp))
        }
        Text(
            stringResource(
                when {
                    !state.searching -> R.string.home_search
                    state.livePlatforms.isNotEmpty() && (state.keywords != null || aiAssist) ->
                        R.string.home_searching_live
                    else -> R.string.home_searching
                },
            ),
            Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun ErrorBanner(text: String, onRetry: (() -> Unit)? = null) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) {
                TextButton(onRetry) {
                    Text(
                        stringResource(R.string.action_retry),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun Statistics(state: HomeState, onRetry: () -> Unit) {
    state.statsError?.let { ErrorBanner(errorText(it), onRetry) }
    val stats = state.stats ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            stats.matchesFound to R.string.home_stat_matches,
            stats.indexedImages to R.string.home_stat_images,
            stats.savedSearches to R.string.home_stat_searches,
        ).forEach { (value, label) ->
            Column(Modifier.weight(1f)) {
                Text(
                    NumberFormat.getIntegerInstance(AppLocale).format(value),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Recent(
    searches: List<SearchEntity>,
    onOpen: (String) -> Unit,
    onOpenAll: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_recent),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onOpenAll) { Text(stringResource(R.string.action_view_all)) }
        }
        if (searches.isEmpty()) {
            Text(
                stringResource(R.string.home_recent_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(searches, key = { it.searchId }) { search ->
                Column(
                    Modifier
                        .width(96.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onOpen(search.searchId) },
                ) {
                    SearchPreview(search, Modifier.size(96.dp).clip(MaterialTheme.shapes.medium))
                    Text(
                        stringResource(
                            R.string.results_count,
                            search.totalCount,
                        ),
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun SearchPreview(search: SearchEntity, modifier: Modifier = Modifier) {
    val label = search.queryText ?: stringResource(R.string.history_by_image)
    if (search.previewFile != null) {
        Thumbnail(search.previewFile, label, modifier)
    } else {
        Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Icon(
                painterResource(
                    if (PostLink.looksLikeLink(search.queryText.orEmpty())) {
                        R.drawable.ic_link
                    } else {
                        R.drawable.ic_search
                    },
                ),
                contentDescription = label,
                Modifier.padding(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
