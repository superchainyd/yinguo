package com.kankan.duanju.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kankan.duanju.data.Drama
import com.kankan.duanju.state.AppModel
import com.kankan.duanju.state.Feed

@Composable
fun HongguoPage(m: AppModel) {
    val f = LocalFrame.current
    val tab = m.hgTab
    val feed = m.dramaFeeds[tab]
    Column(Modifier.fillMaxSize().padding(top = f.head)) {
        Row(Modifier.padding(start = f.side + 8.dp, top = if (f.phone) 20.dp else 0.dp, bottom = 16.dp), Arrangement.spacedBy(52.dp)) {
            m.hgTabs.forEachIndexed { i, t -> TextTab(t, i == tab) { m.openHgTab(i) } }
        }
        when {
            feed.items.isNotEmpty() -> Wall(m, tab, feed.items, feed)
            feed.error != null -> Hint(feed.error!!, action = "重试", onAction = feed::refresh)
            else -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(LocalLook.current.sub) }
        }
    }
}

@Composable
fun FollowPage(m: AppModel) {
    val f = LocalFrame.current
    val items = m.library.data.follows
    Column(Modifier.fillMaxSize().padding(top = f.head)) {
        if (f.phone) Label("追剧", 44, Modifier.padding(start = 36.dp, top = 40.dp, bottom = 28.dp))
        if (items.isEmpty()) Hint("还没有追剧。播放时点“追剧”，就会出现在这里。") else Wall(m, 3, items, null)
    }
}

/** 快滑到底就取下一页；正在取的时候先等着，同一长度只取一次，免得接口给不出新的时反复请求。 */
@Composable
fun NearEnd(feed: Feed<Drama>, near: () -> Boolean) {
    LaunchedEffect(feed) {
        var asked = -1
        snapshotFlow { if (!feed.loading && near()) feed.items.size else -1 }.collect { if (it >= 0 && it != asked) { asked = it; feed.more() } }
    }
}

@Composable
private fun Wall(m: AppModel, tab: Int, items: List<Drama>, feed: Feed<Drama>?) {
    val f = LocalFrame.current
    val cols = if (f.phone) 2 else ((f.w - 128) / 300).toInt().coerceAtLeast(4)
    // 每个分类各记各的滚动位置，从播放页回来还在原处。
    val state = m.gridStates.getOrPut(tab) { LazyGridState() }
    if (feed != null) NearEnd(feed) { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - cols * 2 }
    val first = remember(tab) { state.firstVisibleItemIndex == 0 && m.risen.add(tab) }
    LazyVerticalGrid(
        GridCells.Fixed(cols), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = f.side, end = f.side, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(if (f.phone) 24.dp else 32.dp), verticalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        itemsIndexed(items, key = { _, d -> d.id }, contentType = { _, _ -> 0 }) { i, d ->
            val origin = "hg-$tab-${d.id}"
            Poster(d, origin, if (first && i < 16) Modifier.rise(i) else Modifier) { m.openDrama(d, origin) }
        }
    }
}

/** 封面加剧名、集数；封面点开后直接飞成播放画面。 */
@Composable
fun Poster(d: Drama, origin: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.press(d.title, onClick)) {
        Cover(d.coverUrl, Modifier.fillMaxWidth().aspectRatio(0.7f).flying(origin).clip(RoundedCornerShape(20.dp)))
        Label(d.title, 32, Modifier.padding(top = 14.dp).height(46.dp))
        Label(if (d.episodeCount > 0) "全 ${d.episodeCount} 集" else d.category, 26, color = LocalLook.current.sub, weight = FontWeight.Medium)
    }
}
