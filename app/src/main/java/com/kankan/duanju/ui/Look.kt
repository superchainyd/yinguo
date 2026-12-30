package com.kankan.duanju.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 视频应用日夜都用深色，只有这一套配色。 */
@Immutable
class Look(
    val bg: Color, val surf: Color, val surf2: Color, val line: Color,
    val ink: Color, val sub: Color, val inv: Color, val invInk: Color, val accent: Color,
)

val DarkLook = Look(
    bg = Color(0xFF0B0C10), surf = Color(0xFF17181E), surf2 = Color(0xFF2A2B33), line = Color(0xFF44464F),
    ink = Color.White, sub = Color(0xFFA9ABB3), inv = Color.White, invInk = Color(0xFF111218), accent = Color(0xFFFE2C55),
)

val LocalLook = staticCompositionLocalOf { DarkLook }

object R {
    val card = 36.dp
    val item = 28.dp
    val small = 20.dp
    val pill = 60.dp
}

/**
 * 按窗口形状分两种版式：横的（全屏、2/3）用大屏版式，以 1440 高为基准；竖的（1/3）用手机版式，以 853 宽为基准。
 * 缩放做进 Density，界面里的 dp/sp 就等于设计稿上的 px。
 */
@Immutable
class Frame(pxW: Float, pxH: Float) {
    val phone = pxW / pxH < 1.15f
    val scale = if (phone) minOf(pxW / 853, pxH / 1200) else minOf(pxH / 1440, pxW / 1660)
    val w = pxW / scale
    /** 2/3 宽度下按钮排紧一些。 */
    val tight = !phone && w < 2200
    val side: Dp = if (phone) 28.dp else 80.dp
    /** 大屏版式顶栏占掉的高度。 */
    val head: Dp = if (phone) 0.dp else 168.dp

    /** 搜索、我的这类表单页沿用以 1080 为基准的尺寸。 */
    val formScale = if (phone) minOf(pxW / 1080, pxH / 1600) else minOf(pxH / 1080, pxW / 1600)
    val formHead: Dp = if (phone) 40.dp else (168 * scale / formScale).dp
    val formSide: Dp = if (phone) 48.dp else (80 * scale / formScale).dp
}

val LocalFrame = staticCompositionLocalOf { Frame(2560f, 1440f) }
