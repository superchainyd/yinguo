package com.kankan.duanju.player

import android.media.MediaCodecList
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.Decoder
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.VideoDecoderOutputBuffer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.Renderer.MSG_SET_VIDEO_OUTPUT
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.video.DecoderVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer

/**
 * 自带的 H.265 软件解码（FFmpeg）。红果的视频和封面只有 H.265，而部分车机（如 8295）系统里没有这种解码器。
 * 系统能解的车一律走系统的。
 */
internal object Hevc {
    init { System.loadLibrary("yg_hevc") }

    external fun open(extra: ByteArray, threads: Int): Long
    external fun close(ctx: Long)
    external fun flush(ctx: Long)
    external fun newFrame(): Long
    external fun freeFrame(frame: Long)
    external fun clearFrame(frame: Long)
    external fun decode(ctx: Long, data: ByteBuffer, size: Int, pts: Long, frame: Long, info: LongArray): Int
    external fun render(frame: Long, surface: Surface): Int
    external fun still(config: ByteArray, data: ByteArray, size: IntArray): IntArray?
}

/** 系统自己能不能解 H.265。单独放，免得只问一句就把解码库载进来。 */
internal object HevcSupport {
    val system: Boolean by lazy {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            !c.isEncoder && c.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, true) }
        }.also { if (!it) Log.i("Deck", "系统没有 H.265 解码器，用自带的") }
    }
}

private class HevcException(message: String, cause: Throwable? = null) : DecoderException(message, cause)

/** [handle] 指向解码库里的一帧，显示时直接从那里拷到屏幕，不经过 Java。 */
private class HevcFrame(owner: Owner<VideoDecoderOutputBuffer>) : VideoDecoderOutputBuffer(owner) {
    @Volatile var handle = 0L
}

@Suppress("UNCHECKED_CAST") // 空位由父类用 create*Buffer 填满
private class HevcDecoder(format: Format) : SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, HevcException>(
    arrayOfNulls<DecoderInputBuffer>(8) as Array<DecoderInputBuffer>, arrayOfNulls<VideoDecoderOutputBuffer>(4) as Array<VideoDecoderOutputBuffer>,
) {
    private val frames = ArrayList<Long>()
    private val info = LongArray(3)
    private val ctx: Long

    init {
        val extra = format.initializationData.fold(ByteArray(0)) { a, b -> a + b }
        // 两个线程：1080p 在 8295 上约 240 帧/秒，再多只是白占核心。
        ctx = Hevc.open(extra, 2)
        if (ctx == 0L) { super.release(); throw HevcException("打不开 H.265 解码器") }
        setInitialInputBufferSize(if (format.maxInputSize != Format.NO_VALUE) format.maxInputSize else 512 * 1024)
    }

    override fun getName() = "yg-hevc"
    override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT)
    override fun createOutputBuffer(): VideoDecoderOutputBuffer = HevcFrame(::releaseOutputBuffer)
    override fun createUnexpectedDecodeException(error: Throwable) = HevcException("H.265 解码出错", error)

    override fun decode(input: DecoderInputBuffer, output: VideoDecoderOutputBuffer, reset: Boolean): HevcException? {
        if (reset) Hevc.flush(ctx)
        val frame = output as HevcFrame
        if (frame.handle == 0L) frame.handle = Hevc.newFrame().also { frames += it }
        val data = input.data ?: return HevcException("没有数据")
        val got = Hevc.decode(ctx, data, data.limit(), input.timeUs, frame.handle, info)
        if (got < 0) return HevcException("H.265 解码失败 $got")
        if (got == 0) { output.shouldBeSkipped = true; return null }
        // 出来的画面比送进去的晚几帧，时间以画面自己的为准。
        output.init(info[0], C.VIDEO_OUTPUT_MODE_SURFACE_YUV, null)
        output.initForPrivateFrame(info[1].toInt(), info[2].toInt())
        output.shouldBeSkipped = !isAtLeastOutputStartTimeUs(info[0])
        output.format = input.format
        return null
    }

    override fun releaseOutputBuffer(output: VideoDecoderOutputBuffer) {
        (output as HevcFrame).handle.let { if (it != 0L) Hevc.clearFrame(it) }
        super.releaseOutputBuffer(output)
    }

    /** 先等解码线程退出，再放掉所有画面。 */
    override fun release() {
        super.release()
        frames.forEach(Hevc::freeFrame)
        frames.clear()
        Hevc.close(ctx)
    }
}

/** 排在系统解码器后面：系统说解不了时播放器才会选到它。 */
internal class HevcRenderer(joinMs: Long, handler: Handler, listener: VideoRendererEventListener, refreshRate: Float) :
    DecoderVideoRenderer(joinMs, handler, listener, 50) {

    private val pacer by lazy { made = true; FramePacer(refreshRate) }
    private var made = false
    private var positionUs = 0L
    private var positionAtUs = 0L
    private var drawAtNs = 0L
    private var ptsUs = 0L

    override fun getName() = "HevcRenderer"

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        this.positionUs = positionUs
        positionAtUs = elapsedRealtimeUs
        super.render(positionUs, elapsedRealtimeUs)
    }

    override fun renderOutputBuffer(output: VideoDecoderOutputBuffer, presentationTimeUs: Long, format: Format) {
        val early = output.timeUs - positionUs - (SystemClock.elapsedRealtimeNanos() / 1000 - positionAtUs)
        ptsUs = output.timeUs
        drawAtNs = System.nanoTime() + early * 1000
        super.renderOutputBuffer(output, presentationTimeUs, format)
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean) {
        if (made) pacer.reset()
        super.onPositionReset(positionUs, joining)
    }

    override fun handleMessage(type: Int, message: Any?) {
        if (made && type == MSG_SET_VIDEO_OUTPUT) pacer.drain()
        super.handleMessage(type, message)
    }

    override fun releaseDecoder() {
        if (made) pacer.drain()
        super.releaseDecoder()
    }

    override fun onRelease() {
        super.onRelease()
        if (made) pacer.quit()
    }

    override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
        when {
            format.sampleMimeType != MimeTypes.VIDEO_H265 -> C.FORMAT_UNSUPPORTED_TYPE
            format.cryptoType != C.CRYPTO_TYPE_NONE -> C.FORMAT_UNSUPPORTED_DRM
            else -> C.FORMAT_HANDLED
        },
        RendererCapabilities.ADAPTIVE_NOT_SUPPORTED, RendererCapabilities.TUNNELING_NOT_SUPPORTED,
    )

    override fun createDecoder(format: Format, crypto: CryptoConfig?): Decoder<DecoderInputBuffer, VideoDecoderOutputBuffer, out DecoderException> =
        HevcDecoder(format)

    override fun renderOutputBufferToSurface(output: VideoDecoderOutputBuffer, surface: Surface) {
        // 画面区域正在收起时会写不进去，跳过这一帧即可。
        pacer.post(ptsUs, drawAtNs) {
            if (surface.isValid) Hevc.render((output as HevcFrame).handle, surface)
            output.release()
        }
    }

    override fun setDecoderOutputMode(mode: Int) = Unit

    override fun canReuseDecoder(name: String, old: Format, new: Format) =
        DecoderReuseEvaluation(name, old, new, DecoderReuseEvaluation.REUSE_RESULT_NO, DecoderReuseEvaluation.DISCARD_REASON_WORKAROUND)
}
