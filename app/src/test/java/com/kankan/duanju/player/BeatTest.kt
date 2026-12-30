package com.kankan.duanju.player

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatTest {
    private val period = 16_666_667L

    /** 声音推算的时间抖动 ±6 毫秒，30 帧的片子出画间隔也应稳定是两次刷新。 */
    @Test fun 抖动的时间出来是匀的() {
        val beat = Beat(period); val r = Random(1); var last = 0L; var uneven = 0
        for (i in 0 until 3000) {
            val now = 5_000_000_000L + i * 33_366_667L
            val at = beat.next(i * 33_367L, now + r.nextLong(-6_000_000, 6_000_000), now - now % period)
            if (i > 30 && abs(at - last - 2 * period) > 1_000_000) uneven++
            assertTrue("离声音太远", abs(at - now) < 20_000_000)
            last = at
        }
        assertTrue("不匀 $uneven 次", uneven < 30)
    }

    @Test fun 拖进度后马上对齐() {
        val beat = Beat(period)
        beat.next(0, 1_000_000_000, 0)
        assertTrue(beat.next(60_000_000, 1_200_000_000, 0) == 1_200_000_000L)
    }
}
