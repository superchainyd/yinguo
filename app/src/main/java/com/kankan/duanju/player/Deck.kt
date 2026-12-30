package com.kankan.duanju.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.session.MediaSession
import com.kankan.duanju.data.CoreClient
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** 解析出来的播放地址。[cacheKey] 为空表示不落盘（红果的解密流不落盘）。 */
class Source(val urls: List<String>, val cacheKey: String? = null, val release: (() -> Unit)? = null)

/** 要播的一条内容；[resolve] 到真正需要时才去取地址，[renew] 在地址过期后重新取一次。 */
class PlayItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val startMs: Long = 0,
    val loop: Boolean = false,
    val renew: (suspend () -> Source)? = null,
    val resolve: suspend () -> Source,
) {
    internal fun at(ms: Long) = PlayItem(key, title, subtitle, ms, loop, renew, resolve)
}

/** 一个播放器和它正在放的内容。界面只读这里的状态。 */
@Stable
class Slot internal constructor() {
    internal lateinit var exo: ExoPlayer
    internal val loudness = LoudnessProcessor()
    internal val buffering = BufferPolicy()
    internal var item: PlayItem? = null
    internal var source: Source? = null
    internal var attempt = 0
    internal var renewed = false
    internal var job: Job? = null
    internal var askedAt = 0L

    val player: Player get() = exo
    var key by mutableStateOf<String?>(null); internal set
    var playing by mutableStateOf(false); internal set
    /** 用户是否想让它播：缓冲时仍为 true，按钮文字跟着它走。 */
    var wantsPlay by mutableStateOf(false); internal set
    var firstFrame by mutableStateOf(false); internal set
    var stalled by mutableStateOf(false); internal set
    var error by mutableStateOf<String?>(null); internal set
    var aspect by mutableFloatStateOf(0f); internal set
    var positionMs by mutableLongStateOf(0L); internal set
    var durationMs by mutableLongStateOf(0L); internal set

    private var basePos = 0L
    private var baseAt = 0L

    internal fun syncPosition() {
        basePos = exo.currentPosition.coerceAtLeast(0)
        baseAt = SystemClock.elapsedRealtime()
        positionMs = basePos
        durationMs = exo.duration.takeIf { it != C.TIME_UNSET } ?: durationMs
    }

    /** 两次同步之间按时钟推算，弹幕逐帧取位置时不必每帧问播放器。 */
    fun smoothPosition(): Long = if (playing) basePos + SystemClock.elapsedRealtime() - baseAt else basePos
}

/** 预加载的那条只缓冲几秒，不和正在放的抢带宽，也省流量。 */
internal class BufferPolicy : DefaultLoadControl(
    androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    10_000, 30_000, 400, 1_200, 32 * 1024 * 1024, false, 5_000, false,
) {
    @Volatile var preload = false

    override fun shouldContinueLoading(p: LoadControl.Parameters): Boolean =
        if (preload && p.bufferedDurationUs > 4_000_000) false else super.shouldContinueLoading(p)
}

/** 服务器明确拒绝的地址再等也没用，马上换下一个；其他错误照默认办法重试。 */
private object NoWait : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if ((info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 400..499) C.TIME_UNSET else super.getRetryDelayMsFor(info)
}

/**
 * 两个播放器轮换：一个在放，另一个提前备好下一条，切换时首帧已经解出来。
 * 只在主线程使用。
 */
