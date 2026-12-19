package com.capri.guitarrush

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

data class PitchEstimate(val frequency: Double, val midi: Int, val confidence: Double, val capturedAtNs: Long)

class PitchDetector {
    private var recorder: AudioRecord? = null
    private var job: Job? = null
    private val latest = AtomicReference<PitchEstimate?>(null)
    private val history = java.util.concurrent.ConcurrentLinkedDeque<PitchEstimate>()

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        val rate = 22050
        val minBytes = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBytes <= 0) return
        val audio = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(max(minBytes * 2, 16384)).build()
        if (audio.state != AudioRecord.STATE_INITIALIZED) { audio.release(); return }
        recorder = audio
        job = scope.launch(Dispatchers.IO) {
            try {
                audio.startRecording()
                val buffer = ShortArray(4096)
                while (isActive) {
                    val count = audio.read(buffer, 0, buffer.size)
                    if (count >= 2048) {
                        val estimate = detect(buffer, count, rate)
                        latest.set(estimate)
                        if (estimate != null) {
                            history.addLast(estimate)
                            val cutoff = System.nanoTime() - 3_000_000_000L
                            while (history.peekFirst()?.capturedAtNs?.let { it < cutoff } == true) history.pollFirst()
                        }
                    }
                }
            } catch (_: SecurityException) {
                latest.set(null)
        history.clear()
            } finally {
                runCatching { audio.stop() }
                audio.release()
                recorder = null
            }
        }
    }

    fun latestEstimate(): PitchEstimate? =
        latest.get()?.takeIf { System.nanoTime() - it.capturedAtNs < 350_000_000L }

    fun bestEstimate(fromNs: Long, toNs: Long): PitchEstimate? =
        history.asSequence().filter { it.capturedAtNs in fromNs..toNs }.maxByOrNull { it.confidence }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { recorder?.stop() }
        recorder = null
        latest.set(null)
    }

    private fun detect(input: ShortArray, size: Int, sampleRate: Int): PitchEstimate? {
        val n = min(size, 4096)
        val samples = DoubleArray(n)
        var mean = 0.0
        for (i in 0 until n) mean += input[i]
        mean /= n
        var rms = 0.0
        for (i in 0 until n) {
            val window = 0.5 - 0.5 * cos(2.0 * PI * i / (n - 1))
            samples[i] = (input[i] - mean) * window
            rms += samples[i] * samples[i]
        }
        if (sqrt(rms / n) < 90.0) return null
        val minLag = max(2, sampleRate / 700)
        val maxLag = min(n / 2, sampleRate / 70)
        val diff = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            var i = 0
            while (i < n - lag) {
                val d = samples[i] - samples[i + lag]
                sum += d * d
                i += 2
            }
            diff[lag] = sum
        }
        var running = 0.0
        val cmnd = DoubleArray(maxLag + 1)
        for (lag in 1..maxLag) {
            running += diff[lag]
            cmnd[lag] = if (running > 0.0) diff[lag] * lag / running else 1.0
        }
        var chosen = -1
        for (lag in minLag..maxLag) {
            if (cmnd[lag] < 0.18) {
                chosen = lag
                while (chosen + 1 <= maxLag && cmnd[chosen + 1] < cmnd[chosen]) chosen++
                break
            }
        }
        if (chosen < 0) {
            chosen = (minLag..maxLag).minByOrNull { cmnd[it] } ?: return null
            if (cmnd[chosen] > 0.35) return null
        }
        val l = cmnd[max(minLag, chosen - 1)]
        val c = cmnd[chosen]
        val r = cmnd[min(maxLag, chosen + 1)]
        val denom = l - 2.0 * c + r
        val shift = if (abs(denom) > 1e-9) 0.5 * (l - r) / denom else 0.0
        val hz = sampleRate / (chosen + shift)
        if (hz !in 65.0..700.0) return null
        val confidence = (1.0 - c).coerceIn(0.0, 1.0)
        if (confidence < 0.60) return null
        return PitchEstimate(hz, midiFromHz(hz), confidence, System.nanoTime())
    }

    companion object {
        private val names = listOf("До","До♯","Ре","Ре♯","Ми","Фа","Фа♯","Соль","Соль♯","Ля","Ля♯","Си")
        fun midiFromHz(hz: Double) = (69 + 12 * (ln(hz / 440.0) / ln(2.0))).roundToInt()
        fun noteName(midi: Int) = names[((midi % 12) + 12) % 12] + (midi / 12 - 1)
    }
}
