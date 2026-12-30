package com.kankan.duanju.player

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.math.floor

/** 把播放器给的、带抖动的出画时间理成均匀的节拍，再对到屏幕两次刷新的正中间，免得一会儿快一会儿慢。 */
internal class Beat(private val periodNs: Long) {
    private var lastPts = 0L
    private var lastAt = 0L
    private var lastOut = 0L

    fun reset() { lastAt = 0L }

    /** [wantNs] 是按声音推算的出画时间，[vsyncNs] 是最近一次屏幕刷新（0 表示还不知道）。 */
    fun next(ptsUs: Long, wantNs: Long, vsyncNs: Long): Long {
        val even = lastAt + (ptsUs - lastPts) * 1000
        val off = wantNs - even
        // 平时每帧只向声音靠一点；差得多（刚开始、拖了进度）就直接对齐。
        val jump = lastAt == 0L || abs(off) > 45_000_000
        val at = if (jump) wantNs else even + off / 16
        val steps = Math.round((ptsUs - lastPts) * 1000.0 / periodNs)
        lastPts = ptsUs
        lastAt = at
        if (vsyncNs == 0L) { lastOut = 0L; return at }
        // 接着上一帧数格子；和该出画的时间错开大半格了才换格，免得在分界线上来回跳。
        val kept = middle(lastOut + steps * periodNs, vsyncNs)
        val out = if (jump || lastOut == 0L || abs(kept - at) > periodNs * 3 / 4) middle(at, vsyncNs) else kept
        lastOut = out
        return out
    }

    private fun middle(t: Long, vsync: Long) = vsync + floor((t - vsync).toDouble() / periodNs).toLong() * periodNs + periodNs / 2
}

internal class FramePacer(refreshRate: Float) {
    private val thread = HandlerThread("yg-pacer", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val beat = Beat((1e9 / refreshRate.coerceIn(30f, 240f)).toLong())
    @Volatile private var vsync = 0L

    /** 只在播放线程调用。 */
    fun post(ptsUs: Long, wantNs: Long, draw: () -> Unit) {
        val at = beat.next(ptsUs, wantNs, vsync)
        handler.postDelayed({
            // 系统的定时只到毫秒，够用：离两次刷新各有约 8 毫秒。
            draw()
            Choreographer.getInstance().postFrameCallback { vsync = it }
        }, ((at - System.nanoTime()) / 1_000_000).coerceIn(0, 60))
    }

    fun reset() = beat.reset()

    /** 等排队的画面都画完；换画面区域或关解码器之前必须调用。 */
    fun drain() {
        val done = CountDownLatch(1)
        if (handler.postDelayed({ done.countDown() }, 61)) done.await()
    }

    fun quit() { thread.quitSafely() }
}
