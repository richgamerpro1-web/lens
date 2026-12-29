package com.sociallens.ai.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sociallens.ai.R
import com.sociallens.ai.data.UnreadableImageException
import com.sociallens.ai.data.api.ApiException

@Composable
fun errorText(error: Exception): String = when (error) {
    is ApiException.NotConfigured -> stringResource(R.string.error_not_configured)
    is ApiException.Unreachable -> stringResource(R.string.error_unreachable)
    is ApiException.Rejected -> error.serverMessage ?: stringResource(R.string.error_unexpected)
    is ApiException.UnexpectedAnswer -> stringResource(R.string.error_unexpected)
    is UnreadableImageException -> stringResource(R.string.error_image)
    else -> stringResource(R.string.error_storage)
}

@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.testTag("loading"))
    }
}

/** Empty and error states share one layout, with an optional way forward. */
@Composable
fun MessageState(
    @DrawableRes icon: Int,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            Modifier.size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) Button(onAction) { Text(actionLabel) }
    }
}

@Composable
fun ErrorState(error: ApiException, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    MessageState(
        icon = if (error is ApiException.Unreachable) R.drawable.ic_cloud_off else R.drawable.ic_error,
        title = stringResource(R.string.error_title),
        text = errorText(error),
        modifier = modifier,
        actionLabel = stringResource(R.string.action_retry),
        onAction = onRetry,
    )
}
