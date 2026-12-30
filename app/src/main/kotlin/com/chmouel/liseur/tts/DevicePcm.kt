package com.chmouel.liseur.tts

import android.media.AudioFormat
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.channels.Channel

/** The producer only appends. A published prefix stays valid even when the backing array grows. */
internal class DeviceFeed {
    class Prefix(val pcm: ByteArray, val frames: Int)
    val prefixes = Channel<Prefix>(Channel.CONFLATED)
}

/** Convert complete blocks with one lookahead frame for interpolation across Android callbacks. */
internal class DevicePcm(
    private val rate: Int,
    private val encoding: Int,
    private val channels: Int,
    private val feed: DeviceFeed?,
) {
    private val stride = channels * when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_16BIT -> 2
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        else -> throw SpeechError.InvalidResponse("unknown speech encoding")
    }
    private val input = ByteArrayOutputStream()
    private val output = object : ByteArrayOutputStream() {
        fun publish() {
            if (count >= SpeechAudio.SAMPLE_RATE / 2) {
                feed?.prefixes?.trySend(DeviceFeed.Prefix(buf, count / 2))
            }
        }
    }

    init {
        if (rate !in 4000..384000 || channels !in 1..8) throw SpeechError.InvalidResponse("invalid speech format")
    }

    fun append(bytes: ByteArray) {
        input.write(bytes)
        // Use 100 ms at 22.05 kHz so every block spans whole frames on both clocks.
        val block = if (rate % 20 == 0) rate / 20 else if (rate % 10 == 0) rate / 10 else rate
        if (input.size() < (block + 1) * stride) return
        val frames = (input.size() / stride - 1) / block * block
        val data = input.toByteArray()
        input.reset()
        input.write(data, frames * stride, data.size - frames * stride)
        convert(data.copyOf((frames + 1) * stride), frames)
        output.publish()
    }

    private fun convert(bytes: ByteArray, frames: Int) {
        val count = (frames.toLong() * SpeechAudio.SAMPLE_RATE / rate * 2)
        if (output.size() + count > SpeechAudio.MAX_PCM_BYTES) throw SpeechError.InvalidResponse("too much audio")
        val pcm = DeviceVoices.toSpeechPcm(bytes, rate, encoding, channels)
            ?: throw SpeechError.InvalidResponse("unknown audio format")
        output.write(pcm, 0, count.toInt())
    }

    fun finish(): SpeechAudio {
        if (input.size() % stride != 0) throw SpeechError.InvalidResponse("incomplete speech frame")
        if (input.size() > 0) convert(input.toByteArray(), input.size() / stride)
        if (output.size() == 0) throw SpeechError.InvalidResponse("no audio")
        return SpeechAudio(output.toByteArray())
    }
}
