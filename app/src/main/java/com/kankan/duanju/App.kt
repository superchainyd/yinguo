package com.kankan.duanju

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.kankan.duanju.data.CoreClient
import com.kankan.duanju.data.Library
import com.kankan.duanju.player.HeicCover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application(), ImageLoaderFactory {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val core by lazy { CoreClient(this, scope) }
    val library by lazy { Library(filesDir, scope) }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { core.http }
        .components { add(HeicCover.Factory) }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(64L * 1024 * 1024).build() }
        // 封面地址带会过期的签名，但同一地址内容不变，按本地缓存算。
        .respectCacheHeaders(false)
        .crossfade(220)
        .build()
}
