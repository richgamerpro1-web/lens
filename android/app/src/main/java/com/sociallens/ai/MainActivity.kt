package com.sociallens.ai

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sociallens.ai.data.PostLink
import com.sociallens.ai.ui.AppNavigation
import com.sociallens.ai.ui.theme.SocialLensTheme
import com.sociallens.ai.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow

/** Something another app shared with this one. */
sealed interface Shared {
    data class Image(val uri: Uri) : Shared
    data class Post(val link: String) : Shared
}

class MainActivity : ComponentActivity() {
    private val shared = MutableStateFlow<Shared?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // After a rotation the intent is still the old one and was already handled.
        if (savedInstanceState == null) receive(intent)
        val container = (application as SocialLensApp).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            val sharedContent by shared.collectAsStateWithLifecycle()
            val dark = isDark(settings.theme)
            DisposableEffect(dark) {
                // Keeps status bar icons readable when the app theme differs from the system's.
                val bars = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(bars, bars)
                onDispose { }
            }
            SocialLensTheme(dark) {
                AppNavigation(sharedContent, onSharedUsed = { shared.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val image = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val link = intent.getStringExtra(Intent.EXTRA_TEXT)?.let(PostLink::findIn)
        shared.value = when {
            // Only content: URIs, so no app can make this one read its own private files.
            image?.scheme == "content" && image.authority != "$packageName.files" ->
                Shared.Image(image)
            link != null -> Shared.Post(link)
            else -> null
        }
    }
}
