package com.kankan.duanju.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kankan.duanju.state.AppModel
import com.kankan.duanju.state.Watching
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun PlayerPage(m: AppModel, settled: Boolean) {
    // 退场动画期间仍显示原来那部，不跟着新状态变。
    val w = remember { m.watching } ?: return
    val phone = LocalFrame.current.phone
    val pager = rememberPagerState(w.index - 1) { w.total.coerceAtLeast(w.index) }
    FollowEpisode(m, w, pager, settled)
    val known = w.episode?.let { m.deck.slotOf("hg:${it.id}") }?.aspect ?: 0f
    LaunchedEffect(known) { if (known > 0) w.ratio = known }
    val reel = { i: Int ->
        val slot = w.episodes.getOrNull(i)?.let { m.deck.slotOf("hg:${it.id}") }
        Reel(i, slot, w.drama.coverUrl, slot?.aspect?.takeIf { it > 0 } ?: w.ratio)
    }
    Stage(m, pager, settled, w.origin, reel, onTap = { if (m.pickerOpen) m.pickerOpen = false else if (phone) m.deck.toggle() else m.toggleHud() }) {
        val e = w.error
        if (e != null) Box(Modifier.matchParentSize().background(Color(0xCC000000))) { Hint(e, action = "重试", onAction = m::retryDrama) }
        else if (settled && w.episodes.isEmpty()) LateSpinner(Modifier.align(Alignment.Center))
        if (phone) PhoneLayer(m, w) else Hud(m, settled) { BigLayer(m, w) }
        Picker(m, w)
    }
}

/** 集数和翻页器互相跟随：手滑翻页就换集；按钮、选集、方向盘换了集，画面也跟着滑过去。 */
@Composable
private fun FollowEpisode(m: AppModel, w: Watching, pager: PagerState, settled: Boolean) {
    var byHand by remember { mutableStateOf(false) }
    LaunchedEffect(pager) { pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) byHand = true } }
    LaunchedEffect(w.index, settled) {
        val to = w.index - 1
        // 手滑过来的已经在这一页上，回弹让它自己走完。
        if (byHand && pager.currentPage == to) return@LaunchedEffect
        byHand = false
        if (!settled || abs(pager.currentPage - to) > 1) pager.scrollToPage(to)
        else pager.animateScrollToPage(to, animationSpec = spring(dampingRatio = 0.9f, stiffness = 320f))
    }
    LaunchedEffect(pager, settled) {
        if (settled) snapshotFlow { pager.currentPage }.collect { page ->
            if (byHand && page + 1 != w.index) {
                m.playEpisode(page + 1)
                // 那一集还没加载到，滑回来。
                if (w.index != page + 1) launch { pager.animateScrollToPage(w.index - 1) }
            }
        }
    }
}

@Composable
private fun BoxScope.BigLayer(m: AppModel, w: Watching) {
    val tight = LocalFrame.current.tight
    Row(Modifier.align(Alignment.TopStart).padding(start = 72.dp, top = 52.dp, end = 72.dp), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
        Box(Modifier.size(112.dp).press("返回") { m.back() }.clip(CircleShape).background(Color(0x33FFFFFF)), Alignment.Center) { Glyph(Icons.BACK, 56.dp, Color.White, stroke = 2.4f) }
        Column {
            Label(w.drama.title, 46)
            Label("第 ${w.index} 集 · 全 ${w.total} 集", 30, color = Color(0xB8FFFFFF), weight = FontWeight.Medium)
        }
    }
    Column(Modifier.align(Alignment.BottomStart).padding(start = 80.dp, end = 80.dp, bottom = 48.dp), Arrangement.spacedBy(24.dp)) {
        Seek(m)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (tight) 12.dp else 32.dp), Alignment.CenterVertically) {
            PlayButton(m)
            Act(Icons.PREV, "上一集", solid = true) { m.poke(); m.stepEpisode(-1) }
            Act(Icons.NEXT, "下一集", solid = true) { m.poke(); m.stepEpisode(1) }
            Act(Icons.REWIND, "退 15 秒") { m.poke(); m.deck.seekBy(-15_000) }
            Act(Icons.FORWARD, "进 15 秒") { m.poke(); m.deck.seekBy(15_000) }
            if (!tight) Spacer(Modifier.weight(1f))
            Act(Icons.LIST, "选集") { m.pickerOpen = true }
            DanmakuAct(m)
            FollowAct(m, w)
        }
    }
}

