package com.kankan.duanju.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kankan.duanju.state.AppModel

/** 大屏首页：正在追的剧占满背景，下面一排推荐。手机版式的首页就是抖音推荐流，不走这里。 */
@Composable
fun HomePage(m: AppModel) {
    val f = LocalFrame.current
    val look = LocalLook.current
    val seen = m.library.current
    val drama = seen?.drama ?: m.recommended.items.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        if (drama != null) Cover(drama.coverUrl, Modifier.align(Alignment.CenterEnd).width((f.w * 0.585f).dp).fillMaxHeight().flying("hero"), look.bg, align = Alignment.TopCenter)
        Box(Modifier.fillMaxSize().drawWithCache {
            val side = Brush.horizontalGradient(0.41f to look.bg, 0.76f to look.bg.copy(alpha = 0f), startX = 0f, endX = size.width)
            val foot = Brush.verticalGradient(0.42f to look.bg.copy(alpha = 0f), 0.70f to look.bg, startY = 0f, endY = size.height)
            onDrawBehind { drawRect(side); drawRect(foot) }
        })
        Column(Modifier.fillMaxSize().padding(top = f.head + 56.dp)) {
            Column(Modifier.weight(1f).padding(start = f.side).widthIn(max = (f.w * 0.52f).dp)) {
                Label(drama?.title ?: "正在加载", if ((drama?.title?.length ?: 0) > 12) 80 else 104, weight = FontWeight.Black, line = 1.18f, maxLines = 2, balance = true)
                Label(
                    if (seen != null) "看到第 ${seen.episode} 集 · 全 ${seen.drama.episodeCount} 集" else drama?.let { "全 ${it.episodeCount} 集" }.orEmpty(),
                    38, Modifier.padding(top = 24.dp, bottom = 40.dp), Color(0xB8FFFFFF), FontWeight.Medium,
                )
                if (drama != null) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    Big(Icons.PLAY, if (seen != null) "继续播放" else "开始播放", true) { m.openDrama(drama, "hero") }
                    Big(Icons.LIST, "选集", false) { m.openDrama(drama, "hero"); m.pickerOpen = true }
                }
            }
            Label("大家在看", 40, Modifier.padding(start = f.side, bottom = 28.dp))
            val row = rememberLazyListState()
            val items = m.recommended.items
            NearEnd(m.recommended) { (row.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= items.size - 6 }
            Box(Modifier.fillMaxWidth().height(540.dp)) {
                if (items.isEmpty()) {
                    val e = m.recommended.error
                    if (e != null) Hint(e, action = "重试", onAction = m.recommended::refresh) else Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner(look.sub) }
                }
                val first = remember { m.risen.add(-1) }
                LazyRow(Modifier.fillMaxSize(), row, contentPadding = PaddingValues(horizontal = f.side), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    itemsIndexed(items, key = { _, d -> d.id }) { i, d ->
                        Poster(d, "home-${d.id}", Modifier.width(268.dp).then(if (first && i < 10) Modifier.rise(i) else Modifier)) { m.openDrama(d, "home-${d.id}") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Big(icon: String, text: String, main: Boolean, onClick: () -> Unit) {
    val ink = if (main) Color(0xFF111218) else Color.White
    Row(
        Modifier.height(120.dp).press(text, onClick).clip(RoundedCornerShape(R.pill)).background(if (main) Color.White else Color(0x2EFFFFFF)).padding(horizontal = 52.dp),
        Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
    ) {
        Glyph(icon, 46.dp, ink, stroke = if (main) 0f else 2.2f)
        Label(text, 38, color = ink)
    }
}
