package com.sociallens.ai.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.R
import com.sociallens.ai.data.db.SearchEntity
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.ConfirmDialog
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.LoadingState
import com.sociallens.ai.ui.components.MessageState
import com.sociallens.ai.ui.components.formatDate
import com.sociallens.ai.ui.home.SearchPreview
import java.time.Instant
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HistoryViewModel(private val container: AppContainer) : ViewModel() {
    /** Null until the database has answered. */
    val searches: StateFlow<List<SearchEntity>?> = container.searches.history(MAX_ROWS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val settings = container.settings.settings

    private val _serverPending = Channel<Unit>(Channel.CONFLATED)
    /** Fires when something was deleted here but the server could not be reached. */
    val serverPending = _serverPending.receiveAsFlow()

    fun delete(search: SearchEntity) = report { container.searches.delete(search.searchId) }

    fun clear() = report { container.searches.deleteAll() }

    private fun report(delete: suspend () -> Boolean) {
        viewModelScope.launch { if (!delete()) _serverPending.send(Unit) }
    }

    private companion object {
        const val MAX_ROWS = 500
    }
}

@Composable
fun HistoryScreen(viewModel: HistoryViewModel, onOpen: (String) -> Unit) {
    val searches by viewModel.searches.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val pendingText = stringResource(R.string.history_delete_pending)
    LaunchedEffect(viewModel) {
        viewModel.serverPending.collect { snackbar.showSnackbar(pendingText) }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = R.string.history_clear_title,
            text = stringResource(R.string.history_clear_text),
            confirm = R.string.action_delete,
            onConfirm = viewModel::clear,
            onDismiss = { confirmClear = false },
        )
    }
    Scaffold(
        topBar = {
            AppTopBar(stringResource(R.string.tab_history)) {
                IconAction(
                    R.drawable.ic_delete,
                    R.string.history_clear,
                    onClick = { confirmClear = true },
                    enabled = !searches.isNullOrEmpty(),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val items = searches
        when {
            items == null -> LoadingState(Modifier.padding(padding))
            items.isEmpty() -> MessageState(
                R.drawable.ic_history,
                stringResource(R.string.history_empty_title),
                stringResource(
                    if (settings.saveHistory) {
                        R.string.history_empty_text
                    } else {
                        R.string.history_off_text
                    },
                ),
                Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(items, key = { it.searchId }) { search ->
                    HistoryRow(search, { onOpen(search.searchId) }, { viewModel.delete(search) })
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(search: SearchEntity, onOpen: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen).testTag("history_row"),
        supportingContent = {
            val counts = stringResource(
                R.string.history_counts,
                search.exactCount,
                search.similarCount,
                search.topicCount,
            )
            Text("${formatDate(Instant.ofEpochMilli(search.createdAt))}\n$counts")
        },
        leadingContent = {
            SearchPreview(search, Modifier.size(64.dp).clip(MaterialTheme.shapes.small))
        },
        trailingContent = { IconAction(R.drawable.ic_delete, R.string.action_delete, onDelete) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(
            search.queryText ?: stringResource(R.string.history_by_image),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
