package com.kankan.duanju.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.kankan.duanju.player.Slot
import com.kankan.duanju.state.AppModel
import kotlinx.coroutines.delay

/** 一页要显示的东西。 */
class Reel(val key: Any, val slot: Slot?, val cover: String, val ratio: Float)

/**
 * 两个平台共用的播放台：画面铺满窗口，上下滑换片。
 * [origin] 是封面飞过来的卡片；换页动画走完（[settled]）才组装翻页器和视频画面，动画期间只有一张封面在动。
 */
@Composable
fun Stage(m: AppModel, pager: PagerState, settled: Boolean, origin: String?, reel: (Int) -> Reel, onTap: () -> Unit, over: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
        val phone = LocalFrame.current.phone
        val now = reel(pager.currentPage)
        if (origin != null) Cover(now.cover, Modifier.align(Alignment.Center).size(fit(maxWidth, maxHeight, now.ratio, phone)).flying(origin), Color.Black)
        if (settled) VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { reel(it).key }) { i ->
            val r = reel(i)
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClick = onTap), Alignment.Center) {
                VideoBox(r.slot, r.cover, Modifier.size(fit(this@BoxWithConstraints.maxWidth, this@BoxWithConstraints.maxHeight, r.ratio, phone))) { m.deck.toggle() }
                if (i == pager.currentPage && r.slot?.firstFrame == true && m.bullets.isNotEmpty()) Bullets(r.slot, m.bullets, Modifier.fillMaxSize())
            }
        }
        over()
    }
}

/** 完整显示，两侧留纯黑；只差一点就能铺满时直接铺满：手机版式容许裁掉一成半，大屏几乎不裁。 */
private fun fit(w: Dp, h: Dp, ratio: Float, phone: Boolean): DpSize {
    val c = w / h
    val cut = if (ratio > c) 1 - c / ratio else 1 - ratio / c
    return when {
        cut <= (if (phone) 0.16f else 0.04f) -> DpSize(w, h)
        ratio > c -> DpSize(w, w / ratio)
        else -> DpSize(h * ratio, h)
    }
}

// ---- 浮层 ----

private val shade = Brush.verticalGradient(0f to Color(0xB3000000), 0.24f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0xE0000000))

/** 大屏版式的浮层：点画面出现，4 秒不碰收起；暂停、拖进度时一直在。 */
@Composable
fun BoxScope.Hud(m: AppModel, settled: Boolean, content: @Composable BoxScope.() -> Unit) {
    val idle = m.deck.active?.wantsPlay == true && !m.hudHold
    LaunchedEffect(m.hudAt, idle, m.hud) { if (m.hud && idle) { delay(4_000); m.hud = false } }
    AnimatedVisibility(m.hud && settled && !m.pickerOpen, Modifier.matchParentSize(), enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
        Box(Modifier.fillMaxSize().background(shade), content = content)
    }
}

/** 图标加文字的按钮，四周留足 132 的触摸范围。 */
@Composable
fun Act(icon: String, label: String, modifier: Modifier = Modifier, tint: Color = Color.White, size: Dp = 64.dp, solid: Boolean = false, onClick: () -> Unit) {
    Column(modifier.widthIn(min = 132.dp).height(140.dp).press(label, onClick), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Glyph(icon, size, tint, stroke = if (solid) 0f else 2f, shadow = true)
        Label(label, 28, color = if (tint == Color.White) Color(0xE6FFFFFF) else tint, weight = FontWeight.Medium, shadow = true)
    }
}

@Composable
fun PlayButton(m: AppModel, size: Dp = 148.dp) {
    Box(Modifier.size(size).press("播放或暂停") { m.poke(); m.deck.toggle() }.clip(CircleShape).background(Color.White), Alignment.Center) {
        Glyph(if (m.deck.active?.wantsPlay == true) Icons.PAUSE else Icons.PLAY, size * 0.46f, Color(0xFF111218))
    }
}

@Composable
fun DanmakuAct(m: AppModel, modifier: Modifier = Modifier, size: Dp = 64.dp) {
    val s = m.library.data.settings
    Act(Icons.DANMAKU, if (s.danmaku) "弹幕开" else "弹幕关", modifier, if (s.danmaku) Color.White else Color(0x80FFFFFF), size) { m.poke(); m.change(s.copy(danmaku = !s.danmaku)) }
}

/** 进度条：位置只在绘制时读，时间文字一秒才换一次。[slim] 是手机版式贴底的细线。 */
@Composable
fun Seek(m: AppModel, modifier: Modifier = Modifier, slim: Boolean = false) {
    val deck = m.deck
    var drag by remember { mutableFloatStateOf(-1f) }
    val grow = animateFloatAsState(if (drag >= 0) 1f else 0f, softSpring, label = "grow")
    val shown = remember { derivedStateOf {
        val s = deck.active
        val at = if (s != null && drag >= 0) (drag * s.durationMs).toLong() else s?.positionMs ?: 0
        clock(at) to clock(s?.durationMs ?: 0)
    } }
    val bar = Modifier.height(if (slim) 48.dp else 72.dp).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val at = { x: Float -> (x / size.width).coerceIn(0f, 1f) }
            if ((deck.active?.durationMs ?: 0) <= 0) return@awaitEachGesture
            down.consume()
            drag = at(down.position.x)
            m.hudHold = true
            val done = horizontalDrag(down.id) { drag = at(it.position.x); it.consume() }
            if (done) deck.active?.let { deck.seekTo((drag * it.durationMs).toLong()) }
            drag = -1f
            m.hudHold = false
            m.poke()
        }
    }
    val line: @Composable (Modifier) -> Unit = { mod ->
        Canvas(mod.then(bar)) {
            val s = deck.active
            val p = (if (drag >= 0) drag else if (s != null && s.durationMs > 0) s.positionMs.toFloat() / s.durationMs else 0f).coerceIn(0f, 1f)
            val h = ((if (slim) 5f else 10f) + 8f * grow.value).dp.toPx()
            val top = if (slim) size.height - h else (size.height - h) / 2
            val r = if (slim) CornerRadius.Zero else CornerRadius(h / 2)
            drawRoundRect(Color(0x4DFFFFFF), Offset(0f, top), Size(size.width, h), r)
            if (p > 0) drawRoundRect(Color.White, Offset(0f, top), Size(size.width * p, h), r)
            if (!slim) drawCircle(Color.White, (16 + 6 * grow.value).dp.toPx(), Offset(size.width * p, size.height / 2))
        }
    }
    if (slim) Box(modifier.fillMaxWidth(), Alignment.BottomCenter) {
        line(Modifier.fillMaxWidth())
        if (drag >= 0) Label("${shown.value.first} / ${shown.value.second}", 44, Modifier.align(Alignment.TopCenter).graphicsLayer { translationY = -80.dp.toPx() })
    } else Row(modifier.fillMaxWidth(), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
        Label(shown.value.first, 30, weight = FontWeight.Medium)
        line(Modifier.weight(1f))
        Label(shown.value.second, 30, weight = FontWeight.Medium)
    }
}
