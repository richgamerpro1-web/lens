package com.sociallens.ai.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.sociallens.ai.R
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.ImagePickerButtons
import com.sociallens.ai.ui.components.errorText
import com.sociallens.ai.ui.components.toast

@Composable
fun AddScreen(viewModel: AddViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(state.outcome) {
        val outcome = state.outcome ?: return@LaunchedEffect
        context.toast(
            if (outcome == AddOutcome.ADDED) R.string.add_done else R.string.add_duplicate,
        )
        onDone()
    }

    Scaffold(topBar = { AppTopBar(stringResource(R.string.add_title), onBack) }) { padding ->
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LinkInput(state, viewModel::setLink)
                ImageInput(state, viewModel)
                OutlinedTextField(
                    value = state.caption,
                    onValueChange = viewModel::setCaption,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.add_caption_label)) },
                    maxLines = 3,
                    shape = MaterialTheme.shapes.medium,
                )
                Consent(state.consent, viewModel.serverUrl, viewModel::setConsent)
                state.error?.let {
                    Text(errorText(it), color = MaterialTheme.colorScheme.error)
                }
                Button(
                    viewModel::submit,
                    Modifier.fillMaxWidth().height(52.dp).testTag("add_submit"),
                    enabled = state.canSubmit,
                ) {
                    if (state.submitting) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    Text(
                        stringResource(
                            if (state.submitting) R.string.add_submitting else R.string.add_submit,
                        ),
                        Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkInput(state: AddState, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = state.link,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().testTag("add_link"),
        label = { Text(stringResource(R.string.add_link_label)) },
        placeholder = { Text(stringResource(R.string.home_link_placeholder)) },
        isError = state.linkInvalid,
        supportingText = {
            val platform = state.platform
            when {
                state.linkInvalid -> Text(stringResource(R.string.home_link_invalid))
                platform == null || state.image != null -> Unit
                platform in state.importable ->
                    Text(stringResource(R.string.add_image_optional, platform.label))
                else -> Text(stringResource(R.string.add_image_needed, platform.label))
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
}

@Composable
private fun ImageInput(state: AddState, viewModel: AddViewModel) {
    if (state.preparing) CircularProgressIndicator()
    state.image?.let { image ->
        Box {
            AsyncImage(
                model = image,
                contentDescription = stringResource(R.string.home_preview),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .testTag("add_preview"),
                contentScale = ContentScale.Fit,
            )
            Surface(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            ) {
                IconAction(
                    R.drawable.ic_close, R.string.action_remove_image, viewModel::clearImage,
                )
            }
        }
    }
    ImagePickerButtons(
        viewModel.cameraDirectory,
        enabled = !state.preparing && !state.submitting,
        onPicked = viewModel::pick,
    )
}

@Composable
private fun Consent(checked: Boolean, serverUrl: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
            .testTag("add_consent"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, Modifier.padding(12.dp))
        Text(
            stringResource(R.string.add_consent, serverUrl),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
