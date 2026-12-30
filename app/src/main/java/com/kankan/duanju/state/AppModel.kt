package com.kankan.duanju.state

import android.app.Application
import android.net.ConnectivityManager
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kankan.duanju.App
import com.kankan.duanju.data.Bullet
import com.kankan.duanju.data.CoreException
import com.kankan.duanju.data.Drama
import com.kankan.duanju.data.DyUser
import com.kankan.duanju.data.DouyinWeb
import com.kankan.duanju.data.Episode
import com.kankan.duanju.data.HgAccount
import com.kankan.duanju.data.HotWord
import com.kankan.duanju.data.Settings
import com.kankan.duanju.data.StreamPicker
import com.kankan.duanju.data.Video
import com.kankan.duanju.data.Watched
import com.kankan.duanju.player.Deck
import com.kankan.duanju.player.PlayItem
import com.kankan.duanju.player.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

enum class Screen { Home, Hongguo, Douyin, Follow, Search, Mine, Player }

/** 正在看的剧。[origin] 是从哪张卡点进来的，封面从那里飞过来。 */
@Stable
class Watching(val drama: Drama, val origin: String, val from: Screen) {
    var episodes by mutableStateOf<List<Episode>>(emptyList())
    var index by mutableIntStateOf(1)
    var error by mutableStateOf<String?>(null)
    val episode: Episode? get() = episodes.getOrNull(index - 1)
    /** 上一集的画面比例；同一部剧各集一样，下一集没解出来前先按它摆。 */
    var ratio by mutableFloatStateOf(9f / 16)
    /** 剧集分页取，先到先播；全部到齐前以列表页给的集数为准。 */
    var complete by mutableStateOf(false)
    val total: Int get() = if (complete) episodes.size else maxOf(episodes.size, drama.episodeCount)
}

class AppModel(app: Application) : AndroidViewModel(app) {
    private val core = (app as App).core
    val library = (app as App).library
    private val scope = viewModelScope
    val deck = Deck(app, core.http, scope)

    var screen by mutableStateOf(Screen.Home); private set
    var watching by mutableStateOf<Watching?>(null); private set
    var notice by mutableStateOf<String?>(null); private set
    private var noticeJob: Job? = null

    // 红果
    val hgTabs = listOf("推荐", "真人剧", "漫剧")
    var hgTab by mutableIntStateOf(0)
    val dramaFeeds: List<Feed<Drama>> = listOf(
        // 推荐接口往后翻给的几乎都是重复的，第一页之后接着给片库里的。
        Feed(scope, Drama::id, library.data.lastDramas) { c ->
            if (c.isEmpty()) Page(core.discover("").items, "all:", true)
            else core.dramasByGenre("short_play", c.removePrefix("all:")).let { Page(it.items, "all:" + it.cursor, it.hasMore) }
        },
        Feed(scope, Drama::id) { c -> core.dramasByGenre("short_play", c).let { Page(it.items, it.cursor, it.hasMore) } },
        Feed(scope, Drama::id) { c -> core.dramasByGenre("comic_series", c).let { Page(it.items, it.cursor, it.hasMore) } },
    )
    val gridStates = HashMap<Int, androidx.compose.foundation.lazy.grid.LazyGridState>()
    /** 已经做过进场动画的分类。 */
    val risen = HashSet<Int>()
    val recommended get() = dramaFeeds[0]

    // 抖音
    val dyTabs = listOf("推荐", "关注", "热榜", "收藏")
    /** -1 表示正在看搜索结果。 */
    var dyTab by mutableIntStateOf(0); private set
    var hotWords by mutableStateOf<List<HotWord>>(emptyList()); private set
    private val dyFeed = Feed(scope, Video::id, library.data.lastVideos) { core.feed().let { Page(it.items.filter(Video::playable), "", true) } }
    private val followFeed = Feed(scope, Video::id) { c -> core.following(c).let { Page(it.items.filter(Video::playable), it.cursor, it.hasMore) } }
    private var customFeed by mutableStateOf<Feed<Video>?>(null)
    private var savedFeed by mutableStateOf(newSavedFeed())
    val videoFeed: Feed<Video>?
        get() = when (dyTab) { 0 -> dyFeed; 1 -> followFeed; 3 -> savedFeed; else -> customFeed }
    val recommendedVideos get() = dyFeed

