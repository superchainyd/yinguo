package com.kankan.duanju.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.kankan.duanju.data.Bullet
import com.kankan.duanju.player.Slot
import kotlinx.coroutines.delay

/**
 * 画面用 SurfaceView：解码结果直接交给系统合成，不经过界面绘制，车机上最省。
 * 它不能参与透明度动画，所以首帧出来之前、以及换页动画期间都由封面挡在上面。
 */
// 要带裁剪：安卓 9 的 SurfaceView 打洞时清掉整个画布，不裁会把旁边的内容一起清掉。
@Composable
private fun VideoSurface(player: Player, modifier: Modifier) {
    var view by remember { mutableStateOf<SurfaceView?>(null) }
    AndroidView({ SurfaceView(it).also { v -> view = v } }, modifier)
    DisposableEffect(player, view) {
        val v = view
        player.setVideoSurfaceView(v)
        onDispose { player.clearVideoSurfaceView(v) }
    }
}

@Composable
fun VideoBox(slot: Slot?, cover: String, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    Box(modifier.background(Color.Black), Alignment.Center) {
        if (slot != null) VideoSurface(slot.player, Modifier.fillMaxSize().clipToBounds())
        val show = slot?.firstFrame == true
        val fade = animateFloatAsState(if (show) 0f else 1f, tween(if (show) 200 else 0), label = "cover")
        Cover(cover, Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }, Color.Black)
        if (slot != null) {
            val error = slot.error
            if (error != null) Box(Modifier.fillMaxSize().background(Color(0xB3000000)).padding(32.dp)) { Hint(error, action = "重试", onAction = onRetry) }
            else {
                Waiting(slot)
                PauseMark(slot)
            }
        }
    }
}

/** 等了 0.4 秒还没画面才转圈，切换够快时不闪一下。 */
@Composable
private fun Waiting(slot: Slot) {
    val waiting = slot.wantsPlay && (slot.stalled || !slot.firstFrame)
    if (waiting) LateSpinner()
}

@Composable
fun LateSpinner(modifier: Modifier = Modifier) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); late = true }
    if (late) Spinner(Color.White, modifier)
}

@Composable
private fun PauseMark(slot: Slot) {
    val on = slot.firstFrame && !slot.wantsPlay
    val p = animateFloatAsState(if (on) 1f else 0f, softSpring, label = "pause")
    Box(
        Modifier.size(168.dp).graphicsLayer { alpha = p.value.coerceIn(0f, 1f); val s = 0.7f + 0.3f * p.value; scaleX = s; scaleY = s }
            .clip(CircleShape).background(Color(0x99000000)),
        Alignment.Center,
    ) { Glyph(Icons.PLAY, 76.dp, Color.White) }
}

private class Flying(val text: String, val lane: Int, val startMs: Long, val width: Float)

/** 弹幕只在绘制阶段读时间，逐帧推进时不重组；暂停或没有弹幕在屏上时不请求下一帧。 */
@Composable
fun Bullets(slot: Slot, items: List<Bullet>, modifier: Modifier) {
    val frame = remember { mutableLongStateOf(0L) }
    val state = remember(items) { BulletLanes(items) }
    LaunchedEffect(slot.playing) { while (slot.playing) withFrameNanos { frame.longValue = it } }
    Canvas(modifier) {
        frame.longValue
        val now = slot.smoothPosition()
        val text = 42.dp.toPx()
        drawIntoCanvas { state.draw(it.nativeCanvas, now, size.width, size.height, text) }
    }
}

private class BulletLanes(private val items: List<Bullet>) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(4f, 0f, 1f, android.graphics.Color.argb(200, 0, 0, 0))
    }
    private val live = ArrayList<Flying>()
    private var next = 0
    private var last = -1L

    fun draw(canvas: android.graphics.Canvas, now: Long, w: Float, h: Float, textPx: Float) {
        paint.textSize = textPx
        val row = textPx * 1.5f
        // 只占上面三分之一，不挡字幕。
        val lanes = (h / 3 / row).toInt().coerceAtLeast(1)
        if (last < 0 || now < last || now - last > 2_000) {
            live.clear()
            next = items.indexOfFirst { it.atMs >= now }.let { if (it < 0) items.size else it }
        }
        last = now
        live.removeAll { now - it.startMs > SPAN }
        while (next < items.size && items[next].atMs <= now) {
            val b = items[next++]
            val width = paint.measureText(b.text)
            val lane = (0 until lanes).firstOrNull { l -> live.none { it.lane == l && !clear(it, now, w, width, textPx) } } ?: continue
            live += Flying(b.text, lane, now, width)
        }
        for (f in live) {
            val x = w - (w + f.width) * (now - f.startMs) / SPAN
            canvas.drawText(f.text, x, row * (f.lane + 1), paint)
        }
    }

    /** 同一行里前一条已经完全进场，并且后一条在它离场前追不上它。 */
    private fun clear(f: Flying, now: Long, w: Float, width: Float, gap: Float): Boolean {
        val tail = w - (w + f.width) * (now - f.startMs) / SPAN + f.width
        if (tail > w - gap) return false
        val leaves = f.startMs + SPAN - now
        return (w + width) * leaves / SPAN <= w
    }

    private companion object { const val SPAN = 7_000f }
}
