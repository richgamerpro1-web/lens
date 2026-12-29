package com.sociallens.ai.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.sociallens.ai.R
import com.sociallens.ai.ui.PagerState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/** All interface text is Indonesian, so dates and numbers follow it whatever the phone language is. */
val AppLocale: Locale = Locale.forLanguageTag("id-ID")

private val dateFormat =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(AppLocale)

fun formatDate(moment: Instant): String =
    dateFormat.format(moment.atZone(ZoneId.systemDefault()))

private val dateTimeFormat =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(AppLocale)

/** In the phone's own time zone. */
fun formatDateTime(moment: Instant): String =
    dateTimeFormat.format(moment.atZone(ZoneId.systemDefault()))

fun Context.toast(@StringRes message: Int) =
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()

/** Opens the original post in its app or the browser. */
fun Context.openSource(url: String) {
    val uri = Uri.parse(url)
    try {
        if (uri.scheme != "https") throw ActivityNotFoundException()
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        toast(R.string.error_no_browser)
    }
}

/** Returns a function that asks where to save a CSV file and passes on the chosen location. */
@Composable
fun rememberCsvExporter(onPicked: (Uri) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri -> uri?.let(onPicked) }
    return { name ->
        try {
            launcher.launch(name)
        } catch (_: ActivityNotFoundException) {
            context.toast(R.string.error_no_file_app)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (onBack != null) IconAction(R.drawable.ic_arrow_back, R.string.action_back, onBack)
        },
        actions = { actions() },
    )
}

@Composable
fun IconAction(icon: Int, @StringRes label: Int, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(onClick, enabled = enabled) {
        Icon(painterResource(icon), stringResource(label))
    }
}

@Composable
fun Thumbnail(url: String?, description: String?, modifier: Modifier = Modifier) {
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        // Stays visible behind the picture when it cannot be loaded.
        Icon(
            painterResource(R.drawable.ic_broken_image),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
        AsyncImage(
            model = url,
            contentDescription = description,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
    }
}

@Composable
fun ConfirmDialog(
    @StringRes title: Int,
    text: String,
    @StringRes confirm: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) { Text(stringResource(confirm)) }
        },
        dismissButton = {
            TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Two columns on a small phone, more on wide screens. Loads the next page near the end. */
@Composable
fun <T> PagedGrid(
    state: PagerState<T>,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    header: @Composable () -> Unit = {},
    items: LazyGridScope.(List<T>) -> Unit,
) {
    val grid = rememberLazyGridState()
    val current by rememberUpdatedState(state)
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(grid) {
        snapshotFlow {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            // A failed page waits for the user instead of retrying in a loop.
            current.hasMore && !current.loading && current.error == null &&
                last >= current.items.size - 6
        }.collect { if (it) loadMore() }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 136.dp),
        modifier = modifier.testTag("image_grid"),
        state = grid,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "header") { header() }
        items(state.items)
        if (state.loading || state.error != null) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "footer") {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (state.error == null) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    } else {
                        Text(errorText(state.error), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onRetry) { Text(stringResource(R.string.action_retry)) }
                    }
                }
            }
        }
    }
}

/** Reports the outcome of a CSV export: null means success. */
@Composable
fun ExportResultEffect(exported: Flow<Exception?>) {
    val context = LocalContext.current
    var outcome by remember { mutableStateOf<Result<Unit>?>(null) }
    LaunchedEffect(exported) {
        exported.collect { error ->
            outcome = if (error == null) Result.success(Unit) else Result.failure(error)
        }
    }
    val message = outcome?.fold(
        onSuccess = { stringResource(R.string.export_done) },
        onFailure = { errorText(it as Exception) },
    ) ?: return
    LaunchedEffect(outcome) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        outcome = null
    }
}