    // 账号
    var hgAccount by mutableStateOf(HgAccount()); private set
    var dyUser by mutableStateOf<DyUser?>(null); private set
    var dyLoginOpen by mutableStateOf(false)

    // 弹幕
    var bullets by mutableStateOf<List<Bullet>>(emptyList()); private set

    // 搜索
    var query by mutableStateOf("")
    var foundDramas by mutableStateOf<List<Drama>?>(null); private set
    var foundVideos by mutableStateOf<List<Video>?>(null); private set
    var videoSearchHint by mutableStateOf<String?>(null); private set
    var searching by mutableStateOf(false); private set
    private var searchJob: Job? = null
    private var openJob: Job? = null

    init {
        deck.evenLoudness = library.data.settings.evenLoudness
        deck.onEnded = { if (screen == Screen.Player && library.data.settings.autoNext) stepEpisode(1) }
        deck.onNext = { step(1) }
        deck.onPrevious = { step(-1) }
        deck.onProgress = ::saveProgress
        recommended.ensure()
        dyFeed.ensure()
        // 首页内容留一份，下次打开先显示上次的，不用对着空白等网络。
        scope.launch {
            snapshotFlow { recommended.newest.take(12) to dyFeed.newest.take(6) }
                .collect { (d, v) ->
                    if (d.isNotEmpty() && d != library.data.lastDramas) library.update { it.copy(lastDramas = d) }
                    if (v.isNotEmpty() && v != library.data.lastVideos) library.update { it.copy(lastVideos = v) }
                }
        }
        // 正在放的出了首帧，才去备下一条，不和它抢带宽。
        scope.launch {
            snapshotFlow { deck.active?.takeIf { it.firstFrame }?.key }.collect { if (it != null) nextItem()?.let(deck::preload) }
        }
        scope.launch {
            snapshotFlow { deck.active?.key.takeIf { library.data.settings.danmaku } to (screen == Screen.Player) }.collectLatest { (key, drama) ->
                bullets = emptyList()
                if (key != null) quietly { if (drama) loadDramaBullets() else loadVideoBullets() }
            }
        }
        scope.launch { quietly { hgAccount = core.hgAccount() } }
        scope.launch { quietly { dyUser = core.dySelf().takeIf { it.loggedIn }?.user } }
    }

    private suspend fun quietly(block: suspend () -> Unit) = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { }

    fun say(text: String) {
        notice = text
        noticeJob?.cancel()
        noticeJob = scope.launch { delay(2600); notice = null }
    }

    // ---- 播放时的浮层 ----

    var hud by mutableStateOf(true)
    var hudHold by mutableStateOf(false)
    var pickerOpen by mutableStateOf(false)
    /** 每碰一次浮层上的按钮就加一，重新计时。 */
    var hudAt by mutableIntStateOf(0); private set

    fun poke() { hudAt++ }
    fun toggleHud() { hud = !hud; poke() }

    // ---- 导航 ----

    /** 窗口是不是竖的（1/3 分区）。竖的没有单独的首页，直接进抖音推荐流。 */
    var phone by mutableStateOf(false); private set

    fun layout(phone: Boolean) {
        this.phone = phone
        if (phone && screen == Screen.Home) go(Screen.Home)
    }

