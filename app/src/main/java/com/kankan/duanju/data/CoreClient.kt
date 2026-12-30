package com.kankan.duanju.data

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.Log
import dev.margbug.mydouyin.core.HgBridge
import dev.margbug.mydouyin.core.RustCoreBridge
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CoreException(message: String, val needsLogin: Boolean = false) : IOException(message)

/** 车机设了系统代理时，发给本进程核心的请求也不能走代理。 */
private object LoopbackDirect : ProxySelector() {
    override fun select(uri: URI): List<Proxy> =
        if (uri.host == "127.0.0.1") listOf(Proxy.NO_PROXY) else getDefault()?.select(uri) ?: listOf(Proxy.NO_PROXY)

    override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) { getDefault()?.connectFailed(uri, address, e) }
}

/** 外网地址万一给的是 http，一律改成 https；只有本机核心走明文。 */
private val HttpsOnly = Interceptor { chain ->
    val r = chain.request()
    chain.proceed(if (r.isHttps || r.url.host == "127.0.0.1") r else r.newBuilder().url(r.url.newBuilder().scheme("https").build()).build())
}

/**
 * 内嵌核心的客户端。抖音接口和签名在 Rust 里，红果在 Go 里，两者都在本进程内
 * 监听回环地址；这里只负责启动它们和发请求。
 */
class CoreClient(context: Context, scope: CoroutineScope) {
    @Serializable
    private data class Started(val port: Int = 0, val token: String = "", val error: String? = null)

    private class Endpoint(val base: String, val token: String)

    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** 外网下载（视频、封面）共用一个连接池。 */
    val http: OkHttpClient = OkHttpClient.Builder()
        .proxySelector(LoopbackDirect)
        .addInterceptor(HttpsOnly)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val local = http.newBuilder().readTimeout(40, TimeUnit.SECONDS).build()

    private val endpoint: Deferred<Endpoint> = scope.async(Dispatchers.IO) {
        val files = context.filesDir.absolutePath
        val cache = context.cacheDir.absolutePath
        // 红果桥接起不来时抖音仍可用，所以它的失败不往外抛。
        val hg = runCatching { json.decodeFromString<Started>(HgBridge.nativeStart(realPath(context.filesDir), realPath(context.cacheDir))) }
            .getOrElse { Started(error = it.toString()) }
            .also { if (it.error != null) Log.w("Yinguo", "红果核心没有启动：${it.error}") }
            .takeIf { it.error == null } ?: Started()
        val core = json.decodeFromString<Started>(RustCoreBridge.nativeStart(files, cache, hg.port, hg.token))
        if (core.error != null || core.port <= 0) throw CoreException(core.error ?: "播放核心没有启动")
        Endpoint("http://127.0.0.1:${core.port}", core.token)
    }

    private suspend inline fun <reified T> request(path: String, body: String? = null): T {
        val ep = endpoint.await()
        val req = Request.Builder().url(ep.base + path).header("X-Core-Token", ep.token)
            .apply { if (body != null) post(body.toRequestBody(JSON_TYPE)) }.build()
        return withContext(Dispatchers.IO) {
            local.newCall(req).await().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { json.decodeFromString<ApiError>(raw).error }.getOrNull().orEmpty()
                    // 2483 / 8 是抖音要求登录的状态码。
                    val login = resp.code == 401 || msg.endsWith("status 2483") || msg.endsWith("status 8")
                    throw CoreException(msg.ifBlank { "请求失败（${resp.code}）" }, login)
                }
                json.decodeFromString<T>(raw)
            }
        }
    }

    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
    private fun q(v: String) = json.encodeToString(v)

    // 红果
    suspend fun discover(cursor: String): DramaPage = request("/api/hg/discover?cursor=${enc(cursor)}")
    suspend fun dramasByGenre(genre: String, cursor: String): DramaPage = request("/api/hg/filter?genre=$genre&cursor=${enc(cursor)}")
    suspend fun searchDramas(word: String): DramaPage = request("/api/hg/search?q=${enc(word)}")
    suspend fun episodes(dramaId: String, cursor: String): EpisodePage = request("/api/hg/episodes?id=${enc(dramaId)}&cursor=${enc(cursor)}")
    suspend fun playEpisode(episodeId: String): PlayRoute = request("/api/hg/play", """{"episodeId":${q(episodeId)}}""")
    suspend fun releaseRoute(routeId: String) { runCatching { request<Map<String, Boolean>>("/api/stream/release", """{"routeId":${q(routeId)}}""") } }
    suspend fun dramaBullets(dramaId: String, episodeId: String, cursor: String): BulletPage =
        request("/api/hg/danmaku?seriesId=${enc(dramaId)}&episodeId=${enc(episodeId)}&startMs=0&cursor=${enc(cursor)}")
    suspend fun hgAccount(): HgAccount = request("/api/hg/auth/status")
    suspend fun hgQr(): HgQr = request("/api/hg/auth/qr", "{}")
    suspend fun hgQrPoll(id: String): HgQrPoll = request("/api/hg/auth/poll?id=${enc(id)}")
    suspend fun hgLogout(): HgAccount = request("/api/hg/auth/logout", "{}")
    suspend fun hgFavorites(): DramaPage = request("/api/hg/favorites")
    suspend fun hgSetFavorite(id: String, add: Boolean): DramaPage = request("/api/hg/favorites", """{"seriesId":${q(id)},"add":$add}""")

    // 抖音
    suspend fun feed(): VideoPage = request("/api/dy/feed")
    suspend fun following(cursor: String): VideoPage = request("/api/dy/social?section=following&cursor=${cursor.ifBlank { "0" }}")
    suspend fun collected(userId: String, cursor: String): VideoPage =
        request("/api/dy/user/posts?sec_uid=${enc(userId)}&own=true&section=collected&cursor=${enc(cursor)}")
    suspend fun hotWords(): HotWords = request("/api/dy/hot")
    suspend fun searchVideos(word: String): VideoSearch = request("/api/dy/search?q=${enc(word)}&cursor=0")
    suspend fun video(id: String): Video = request<VideoOne>("/api/dy/video?id=${enc(id)}").video
    suspend fun videoBullets(id: String, durationMs: Long): BulletPage = request("/api/dy/danmaku?id=${enc(id)}&durationMs=$durationMs")
    suspend fun dySelf(): DySelf = request("/api/dy/self")
    suspend fun dySaveCookies(cookies: String): DySelf = request("/api/dy/cookies", """{"cookieString":${q(cookies)}}""")
    suspend fun dyLogout(): DySelf = request("/api/dy/logout", "{}")

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        const val DOUYIN_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        const val DOUYIN_REFERER = "https://www.douyin.com/"
    }
}

/**
 * 目录在磁盘上的真实位置。跑跑桌面的容器靠拦 libc 改写路径，Go 直接发系统调用拦不到，
 * 拿应用眼里的路径去写会被拒绝；从已打开的文件反查就是真路径。平时两者指向同一处。
 */
private fun realPath(dir: File): String = runCatching {
    dir.mkdirs()
    val probe = File(dir, ".path")
    FileOutputStream(probe).use { out ->
        ParcelFileDescriptor.dup(out.fd).use { Os.readlink("/proc/self/fd/${it.fd}") }
    }.also { probe.delete() }.removeSuffix("/.path")
}.getOrDefault(dir.absolutePath)

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = cont.resume(response) { response.close() }
    })
}
