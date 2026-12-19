package com.capri.guitarrush

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

data class PitchEstimate(val frequency: Double, val midi: Int, val confidence: Double, val capturedAtNs: Long)
data class PitchFrame(val notes: List<PitchEstimate>, val capturedAtNs: Long)

class PitchDetector {
    private var recorder: AudioRecord? = null
    private var job: Job? = null
    private val latest = AtomicReference<PitchFrame?>(null)
    private val history = ConcurrentLinkedDeque<PitchFrame>()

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
            val frame = ShortArray(4096)
            val chunk = ShortArray(1024)
            var filled = 0
            try {
                audio.startRecording()
                while (isActive) {
                    val count = audio.read(chunk, 0, chunk.size)
                    if (count <= 0) continue
                    if (count >= frame.size) {
                        chunk.copyInto(frame, 0, count - frame.size, count)
                        filled = frame.size
                    } else {
                        val shift = min(count, frame.size)
                        frame.copyInto(frame, 0, shift, frame.size)
                        chunk.copyInto(frame, frame.size - shift, 0, shift)
                        filled = min(frame.size, filled + shift)
                    }
                    if (filled >= frame.size) {
                        val timestamp = System.nanoTime()
                        val notes = detectPolyphonic(frame, rate, timestamp)
                        val result = PitchFrame(notes, timestamp)
                        latest.set(result)
                        if (notes.isNotEmpty()) history.addLast(result)
                        val cutoff = timestamp - 3_000_000_000L
                        while (history.peekFirst()?.capturedAtNs?.let { it < cutoff } == true) history.pollFirst()
                    }
                }
            } catch (_: SecurityException) {
                latest.set(null)
            } finally {
                runCatching { audio.stop() }
                audio.release()
                recorder = null
            }
        }
    }

    fun latestEstimate(): PitchEstimate? = latest.get()?.notes?.maxByOrNull { it.confidence }
    fun analyzeFrameForChart(samples: ShortArray, sampleRate: Int): List<PitchEstimate> =
        detectPolyphonic(samples, sampleRate, 0L)
    fun bestEstimates(fromNs: Long, toNs: Long): List<PitchEstimate> =
        history.asSequence()
            .filter { it.capturedAtNs in fromNs..toNs }
            .maxByOrNull { frame -> frame.notes.sumOf { it.confidence } }
            ?.notes ?: emptyList()

    fun stop() {
        job?.cancel()
        job = null
        runCatching { recorder?.stop() }
        recorder = null
        latest.set(null)
        history.clear()
    }

    private fun detectPolyphonic(input: ShortArray, sampleRate: Int, timestamp: Long): List<PitchEstimate> {
        val n = input.size
        val real = DoubleArray(n)
        val imaginary = DoubleArray(n)
        var mean = 0.0
        for (sample in input) mean += sample
        mean /= n
        var energy = 0.0
        for (i in 0 until n) {
            val value = input[i] - mean
            energy += value * value
            real[i] = value * (0.5 - 0.5 * cos(2.0 * PI * i / (n - 1)))
        }
        if (sqrt(energy / n) < 100.0) return emptyList()
        fft(real, imaginary)

        val magnitudes = DoubleArray(n / 2)
        for (i in magnitudes.indices) magnitudes[i] = hypot(real[i], imaginary[i])
        val candidates = mutableListOf<Triple<Int, Double, Double>>()
        for (midi in 40..83) {
            val fundamental = 440.0 * 2.0.pow((midi - 69) / 12.0)
            var score = 0.0
            var fundamentalPeak = 0.0
            var maximumPartial = 0.0
            for (harmonic in 1..5) {
                val bin = (fundamental * harmonic * n / sampleRate).roundToInt()
                if (bin <= 1 || bin >= magnitudes.size - 1) continue
                val peak = max(magnitudes[bin], max(magnitudes[bin - 1], magnitudes[bin + 1]))
                if (harmonic == 1) fundamentalPeak = peak
                maximumPartial = max(maximumPartial, peak)
                score += peak / (harmonic * harmonic)
            }
            val fundamentalRatio = if (maximumPartial > 0.0) fundamentalPeak / maximumPartial else 0.0
            candidates.add(Triple(midi, score, fundamentalRatio))
        }
        val maximum = candidates.maxOfOrNull { it.second } ?: return emptyList()
        if (maximum <= 0.0) return emptyList()

        val localPeaks = candidates.filter { (midi, score, fundamentalRatio) ->
            score >= maximum * 0.22 && fundamentalRatio >= 0.15 &&
                score >= (candidates.firstOrNull { it.first == midi - 1 }?.second ?: 0.0) &&
                score >= (candidates.firstOrNull { it.first == midi + 1 }?.second ?: 0.0)
        }.sortedBy { it.first }

        val selected = mutableListOf<Pair<Int, Double>>()
        for ((midi, score, _) in localPeaks) {
            val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)
            val isLikelyHarmonic = selected.any { (lowerMidi, _) ->
                if (lowerMidi >= midi) false else {
                    val lowerHz = 440.0 * 2.0.pow((lowerMidi - 69) / 12.0)
                    val ratio = hz / lowerHz
                    val nearest = ratio.roundToInt()
                    nearest in 2..5 && abs(ratio - nearest) < 0.045
                }
            }
            if (!isLikelyHarmonic && selected.size < 6) selected.add(midi to score)
        }

        return selected.map { (midi, score) ->
            val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)
            PitchEstimate(hz, midi, (score / maximum).coerceIn(0.0, 1.0), timestamp)
        }.sortedBy { it.midi }
    }

    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = ti
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val tr = wr * real[odd] - wi * imaginary[odd]
                    val ti = wr * imaginary[odd] + wi * real[odd]
                    real[odd] = real[even] - tr
                    imaginary[odd] = imaginary[even] - ti
                    real[even] += tr
                    imaginary[even] += ti
                    val nextWr = wr * stepReal - wi * stepImaginary
                    wi = wr * stepImaginary + wi * stepReal
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }

    companion object {
        private val names = listOf("До","До♯","Ре","Ре♯","Ми","Фа","Фа♯","Соль","Соль♯","Ля","Ля♯","Си")
        fun midiFromHz(hz: Double) = (69 + 12 * (ln(hz / 440.0) / ln(2.0))).roundToInt()
        fun noteName(midi: Int) = names[((midi % 12) + 12) % 12] + (midi / 12 - 1)
    }
}
