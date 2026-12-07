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
