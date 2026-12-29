package com.sociallens.ai.ui.results

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sociallens.ai.R
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.MatchType
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.data.api.SearchResult
import com.sociallens.ai.data.api.SortOrder
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.ErrorState
import com.sociallens.ai.ui.components.ExportResultEffect
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.ImageCard
import com.sociallens.ai.ui.components.LoadingState
import com.sociallens.ai.ui.components.MessageState
import com.sociallens.ai.ui.components.PagedGrid
import com.sociallens.ai.ui.components.PlatformStatusList
import com.sociallens.ai.ui.components.rememberCsvExporter

@Composable
fun ResultsScreen(viewModel: ResultsViewModel, onBack: () -> Unit) {
    val state by viewModel.results.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val info by viewModel.info.collectAsStateWithLifecycle()
    val favorites by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val export = rememberCsvExporter { viewModel.export(it, context.contentResolver) }
    ExportResultEffect(viewModel.exported)

    Scaffold(
        topBar = {
            AppTopBar(stringResource(R.string.results_title), onBack) {
                IconAction(
                    R.drawable.ic_download,
                    R.string.action_export_csv,
                    onClick = { export("social-lens-hasil.csv") },
                    enabled = state.items.isNotEmpty(),
                )
                SortMenu(filter.sort) { viewModel.setFilter(filter.copy(sort = it)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val error = state.error
            val expired = error is ApiException.Rejected && error.code == "not_found"
            if (!expired) Filters(filter, info.counts, viewModel::setFilter)
            when {
                state.items.isNotEmpty() -> PagedGrid(
                    state = state,
                    onLoadMore = viewModel::loadMore,
                    onRetry = viewModel::retry,
                    header = { Header(state.total, info) },
                ) { results ->
                    items(results, key = { it.image.id }) { result ->
                        ResultCard(
                            result,
                            viewModel.thumbnailUrl(result),
                            isFavorite = result.image.id in favorites,
                            onToggleFavorite = { viewModel.toggleFavorite(result) },
                        )
                    }
                }
                state.loading -> LoadingState()
                expired -> MessageState(
                    R.drawable.ic_history,
                    stringResource(R.string.results_expired_title),
                    stringResource(R.string.results_expired_text),
                )
                error != null -> ErrorState(error, viewModel::retry)
                else -> {
                    val filtered = filter.platform != null || filter.match != null
                    Box(Modifier.padding(horizontal = 16.dp)) { PlatformNotice(info) }
                    MessageState(
                        R.drawable.ic_image_search,
                        stringResource(R.string.results_empty_title),
                        stringResource(
                            if (filtered) {
                                R.string.results_filter_empty_text
                            } else {
                                R.string.results_empty_text
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultCard(
    result: SearchResult,
    thumbnailUrl: String,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
) {
    ImageCard(
        thumbnailUrl = thumbnailUrl,
        platform = result.image.platform,
        caption = result.image.caption,
        sourceUrl = result.image.sourceUrl,
        author = result.image.author,
        postedAt = result.image.postedAt,
        indexedAt = result.image.indexedAt,
        score = result.score,
        matchType = result.matchType,
    ) {
        if (isFavorite) {
            IconAction(R.drawable.ic_favorite, R.string.action_remove_favorite, onToggleFavorite)
        } else {
            IconAction(R.drawable.ic_favorite_border, R.string.action_add_favorite, onToggleFavorite)
        }
    }
}

@Composable
private fun Filters(
    filter: ResultsFilter,
    counts: Map<String, Int>,
    onChange: (ResultsFilter) -> Unit,
) {
    Column(Modifier.padding(bottom = 4.dp)) {
        ChipRow {
            CountChip(stringResource(R.string.filter_all), counts["all"], filter.platform == null) {
                onChange(filter.copy(platform = null))
            }
            Platform.entries.forEach { platform ->
                CountChip(platform.label, counts[platform.wireName], filter.platform == platform) {
                    onChange(filter.copy(platform = platform))
                }
            }
        }
        ChipRow {
            listOf(
                MatchType.EXACT to R.string.filter_exact,
                MatchType.SIMILAR to R.string.filter_similar,
                MatchType.TOPIC to R.string.filter_topic,
            ).forEach { (match, label) ->
                CountChip(stringResource(label), counts[match.wireName], filter.match == match) {
                    // A second tap turns the filter off again.
                    onChange(filter.copy(match = match.takeIf { filter.match != it }))
                }
            }
        }
    }
}

@Composable
fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
fun CountChip(label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                if (count == null) label else stringResource(R.string.filter_with_count, label, count),
            )
        },
    )
}

@Composable
private fun SortMenu(selected: SortOrder, onSelect: (SortOrder) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_sort, R.string.sort_label, { open = true })
        DropdownMenu(open, onDismissRequest = { open = false }) {
            listOf(
                SortOrder.MOST_SIMILAR to R.string.sort_most_similar,
                SortOrder.LEAST_SIMILAR to R.string.sort_least_similar,
                SortOrder.NEWEST to R.string.sort_newest,
            ).forEach { (order, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        open = false
                        onSelect(order)
                    },
                    trailingIcon = {
                        if (order == selected) Icon(painterResource(R.drawable.ic_check), null)
                    },
                )
            }
        }
    }
}

@Composable
private fun Header(total: Int, info: ResultsInfo) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PlatformNotice(info)
        Text(
            stringResource(R.string.results_count, total),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.score_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** States plainly where the results come from, and what could not be searched. */
@Composable
private fun PlatformNotice(info: ResultsInfo) {
    val platforms = info.platforms
    if (platforms.isEmpty()) return
    var showDetail by rememberSaveable { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                PlatformSummary(info)
            }
            TextButton(onClick = { showDetail = true }) {
                Text(stringResource(R.string.platform_notice_detail))
            }
        }
    }
    if (showDetail) {
        AlertDialog(
            onDismissRequest = { showDetail = false },
            title = { Text(stringResource(R.string.platform_dialog_title)) },
            text = {
                Box(Modifier.verticalScroll(rememberScrollState())) { PlatformStatusList(platforms) }
            },
            confirmButton = {
                TextButton(onClick = { showDetail = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }
}

@Composable
private fun PlatformSummary(info: ResultsInfo) {
    val style = MaterialTheme.typography.bodySmall
    info.ai?.let { ai ->
        if (ai.error != null) {
            Text(ai.error, color = MaterialTheme.colorScheme.error, style = style)
        } else {
            Text(
                stringResource(R.string.notice_ai, listOfNotNull(ai.keywords, ai.keywordsEn).distinct().joinToString(" / ")),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                listOfNotNull(ai.description, ai.provider).joinToString(" · "),
                Modifier.padding(bottom = 6.dp),
                style = style,
            )
        }
    }
    if (info.live.isEmpty()) {
        val names = info.platforms.filter { it.automaticSearchAvailable }
            .joinToString { it.platform.label }
        Text(stringResource(R.string.notice_add_keywords, names), style = style)
        return
    }
    val (searched, notSearched) = info.live.partition { it.available }
    val found = searched.filter { it.error == null }
    if (found.isNotEmpty()) {
        val summary = found.joinToString(" · ") { "${it.platform.label} ${it.found}" }
        Text(stringResource(R.string.notice_live, summary), style = style)
    }
    found.filter { it.broadenedTo != null }.forEach {
        Text(
            stringResource(R.string.notice_broadened, it.platform.label, it.broadenedTo.orEmpty()),
            style = style,
        )
    }
    // Usually all platforms fail for the same reason; then one line is enough.
    searched.filter { it.error != null }.groupBy { it.error }.forEach { (error, failed) ->
        Text(
            "${failed.joinToString { it.platform.label }}: $error",
            color = MaterialTheme.colorScheme.error,
            style = style,
        )
    }
    if (notSearched.isNotEmpty()) {
        Text(
            stringResource(
                R.string.notice_not_searched, notSearched.joinToString { it.platform.label },
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = style,
        )
    }
}
