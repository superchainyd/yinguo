package com.kankan.duanju.ui

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kankan.duanju.data.DouyinWeb
import com.kankan.duanju.state.AppModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun MinePage(m: AppModel) {
    val f = LocalFrame.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = f.formSide, end = f.formSide, top = f.formHead, bottom = 40.dp), Arrangement.spacedBy(20.dp)) {
        if (f.phone) Label("我的", 52, weight = FontWeight.Black)
        if (f.phone) { Accounts(m, Modifier.fillMaxWidth()); Switches(m, Modifier.fillMaxWidth()) }
        else Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) { Accounts(m, Modifier.weight(1.4f)); Switches(m, Modifier.weight(1f)) }
    }
}

@Composable
private fun Accounts(m: AppModel, modifier: Modifier) {
    val look = LocalLook.current
    Column(modifier, Arrangement.spacedBy(20.dp)) {
        Label("账号", 36)
        val hg = m.hgAccount
        if (hg.loggedIn) Account("红果", look.ink, hg.name.ifBlank { "已登录" }, "追剧会和红果 App 同步", "退出登录", m::hgLogout) { Cover(hg.avatar, Modifier.fillMaxSize()) }
        else HongguoQr(m)
        val dy = m.dyUser
        if (dy != null) Account("抖音", look.ink, dy.name, "关注、收藏、点赞和抖音 App 同步", "退出登录", m::dyLogout) { Cover(dy.avatar, Modifier.fillMaxSize()) }
        else Account("抖音", look.ink, "用手机抖音 App 扫码登录", "不登录也能看推荐，登录后才有关注和搜索", null) {
            Box(Modifier.fillMaxSize().background(look.accent).press { m.dyLoginOpen = true }, Alignment.Center) { Label("打开\n登录页", 34, color = Color.White, maxLines = 2) }
        }
    }
}

@Composable
private fun Account(name: String, color: Color, text: String, note: String, action: String?, onAction: () -> Unit = {}, side: Dp = 216.dp, picture: @Composable () -> Unit) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(R.card)).background(look.surf).padding(28.dp),
        Arrangement.spacedBy(32.dp), Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(R.small)
        Box(Modifier.size(side).clip(shape).background(Color.White).border(2.dp, look.line, shape), Alignment.Center) { picture() }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Label(name, 40, color = color, weight = FontWeight.Black)
            Label(text, 30, weight = FontWeight.Medium, maxLines = 2)
            Label(note, 26, color = look.sub, weight = FontWeight.Medium, maxLines = 2)
            if (action != null) PillButton(action, Modifier.padding(top = 4.dp).height(80.dp), size = 28, pad = 36.dp, onClick = onAction)
        }
    }
}