    fun go(target: Screen) {
        val to = if (phone && target == Screen.Home) Screen.Douyin else target
        if (to == screen) return
        pickerOpen = false
        hud = true
        poke()
        if (screen == Screen.Player || screen == Screen.Douyin) deck.stop()
        when (to) {
            Screen.Hongguo -> openHgTab(hgTab)
            Screen.Douyin -> videoFeed?.ensure()
            Screen.Follow -> if (hgAccount.loggedIn) scope.launch { syncFavorites() }
            else -> Unit
        }
        screen = to
    }

    /** 返回是否由界面内消化；首页再返回就退出。 */
    fun back(): Boolean = when {
        dyLoginOpen -> { dyLoginOpen = false; true }
        pickerOpen -> { pickerOpen = false; true }
        screen == Screen.Player -> { go(watching?.from ?: Screen.Hongguo); true }
        screen != (if (phone) Screen.Douyin else Screen.Home) -> { go(Screen.Home); true }
        else -> false
    }

    fun step(delta: Int) {
        if (screen == Screen.Player) stepEpisode(delta) else if (screen == Screen.Douyin) videoStep(delta)
    }

    // ---- 红果 ----

    fun openHgTab(i: Int) {
        hgTab = i
        dramaFeeds[i].ensure()
    }

    private suspend fun syncFavorites() = quietly {
        val cloud = core.hgFavorites().items
        library.update { d -> d.copy(follows = (cloud + d.follows).distinctBy { it.id }) }
    }

