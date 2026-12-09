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
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectralFingerprintTest {
    private fun signature(frequency: Double, amplitude: Double): ByteArray {
        val accumulator = SpectralFingerprintAccumulator(8_000, 1)
        val frame = FloatArray(1)
        repeat(8_000 * 12) { sample ->
            frame[0] = (amplitude * sin(2.0 * PI * frequency * sample / 8_000.0)).toFloat()
            accumulator.accept(frame)
        }
        return accumulator.finish()
    }

    @Test fun identicalAudioProducesIdenticalLocalSignature() {
        val first = signature(440.0, 0.5)
        val second = signature(440.0, 0.5)
        assertTrue(first.size >= 80)
        assertEquals(100, RMusicFingerprint.similarity(first, second))
    }

    @Test fun frequencyWithDifferentSpectralStructureDoesNotPassDuplicateThreshold() {
        val first = signature(440.0, 0.5)
        val different = signature(880.0, 0.5)
        assertTrue(RMusicFingerprint.similarity(first, different) < 88)
    }

    @Test fun signatureIsMostlyInsensitiveToUniformGainChange() {
        val quiet = signature(440.0, 0.25)
        val loud = signature(440.0, 0.75)
        assertTrue(RMusicFingerprint.similarity(quiet, loud) >= 95)
    }
}
