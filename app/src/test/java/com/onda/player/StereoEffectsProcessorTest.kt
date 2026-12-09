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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

class StereoEffectsProcessorTest {
    private fun pcm16(samples: ShortArray): ByteBuffer =
        ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b ->
            samples.forEach { b.putShort(it) }
            b.flip()
        }

    private fun samples(buffer: ByteBuffer): ShortArray =
        ShortArray(buffer.limit() / 2) { buffer.getShort(it * 2) }

    @Test
    fun sinEfectos_conservaLaSenalBitABit() {
        val original = shortArrayOf(12_000, -8_000, 3_000, 6_000, -2_000, 1_000)
        val buffer = pcm16(original)
        val processor = StereoEffectsProcessor().apply { configure(48_000) }
        processor.process(buffer, buffer.limit(), 2, false, 0f, 0, 0.75f)
        assertArrayEquals(original, samples(buffer))
    }

    @Test
    fun expansionEstereo_multiplicaElSideDeMediosYAgudosSinAlterarElMonoSum() {
        val rate = 48_000
        val frames = rate
        val source = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val mid = (2_500.0 * kotlin.math.sin(2.0 * Math.PI * 700.0 * i / rate)).toInt()
            val side = (1_500.0 * kotlin.math.sin(2.0 * Math.PI * 3_200.0 * i / rate)).toInt()
            source[i * 2] = (mid + side).toShort()
            source[i * 2 + 1] = (mid - side).toShort()
        }
        val buffer = pcm16(source)
        val processor = StereoEffectsProcessor().apply { configure(rate) }
        processor.process(buffer, buffer.limit(), 2, false, 1f, 0, 0.75f)
        val output = samples(buffer)

        var originalSideEnergy = 0.0
        var outputSideEnergy = 0.0
        var monoDifference = 0.0
        for (i in 2_000 until frames) {
            val sourceL = source[i * 2].toInt()
            val sourceR = source[i * 2 + 1].toInt()
            val outL = output[i * 2].toInt()
            val outR = output[i * 2 + 1].toInt()
            val originalSide = (sourceL - sourceR) / 2.0
            val outputSide = (outL - outR) / 2.0
            originalSideEnergy += originalSide * originalSide
            outputSideEnergy += outputSide * outputSide
            monoDifference += abs(((outL + outR) - (sourceL + sourceR)).toDouble())
        }
        val ratio = sqrt(outputSideEnergy / originalSideEnergy)
        assertTrue("la expansión debe ser claramente perceptible (>1.8x en el canal lateral): $ratio", ratio > 1.8)
        assertTrue("la suma mono debe conservar el centro", monoDifference / (frames - 2_000) < 8.0)
    }

    @Test
    fun salas_generanReflexionesYLaSalaGrandeConservaUnaColaMasLarga() {
        val rate = 48_000
        fun render(room: Int): ShortArray {
            val data = ShortArray(rate * 2 * 2)
            data[0] = 20_000
            data[1] = 20_000
            val buffer = pcm16(data)
            val processor = StereoEffectsProcessor().apply { configure(rate) }
            processor.process(buffer, buffer.limit(), 2, false, 0f, room, 0.75f)
            return samples(buffer)
        }
        val small = render(1)
        val large = render(3)
        val smallEchoFrame = (21 * rate) / 1000
        val largeEchoFrame = (26 * rate) / 1000
        assertTrue("sala pequeña produce reflexión inicial", abs(small[smallEchoFrame * 2].toInt()) > 10)
        assertTrue("sala grande produce reflexión inicial más tardía", abs(large[largeEchoFrame * 2].toInt()) > 10)
        assertTrue("sala grande no debe reflejar antes que la pequeña", abs(large[smallEchoFrame * 2].toInt()) < abs(large[largeEchoFrame * 2].toInt()))

        fun tailEnergy(data: ShortArray): Double {
            var sum = 0.0
            var count = 0
            for (frame in (rate / 2) until (rate * 3 / 2)) {
                val value = data[frame * 2].toDouble()
                sum += value * value
                count++
            }
            return sum / count
        }
        assertTrue("la sala grande debe conservar mucha más cola que la pequeña", tailEnergy(large) > tailEnergy(small) * 8.0)
    }

    @Test
    fun salaGrande_tieneColaDensaYNoUnEcoAislado() {
        val rate = 48_000
        val data = ShortArray(rate * 2 * 2)
        data[0] = 20_000
        data[1] = 20_000
        val buffer = pcm16(data)
        StereoEffectsProcessor().apply { configure(rate) }
            .process(buffer, buffer.limit(), 2, false, 0f, 3, 1f)
        val output = samples(buffer)
        var activeWindows = 0
        for (window in 0 until 12) {
            val start = (window * 20 * rate / 1000) * 2
            val end = (((window + 1) * 20 * rate / 1000) * 2).coerceAtMost(output.size)
            var energy = 0.0
            for (index in start until end step 2) {
                val value = output[index].toDouble()
                energy += value * value
            }
            if (energy > 100.0) activeWindows++
        }
        assertTrue("la sala grande debe formar una cola repartida, no un rebote aislado", activeWindows >= 6)
    }

    @Test
    fun mono_noSeExpandePeroSiRecibeReverberacion() {
        val rate = 48_000
        val data = ShortArray(rate)
        data[0] = 20_000
        val buffer = pcm16(data)
        val processor = StereoEffectsProcessor().apply { configure(rate) }
        processor.process(buffer, buffer.limit(), 1, false, 1f, 1, 0.75f)
        val output = samples(buffer)
        val echoFrame = (21 * rate) / 1000
        assertTrue("el modo de sala también debe funcionar con audio mono", abs(output[echoFrame].toInt()) > 10)
    }

    @Test
    fun intensidadCero_desactivaLaReverberacionAunqueElPresetEsteSeleccionado() {
        val original = ShortArray(4_000) { i -> if (i == 0) 15_000 else 0 }
        val buffer = pcm16(original)
        val processor = StereoEffectsProcessor().apply { configure(48_000) }
        processor.process(buffer, buffer.limit(), 2, false, 0f, 4, 0f)
        assertArrayEquals(original, samples(buffer))
    }
}