private fun decode(base64: String): ImageBitmap? = runCatching {
    val raw = Base64.decode(base64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(raw, 0, raw.size).asImageBitmap()
}.getOrNull()

/** 只有停在这一页时才取码和查询扫码结果，离开就停。 */
@Composable
private fun HongguoQr(m: AppModel) {
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var text by remember { mutableStateOf("用手机红果 App 扫码登录") }
    var round by remember { mutableIntStateOf(0) }
    var dead by remember { mutableStateOf(false) }
    LaunchedEffect(round) {
        dead = false
        image = null
        text = "用手机红果 App 扫码登录"
        try {
            val qr = m.hgQr()
            image = decode(qr.image)
            while (true) {
                delay(2_000)
                val r = m.hgQrPoll(qr.id)
                when (r.status) {
                    "scanned" -> text = "已扫码，请在手机上确认"
                    "refreshed" -> image = decode(r.image) ?: image
                    "expired", "cancelled" -> { text = "二维码过期了，点一下换新的"; dead = true; return@LaunchedEffect }
                    "confirmed" -> { r.account?.let(m::hgLoggedIn); return@LaunchedEffect }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            text = "二维码没有取到，点一下重试"
            dead = true
        }
    }
    Account("红果", LocalLook.current.ink, text, "不登录也能看，记录只存在车机上", null, side = 400.dp) { // 隔着座位用手机扫，要够大
        Box(Modifier.fillMaxSize().background(Color.White).press { if (dead) round++ }, Alignment.Center) {
            val img = image
            when {
                img != null -> Image(img, "红果登录二维码", Modifier.fillMaxSize().padding(16.dp).graphicsLayer { alpha = if (dead) 0.15f else 1f }, filterQuality = FilterQuality.None)
                !dead -> Spinner(Color(0xFF8A8C94))
            }
            if (dead) Label("点一下\n换新的", 30, color = Color(0xFF111218), maxLines = 2)
        }
    }
}

@Composable
private fun Switches(m: AppModel, modifier: Modifier) {
    val s = m.library.data.settings
    Column(modifier, Arrangement.spacedBy(20.dp)) {
        Label("播放", 36)
        Switch("自动播放下一集", "红果短剧播完后接着放", s.autoNext) { m.change(s.copy(autoNext = it)) }
        Switch("弹幕", "在画面上方滚动显示", s.danmaku) { m.change(s.copy(danmaku = it)) }
        Switch("移动网络下用标清", "连上 Wi-Fi 后恢复高清", s.saveData) { m.change(s.copy(saveData = it)) }
        Switch("统一音量", "两个平台切换时声音不忽大忽小", s.evenLoudness) { m.change(s.copy(evenLoudness = it)) }
    }
}

@Composable
private fun Switch(label: String, note: String, on: Boolean, flip: (Boolean) -> Unit) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().height(120.dp).press(label) { flip(!on) }.clip(RoundedCornerShape(R.item)).background(look.surf).padding(horizontal = 32.dp),
        Arrangement.spacedBy(24.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Label(label, 32)
            Label(note, 26, color = look.sub, weight = FontWeight.Medium)
        }
        val track by animateColorAsState(if (on) look.accent else look.line, label = "track")
        val knob by animateColorAsState(Color.White, label = "knob")
        val x = animateFloatAsState(if (on) 1f else 0f, softSpring, label = "x")
        Box(Modifier.size(112.dp, 64.dp).clip(RoundedCornerShape(32.dp)).background(track).padding(8.dp)) {
            Box(Modifier.size(48.dp).graphicsLayer { translationX = x.value * 48.dp.toPx() }.clip(CircleShape).background(knob))
        }
    }
}

/** 抖音官方登录页。拿到会话就自动核对并收起，不用再点“完成”。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DouyinLogin(m: AppModel) {
    val look = LocalLook.current
    val f = LocalFrame.current
    var text by remember { mutableStateOf("用手机抖音扫页面里的二维码，登录好会自动返回") }
    LaunchedEffect(Unit) {
        var tried = ""
        while (true) {
            delay(1_500)
            if (!DouyinWeb.hasSession()) continue
            val now = DouyinWeb.cookies()
            if (now == tried) continue
            tried = now
            try {
                text = "正在核对登录…"
                if (m.dySync(now)) return@LaunchedEffect
                text = "抖音还没有确认登录，请在页面里完成"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                text = "网络不通，稍后会自动再试"
                tried = ""
                delay(3_000)
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = f.formSide, vertical = 32.dp), Arrangement.spacedBy(28.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
            PillButton("返回", Modifier.height(88.dp), pad = 36.dp) { m.dyLoginOpen = false }
            Label(text, 30, Modifier.weight(1f), look.sub, FontWeight.Medium, maxLines = 2)
            Label("登录抖音", 44, weight = FontWeight.Black)
        }
        AndroidView(
            { context ->
                val fit = context.assets.open("douyin-login-layout.js").bufferedReader().use { it.readText() }
                WebView(context).apply {
                    DouyinWeb.configure(this)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) = view.evaluateJavascript(fit, null)
                        override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) =
                            r.isForMainFrame && (r.url.scheme != "https" || !DouyinWeb.allowed(r.url.host.orEmpty()))
                    }
                    loadUrl(DouyinWeb.LOGIN_URL)
                }
            },
            Modifier.fillMaxSize().clip(RoundedCornerShape(R.card)),
            onRelease = { it.stopLoading(); it.destroy() },
        )
    }
}
