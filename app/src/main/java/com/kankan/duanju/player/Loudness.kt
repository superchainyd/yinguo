package com.kankan.duanju.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 按约 100 毫秒一段量响度，把增益慢慢推向目标。变小快、变大慢，静音段不动，
 * 这样换视频时不会忽大忽小，也不会把安静的对白底噪抬起来。
 */
class LoudnessLeveler {
    private var sum = 0.0
    private var count = 0
    private var target = 1f
    var gain = 1f
        private set

    fun reset() {
        sum = 0.0; count = 0; target = 1f; gain = 1f
    }

    fun process(input: ByteBuffer, output: ByteBuffer, sampleRate: Int, channels: Int) {
        val window = sampleRate * channels / 10
        // 每个采样点的平滑系数：压低约 0.1 秒到位，抬高约 1.5 秒。
        val down = 1f - exp(-1f / (sampleRate * channels * 0.1f))
        val up = 1f - exp(-1f / (sampleRate * channels * 1.5f))
        while (input.remaining() >= 2) {
            val x = input.short / 32768f
            sum += x * x
            if (++count >= window) {
                val db = 10 * log10(sum / count + 1e-12)
                if (db > GATE_DB) target = 10.0.pow((TARGET_DB - db).coerceIn(-12.0, 8.0) / 20).toFloat()
                sum = 0.0; count = 0
            }
            gain += (target - gain) * if (target < gain) down else up
            output.putShort((limit(x * gain) * 32767f).toInt().toShort())
        }
    }

    /** 0.8 以下原样，往上平滑压到 1 以内，避免削顶爆音。 */
    private fun limit(v: Float): Float {
        val a = abs(v)
        if (a <= KNEE) return v
        val over = (a - KNEE) / (1f - KNEE)
        val y = KNEE + (1f - KNEE) * (over / sqrt(1f + over * over))
        return if (v < 0) -y else y
    }

    private companion object {
        const val TARGET_DB = -18.0
        const val GATE_DB = -45.0
        const val KNEE = 0.8f
    }
}

class LoudnessProcessor : BaseAudioProcessor() {
    @Volatile var enabled = true
    private val leveler = LoudnessLeveler()

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (format.encoding == C.ENCODING_PCM_16BIT) format else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val out = replaceOutputBuffer(input.remaining()).order(ByteOrder.nativeOrder())
        if (enabled) {
            leveler.process(input.order(ByteOrder.nativeOrder()), out, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        } else {
            out.put(input)
        }
        out.flip()
    }

    override fun onFlush() = leveler.reset()
    override fun onReset() = leveler.reset()
}
