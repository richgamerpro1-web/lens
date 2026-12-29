package com.sociallens.ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.sociallens.ai.data.api.PlatformStatus

@Composable
fun PlatformStatusList(platforms: List<PlatformStatus>) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        platforms.forEach { status ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(status.platform.label, style = MaterialTheme.typography.titleSmall)
                Text(status.automaticSearchMessage, style = MaterialTheme.typography.bodySmall)
                Text(
                    status.postImportMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