    fun openDrama(drama: Drama, origin: String) {
        val w = Watching(drama, origin, if (screen == Screen.Player) Screen.Hongguo else screen)
        val seen = library.watchedOf(drama.id)
        w.index = seen?.episode ?: 1
        watching = w
        go(Screen.Player)
        openJob?.cancel()
        openJob = scope.launch {
            try {
                var cursor = ""
                var started = false
                while (true) {
                    val page = core.episodes(drama.id, cursor)
                    w.episodes = (w.episodes + page.items).distinctBy { it.id }
                    w.complete = !page.hasMore || page.items.isEmpty()
                    if (w.complete && w.episodes.isEmpty()) { w.error = "这部剧还没有可以看的集数"; return@launch }
                    if (!started && (w.index <= w.episodes.size || w.complete)) {
                        started = true
                        playEpisode(w.index.coerceIn(1, w.episodes.size), seen?.posMs ?: 0)
                    }
                    if (w.complete) break
                    cursor = page.cursor
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (w.episodes.isEmpty()) w.error = "剧集没有加载出来，检查一下网络" else say("后面的剧集没有加载全，返回重进一次")
            }
        }
    }

    fun retryDrama() { watching?.let { w -> deck.stop(); openDrama(w.drama, w.origin) } }

    fun playEpisode(n: Int, startMs: Long = 0) {
        val w = watching ?: return
        if (screen != Screen.Player || n !in 1..w.total) return
        if (n > w.episodes.size) { say("第 $n 集还在加载，稍等一下"); return }
        w.index = n
        deck.play(episodeItem(w, n, startMs) ?: return)
    }

    fun stepEpisode(delta: Int) {
        val w = watching ?: return
        val n = w.index + delta
        if (n < 1) say("已经是第一集") else if (n > w.total) say("已经是最后一集") else playEpisode(n)
    }

    private fun episodeItem(w: Watching, n: Int, startMs: Long = 0): PlayItem? {
        val ep = w.episodes.getOrNull(n - 1) ?: return null
        return PlayItem("hg:${ep.id}", w.drama.title, "第 $n 集", startMs) {
            val route = core.playEpisode(ep.id)
            Source(listOf(route.proxyUrl), release = { scope.launch { core.releaseRoute(route.routeId) } })
        }
    }

    private fun saveProgress(key: String, posMs: Long, durationMs: Long) {
        if (!key.startsWith("hg:")) return
        val w = watching ?: return
        val n = w.episodes.indexOfFirst { "hg:${it.id}" == key } + 1
        // 换集时旧的那集也会回报一次，只认当前这集，免得把进度写回去。
        if (n != w.index) return
        val done = durationMs > 0 && posMs > durationMs - 3_000
        val (ep, pos) = if (done && n < w.episodes.size) n + 1 to 0L else n to if (done) 0L else posMs
        val drama = w.drama.copy(episodeCount = w.total)
        library.remember(Watched(drama, ep, w.episodes[ep - 1].coverUrl, pos, System.currentTimeMillis()))
    }

    fun toggleFollow(drama: Drama) {
        val on = !library.follows(drama.id)
        library.setFollow(drama, on)
        if (hgAccount.loggedIn) scope.launch {
            try { core.hgSetFavorite(drama.id, on) } catch (e: CancellationException) { throw e } catch (_: Exception) { say("已记在车机上，红果账号那边没有同步成功") }
        }
    }

    // ---- 抖音 ----

    private fun newSavedFeed() = Feed(scope, Video::id, library.data.saved) { c ->
        val local = if (c.isEmpty()) library.data.saved else emptyList()
        val user = dyUser
        if (user == null) Page(local, "", false)
        else core.collected(user.id, c).let { Page(local + it.items.filter(Video::playable), it.cursor, it.hasMore) }
    }

    fun openDyTab(i: Int) {
        if (i == dyTab) return
        deck.stop()
        if (i == 3) savedFeed = newSavedFeed()
        dyTab = i
        if (i == 2) scope.launch { quietly { hotWords = core.hotWords().items } }
        videoFeed?.ensure()
    }

    /** 从首页点进来：就在推荐流里，从这一条开始。 */
    fun openRecommended(video: Video) {
        if (screen == Screen.Douyin) deck.stop()
        dyTab = 0
        dyFeed.index = dyFeed.items.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
        go(Screen.Douyin)
    }

    fun openVideos(list: List<Video>, at: Int) {
        customFeed = Feed(scope, Video::id, list) { Page(list, "", false) }.also { it.index = at }
        dyTab = -1
        go(Screen.Douyin)
    }

    fun openHotWord(word: String) {
        scope.launch {
            try {
                val found = core.searchVideos(word).items.filter(Video::playable)
                if (found.isEmpty()) say("“$word”没有找到视频") else if (screen == Screen.Douyin) openVideos(found, 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(if ((e as? CoreException)?.needsLogin == true) "热榜视频要登录抖音才能看，在“我的”里登录" else "没有加载出来，检查一下网络")
            }
        }
    }

    /** 翻页由界面的滑动驱动，按钮和方向盘通过它请求滑动。 */
    var videoStep: (Int) -> Unit = {}

    fun showVideo(feed: Feed<Video>, i: Int) {
        if (screen != Screen.Douyin || feed !== videoFeed) return
        val v = feed.items.getOrNull(i) ?: return
        feed.index = i
        deck.play(videoItem(v))
        if (i >= feed.items.size - 4) feed.more()
    }

    /** 上次存下的和收藏里的视频，地址可能已失效，失败时按编号重新取一次（游客会被抖音拒绝，登录后才行）。 */
    private fun videoItem(v: Video) = PlayItem(
        "dy:${v.id}", v.desc, "@${v.author}", loop = true,
        renew = { Source(StreamPicker.candidates(core.video(v.id), saveData()), cacheKey = v.id) },
    ) { Source(StreamPicker.candidates(v, saveData()), cacheKey = v.id) }

    private fun saveData(): Boolean =
        library.data.settings.saveData && getApplication<App>().getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    private fun nextItem(): PlayItem? = when (screen) {
        Screen.Player -> watching?.let { episodeItem(it, it.index + 1) }
        Screen.Douyin -> videoFeed?.let { f -> f.items.getOrNull(f.index + 1)?.let(::videoItem) }
        else -> null
    }

    fun toggleLike(v: Video) {
        val on = v.id !in library.data.liked
        library.setLiked(v.id, on)
        pushToDouyin(v, DouyinWeb.Action.Like, on) { library.setLiked(v.id, !on) }
    }

    fun toggleSave(v: Video) {
        val on = library.data.saved.none { it.id == v.id }
        library.setSaved(v, on)
        pushToDouyin(v, DouyinWeb.Action.Collect, on) { library.setSaved(v, !on) }
    }

    /** 登录了才同步到抖音账号；没成功就把按钮退回去。 */
    private fun pushToDouyin(v: Video, action: DouyinWeb.Action, on: Boolean, undo: () -> Unit) {
        if (dyUser == null) return
        scope.launch {
            try {
                DouyinWeb.engage(getApplication(), v.id, action, on)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                undo()
                say(e.message ?: "抖音没有确认，稍后再试")
            }
        }
    }

    // ---- 弹幕 ----

    private suspend fun loadDramaBullets() {
        val w = watching ?: return
        val ep = w.episode ?: return
        var cursor = ""
        repeat(8) {
            val page = core.dramaBullets(w.drama.id, ep.id, cursor)
            if (page.items.isNotEmpty()) bullets = (bullets + page.items).sortedBy { it.atMs }
            if (!page.hasMore || page.cursor == cursor) return
            cursor = page.cursor
        }
    }

    private suspend fun loadVideoBullets() {
        val v = videoFeed?.let { it.items.getOrNull(it.index) } ?: return
        bullets = core.videoBullets(v.id, v.durationMs).items.sortedBy { it.atMs }
    }

    // ---- 搜索 ----

    fun type(text: String) {
        query = text
        searchJob?.cancel()
        if (text.isBlank()) { foundDramas = null; foundVideos = null; videoSearchHint = null; searching = false; return }
        searchJob = scope.launch { delay(600); search(text.trim()) }
    }

    fun submit(text: String = query) {
        val word = text.trim()
        if (word.isEmpty()) return
        query = word
        library.addRecent(word)
        searchJob?.cancel()
        searchJob = scope.launch { search(word) }
    }

    private suspend fun search(word: String) {
        searching = true
        val job = scope.launch {
            launch {
                foundDramas = try { core.searchDramas(word).items } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            }
            launch {
                try {
                    foundVideos = core.searchVideos(word).items.filter(Video::playable)
                    videoSearchHint = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    foundVideos = emptyList()
                    videoSearchHint = if ((e as? CoreException)?.needsLogin == true) "搜抖音视频要先登录抖音" else "视频没有搜出来，检查一下网络"
                }
            }
        }
        try { job.join() } finally { job.cancel() }
        searching = false
    }

    // ---- 账号与设置 ----

    suspend fun hgQr() = core.hgQr()
    suspend fun hgQrPoll(id: String) = core.hgQrPoll(id)

    fun hgLoggedIn(a: HgAccount) {
        hgAccount = a
        say("红果已登录")
        scope.launch { syncFavorites() }
    }

    fun hgLogout() { scope.launch { quietly { hgAccount = core.hgLogout() } } }

    /** 登录页拿到会话后核对一次账号；返回是否真的登录了。 */
    suspend fun dySync(cookies: String): Boolean {
        val self = core.dySaveCookies(cookies)
        val user = self.user?.takeIf { self.loggedIn } ?: return false
        dyUser = user
        dyLoginOpen = false
        followFeed.refresh()
        say("抖音已登录")
        return true
    }

    fun dyLogout() {
        scope.launch {
            quietly { core.dyLogout(); DouyinWeb.clearSession(); dyUser = null; followFeed.items.clear(); followFeed.refresh() }
        }
    }

    fun change(s: Settings) {
        library.setSettings(s)
        deck.evenLoudness = s.evenLoudness
    }

    fun onStart() = deck.onHostStart()
    fun onStop() { deck.onHostStop(); library.flush() }

    override fun onCleared() { deck.release() }
}
