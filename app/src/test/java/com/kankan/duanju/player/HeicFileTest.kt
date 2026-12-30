package com.kankan.duanju.player

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeicFileTest {
    private fun box(type: String, vararg body: ByteArray): ByteArray {
        val b = body.fold(ByteArray(0)) { a, x -> a + x }
        return ByteBuffer.allocate(8).putInt(8 + b.size).put(type.toByteArray()).array() + b
    }
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** 结构照着红果封面写：一个主图、偏移和长度各 4 字节。 */
    private fun sample(data: ByteArray, length: Int = data.size): ByteArray {
        fun file(offset: Int): ByteArray {
            val iloc = hex("00000000 4440 0001 0001 0000") + ByteBuffer.allocate(14).putInt(0).putShort(1).putInt(offset).putInt(length).array()
            val iprp = box("iprp", box("ipco", box("hvcC", hex("0102")), box("ispe", hex("00000000 00000190 0000023c"))), box("ipma", hex("00000000 00000001 0001 02 81 02")))
            return box("ftyp", "heic".toByteArray()) + box("meta", ByteArray(4), box("pitm", hex("00000000 0001")), iprp, box("iloc", iloc)) + box("mdat", data)
        }
        return file(file(0).size - data.size)
    }

    @Test fun 取出主图() {
        val got = HeicFile.read(sample(hex("AABBCC")))!!
        assertArrayEquals(hex("0102"), got.config)
        assertArrayEquals(hex("AABBCC"), got.data)
    }

    @Test fun 残缺文件不崩() {
        val full = sample(hex("AABBCC"))
        assertNull(HeicFile.read(sample(hex("AABBCC"), 9999)))
        for (n in full.indices) HeicFile.read(full.copyOf(n))
    }
}
