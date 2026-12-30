package com.kankan.duanju.player

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.ImageLoader
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.fetch.SourceResult
import coil.request.Options
import kotlinx.coroutines.runInterruptible
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8

/** 系统没有 H.265 解码器时，HEIC 封面系统也打不开，改用自带的解。 */
internal class HeicCover(private val source: BufferedSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult = runInterruptible {
        val still = HeicFile.read(source.readByteArray()) ?: error("看不懂的 HEIC")
        val size = IntArray(2)
        val px = Hevc.still(still.config, still.data, size) ?: error("HEIC 解码失败")
        DecodeResult(BitmapDrawable(options.context.resources, Bitmap.createBitmap(px, size[0], size[1], Bitmap.Config.ARGB_8888)), false)
    }

    object Factory : Decoder.Factory {
        private val FTYP = "ftyp".encodeUtf8()
        private val BRANDS = listOf("heic", "heix", "mif1").map { it.encodeUtf8() }

        override fun create(result: SourceResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val s = result.source.source()
            if (!s.rangeEquals(4, FTYP) || BRANDS.none { s.rangeEquals(8, it) } || HevcSupport.system) return null
            return HeicCover(s, options)
        }
    }
}

/** 从 HEIC 里取出主图的解码配置和数据。只认整张一块的图，红果封面都是这种。 */
internal class HeicFile(val config: ByteArray, val data: ByteArray) {
    companion object {
        fun read(b: ByteArray): HeicFile? = try { parse(b) } catch (_: IndexOutOfBoundsException) { null } catch (_: IllegalArgumentException) { null }

        private class Box(val type: String, val start: Int, val end: Int)

        private fun int(b: ByteArray, at: Int, n: Int): Long {
            var v = 0L
            for (i in at until at + n) v = v shl 8 or (b[i].toLong() and 0xFF)
            return v
        }

        private fun boxes(b: ByteArray, from: Int, to: Int): List<Box> {
            val out = ArrayList<Box>()
            var p = from
            while (p + 8 <= to) {
                val short = int(b, p, 4)
                val head = if (short == 1L) 16 else 8
                val size = when (short) { 0L -> (to - p).toLong(); 1L -> int(b, p + 8, 8); else -> short }
                require(size >= head && size <= to - p)
                out += Box(String(b, p + 4, 4, Charsets.ISO_8859_1), p + head, p + size.toInt())
                p += size.toInt()
            }
            return out
        }

        private fun parse(b: ByteArray): HeicFile? {
            val meta = boxes(b, 0, b.size).firstOrNull { it.type == "meta" } ?: return null
            val parts = boxes(b, meta.start + 4, meta.end).associateBy { it.type }
            val pitm = parts["pitm"] ?: return null
            val id = int(b, pitm.start + 4, if (b[pitm.start].toInt() == 0) 2 else 4)
            val iprp = boxes(b, (parts["iprp"] ?: return null).start, parts.getValue("iprp").end)
            val props = iprp.first { it.type == "ipco" }.let { boxes(b, it.start, it.end) }
            val config = properties(b, iprp.first { it.type == "ipma" }, id).mapNotNull { props.getOrNull(it - 1) }
                .firstOrNull { it.type == "hvcC" } ?: return null
            val data = extent(b, parts["iloc"] ?: return null, id) ?: return null
            return HeicFile(b.copyOfRange(config.start, config.end), data)
        }

        private fun properties(b: ByteArray, box: Box, id: Long): List<Int> {
            val wideId = b[box.start].toInt() > 0
            val wide = b[box.start + 3].toInt() and 1 == 1
            var p = box.start + 8
            repeat(int(b, box.start + 4, 4).toInt()) {
                val item = int(b, p, if (wideId) 4 else 2); p += if (wideId) 4 else 2
                val list = List(int(b, p++, 1).toInt()) {
                    if (wide) (int(b, p, 2).toInt() and 0x7FFF).also { p += 2 } else int(b, p++, 1).toInt() and 0x7F
                }
                if (item == id) return list
            }
            return emptyList()
        }

        private fun extent(b: ByteArray, box: Box, id: Long): ByteArray? {
            val v = b[box.start].toInt()
            val a = int(b, box.start + 4, 1).toInt()
            val c = int(b, box.start + 5, 1).toInt()
            val (offN, lenN, baseN) = Triple(a shr 4, a and 15, c shr 4)
            val idxN = if (v > 0) c and 15 else 0
            val idN = if (v < 2) 2 else 4
            var p = box.start + 6
            val count = int(b, p, idN).toInt(); p += idN
            repeat(count) {
                val item = int(b, p, idN); p += idN
                val method = if (v > 0) (int(b, p, 2).toInt() and 15).also { p += 2 } else 0
                p += 2
                val base = int(b, p, baseN); p += baseN
                val n = int(b, p, 2).toInt(); p += 2
                var out = ByteArray(0)
                repeat(n) {
                    p += idxN
                    val off = (base + int(b, p, offN)).toInt(); p += offN
                    val len = int(b, p, lenN).toInt(); p += lenN
                    if (item == id) out += b.copyOfRange(off, (if (len == 0) b.size else off + len).also { require(it <= b.size) })
                }
                if (item == id) return out.takeIf { method == 0 && it.isNotEmpty() }
            }
            return null
        }
    }
}
