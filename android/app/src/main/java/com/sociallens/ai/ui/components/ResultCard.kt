package com.sociallens.ai.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sociallens.ai.R
import com.sociallens.ai.data.api.MatchType
import com.sociallens.ai.data.api.Platform
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant

/** One image with its platform and source link; used for results, the collection and favourites. */
@Composable
fun ImageCard(
    thumbnailUrl: String,
    platform: Platform,
    caption: String?,
    sourceUrl: String,
    author: String?,
    postedAt: String?,
    modifier: Modifier = Modifier,
    score: Double? = null,
    matchType: MatchType? = null,
    /** Shown instead when the time of posting is unknown. */
    indexedAt: String? = null,
    cornerAction: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // A tap anywhere on the card leads to the post, not just one on the button.
    Card(
        onClick = { context.openSource(sourceUrl) },
        modifier = modifier.testTag("image_card"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Box {
            Thumbnail(
                thumbnailUrl,
                caption ?: platform.label,
                Modifier.fillMaxWidth().aspectRatio(1f),
            )
            Surface(
                Modifier.align(Alignment.TopEnd).padding(6.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            ) { cornerAction() }
        }
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
            if (matchType != null) Score(score, matchType)
            Text(platform.label, style = MaterialTheme.typography.titleSmall)
            if (author != null) {
                Text(
                    "@$author",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val date = when {
                postedAt != null -> formatDateTime(Instant.parse(postedAt))
                indexedAt != null ->
                    stringResource(R.string.indexed_on, formatDate(Instant.parse(indexedAt)))
                else -> null
            }
            if (date != null) {
                Text(
                    date,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!caption.isNullOrBlank()) {
                Text(
                    caption,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TextButton(onClick = { context.openSource(sourceUrl) }) {
            Text(stringResource(R.string.action_open_source), maxLines = 1)
            Icon(
                painterResource(R.drawable.ic_open_in_new),
                contentDescription = null,
                Modifier.padding(start = 6.dp).size(16.dp),
            )
        }
    }
}

@Composable
private fun Score(score: Double?, matchType: MatchType) {
    Text(
        stringResource(
            when (matchType) {
                MatchType.EXACT -> R.string.filter_exact
                MatchType.SIMILAR -> R.string.filter_similar
                MatchType.TOPIC -> R.string.filter_topic
            },
        ),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.tertiary,
    )
    if (score == null) return
    // Rounded down, so that only an identical hash can read 100%.
    val percent = NumberFormat.getPercentInstance(AppLocale)
        .apply { roundingMode = RoundingMode.DOWN }
        .format(score)
    Text(
        stringResource(R.string.score_percent, percent),
        style = MaterialTheme.typography.titleMedium,
    )
    LinearProgressIndicator(
        progress = { score.toFloat() },
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.tertiary,
        trackColor = MaterialTheme.colorScheme.outlineVariant,
        drawStopIndicator = {},
    )
}
