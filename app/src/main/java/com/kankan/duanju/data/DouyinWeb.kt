package com.kankan.duanju.data

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 点赞、收藏没有可用的直连接口，借官方网页自己的按钮完成（做法来自 MyDouyin-Android-Tablet）。
 * 官方按钮状态变了才算成功；遇到验证码不代为处理，直接告诉用户。
 */
object DouyinWeb {
    enum class Action(val label: String, val target: String, val on: String, val off: String) {
        Like("点赞", "video-player-digg", "video-player-is-digged", "video-player-no-digged"),
        Collect("收藏", "video-player-collect", "video-player-is-collected", "video-player-no-collect"),
    }

    const val LOGIN_URL = "https://www.douyin.com/user/self"
    private val turn = Mutex()

    fun cookies(): String = CookieManager.getInstance().getCookie(LOGIN_URL).orEmpty()

    fun hasSession(): Boolean = cookies().split(';').any {
        it.substringBefore('=').trim() in setOf("sessionid", "sessionid_ss") && it.substringAfter('=', "").isNotBlank()
    }

    fun clearSession() = CookieManager.getInstance().run { removeAllCookies(null); flush() }

    fun allowed(host: String): Boolean =
        host == "douyin.com" || host.endsWith(".douyin.com") || host == "sso.bytedance.com" || host == "passport.bytedance.com"

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(view: WebView) = view.settings.run {
        javaScriptEnabled = true
        domStorageEnabled = true
        userAgentString = CoreClient.DOUYIN_UA
        useWideViewPort = true
        loadWithOverviewMode = true
        mediaPlaybackRequiresUserGesture = true
        allowFileAccess = false
        allowContentAccess = false
    }

    suspend fun engage(context: Context, videoId: String, action: Action, on: Boolean) = turn.withLock {
        require(videoId.isNotEmpty() && videoId.all(Char::isDigit))
        withContext(Dispatchers.Main) {
            val view = WebView(context)
            try {
                configure(view)
                view.layout(0, 0, 1280, 720)
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                        r.isForMainFrame && (r.url.scheme != "https" || !allowed(r.url.host.orEmpty()))
                }
                view.loadUrl("https://www.douyin.com/video/$videoId")
                val ok = withTimeoutOrNull(30_000) { press(view, videoId, action, on) }
                if (ok != true) throw CoreException("抖音没有确认${action.label}，稍后再试")
            } finally {
                view.stopLoading()
                view.destroy()
            }
        }
    }

    private suspend fun press(view: WebView, videoId: String, action: Action, on: Boolean): Boolean {
        var clicked = false
        while (true) {
            when (view.eval(probe(videoId, action))) {
                "\"verify\"" -> throw CoreException("抖音要求验证，打开“我的”里的抖音登录页处理后再试")
                "\"on\"" -> if (on) return true else if (!clicked) { delay(400); view.eval(click(action)); clicked = true }
                "\"off\"" -> if (!on) return true else if (!clicked) { delay(400); view.eval(click(action)); clicked = true }
            }
            delay(200)
        }
    }

    private fun probe(videoId: String, a: Action) = """(() => {
        if ([...document.querySelectorAll('.captcha_verify_container,.vc-captcha-verify-container,#captcha_container,iframe[src*="/verifycenter/captcha/"],.second-verify-mask')]
            .some(e => e.getClientRects().length)) return 'verify';
        if (!location.pathname.startsWith('/video/$videoId')) return '';
        const e = document.querySelectorAll('[data-e2e="${a.target}"]');
        if (e.length !== 1) return '';
        const s = e[0].getAttribute('data-e2e-state');
        return s === '${a.on}' ? 'on' : s === '${a.off}' ? 'off' : '';
    })()"""

    private fun click(a: Action) = """document.querySelector('[data-e2e="${a.target}"]').click()"""

    private suspend fun WebView.eval(js: String): String = suspendCancellableCoroutine { c -> evaluateJavascript(js) { if (c.isActive) c.resume(it ?: "") } }
}
