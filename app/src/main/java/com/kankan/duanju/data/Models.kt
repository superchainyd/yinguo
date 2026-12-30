package com.kankan.duanju.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** 内嵌核心返回的数据，只声明界面用得到的字段。 */

@Serializable
@Immutable
data class Drama(
    val id: String = "",
    val title: String = "",
    val coverUrl: String = "",
    val category: String = "",
    val episodeCount: Int = 0,
) {
    val meta: String
        get() = listOfNotNull(
            category.takeIf { it.isNotBlank() },
            episodeCount.takeIf { it > 0 }?.let { "$it 集" },
        ).joinToString(" · ")
}

@Serializable
data class DramaPage(val items: List<Drama> = emptyList(), val cursor: String = "", val hasMore: Boolean = false)

@Serializable
@Immutable
data class Episode(val id: String = "", val index: Int = 0, val title: String = "", val durationMs: Long = 0, val coverUrl: String = "")

@Serializable
data class EpisodePage(val items: List<Episode> = emptyList(), val cursor: String = "", val hasMore: Boolean = false)

@Serializable
data class PlayRoute(val routeId: String = "", val proxyUrl: String = "")

@Serializable
@Immutable
data class Quality(val name: String = "", val playUrl: String = "", val size: Long = 0)

@Serializable
@Immutable
data class Video(
    val id: String = "",
    val desc: String = "",
    val author: String = "",
    val playUrl: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val cover: String = "",
    val poster: String = "",
    val isAlbum: Boolean = false,
    val isLive: Boolean = false,
    val qualities: List<Quality> = emptyList(),
) {
    val playable: Boolean get() = id.isNotBlank() && !isAlbum && !isLive && (playUrl.isNotBlank() || qualities.isNotEmpty())
    /** 原始画面的封面优先：cover 是裁过的缩略图，比例和视频对不上。 */
    val still: String get() = poster.ifBlank { cover }
}

@Serializable
data class VideoPage(val items: List<Video> = emptyList(), val cursor: String = "", val hasMore: Boolean = false)

@Serializable
data class VideoOne(val video: Video)

@Serializable
data class VideoSearch(val items: List<Video> = emptyList())

@Serializable
@Immutable
data class HotWord(val word: String = "", val value: Long = 0)

@Serializable
data class HotWords(val items: List<HotWord> = emptyList())

@Serializable
@Immutable
data class Bullet(val id: String = "", val atMs: Long = 0, val text: String = "")

@Serializable
data class BulletPage(val items: List<Bullet> = emptyList(), val cursor: String = "", val hasMore: Boolean = false)

@Serializable
data class DyUser(val id: String = "", val name: String = "", val avatar: String = "")

@Serializable
data class DySelf(val loggedIn: Boolean = false, val user: DyUser? = null)

@Serializable
data class HgAccount(val loggedIn: Boolean = false, val name: String = "", val avatar: String = "")

@Serializable
data class HgQr(val id: String = "", val image: String = "", val expiresAt: Long = 0)

@Serializable
data class HgQrPoll(val status: String = "", val image: String = "", val account: HgAccount? = null)

@Serializable
data class ApiError(val error: String = "")

/** 看到哪了。 */
@Serializable
@Immutable
data class Watched(
    val drama: Drama = Drama(),
    val episode: Int = 1,
    val episodeCover: String = "",
    val posMs: Long = 0,
    val at: Long = 0,
)

@Serializable
@Immutable
data class Settings(
    val autoNext: Boolean = true,
    val danmaku: Boolean = false,
    val saveData: Boolean = true,
    val evenLoudness: Boolean = true,
)
