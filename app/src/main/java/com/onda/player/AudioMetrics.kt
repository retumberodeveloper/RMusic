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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Measurements for decoded PCM. Integrated loudness follows the BS.1770/EBU R128
 * K-weighting and 400 ms / 75%-overlap gating model for mono and stereo material.
 * True peak is estimated with a 4x, 12-tap windowed-sinc interpolator.
 * This is an application-side estimator, not a certified EBU compliance meter.
 */
internal data class AudioMetricsResult(
    val integratedLufs: Float?,
    val truePeakDbtp: Float,
    val loudnessSupported: Boolean,
)

internal class AudioMetricsAccumulator(sampleRate: Int, private val channels: Int) {
    private val rate = sampleRate.coerceAtLeast(8000)
    private val supported = channels in 1..2
    private val shelf = Array(channels) { Biquad.highShelf(rate.toDouble()) }
    private val highPass = Array(channels) { Biquad.highPass(rate.toDouble()) }
    private val blockFrames = (rate * 0.1).toInt().coerceAtLeast(1)
    private val segmentPowers = ArrayList<DoubleArray>(4)
    private val currentSegment = DoubleArray(channels)
    private var currentFrames = 0
    private val loudnessBlocks = ArrayList<Double>(128)
    private val truePeak = TruePeakInterpolator(channels)
    private var samplePeak = 0.0

    fun accept(frame: FloatArray) {
        if (frame.size < channels) return
        for (channel in 0 until channels) {
            val value = frame[channel].toDouble()
            samplePeak = max(samplePeak, abs(value))
        }
        truePeak.accept(frame)

        if (!supported) return
        for (channel in 0 until channels) {
            val weighted = highPass[channel].process(shelf[channel].process(frame[channel].toDouble()))
            currentSegment[channel] += weighted * weighted
        }
        currentFrames++
        if (currentFrames >= blockFrames) {
            val normalized = DoubleArray(channels) { currentSegment[it] / currentFrames }
            segmentPowers.add(normalized)
            if (segmentPowers.size > 4) segmentPowers.removeAt(0)
            if (segmentPowers.size == 4) {
                var energy = 0.0
                for (segment in segmentPowers) for (power in segment) energy += power
                if (energy > 0.0) loudnessBlocks.add(-0.691 + 10.0 * log10(energy / 4.0))
            }
            currentSegment.fill(0.0)
            currentFrames = 0
        }
    }

    fun result(): AudioMetricsResult {
        val peak = max(samplePeak, truePeak.peak().toDouble())
        val peakDbtp = if (peak <= 1e-12) -120f else (20.0 * log10(peak)).toFloat()
        return AudioMetricsResult(integratedLufs(), peakDbtp, supported)
    }

    private fun integratedLufs(): Float? {
        if (!supported || loudnessBlocks.isEmpty()) return null
        val absoluteGated = loudnessBlocks.filter { it >= -70.0 }
        if (absoluteGated.isEmpty()) return null
        val preliminaryPower = absoluteGated.map(::loudnessToPower).average()
        if (preliminaryPower <= 0.0) return null
        val preliminary = -0.691 + 10.0 * log10(preliminaryPower)
        val relativeGate = max(-70.0, preliminary - 10.0)
        val gated = loudnessBlocks.filter { it >= relativeGate }
        if (gated.isEmpty()) return null
        val integratedPower = gated.map(::loudnessToPower).average()
        if (integratedPower <= 0.0) return null
        return (-0.691 + 10.0 * log10(integratedPower)).toFloat()
    }

    private fun loudnessToPower(loudness: Double): Double = 10.0.pow((loudness + 0.691) / 10.0)

    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(input: Double): Double {
            val output = b0 * input + z1
            z1 = b1 * input - a1 * output + z2
            z2 = b2 * input - a2 * output
            return output
        }

        companion object {
            // RBJ bilinear-transform forms of the K-weighting shelf and RLB high-pass.
            fun highShelf(sampleRate: Double): Biquad {
                val frequency = 1681.974450955533
                val gainDb = 3.999843853973347
                val q = 0.7071752369554196
                val a = 10.0.pow(gainDb / 40.0)
                val w = 2.0 * PI * frequency / sampleRate
                val c = cos(w)
                val s = sin(w)
                val alpha = s / (2.0 * q)
                val rootA = kotlin.math.sqrt(a)
                val b0 = a * ((a + 1.0) + (a - 1.0) * c + 2.0 * rootA * alpha)
                val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * c)
                val b2 = a * ((a + 1.0) + (a - 1.0) * c - 2.0 * rootA * alpha)
                val a0 = (a + 1.0) - (a - 1.0) * c + 2.0 * rootA * alpha
                val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * c)
                val a2 = (a + 1.0) - (a - 1.0) * c - 2.0 * rootA * alpha
                return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }

            fun highPass(sampleRate: Double): Biquad {
                val frequency = 38.13547087602444
                val q = 0.5003270373238773
                val w = 2.0 * PI * frequency / sampleRate
                val c = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = (1.0 + c) / 2.0
                val b1 = -(1.0 + c)
                val b2 = (1.0 + c) / 2.0
                val a1 = -2.0 * c
                val a2 = 1.0 - alpha
                return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }
        }
    }

    /** 4x oversampled inter-sample peak estimate using a 12-tap Blackman-windowed sinc. */
    private class TruePeakInterpolator(private val channels: Int) {
        private val taps = 12
        private val history = Array(channels) { DoubleArray(taps) }
        private val phaseFilters = Array(3) { phase -> coefficients((phase + 1) / 4.0) }
        private var writeIndex = 0
        private var samples = 0
        private var maximum = 0.0

        fun accept(frame: FloatArray) {
            for (channel in 0 until channels) history[channel][writeIndex] = frame[channel].toDouble()
            writeIndex = (writeIndex + 1) % taps
            samples++
            if (samples < taps) return
            for (channel in 0 until channels) {
                for (filter in phaseFilters) {
                    var value = 0.0
                    for (tap in 0 until taps) {
                        val chronological = history[channel][(writeIndex + tap) % taps]
                        value += chronological * filter[tap]
                    }
                    maximum = max(maximum, abs(value))
                }
            }
        }

        fun peak(): Double = maximum

        private fun coefficients(fraction: Double): DoubleArray {
            val values = DoubleArray(taps)
            var total = 0.0
            for (index in 0 until taps) {
                val k = index - 5.0 // k = -5 ... +6 around the left sample
                val distance = k - fraction
                val sinc = if (abs(distance) < 1e-10) 1.0 else sin(PI * distance) / (PI * distance)
                val window = if (abs(distance) >= 6.0) 0.0 else
                    0.42 + 0.5 * cos(PI * distance / 6.0) + 0.08 * cos(2.0 * PI * distance / 6.0)
                values[index] = sinc * window
                total += values[index]
            }
            if (abs(total) > 1e-12) for (i in values.indices) values[i] /= total
            return values
        }
    }
}
