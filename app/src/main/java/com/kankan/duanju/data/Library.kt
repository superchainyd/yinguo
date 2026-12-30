package com.kankan.duanju.data

import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 存在车机上的东西：看到哪、追剧、点赞收藏、搜索词、设置，以及首页上次的内容。 */
@Serializable
data class LibraryData(
    val watched: List<Watched> = emptyList(),
    val follows: List<Drama> = emptyList(),
    val liked: Set<String> = emptySet(),
    val saved: List<Video> = emptyList(),
    val recents: List<String> = emptyList(),
    val settings: Settings = Settings(),
    val lastDramas: List<Drama> = emptyList(),
    val lastVideos: List<Video> = emptyList(),
)

/** 状态只在主线程读写；落盘合并到后台，半秒内的连续改动只写一次。 */
class Library(dir: File, private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val file = AtomicFile(File(dir, "library.json"))
    private var pending: Job? = null

    var data by mutableStateOf(load())
        private set

    private fun load(): LibraryData = try {
        if (file.baseFile.exists()) json.decodeFromString(String(file.readFully())) else LibraryData()
    } catch (e: Exception) {
        Log.w("Library", "本地记录读不出来，从空的开始", e)
        LibraryData()
    }

    fun update(change: (LibraryData) -> LibraryData) {
        data = change(data)
        pending?.cancel()
        pending = scope.launch {
            delay(500)
            write(data)
        }
    }

    /** 退到后台时立即落盘，车机熄火可能直接断电。 */
    fun flush() {
        if (pending?.isActive != true) return
        pending?.cancel()
        val snapshot = data
        scope.launch { write(snapshot) }
    }

    private suspend fun write(snapshot: LibraryData) = kotlinx.coroutines.withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
        synchronized(file) {
            val out = file.startWrite()
            try {
                out.write(json.encodeToString(snapshot).toByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                Log.w("Library", "本地记录没有写成", e)
            }
        }
    }

    val current: Watched? get() = data.watched.firstOrNull()

    fun watchedOf(dramaId: String): Watched? = data.watched.firstOrNull { it.drama.id == dramaId }

    fun remember(w: Watched) = update { d ->
        d.copy(watched = (listOf(w) + d.watched.filter { it.drama.id != w.drama.id }).take(100))
    }

    fun follows(dramaId: String) = data.follows.any { it.id == dramaId }

    fun setFollow(drama: Drama, on: Boolean) = update { d ->
        val rest = d.follows.filter { it.id != drama.id }
        d.copy(follows = if (on) listOf(drama) + rest else rest)
    }

    fun setLiked(videoId: String, on: Boolean) = update { d ->
        d.copy(liked = if (on) d.liked + videoId else d.liked - videoId)
    }

    fun setSaved(video: Video, on: Boolean) = update { d ->
        val rest = d.saved.filter { it.id != video.id }
        d.copy(saved = if (on) (listOf(video) + rest).take(300) else rest)
    }

    fun addRecent(word: String) = update { d ->
        d.copy(recents = (listOf(word) + d.recents.filter { it != word }).take(8))
    }

    fun setSettings(s: Settings) = update { it.copy(settings = s) }
}