@Composable
private fun FollowAct(m: AppModel, w: Watching, modifier: Modifier = Modifier) {
    val on = m.library.follows(w.drama.id)
    Act(if (on) Icons.CHECK else Icons.PLUS, if (on) "已追剧" else "追剧", modifier, if (on) LocalLook.current.accent else Color.White) { m.poke(); m.toggleFollow(w.drama) }
}

val phoneShade = Brush.verticalGradient(0f to Color(0x80000000), 0.18f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color(0xB3000000))

@Composable
private fun BoxScope.PhoneLayer(m: AppModel, w: Watching) {
    Box(Modifier.matchParentSize().background(phoneShade))
    Box(Modifier.align(Alignment.TopStart).padding(12.dp).size(112.dp).press("返回") { m.back() }, Alignment.Center) { Glyph(Icons.BACK, 60.dp, Color.White, stroke = 2.4f) }
    Column(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 160.dp), Arrangement.spacedBy(16.dp)) {
        FollowAct(m, w)
        DanmakuAct(m)
    }
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
        Column(Modifier.padding(start = 36.dp, end = 160.dp, bottom = 24.dp), Arrangement.spacedBy(6.dp)) {
            Label(w.drama.title, 40, maxLines = 2, shadow = true)
            Label("第 ${w.index} 集", 33, weight = FontWeight.Medium, shadow = true)
        }
        Row(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(100.dp).press("选集") { m.pickerOpen = true }.clip(RoundedCornerShape(R.small)).background(Color(0x3DFFFFFF)).padding(horizontal = 32.dp),
            Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
        ) {
            Glyph(Icons.LIST, 44.dp, Color.White, stroke = 2f)
            Label("选集 · 全 ${w.total} 集", 34, Modifier.weight(1f))
            Glyph(Icons.UP, 40.dp, Color.White, stroke = 2.4f)
        }
        Seek(m, slim = true)
    }
}

/** 选集：大屏从左边滑出，手机版式从下面升起；视频在后面继续放，点空白处收起。 */
@Composable
private fun BoxScope.Picker(m: AppModel, w: Watching) {
    val phone = LocalFrame.current.phone
    val look = LocalLook.current
    val move = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.92f, stiffness = Spring.StiffnessMediumLow)
    AnimatedVisibility(
        m.pickerOpen, Modifier.align(if (phone) Alignment.BottomCenter else Alignment.CenterStart),
        enter = if (phone) slideInVertically(move) { it } else slideInHorizontally(move) { -it },
        exit = if (phone) slideOutVertically(tween(200)) { it } else slideOutHorizontally(tween(200)) { -it },
    ) {
        val box = if (phone) Modifier.fillMaxWidth().height(880.dp).clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)).background(look.surf).padding(start = 36.dp, end = 36.dp, top = 20.dp)
        else Modifier.width(880.dp).fillMaxHeight().background(Color(0xF0101116)).padding(start = 56.dp, end = 56.dp, top = 44.dp)
        // 吃掉面板空白处的点击，免得落到后面的画面上。
        Column(box.clickable(remember { MutableInteractionSource() }, null) {}, Arrangement.spacedBy(20.dp)) { Episodes(m, w) }
    }
}

@Composable
private fun Episodes(m: AppModel, w: Watching) {
    val look = LocalLook.current
    val total = w.total
    var range by remember { mutableIntStateOf((w.index - 1) / 30) }
    LaunchedEffect(w.index) { range = (w.index - 1) / 30 }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label("选集", 48, Modifier.weight(1f))
        Box(Modifier.size(112.dp).press("关闭") { m.pickerOpen = false }, Alignment.Center) { Glyph(Icons.CLOSE, 52.dp, Color.White, stroke = 2.2f) }
    }
    LazyRow(Modifier.fillMaxWidth(), rememberLazyListState((range - 1).coerceAtLeast(0)), horizontalArrangement = Arrangement.spacedBy(44.dp)) {
        items((total + 29) / 30) { i -> TextTab("${i * 30 + 1}–${minOf(total, i * 30 + 30)}", i == range) { range = i } }
    }
    AnimatedContent(range, label = "range", transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(90)) }) { r ->
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items((r * 30 + 1..minOf(total, r * 30 + 30)).toList(), key = { it }) { n ->
                PillButton("$n", Modifier.fillMaxWidth().height(112.dp), if (n == w.index) look.accent else look.surf2, Color.White, 38, RoundedCornerShape(R.small)) { m.playEpisode(n) }
            }
        }
    }
}
