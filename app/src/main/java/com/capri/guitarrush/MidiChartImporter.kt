package com.capri.guitarrush

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream

/**
 * Standard MIDI importer. MIDI files do not contain guitar fingering;
 * pitches are mapped to playable positions in standard E-A-D-G-B-E tuning.
 */
object MidiChartImporter {
    private data class RawNote(val tick: Long, val midi: Int)
    private data class Tempo(val tick: Long, val microsPerQuarter: Int)

    fun import(context: Context, uri: Uri, title: String): PracticeSong {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            input.copyTo(output)
            output.toByteArray()
        } ?: error("Не удалось прочитать файл")
        var position = 0

        fun readU8(limit: Int = bytes.size): Int {
            require(position < limit && position < bytes.size) { "Повреждён MIDI-файл" }
            return bytes[position++].toInt() and 0xff
        }
        fun readInt32(): Int =
            (readU8() shl 24) or (readU8() shl 16) or (readU8() shl 8) or readU8()
        fun readTag(): String = CharArray(4) { readU8().toChar() }.concatToString()
        fun readVlq(limit: Int): Long {
            var value = 0L
            repeat(4) {
                val byte = readU8(limit)
                value = (value shl 7) or (byte and 0x7f).toLong()
                if (byte and 0x80 == 0) return value
            }
            error("Некорректное MIDI число")
        }

        require(readTag() == "MThd") { "Файл не является MIDI" }
        val headerLength = readInt32()
        require(headerLength >= 6 && position + headerLength <= bytes.size) { "Некорректный заголовок MIDI" }
        val format = (readU8() shl 8) or readU8()
        val trackCount = (readU8() shl 8) or readU8()
        val division = (readU8() shl 8) or readU8()
        require(format in 0..2 && trackCount > 0) { "Неподдерживаемый MIDI формат" }
        require(division > 0 && division and 0x8000 == 0) { "MIDI с SMPTE-временем не поддерживается" }
        position = 8 + headerLength

        val notes = mutableListOf<RawNote>()
        val tempos = mutableListOf(Tempo(0, 500_000))
        repeat(trackCount) {
            require(readTag() == "MTrk") { "Повреждён MIDI-трек" }
            val trackLength = readInt32()
            require(trackLength >= 0 && position + trackLength <= bytes.size) { "Повреждён MIDI-трек" }
            val end = position + trackLength
            var tick = 0L
            var runningStatus = 0
            val active = mutableMapOf<Pair<Int, Int>, ArrayDeque<Long>>()

            while (position < end) {
                tick += readVlq(end)
                var status = readU8(end)
                if (status < 0x80) {
                    position--
                    require(runningStatus != 0) { "Отсутствует MIDI running status" }
                    status = runningStatus
                } else if (status < 0xf0) {
                    runningStatus = status
                }

                when {
                    status == 0xff -> {
                        val type = readU8(end)
                        val length = readVlq(end).toInt()
                        require(length >= 0 && position + length <= end) { "Повреждено MIDI meta-событие" }
                        if (type == 0x51 && length == 3) {
                            val tempo = (readU8(end) shl 16) or (readU8(end) shl 8) or readU8(end)
                            if (tempo > 0) tempos.add(Tempo(tick, tempo))
                        } else {
                            position += length
                        }
                        if (type == 0x2f) position = end
                    }
                    status == 0xf0 || status == 0xf7 -> {
                        position += readVlq(end).toInt()
                        require(position <= end) { "Повреждено MIDI SysEx-событие" }
                    }
                    status in 0x80..0xef -> {
                        val command = status and 0xf0
                        val channel = status and 0x0f
                        val note = readU8(end)
                        val velocity = if (command == 0xc0 || command == 0xd0) 0 else readU8(end)
                        val key = channel to note
                        if (command == 0x90 && velocity > 0) {
                            active.getOrPut(key) { ArrayDeque() }.addLast(tick)
                        } else if (command == 0x80 || command == 0x90 && velocity == 0) {
                            val start = active[key]?.removeFirstOrNull()
                            if (start != null) notes.add(RawNote(start, note))
                        }
                    }
                    else -> error("Неподдерживаемая MIDI-команда")
                }
            }
            position = end
        }
        require(notes.isNotEmpty()) { "В MIDI не найдены ноты" }

        val sortedTempos = tempos.sortedBy { it.tick }
        fun secondsAt(targetTick: Long): Double {
            var previousTick = 0L
            var microsPerQuarter = 500_000
            var seconds = 0.0
            for (tempo in sortedTempos) {
                if (tempo.tick > targetTick) break
                seconds += (tempo.tick - previousTick).coerceAtLeast(0) * microsPerQuarter.toDouble() / division / 1_000_000.0
                previousTick = tempo.tick
                microsPerQuarter = tempo.microsPerQuarter
            }
            seconds += (targetTick - previousTick).coerceAtLeast(0) * microsPerQuarter.toDouble() / division / 1_000_000.0
            return seconds
        }

        val initialTempo = sortedTempos.first().microsPerQuarter.coerceAtLeast(1)
        val bpm = (60_000_000.0 / initialTempo).toInt().coerceIn(40, 240)
        val mapped = notes.distinctBy { it.tick to it.midi }.mapNotNull { event ->
            val fingering = guitarPosition(event.midi) ?: return@mapNotNull null
            val beat = (secondsAt(event.tick) * bpm / 60.0).toFloat()
            NoteEvent(fingering.first, fingering.second, beat)
        }.sortedBy { it.beat }

        require(mapped.isNotEmpty()) { "В MIDI нет нот в диапазоне гитары E2–E6" }
        return PracticeSong(
            id = "midi-" + uri.lastPathSegment.hashCode(),
            title = title.take(48),
            subtitle = "MIDI · " + mapped.size + " нот · стандартный строй",
            bpm = bpm,
            notes = mapped
        )
    }

    private fun guitarPosition(midi: Int): Pair<Int, Int>? {
        val openStrings = intArrayOf(64, 59, 55, 50, 45, 40)
        return openStrings.mapIndexedNotNull { index, openMidi ->
            val fret = midi - openMidi
            if (fret in 0..12) (index + 1) to fret else null
        }.minByOrNull { it.second }
    }
}
