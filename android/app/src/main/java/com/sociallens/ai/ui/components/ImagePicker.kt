package com.sociallens.ai.ui.components

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.sociallens.ai.R
import java.io.File

/** "Upload Image" and "Camera" buttons. Both use system screens, so no permission is needed. */
@Composable
fun ImagePickerButtons(
    cameraDirectory: File,
    enabled: Boolean,
    onPicked: (Uri) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // The same file every time, so the result still arrives if Android kills the app meanwhile.
    val photo = File(cameraDirectory, "capture.jpg")
    fun photoUri(): Uri {
        cameraDirectory.mkdirs()
        return FileProvider.getUriForFile(context, "${context.packageName}.files", photo)
    }

    val gallery = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(onPicked) }
    val camera = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { taken -> if (taken) onPicked(Uri.fromFile(photo)) else photo.delete() }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PickerButton(R.drawable.ic_gallery, R.string.home_upload, enabled, Modifier.weight(1f)) {
            gallery.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
        PickerButton(R.drawable.ic_camera, R.string.home_camera, enabled, Modifier.weight(1f)) {
            try {
                camera.launch(photoUri())
            } catch (_: ActivityNotFoundException) {
                context.toast(R.string.error_no_camera)
            }
        }
    }
}

@Composable
private fun PickerButton(
    icon: Int,
    label: Int,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick,
        modifier.fillMaxWidth(),
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.size(6.dp))
        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