@Stable
class Deck(private val context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    private var touched = false
    private val slots: List<Slot> by lazy { touched = true; List(2) { newSlot() } }
    private val cache by lazy {
        SimpleCache(File(context.cacheDir, "video"), LeastRecentlyUsedCacheEvictor(128L * 1024 * 1024), StandaloneDatabaseProvider(context))
    }
    private val upstream: DataSource.Factory = OkHttpDataSource.Factory(http)
        .setUserAgent(CoreClient.DOUYIN_UA)
        .setDefaultRequestProperties(mapOf("Referer" to CoreClient.DOUYIN_REFERER))
    private val cached by lazy {
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private var session: MediaSession? = null
    private var ticker: Job? = null
    private var resumeOnStart = false

    var active by mutableStateOf<Slot?>(null); private set
    var evenLoudness = true
        set(value) { field = value; if (active != null) slots.forEach { it.loudness.enabled = value } }

    var onEnded: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    /** 每 5 秒、暂停和换片时回报进度。 */
    var onProgress: (key: String, posMs: Long, durationMs: Long) -> Unit = { _, _, _ -> }

    fun slotOf(key: String): Slot? = if (active == null) null else slots.firstOrNull { it.key == key }

    fun play(item: PlayItem) {
        val old = active
        val slot = slots.firstOrNull { it.key == item.key } ?: slots.first { it !== old }
        if (old != null && old !== slot) {
            report(old)
            old.exo.playWhenReady = false
            old.buffering.preload = true
            old.exo.setAudioAttributes(AUDIO, false)
        }
        if (slot.key != item.key || slot.error != null) load(slot, item)
        slot.askedAt = SystemClock.elapsedRealtime()
        if (slot.firstFrame) Log.i(TAG, "切换 ${item.key}：画面已备好")
        slot.buffering.preload = false
        slot.loudness.enabled = evenLoudness
        slot.exo.setAudioAttributes(AUDIO, true)
        slot.exo.playWhenReady = true
        active = slot
        attachSession(slot)
        startTicker()
    }

    fun preload(item: PlayItem) {
        val slot = slots.firstOrNull { it !== active } ?: return
        if (slot.key == item.key && slot.error == null) return
        slot.buffering.preload = true
        slot.exo.playWhenReady = false
        load(slot, item)
    }

    private fun load(slot: Slot, item: PlayItem) {
        Log.i(TAG, (if (slot === active || active == null) "加载 " else "预备 ") + item.key)
        clear(slot)
        slot.item = item
        slot.key = item.key
        slot.positionMs = item.startMs
        slot.job = scope.launch {
            try {
                val src = item.resolve()
                if (!isActive) { src.release?.invoke(); return@launch }
                slot.source = src
                start(slot, item.startMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "取播放地址失败 ${item.key}", e)
                slot.error = "这条暂时放不了：${e.message ?: "网络不通"}"
            }
        }
    }

    private fun start(slot: Slot, fromMs: Long) {
        val item = slot.item ?: return
        val src = slot.source ?: return
        val url = src.urls.getOrNull(slot.attempt)
        if (url == null) { slot.error = "这条暂时放不了，试试下一个"; return }
        val media = MediaItem.Builder().setUri(url)
            .setCustomCacheKey(src.cacheKey?.let { "$it#${slot.attempt}" })
            .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.subtitle).build())
            .build()
        val factory = if (src.cacheKey != null) cached else upstream
        slot.exo.setMediaSource(ProgressiveMediaSource.Factory(factory).setLoadErrorHandlingPolicy(NoWait).createMediaSource(media), fromMs)
        slot.exo.repeatMode = if (item.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        slot.exo.prepare()
    }

    private fun clear(slot: Slot) {
        slot.job?.cancel()
        slot.exo.stop()
        slot.exo.clearMediaItems()
        slot.source?.release?.invoke()
        slot.source = null
        slot.item = null
        slot.attempt = 0
        slot.renewed = false
        slot.key = null
        slot.firstFrame = false
        slot.stalled = false
        slot.error = null
        slot.aspect = 0f
        slot.positionMs = 0
        slot.durationMs = 0
    }

    fun toggle() {
        val s = active ?: return
        if (s.error != null) { s.item?.let(::play); return }
        s.exo.playWhenReady = !s.exo.playWhenReady
    }

    fun pause() { active?.exo?.playWhenReady = false }

    fun seekTo(ms: Long) {
        val s = active ?: return
        val end = s.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        s.exo.seekTo(ms.coerceIn(0, end))
        s.syncPosition()
    }

    fun seekBy(deltaMs: Long) { active?.let { seekTo(it.exo.currentPosition + deltaMs) } }

    /** 离开播放页：记下进度并放掉解码器。 */
    fun stop() {
        val s = active ?: return
        report(s)
        ticker?.cancel()
        session?.release()
        session = null
        active = null
        slots.forEach(::clear)
    }

    fun release() {
        stop()
        if (touched) { slots.forEach { it.exo.release() }; cache.release() }
    }

    fun onHostStop() {
        val s = active ?: return
        resumeOnStart = s.exo.playWhenReady
        s.exo.playWhenReady = false
        report(s)
    }

    fun onHostStart() {
        if (resumeOnStart) active?.exo?.playWhenReady = true
        resumeOnStart = false
    }

    private fun report(s: Slot) {
        val key = s.key ?: return
        if (s.exo.playbackState == Player.STATE_IDLE) return
        s.syncPosition()
        onProgress(key, s.positionMs, s.durationMs)
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            var n = 0
            while (isActive) {
                val s = active
                if (s != null && s.playing) {
                    s.syncPosition()
                    if (++n % 20 == 0) report(s)
                }
                delay(250)
            }
        }
    }

    /** 方向盘和原车的上一首/下一首走媒体会话，换成上一集/下一集。 */
    private fun attachSession(slot: Slot) {
        val wrapped = object : ForwardingPlayer(slot.exo) {
            private val extra = intArrayOf(
                COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            )
            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(*extra).build()
            override fun isCommandAvailable(command: Int) = command in extra || super.isCommandAvailable(command)
            override fun seekToNext() = onNext()
            override fun seekToNextMediaItem() = onNext()
            override fun seekToPrevious() = onPrevious()
            override fun seekToPreviousMediaItem() = onPrevious()
        }
        val s = session
        if (s == null) session = MediaSession.Builder(context, wrapped).build() else s.player = wrapped
    }

    private fun newSlot(): Slot {
        val slot = Slot()
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(slot.loudness)).build()

            override fun buildVideoRenderers(
                context: Context, mode: Int, selector: MediaCodecSelector, fallback: Boolean, handler: Handler,
                listener: VideoRendererEventListener, joinMs: Long, out: ArrayList<Renderer>,
            ) {
                super.buildVideoRenderers(context, mode, selector, fallback, handler, listener, joinMs, out)
                if (!HevcSupport.system) {
                    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
                    out += HevcRenderer(joinMs, handler, listener, display?.refreshRate ?: 60f)
                }
            }
        }.setEnableDecoderFallback(true)
        slot.exo = ExoPlayer.Builder(context, renderers).setLoadControl(slot.buffering).build().apply {
            setAudioAttributes(AUDIO, false)
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            addListener(SlotListener(slot))
        }
        return slot
    }

    private inner class SlotListener(private val slot: Slot) : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            slot.syncPosition()
            slot.playing = isPlaying
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            slot.wantsPlay = playWhenReady
            if (!playWhenReady && slot === active) report(slot)
        }

        override fun onPlaybackStateChanged(state: Int) {
            slot.stalled = state == Player.STATE_BUFFERING
            if (state == Player.STATE_READY) slot.syncPosition()
            if (state == Player.STATE_ENDED && slot === active) onEnded()
        }

        override fun onRenderedFirstFrame() {
            slot.firstFrame = true
            if (slot === active) Log.i(TAG, "首帧 ${slot.key}：${SystemClock.elapsedRealtime() - slot.askedAt} 毫秒")
        }

        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.height > 0) slot.aspect = size.width * size.pixelWidthHeightRatio / size.height
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) = slot.syncPosition()

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "播放出错 ${slot.key} 第 ${slot.attempt + 1} 个地址", error)
            val at = slot.positionMs
            val offline = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            // 断网时换地址没有意义，直接说清楚；从原来的位置重试。
            if (offline) {
                slot.item = slot.item?.at(at)
                slot.error = "网络不通，恢复后点重试"
                return
            }
            val renew = slot.item?.renew
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && renew != null && !slot.renewed) {
                slot.renewed = true
                slot.job = scope.launch {
                    try {
                        val src = renew()
                        slot.source = src
                        slot.attempt = 0
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "重新取地址失败 ${slot.key}", e)
                        slot.attempt++
                    }
                    start(slot, at)
                }
                return
            }
            slot.attempt++
            start(slot, at)
        }
    }

    private companion object {
        const val TAG = "Deck"
        val AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
    }
}
