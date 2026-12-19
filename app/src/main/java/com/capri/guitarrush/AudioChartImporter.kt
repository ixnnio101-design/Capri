package com.capri.guitarrush

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

object AudioChartImporter {
    private const val TARGET_RATE = 22050
    private const val FRAME_SIZE = 4096
    private const val HOP_SIZE = 2048

    private data class DecodedPcm(val samples: ShortArray, val sampleRate: Int, val channels: Int, val encoding: Int)

    fun createChart(context: Context, uri: Uri, title: String): PracticeSong {
        val decoded = decode(context, uri)
        val mono = toMono(decoded)
        val samples = resample(mono, decoded.sampleRate, TARGET_RATE)
        require(samples.size >= FRAME_SIZE) { "Аудио слишком короткое для анализа" }

        val detector = PitchDetector()
        val events = mutableListOf<NoteEvent>()
        val lastSeen = mutableMapOf<Int, Double>()
        var previousNotes = emptySet<Int>()
        var previousRms = 0.0

        var offset = 0
        while (offset + FRAME_SIZE <= samples.size) {
            val frame = samples.copyOfRange(offset, offset + FRAME_SIZE)
            var energy = 0.0
            for (sample in frame) energy += sample.toDouble() * sample
            val rms = sqrt(energy / frame.size)
            val detected = if (rms > 160.0) {
                detector.analyzeFrameForChart(frame, TARGET_RATE)
                    .filter { it.confidence >= 0.28 }
                    .map { it.midi }
                    .toSet()
            } else emptySet()

            val onset = detected.isNotEmpty() &&
                (detected != previousNotes || rms > max(160.0, previousRms * 1.45))
            if (onset) {
                val timeSeconds = offset.toDouble() / TARGET_RATE
                for (midi in detected) {
                    val last = lastSeen[midi] ?: -1.0
                    if (timeSeconds - last >= 0.18) {
                        val position = guitarPosition(midi)
                        if (position != null) {
                            // BPM=60 makes one chart beat equal one second.
                            // The -1 offset cancels the gameplay's one-beat visual lead-in.
                            events.add(NoteEvent(position.first, position.second, (timeSeconds - 1.0).toFloat()))
                            lastSeen[midi] = timeSeconds
                        }
                    }
                }
            }
            previousNotes = detected
            previousRms = rms
            offset += HOP_SIZE
        }

        val chart = events.sortedBy { it.beat }
        require(chart.isNotEmpty()) {
            "Не удалось выделить ноты. Попробуй более чистую запись или используй MIDI."
        }
        return PracticeSong(
            id = "audio-" + uri.lastPathSegment.hashCode(),
            title = title.take(48) + " · автодорожка",
            subtitle = "Черновой анализ аудио · \${chart.size} событий · 60 BPM",
            bpm = 60,
            notes = chart
        )
    }

    private fun decode(context: Context, uri: Uri): DecodedPcm {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val output = ByteArrayOutputStream()
        var sampleRate = 44100
        var channels = 2
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = index
                    format = candidate
                    break
                }
            }
            require(track >= 0 && format != null) { "В файле не найдена аудиодорожка" }
            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            extractor.selectTrack(track)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var loops = 0
            while (!outputEnded && loops++ < 100_000) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, extractor.sampleFlags)
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex >= 0 -> {
                        if (info.size > 0) {
                            val buffer = codec.getOutputBuffer(outputIndex)!!
                            val chunk = ByteArray(info.size)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            buffer.get(chunk)
                            output.write(chunk)
                            require(output.size() <= 60_000_000) { "Файл слишком большой для анализа (лимит около 4 минут)" }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputEnded = true
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val decodedFormat = codec.outputFormat
                        sampleRate = decodedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decodedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (decodedFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            encoding = decodedFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                }
            }
            require(outputEnded) { "Не удалось полностью декодировать аудио" }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }

        val bytes = output.toByteArray()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val samples = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                ShortArray(buffer.remaining() / 4) {
                    (buffer.float.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
                }
            }
            else -> ShortArray(buffer.remaining() / 2) { buffer.short }
        }
        require(samples.isNotEmpty()) { "Декодер не вернул PCM-аудио" }
        return DecodedPcm(samples, sampleRate, channels, encoding)
    }

    private fun toMono(pcm: DecodedPcm): ShortArray {
        if (pcm.channels <= 1) return pcm.samples
        val frames = pcm.samples.size / pcm.channels
        return ShortArray(frames) { frame ->
            var sum = 0
            for (channel in 0 until pcm.channels) sum += pcm.samples[frame * pcm.channels + channel].toInt()
            (sum / pcm.channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun resample(input: ShortArray, sourceRate: Int, targetRate: Int): ShortArray {
        if (sourceRate == targetRate) return input
        val outputSize = (input.size.toDouble() * targetRate / sourceRate).toInt().coerceAtLeast(1)
        return ShortArray(outputSize) { index ->
            val sourcePosition = index.toDouble() * sourceRate / targetRate
            val left = sourcePosition.toInt().coerceIn(0, input.lastIndex)
            val right = (left + 1).coerceAtMost(input.lastIndex)
            val fraction = sourcePosition - left
            (input[left] * (1.0 - fraction) + input[right] * fraction).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun guitarPosition(midi: Int): Pair<Int, Int>? {
        val openStrings = intArrayOf(64, 59, 55, 50, 45, 40)
        return openStrings.indices.mapNotNull { index ->
            val fret = midi - openStrings[index]
            if (fret in 0..19) (index + 1) to fret else null
        }.minByOrNull { it.second }
    }
}
