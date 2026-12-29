package com.sociallens.ai

import android.app.Application
import android.content.Context
import androidx.room.Room
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.sociallens.ai.data.ImagePreparer
import com.sociallens.ai.data.SearchRepository
import com.sociallens.ai.data.SettingsStore
import com.sociallens.ai.data.api.ApiClient
import com.sociallens.ai.data.api.createHttpClient
import com.sociallens.ai.data.db.AppDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-written dependency injection; the graph is too small to justify a framework. */
class AppContainer(private val context: Context) {
    private val database =
        Room.databaseBuilder(context, AppDatabase::class.java, "social_lens.db").build()

    val settings = SettingsStore(context)
    val http = createHttpClient(settings.settings)
    val api = ApiClient(http, settings.settings, Dispatchers.IO)
    val images = ImagePreparer(context, Dispatchers.IO)
    val favorites = database.favorites()
    val searches = SearchRepository(
        api = api,
        dao = database.searches(),
        images = images,
        settings = settings.settings,
        previewDirectory = File(context.filesDir, "previews"),
        io = Dispatchers.IO,
    )

    /** Holds working copies of picked images; each screen deletes its own. */
    val cacheDirectory: File = context.cacheDir
    val cameraDirectory = File(cacheDirectory, "camera")

    /** Coil caches by URL, so a picture deleted on the server must be dropped here as well. */
    fun forgetThumbnail(url: String) {
        val loader = SingletonImageLoader.get(context)
        loader.diskCache?.remove(url)
        loader.memoryCache?.let { cache ->
            cache.keys.filter { it.key == url }.forEach(cache::remove)
        }
    }
}

class SocialLensApp : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            container.searches.finishDeletes()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .crossfade(true)
            .build()
}
