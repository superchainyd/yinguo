package com.kankan.duanju.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kankan.duanju.state.AppModel
import com.kankan.duanju.state.Screen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchPage(m: AppModel) {
    val f = LocalFrame.current
    val look = LocalLook.current
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = f.formSide, end = f.formSide, top = f.formHead, bottom = 40.dp), Arrangement.spacedBy(28.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            if (f.phone) Label("搜索", 52, weight = FontWeight.Black)
            val shape = RoundedCornerShape(R.pill)
            BasicTextField(
                m.query, m::type, Modifier.weight(1f).height(104.dp).clip(shape).background(look.surf).border(2.dp, look.line, shape).padding(horizontal = 40.dp),
                singleLine = true, textStyle = TextStyle(look.ink, 34.sp, FontWeight.Medium), cursorBrush = SolidColor(look.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { m.submit(); focus.clearFocus() }),
            ) { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (m.query.isEmpty()) Label("剧名或视频关键词", 34, color = look.sub, weight = FontWeight.Medium)
                    field()
                }
            }
        }
        val recents = m.library.data.recents
        if (recents.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Label("最近搜过", 28, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically), look.sub, FontWeight.Medium)
            recents.forEach { w -> PillButton(w, Modifier.height(88.dp), pad = 36.dp) { focus.clearFocus(); m.submit(w) } }
        }
        // 还没输入时先给推荐，不留空页。
        val dramas = (m.foundDramas ?: m.recommended.items).take(if (m.foundDramas == null) 4 else 12)
        val videos = (m.foundVideos ?: m.recommendedVideos.items).take(if (m.foundVideos == null) 4 else 12)
        val waiting = m.searching
        val left: @Composable (Modifier) -> Unit = { mod ->
            Results("红果短剧", look.ink, if (waiting || dramas.isNotEmpty()) null else "没有找到短剧，换个剧名试试。", mod) {
                dramas.forEach { d ->
                    Item(d.coverUrl, d.title, d.meta, Modifier.flying("sr-${d.id}")) { if (m.query.isNotBlank()) m.library.addRecent(m.query.trim()); m.openDrama(d, "sr-${d.id}") }
                }
            }
        }
        val right: @Composable (Modifier) -> Unit = { mod ->
            Results("抖音视频", look.ink, if (waiting || videos.isNotEmpty()) null else m.videoSearchHint ?: "没有找到视频，换个关键词试试。", mod) {
                videos.forEachIndexed { i, v ->
                    Item(v.cover, v.desc.ifBlank { "@${v.author}" }, "") { m.foundVideos?.let { m.openVideos(it, i) } ?: m.openRecommended(v) }
                }
                if (videos.isEmpty() && !waiting && m.videoSearchHint != null && m.dyUser == null) {
                    PillButton("登录抖音", Modifier.height(96.dp), look.accent, Color.White, pad = 48.dp) { m.go(Screen.Mine); m.dyLoginOpen = true }
                }
            }
        }
        if (f.phone) { left(Modifier.fillMaxWidth()); right(Modifier.fillMaxWidth()) }
        else Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) { left(Modifier.weight(1f)); right(Modifier.weight(1f)) }
    }
}

@Composable
private fun Results(title: String, color: Color, empty: String?, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier, Arrangement.spacedBy(16.dp)) {
        Label(title, 36, color = color, weight = FontWeight.Black)
        if (empty != null) Label(empty, 30, color = LocalLook.current.sub, weight = FontWeight.Medium, maxLines = 2)
        content()
    }
}

@Composable
private fun Item(cover: String, title: String, meta: String, thumb: Modifier = Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().height(116.dp).press(onClick = onClick).clip(RoundedCornerShape(R.item)).background(look.surf).padding(start = 16.dp, end = 32.dp),
        Arrangement.spacedBy(24.dp), Alignment.CenterVertically,
    ) {
        Cover(cover, Modifier.size(84.dp).then(thumb).clip(RoundedCornerShape(R.small)))
        Label(title, if (meta.isEmpty()) 32 else 34, Modifier.weight(1f))
        if (meta.isNotEmpty()) Label(meta, 28, color = look.sub, weight = FontWeight.Medium)
    }
}
