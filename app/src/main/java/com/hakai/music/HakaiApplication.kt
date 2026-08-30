package com.hakai.music

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import javax.inject.Provider
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/**
 * Nothing heavyweight is constructed here. The database, the player, the downloader and the image
 * pipeline are all built lazily on first use so cold start stays close to the Compose first frame.
 */
@HiltAndroidApp
class HakaiApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var okHttpClient: Provider<OkHttpClient>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient.get() }))
            }
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, MEMORY_CACHE_FRACTION).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDirFor(this@HakaiApplication))
                    .maxSizeBytes(DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(false)
            .build()

    private companion object {
        const val MEMORY_CACHE_FRACTION = 0.15
        const val DISK_CACHE_BYTES = 48L * 1024 * 1024

        fun cacheDirFor(context: Context) = context.cacheDir.resolve("artwork").toOkioPath()
    }
}
