package com.kankan.duanju.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kankan.duanju.data.Video
import com.kankan.duanju.state.AppModel
import com.kankan.duanju.state.Feed
import com.kankan.duanju.state.Screen
import kotlinx.coroutines.launch

@Composable
fun DouyinPage(m: AppModel, settled: Boolean) {
    val f = LocalFrame.current
    val feed = m.videoFeed
    key(feed) {
        if (feed != null && feed.items.isNotEmpty()) {
            Playing(m, feed, rememberPagerState(feed.index) { feed.items.size }, settled)
        } else Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().padding(top = if (f.phone) 132.dp else f.head)) {
                when {
                    feed == null -> HotList(m)
                    feed.needsLogin -> Hint("登录抖音后，这里会显示你关注的人发的视频", action = "去登录") { m.go(Screen.Mine); m.dyLoginOpen = true }
                    feed.error != null -> Hint(feed.error!!, action = "重试", onAction = feed::refresh)
                    feed.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(LocalLook.current.sub) }
                    else -> Hint(if (m.dyTab == 3) "还没有收藏。看视频时点“收藏”，就会出现在这里。" else "这里还没有视频")
                }
            }
            Tabs(m)
        }
    }
}

@Composable
private fun BoxScope.Tabs(m: AppModel) {
    val phone = LocalFrame.current.phone
    // 手机版式按抖音的习惯居中，关注在推荐左边。
    val order = if (phone) listOf(1, 0, 2, 3) else listOf(0, 1, 2, 3)
    Row(
        Modifier.align(if (phone) Alignment.TopCenter else Alignment.TopEnd).padding(top = if (phone) 20.dp else 40.dp, end = if (phone) 0.dp else 80.dp),
        Arrangement.spacedBy(if (phone) 48.dp else 44.dp),
    ) { order.forEach { i -> TextTab(m.dyTabs[i], i == m.dyTab) { m.poke(); m.openDyTab(i) } } }
}

@Composable
private fun Playing(m: AppModel, feed: Feed<Video>, pager: PagerState, settled: Boolean) {
    val phone = LocalFrame.current.phone
    val scope = rememberCoroutineScope()
    val step = { d: Int ->
        // 连点时从目标页接着算，不会被还没走完的动画吃掉。
        val to = (pager.targetPage + d).coerceIn(0, feed.items.size - 1)
        if (to == pager.targetPage && d < 0) m.say("已经是第一条")
        scope.launch { pager.animateScrollToPage(to, animationSpec = spring(dampingRatio = 0.9f, stiffness = 320f)) }
        Unit
    }
    DisposableEffect(step) { m.videoStep = step; onDispose { m.videoStep = {} } }
    // 滑过一半就换片，不等松手后的回弹走完。
    LaunchedEffect(pager, settled) { if (settled) snapshotFlow { pager.currentPage }.collect { m.showVideo(feed, it) } }

    val video = feed.items.getOrNull(pager.currentPage) ?: return
    val reel = { i: Int ->
        val v = feed.items[i.coerceIn(0, feed.items.size - 1)]
        val slot = m.deck.slotOf("dy:${v.id}")
        Reel(v.id, slot, v.still, slot?.aspect?.takeIf { it > 0 } ?: if (v.width > 0 && v.height > 0) v.width.toFloat() / v.height else 9f / 16)
    }
    Stage(m, pager, settled, null, reel, onTap = { if (phone) m.deck.toggle() else m.toggleHud() }) {
        if (phone) {
            Box(Modifier.matchParentSize().background(phoneShade))
            Tabs(m)
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 72.dp), Arrangement.spacedBy(12.dp)) {
                LikeAct(m, video)
                SaveAct(m, video)
                DanmakuAct(m, size = 76.dp)
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                Words(video, Modifier.padding(start = 36.dp, end = 172.dp), 33)
                Seek(m, slim = true)
            }
        } else Hud(m, settled) {
            Tabs(m)
            Column(Modifier.align(Alignment.BottomStart).padding(start = 80.dp, end = 80.dp, bottom = 48.dp), Arrangement.spacedBy(20.dp)) {
                Words(video, Modifier.widthIn(max = 1300.dp), 36)
                Seek(m)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (LocalFrame.current.tight) 20.dp else 32.dp), Alignment.CenterVertically) {
                    PlayButton(m)
                    Act(Icons.UP, "上一条") { m.poke(); step(-1) }
                    Act(Icons.DOWN, "下一条") { m.poke(); step(1) }
                    LikeAct(m, video)
                    SaveAct(m, video)
                    DanmakuAct(m)
                }
            }
        }
    }
}

@Composable
private fun Words(v: Video, modifier: Modifier, size: Int) {
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Label("@${v.author}", size + 8, shadow = true)
        if (v.desc.isNotBlank()) Label(v.desc, size, weight = FontWeight.Medium, line = 1.45f, maxLines = 2, shadow = true)
    }
}

@Composable
private fun LikeAct(m: AppModel, v: Video) {
    val on = v.id in m.library.data.liked
    Act(Icons.HEART, if (on) "已赞" else "点赞", Modifier.pop(v.id, on), if (on) LocalLook.current.accent else Color.White, if (LocalFrame.current.phone) 76.dp else 64.dp, solid = true) { m.poke(); m.toggleLike(v) }
}

@Composable
private fun SaveAct(m: AppModel, v: Video) {
    val on = m.library.data.saved.any { it.id == v.id }
    Act(Icons.STAR, if (on) "已收藏" else "收藏", Modifier.pop(v.id, on), if (on) Color(0xFFFFC53D) else Color.White, if (LocalFrame.current.phone) 76.dp else 64.dp, solid = true) { m.poke(); m.toggleSave(v) }
}

/** 点亮时弹一下；换到另一条视频时不弹。 */
@Composable
private fun Modifier.pop(id: String, on: Boolean): Modifier {
    val s = remember { Animatable(1f) }
    var last by remember { mutableStateOf(id to on) }
    LaunchedEffect(id, on) {
        val bump = on && last.first == id && !last.second
        last = id to on
        if (bump) { s.snapTo(1.2f); s.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, 500f)) } else s.snapTo(1f)
    }
    return graphicsLayer { scaleX = s.value; scaleY = s.value }
}

@Composable
private fun HotList(m: AppModel) {
    val look = LocalLook.current
    val f = LocalFrame.current
    if (m.hotWords.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(look.sub) }; return }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = f.side), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        itemsIndexed(m.hotWords, key = { i, w -> "$i${w.word}" }) { i, w ->
            Row(
                Modifier.fillMaxWidth().height(128.dp).press { m.openHotWord(w.word) }.clip(RoundedCornerShape(R.item)).background(look.surf).padding(horizontal = 40.dp),
                Arrangement.spacedBy(28.dp), Alignment.CenterVertically,
            ) {
                Label("${i + 1}", 44, Modifier.width(72.dp), if (i < 3) look.accent else look.sub, FontWeight.Black)
                Label(w.word, 38, Modifier.weight(1f))
                if (w.value > 0) Label("${w.value / 10000} 万", 30, color = look.sub, weight = FontWeight.Medium)
            }
        }
    }
}
