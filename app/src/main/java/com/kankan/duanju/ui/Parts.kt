package com.kankan.duanju.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.kankan.duanju.data.CoreClient

@Composable
fun Label(
    text: String, size: Int, modifier: Modifier = Modifier, color: Color = LocalLook.current.ink,
    weight: FontWeight = FontWeight.Bold, line: Float = 1.3f, maxLines: Int = 1, align: TextAlign = TextAlign.Start,
    balance: Boolean = false, shadow: Boolean = false,
) {
    val style = remember(size, weight, line, align, balance, shadow) {
        TextStyle(
            fontSize = size.sp, fontWeight = weight, lineHeight = (size * line).sp, textAlign = align,
            lineBreak = if (balance) LineBreak.Heading else LineBreak.Simple, fontFeatureSettings = "tnum",
            shadow = if (shadow) Shadow(Color(0x99000000), Offset(0f, 2f), 10f) else null,
        )
    }
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = maxLines, color = ColorProducer { color })
}

/** 点击不用水波纹，整块轻轻缩一下：只动图层变换，不重组也不重画内容。 */
fun Modifier.press(label: String? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val s = animateFloatAsState(if (down) 0.955f else 1f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "press")
    graphicsLayer { scaleX = s.value; scaleY = s.value }
        .clickable(source, null, onClickLabel = label, onClick = onClick)
}

@Composable
fun PillButton(
    text: String, modifier: Modifier = Modifier, bg: Color = LocalLook.current.surf2, fg: Color = LocalLook.current.ink,
    size: Int = 30, shape: Shape = RoundedCornerShape(R.pill), pad: Dp = 0.dp, onClick: () -> Unit,
) {
    val b by animateColorAsState(bg, tween(180), label = "bg")
    val f by animateColorAsState(fg, tween(180), label = "fg")
    Box(modifier.press(onClick = onClick).clip(shape).background(b).padding(PaddingValues(horizontal = pad)), Alignment.Center) {
        Label(text, size, color = f)
    }
}

/** 设计稿里的 24 格线条/实心图标。 */
@Composable
fun Glyph(d: String, size: Dp, color: Color, modifier: Modifier = Modifier, stroke: Float = 0f, shadow: Boolean = false) {
    val path = remember(d) { PathParser().parsePathString(d).toPath(Path()) }
    Canvas(modifier.size(size)) {
        val k = this.size.width / 24f
        scale(k, k, Offset.Zero) {
            // 深色描一圈，叠在亮画面上也看得清。
            if (shadow) drawPath(path, Color(0x40000000), style = Stroke(stroke + 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, color, style = if (stroke > 0) Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round) else Fill)
        }
    }
}

object Icons {
    const val BACK = "M15 4l-8 8 8 8"
    const val PREV = "M19 5v14L9 12zM5 5h2.4v14H5z"
    const val NEXT = "M5 5v14l10-7zM16.6 5H19v14h-2.4z"
    const val REWIND = "M5 8a8.5 8.5 0 1 1-1.5 5M5 3v5h5"
    const val FORWARD = "M19 8a8.5 8.5 0 1 0 1.5 5M19 3v5h-5"
    const val LIST = "M4 6h16M4 12h16M4 18h10"
    const val DANMAKU = "M4 5h16v12h-9l-4 3v-3H4zM8 9.5h8M8 13h5"
    const val STAR = "M12 3l2.8 5.8 6.2.9-4.5 4.4 1.1 6.3L12 17.4l-5.6 3 1.1-6.3L3 9.7l6.2-.9z"
    const val HEART = "M12 20.5S3 15 3 8.8A4.8 4.8 0 0 1 12 6.5a4.8 4.8 0 0 1 9 2.3c0 6.2-9 11.700-9 11.700z"
    const val PLUS = "M12 5v14M5 12h14"
    const val CHECK = "M4 12.500l5.500 5.500L20 7"
    const val CLOSE = "M5 5l14 14M19 5L5 19"
    const val SEARCH = "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5"
    const val PLAY = "M7 3l14 9-14 9z"
    const val PAUSE = "M5 4h5v16H5zM14 4h5v16h-5z"
    const val UP = "M5 15l7-7 7 7"
    const val DOWN = "M5 9l7 7 7-7"
}

@Composable
fun Cover(url: String, modifier: Modifier = Modifier, bg: Color = LocalLook.current.surf2, align: Alignment = Alignment.Center) {
    val context = LocalContext.current
    val request = remember(url) {
        // 封面地址的签名每次都变，缓存按去掉参数的地址认，免得同一张图反复下载。
        val key = url.substringBefore('?')
        ImageRequest.Builder(context).data(url.ifBlank { null }).memoryCacheKey(key).diskCacheKey(key).placeholderMemoryCacheKey(key)
            .apply { if (Build.VERSION.SDK_INT == 28) size(coil.size.Size.ORIGINAL) } // 安卓 9 缩小解码 HEIC 会全黑
            .apply { if ("douyin" in url) setHeader("Referer", CoreClient.DOUYIN_REFERER) }.build()
    }
    AsyncImage(request, null, modifier.background(bg), alignment = align, contentScale = ContentScale.Crop)
}

// ---- 封面从卡片飞到播放页 ----

val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
val LocalPageScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** 圆角由内容自己裁。浮层那道裁剪比内容慢一帧，两者错开会把圆角切成直角。 */
@OptIn(ExperimentalSharedTransitionApi::class)
private object NoOverlayClip : SharedTransitionScope.OverlayClip {
    override fun getClipPath(state: SharedTransitionScope.SharedContentState, bounds: Rect, layoutDirection: LayoutDirection, density: Density): Path? = null
}

@Composable
fun Modifier.flying(key: String): Modifier {
    val shared = LocalShared.current ?: return this
    val page = LocalPageScope.current ?: return this
    return with(shared) {
        this@flying.sharedElement(
            rememberSharedContentState(key), page,
            boundsTransform = { _, _ -> spring(dampingRatio = 0.86f, stiffness = 380f) },
            clipInOverlayDuringTransition = NoOverlayClip,
        )
    }
}

/** 列表第一次出现时依次浮上来，只做一次，滚动出来的不再动。 */
fun Modifier.rise(order: Int): Modifier = composed {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(360, delayMillis = order.coerceIn(0, 8) * 35, easing = FastOutSlowInEasing)) }
    graphicsLayer { alpha = p.value; translationY = (1 - p.value) * 48.dp.toPx() }
}

@Composable
fun Spinner(color: Color, modifier: Modifier = Modifier) {
    val turn = rememberInfiniteTransition(label = "spin")
    val angle = turn.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Canvas(modifier.size(72.dp).graphicsLayer { rotationZ = angle.value }) {
        drawArc(color, 0f, 270f, false, style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** 空、出错、要登录时的统一提示。 */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(32.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Label(text, 34, color = LocalLook.current.sub, weight = FontWeight.Medium, maxLines = 3, align = TextAlign.Center)
        if (action != null) PillButton(action, Modifier.height(96.dp), bg = LocalLook.current.inv, fg = LocalLook.current.invInk, pad = 48.dp, onClick = onAction)
    }
}

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

val softSpring = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
