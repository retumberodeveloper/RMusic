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

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VocalStudioDspTest {
    @Test
    fun stftAndIstftPreserveStereoAudio() {
        val left = FloatArray(MDX_CHUNK) { index ->
            (0.32 * sin(2.0 * PI * 440.0 * index / MDX_RATE) +
                0.07 * sin(2.0 * PI * 1730.0 * index / MDX_RATE)).toFloat()
        }
        val right = FloatArray(MDX_CHUNK) { index ->
            (0.28 * sin(2.0 * PI * 733.0 * index / MDX_RATE) +
                0.06 * sin(2.0 * PI * 2410.0 * index / MDX_RATE)).toFloat()
        }

        val dsp = Mdx9482Dsp()
        val restored = dsp.istft(dsp.stft(StereoSamples(left, right)))

        val leftRmsError = rmsError(left, restored.left)
        val rightRmsError = rmsError(right, restored.right)
        assertTrue("Left channel STFT/iSTFT error was $leftRmsError", leftRmsError < 0.0015f)
        assertTrue("Right channel STFT/iSTFT error was $rightRmsError", rightRmsError < 0.0015f)
    }

    private fun rmsError(expected: FloatArray, actual: FloatArray): Float {
        var sum = 0.0
        for (index in expected.indices) {
            val delta = expected[index] - actual[index]
            sum += delta.toDouble() * delta
        }
        return kotlin.math.sqrt(sum / expected.size).toFloat()
    }
}
