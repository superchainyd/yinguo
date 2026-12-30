package com.kankan.duanju.data

/**
 * 给一条抖音视频排出播放地址的先后。同一档清晰度常有几个码率/编码版本：
 * 取体积居中的那个当首选（最大的多为高码率 H.264，最小的可能是解不动的新编码），
 * 其余留作失败后的退路，最后才是接口默认地址。
 */
object StreamPicker {
    fun candidates(video: Video, saveData: Boolean): List<String> {
        val want = if (saveData) 540 else 1080
        val tiers = video.qualities.filter { it.playUrl.isNotBlank() }.groupBy { lines(it.name) }
        val order = tiers.keys.sortedWith(compareBy({ it > want }, { kotlin.math.abs(it - want) }))
        val urls = order.flatMap { tier ->
            val sorted = tiers.getValue(tier).sortedBy { it.size }
            val mid = sorted[sorted.size / 2]
            listOf(mid) + (sorted - mid).reversed()
        }.map { it.playUrl }
        return (urls + video.playUrl).filter { it.isNotBlank() }.distinct().take(5)
    }

    internal fun lines(name: String): Int {
        val n = name.takeWhile { it.isDigit() }.toIntOrNull() ?: return 0
        return if (name.contains('K', ignoreCase = true)) n * 540 else n
    }
}
