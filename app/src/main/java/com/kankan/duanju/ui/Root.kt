package com.kankan.duanju.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kankan.duanju.state.AppModel
import com.kankan.duanju.state.Screen

private val bigTabs = listOf(Screen.Home to "首页", Screen.Hongguo to "短剧", Screen.Douyin to "抖音", Screen.Follow to "追剧", Screen.Mine to "我的")
private val phoneTabs = listOf(Screen.Douyin to "首页", Screen.Hongguo to "短剧", Screen.Search to "搜索", Screen.Follow to "追剧", Screen.Mine to "我")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Root(m: AppModel, onExit: () -> Unit) {
    val look = DarkLook
    BackHandler { if (!m.back()) onExit() }
    BoxWithConstraints(Modifier.fillMaxSize().background(look.bg)) {
        val pxW = constraints.maxWidth
        val pxH = constraints.maxHeight
        if (pxW == 0 || pxH == 0) return@BoxWithConstraints
        // 按整个窗口算缩放：全屏播放收起系统栏时，界面大小不跟着变。
        val frame = remember(pxW, pxH) { Frame(pxW.toFloat(), pxH.toFloat()) }
        LaunchedEffect(frame.phone) { m.layout(frame.phone) }
        // 大屏版式播放时会收起系统栏，其他页按系统栏一直在来留边，来回切换不跳。
        val bars = (if (frame.phone) WindowInsets.systemBars else WindowInsets.systemBarsIgnoringVisibility).union(WindowInsets.displayCutout)
        CompositionLocalProvider(LocalLook provides look, LocalFrame provides frame, LocalDensity provides Density(frame.scale, 1f)) {
            if (frame.phone) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(bars)) {
                    Pages(m, bars, Modifier.weight(1f).fillMaxWidth())
                    PhoneNav(m)
                }
            } else {
                Pages(m, bars, Modifier.fillMaxSize())
                TopNav(m, bars)
            }
            Notice(m.notice, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(bars).padding(bottom = if (frame.phone) 420.dp else 380.dp))
            AnimatedVisibility(m.dyLoginOpen, enter = fadeIn(tween(160)) + slideInVertically(tween(260)) { it / 12 }, exit = fadeOut(tween(160))) {
                Form { Box(Modifier.background(look.bg).windowInsetsPadding(bars)) { DouyinLogin(m) } }
            }
        }
    }
}

/** 搜索、我的、登录这类表单页按以 1080 为基准的尺寸排。 */
@Composable
private fun Form(content: @Composable () -> Unit) = CompositionLocalProvider(LocalDensity provides Density(LocalFrame.current.formScale, 1f), content = content)

@Composable
private fun Pages(m: AppModel, bars: WindowInsets, modifier: Modifier) {
    val phone = LocalFrame.current.phone
    SharedTransitionLayout(modifier) {
        CompositionLocalProvider(LocalShared provides this) {
            AnimatedContent(
                m.screen, Modifier.fillMaxSize(), label = "pages",
                transitionSpec = {
                    val player = targetState == Screen.Player || initialState == Screen.Player
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    // 旧页先淡、新页稍后带一点位移进来；进出播放页的位移交给封面。
                    val enter = if (player) fadeIn(tween(240, 40)) else fadeIn(tween(240, 70)) + slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { dir * it / 24 }
                    (enter togetherWith fadeOut(tween(if (player) 180 else 110))).apply { targetContentZIndex = 1f }
                },
            ) { page ->
                CompositionLocalProvider(LocalPageScope provides this) {
                    // 换页动画走完才接上视频画面。
                    val settled = transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
                    val inset = if (phone) Modifier.fillMaxSize() else Modifier.fillMaxSize().windowInsetsPadding(bars)
                    when (page) {
                        // 手机版式的首页就是抖音推荐流。
                        Screen.Home -> if (!phone) HomePage(m)
                        Screen.Hongguo -> Box(inset) { HongguoPage(m) }
                        Screen.Douyin -> DouyinPage(m, settled)
                        Screen.Follow -> Box(inset) { FollowPage(m) }
                        Screen.Search -> Box(inset) { Form { SearchPage(m) } }
                        Screen.Mine -> Box(inset) { Form { MinePage(m) } }
                        Screen.Player -> PlayerPage(m, settled)
                    }
                }
            }
        }
    }
}

/** 大屏顶栏：常驻在各页上方，切页时只有选中字在变。抖音播放时跟着浮层一起收。 */
@Composable
private fun TopNav(m: AppModel, bars: WindowInsets) {
    val video = m.screen == Screen.Douyin && m.videoFeed?.items?.isNotEmpty() == true
    AnimatedVisibility(m.screen != Screen.Player && (!video || m.hud), enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
        val pad = if (m.screen == Screen.Douyin) Modifier else Modifier.windowInsetsPadding(bars)
        Row(pad.padding(start = 64.dp, top = 32.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            bigTabs.forEach { (to, text) -> TextTab(text, m.screen == to, 46, underline = false) { m.go(to) } }
            Box(Modifier.size(112.dp).press("搜索") { m.go(Screen.Search) }, Alignment.Center) {
                Glyph(Icons.SEARCH, 54.dp, if (m.screen == Screen.Search) Color.White else Color(0xA0FFFFFF), stroke = if (m.screen == Screen.Search) 2.8f else 2.2f)
            }
        }
    }
}

/** 顶部文字标签：选中的变白变大，字号变化用图层缩放，不重新排版。 */
@Composable
fun TextTab(text: String, on: Boolean, size: Int = 38, underline: Boolean = true, onClick: () -> Unit) {
    val color by animateColorAsState(if (on) Color.White else Color(0x99FFFFFF), tween(180), label = "tab")
    val p = animateFloatAsState(if (on) 1f else 0f, softSpring, label = "tab")
    val accent = LocalLook.current.accent
    Box(Modifier.height(96.dp).press(text, onClick).padding(horizontal = if (underline) 0.dp else 20.dp), Alignment.Center) {
        Label(text, size, Modifier.graphicsLayer { val s = 1f + 0.1f * p.value; scaleX = s; scaleY = s }, color)
        if (underline) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(48.dp, 6.dp).graphicsLayer { scaleX = p.value; transformOrigin = TransformOrigin.Center }.clip(RoundedCornerShape(3.dp)).background(accent))
    }
}

@Composable
private fun PhoneNav(m: AppModel) {
    val on = if (m.screen == Screen.Player) Screen.Hongguo else m.screen
    Row(Modifier.fillMaxWidth().height(120.dp).background(Color.Black)) {
        phoneTabs.forEach { (to, text) ->
            val color by animateColorAsState(if (on == to) Color.White else Color(0x99FFFFFF), tween(180), label = "nav")
            Box(Modifier.weight(1f).fillMaxHeight().press(text) { m.go(to) }, Alignment.Center) { Label(text, 36, color = color) }
        }
    }
}

@Composable
private fun Notice(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(text != null, modifier, enter = fadeIn(tween(160)) + slideInVertically { it / 2 }, exit = fadeOut(tween(200)) + slideOutVertically { it / 2 }) {
        val look = LocalLook.current
        Label(last, 36, Modifier.clip(RoundedCornerShape(R.pill)).background(look.inv).padding(horizontal = 48.dp, vertical = 28.dp), look.invInk)
    }
}
