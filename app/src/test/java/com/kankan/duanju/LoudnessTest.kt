package com.kankan.duanju

import com.kankan.duanju.data.Quality
import com.kankan.duanju.data.StreamPicker
import com.kankan.duanju.data.Video
import com.kankan.duanju.player.LoudnessLeveler
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    /** 放 [seconds] 秒正弦波，返回最后半秒的峰值。 */
    private fun settledPeak(amp: Float, seconds: Int = 8): Int {
        val rate = 48000
        val n = rate * seconds
        val input = ByteBuffer.allocate(n * 2)
        repeat(n) { input.putShort((sin(2 * PI * 440 * it / rate) * amp * 32767).toInt().toShort()) }
        input.flip()
        val out = ByteBuffer.allocate(n * 2)
        LoudnessLeveler().process(input, out, rate, 1)
        out.flip()
        return (n - rate / 2 until n).maxOf { abs(out.getShort(it * 2).toInt()) }
    }

    @Test fun `响的压低 轻的抬高 两者接近`() {
        val loud = settledPeak(0.6f)
        val quiet = settledPeak(0.09f)
        assertTrue("$loud", loud < 0.25 * 32767)
        assertTrue("$loud vs $quiet", quiet.toFloat() / loud in 0.8f..1.25f)
    }

    @Test fun `底噪不会被抬起来`() = assertTrue(settledPeak(0.003f) <= 110)
}

class StreamPickerTest {
    private val v = Video(id = "1", playUrl = "default", qualities = listOf(
        Quality("1080P", "h1", 90), Quality("1080P", "h2", 50), Quality("1080P", "h3", 30),
        Quality("540P", "l1", 20), Quality("4K", "k", 300),
    ))

    @Test fun `平时先取 1080 居中码率`() = assertEquals("h2", StreamPicker.candidates(v, false).first())
    @Test fun `省流量先取 540`() = assertEquals("l1", StreamPicker.candidates(v, true).first())
    @Test fun `没有分档时用默认地址`() = assertEquals(listOf("default"), StreamPicker.candidates(v.copy(qualities = emptyList()), false))
}
