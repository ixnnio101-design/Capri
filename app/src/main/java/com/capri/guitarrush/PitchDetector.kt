package com.capri.guitarrush

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ln
import kotlin.math.roundToInt

class PitchDetector {
    private var recorder: AudioRecord? = null
    private var job: Job? = null
    fun start(scope: CoroutineScope, onPitch: (Double?) -> Unit) {
        if (job?.isActive == true) return
        val rate = 22050
        val minBytes = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBytes <= 0) { onPitch(null); return }
        val audio = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minBytes * 2, 8192)).build()
        recorder = audio
        job = scope.launch(Dispatchers.IO) {
            try {
                audio.startRecording()
                val buffer = ShortArray(4096)
                while (isActive) {
                    val count = audio.read(buffer, 0, buffer.size)
                    if (count > 2048) onPitch(detect(buffer, count, rate))
                }
            } catch (_: SecurityException) { onPitch(null) }
            finally { runCatching { audio.stop() }; audio.release(); recorder = null }
        }
    }
    fun stop() { job?.cancel(); job = null; runCatching { recorder?.stop() }; recorder = null }
    private fun detect(s: ShortArray, size: Int, rate: Int): Double? {
        val n = minOf(size, 4096)
        var mean = 0.0
        for (i in 0 until n) mean += s[i]
        mean /= n
        var bestLag = -1
        var best = 0.0
        for (lag in rate / 1000..rate / 65) {
            var corr = 0.0
            var energy = 0.0
            for (i in 0 until n - lag step 2) {
                val a = s[i] - mean
                val b = s[i + lag] - mean
                corr += a * b
                energy += a * a
            }
            val score = if (energy > 0) corr / energy else 0.0
            if (score > best) { best = score; bestLag = lag }
        }
        if (bestLag <= 0 || best < 0.72) return null
        return (rate.toDouble() / bestLag).takeIf { it in 65.0..1000.0 }
    }
    companion object {
        private val names = listOf("До","До♯","Ре","Ре♯","Ми","Фа","Фа♯","Соль","Соль♯","Ля","Ля♯","Си")
        fun midiFromHz(hz: Double) = (69 + 12 * (ln(hz / 440.0) / ln(2.0))).roundToInt()
        fun noteName(midi: Int) = names[((midi % 12) + 12) % 12] + (midi / 12 - 1)
    }
}
