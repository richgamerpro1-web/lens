package com.sociallens.ai.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sociallens.ai.R
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.ImageItem
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.ConfirmDialog
import com.sociallens.ai.ui.components.ErrorState
import com.sociallens.ai.ui.components.ExportResultEffect
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.ImageCard
import com.sociallens.ai.ui.components.LoadingState
import com.sociallens.ai.ui.components.MessageState
import com.sociallens.ai.ui.components.PagedGrid
import com.sociallens.ai.ui.components.errorText
import com.sociallens.ai.ui.components.rememberCsvExporter
import com.sociallens.ai.ui.results.ChipRow
import com.sociallens.ai.ui.results.CountChip

@Composable
fun LibraryScreen(viewModel: LibraryViewModel, onAdd: () -> Unit) {
    val state by viewModel.images.collectAsStateWithLifecycle()
    val platform by viewModel.platform.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var toDelete by remember { mutableStateOf<ImageItem?>(null) }
    val export = rememberCsvExporter { viewModel.export(it, context.contentResolver) }

    // Runs again on return from the add screen, so a new image shows up.
    LaunchedEffect(viewModel) { viewModel.refresh() }
    ExportResultEffect(viewModel.exported)
    DeleteResultEffect(viewModel, snackbar)

    toDelete?.let { image ->
        ConfirmDialog(
            title = R.string.collection_delete_title,
            text = stringResource(R.string.collection_delete_text),
            confirm = R.string.action_delete,
            onConfirm = { viewModel.delete(image) },
            onDismiss = { toDelete = null },
        )
    }

    Scaffold(
        topBar = {
            AppTopBar(stringResource(R.string.tab_collection)) {
                IconAction(
                    R.drawable.ic_download,
                    R.string.action_export_csv,
                    onClick = { export("social-lens-koleksi.csv") },
                    enabled = state.items.isNotEmpty(),
                )
            }
        },
        floatingActionButton = {
            // Without images, the message in the middle of the screen has its own button.
            if (state.items.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.collection_add)) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    onClick = onAdd,
                    containerColor = MaterialTheme.colorScheme.primary,
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ChipRow {
                CountChip(stringResource(R.string.filter_all), null, platform == null) {
                    viewModel.setPlatform(null)
                }
                Platform.entries.forEach { entry ->
                    CountChip(entry.label, null, platform == entry) { viewModel.setPlatform(entry) }
                }
            }
            val error = state.error
            when {
                state.items.isNotEmpty() -> PagedGrid(
                    state = state,
                    onLoadMore = viewModel::loadMore,
                    onRetry = viewModel::retry,
                    // Leaves room to scroll the last card above the button.
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                    header = {
                        Text(
                            stringResource(R.string.results_count, state.total),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    },
                ) { images ->
                    items(images, key = { it.id }) { image ->
                        ImageCard(
                            thumbnailUrl = viewModel.thumbnailUrl(image),
                            platform = image.platform,
                            caption = image.caption,
                            sourceUrl = image.sourceUrl,
                            author = image.author,
                            postedAt = image.postedAt,
                            indexedAt = image.indexedAt,
                        ) {
                            IconAction(
                                R.drawable.ic_delete, R.string.action_delete, { toDelete = image },
                            )
                        }
                    }
                }
                state.loading -> LoadingState()
                error != null -> ErrorState(error, viewModel::retry)
                else -> MessageState(
                    R.drawable.ic_collection,
                    stringResource(R.string.collection_empty_title),
                    stringResource(
                        if (platform == null) {
                            R.string.collection_empty_text
                        } else {
                            R.string.results_filter_empty_text
                        },
                    ),
                    actionLabel = stringResource(R.string.collection_add),
                    onAction = onAdd,
                )
            }
        }
    }
}

@Composable
private fun DeleteResultEffect(viewModel: LibraryViewModel, snackbar: SnackbarHostState) {
    var outcome by remember { mutableStateOf<Result<Unit>?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.deleted.collect { error ->
            outcome = if (error == null) Result.success(Unit) else Result.failure(error)
        }
    }
    val message = outcome?.fold(
        onSuccess = { stringResource(R.string.collection_deleted) },
        onFailure = { errorText(it as ApiException) },
    ) ?: return
    LaunchedEffect(outcome) {
        snackbar.showSnackbar(message)
        outcome = null
    }
}
