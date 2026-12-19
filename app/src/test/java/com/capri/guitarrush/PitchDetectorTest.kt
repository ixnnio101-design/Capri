package com.capri.guitarrush

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PitchDetectorTest {
    private fun synthesize(vararg frequencies: Double): ShortArray {
        val sampleRate = 22050.0
        return ShortArray(4096) { index ->
            val time = index / sampleRate
            var value = 0.0
            for (frequency in frequencies) {
                value += 5000.0 * sin(2.0 * PI * frequency * time)
                value += 1800.0 * sin(2.0 * PI * frequency * 2.0 * time)
                value += 700.0 * sin(2.0 * PI * frequency * 3.0 * time)
            }
            value.coerceIn(Short.MIN_VALUE.toDouble(), Short.MAX_VALUE.toDouble()).toInt().toShort()
        }
    }

    @Test
    fun detectsLowEStringOpenNote() {
        val detected = PitchDetector().analyzeFrameForChart(synthesize(82.4069), 22050).map { it.midi }
        assertTrue("Expected MIDI note 40 (E2), got $detected", 40 in detected)
    }

    @Test
    fun detectsThreeNotesOfAMajorChord() {
        val detected = PitchDetector().analyzeFrameForChart(
            synthesize(164.8138, 207.6523, 246.9417),
            22050
        ).map { it.midi }.toSet()
        assertTrue("Expected E3, G#3 and B3 (52, 56, 59), got $detected", detected.containsAll(setOf(52, 56, 59)))
    }
}
