/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioMetricsTest {
    @Test
    fun stereoOneKhzSineProducesStableIntegratedLoudnessAndPeak() {
        val sampleRate = 48_000
        val meter = AudioMetricsAccumulator(sampleRate, 2)
        val frame = FloatArray(2)
        for (sample in 0 until sampleRate * 5) {
            val value = (0.5 * sin(2.0 * PI * 1_000.0 * sample / sampleRate)).toFloat()
            frame[0] = value
            frame[1] = value
            meter.accept(frame)
        }
        val result = meter.result()
        assertTrue(result.loudnessSupported)
        assertNotNull(result.integratedLufs)
        assertEquals(-6.27f, result.integratedLufs!!, 0.8f)
        assertEquals(-6.02f, result.truePeakDbtp, 0.15f)
    }

    @Test
    fun multichannelLoudnessIsNotReportedWithoutKnownSpeakerLayout() {
        val meter = AudioMetricsAccumulator(48_000, 6)
        val frame = FloatArray(6) { 0.25f }
        repeat(48_000) { meter.accept(frame) }
        val result = meter.result()
        assertFalse(result.loudnessSupported)
        assertNull(result.integratedLufs)
        assertTrue(result.truePeakDbtp.isFinite())
    }

    @Test
    fun silenceDoesNotProduceAnIntegratedLoudnessNumber() {
        val meter = AudioMetricsAccumulator(48_000, 2)
        val frame = FloatArray(2)
        repeat(48_000) { meter.accept(frame) }
        assertNull(meter.result().integratedLufs)
    }
}
