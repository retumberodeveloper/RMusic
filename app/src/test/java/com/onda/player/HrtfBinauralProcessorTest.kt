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

import android.app.Application
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class HrtfBinauralProcessorTest {
    private fun loadMeasuredBank() {
        val app = RuntimeEnvironment.getApplication() as Application
        assertTrue("el banco SADIE II debe cargarse desde assets", HrtfMeasuredData.load(app))
    }

    @Test
    fun databaseContainsMeasuredFiltersForSupportedMusicRates() {
        loadMeasuredBank()
        listOf(32_000, 44_100, 48_000, 88_200, 96_000).forEach { rate ->
            assertNotNull("falta banco para $rate Hz", HrtfMeasuredData.bankFor(rate))
        }
        assertTrue("192 kHz no debe reutilizar filtros de otra frecuencia", HrtfMeasuredData.bankFor(192_000) == null)
    }

    @Test
    fun measuredHrtfCreatesDistinctLeftAndRightEarResponses() {
        loadMeasuredBank()
        val hrtf = HrtfBinauralProcessor().apply { configure(48_000) }
        assertTrue(hrtf.isAvailable)
        hrtf.setVirtualSpeakerWidth(60f)
        hrtf.advanceFilterMorph()
        var leftEnergy = 0.0
        var rightEnergy = 0.0
        var stereoDifference = 0.0
        repeat(256) { frame ->
            hrtf.processFrame(if (frame == 0) 0.5f else 0f, 0f)
            leftEnergy += hrtf.leftOut * hrtf.leftOut
            rightEnergy += hrtf.rightOut * hrtf.rightOut
            stereoDifference += abs(hrtf.leftOut - hrtf.rightOut)
        }
        assertTrue("HRTF no produjo respuesta audible", leftEnergy > 1e-7)
        assertTrue("la respuesta binaural debe llegar a ambos oídos", rightEnergy > 1e-8)
        assertTrue("los dos oídos no deben recibir la misma respuesta", stereoDifference > 0.01)
    }

    @Test
    fun virtualSpeakerWidthChangesTheBinauralFilterResponse() {
        loadMeasuredBank()
        fun render(width: Float): FloatArray {
            val hrtf = HrtfBinauralProcessor().apply { configure(48_000); setVirtualSpeakerWidth(width); advanceFilterMorph() }
            val result = FloatArray(512)
            repeat(result.size) { i ->
                hrtf.processFrame(if (i == 0) 0.35f else 0f, if (i == 0) 0.12f else 0f)
                result[i] = hrtf.leftOut - hrtf.rightOut
            }
            return result
        }
        val narrow = render(30f)
        val wide = render(120f)
        var difference = 0.0
        for (i in narrow.indices) difference += abs(narrow[i] - wide[i])
        assertTrue("el ángulo debe cambiar realmente la respuesta HRTF", difference > 0.001)
    }

    @Test
    fun centeredMonoMaterialRemainsCenteredBetweenBothEars() {
        loadMeasuredBank()
        val hrtf = HrtfBinauralProcessor().apply { configure(48_000) }
        var maxDifference = 0f
        repeat(256) { frame ->
            val sample = if (frame == 0) 0.4f else 0f
            hrtf.processFrame(sample, sample)
            maxDifference = maxOf(maxDifference, abs(hrtf.leftOut - hrtf.rightOut))
        }
        assertTrue("una fuente central simétrica debe permanecer centrada", maxDifference < 0.0001f)
    }


    @Test
    fun movingMonoSourceUsesMeasuredHrtfAndMirrorsLeftRight() {
        loadMeasuredBank()
        fun render(azimuth: Float): Pair<FloatArray, FloatArray> {
            val hrtf = HrtfBinauralProcessor().apply {
                configure(48_000)
                setSourceAzimuthDegrees(azimuth)
                advanceFilterMorph()
            }
            val left = FloatArray(256)
            val right = FloatArray(256)
            repeat(256) { frame ->
                hrtf.processMonoFrame(if (frame == 0) 0.5f else 0f)
                left[frame] = hrtf.leftOut
                right[frame] = hrtf.rightOut
            }
            return left to right
        }
        val fromLeft = render(-55f)
        val fromRight = render(55f)
        var mirrorError = 0.0
        var leftNearEnergy = 0.0
        var rightNearEnergy = 0.0
        for (i in fromLeft.first.indices) {
            mirrorError += abs(fromLeft.first[i] - fromRight.second[i])
            mirrorError += abs(fromLeft.second[i] - fromRight.first[i])
            leftNearEnergy += fromLeft.first[i] * fromLeft.first[i]
            rightNearEnergy += fromRight.second[i] * fromRight.second[i]
        }
        assertTrue("las posiciones opuestas deben ser espejos binaurales", mirrorError < 0.0001)
        assertTrue("el renderer móvil debe producir energía en ambos oídos", leftNearEnergy > 1e-7 && rightNearEnergy > 1e-7)
    }

    @Test
    fun hrtfIsBitExactBypassWhenIntensityIsZero() {
        loadMeasuredBank()
        val original = ShortArray(4_000) { i -> ((i * 173) % 20_000 - 10_000).toShort() }
        val buffer = ByteBuffer.allocate(original.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        original.forEach { buffer.putShort(it) }
        buffer.flip()
        StereoEffectsProcessor().apply { configure(48_000) }
            .process(buffer, buffer.limit(), 2, false, 0f, 0, 0f, 0f, 60f)
        val actual = ShortArray(original.size) { buffer.getShort(it * 2) }
        assertArrayEquals(original, actual)
    }


    @Test
    fun audio8dUsesTheMeasuredHrtfWhenFixedHrtfToggleIsOff() {
        loadMeasuredBank()
        val frames = 48_000
        val original = ShortArray(frames * 2)
        for (frame in 0 until frames) {
            val value = (7_000.0 * kotlin.math.sin(2.0 * Math.PI * 440.0 * frame / 48_000.0)).toInt().toShort()
            original[frame * 2] = value
            original[frame * 2 + 1] = value
        }
        val buffer = ByteBuffer.allocate(original.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        original.forEach { buffer.putShort(it) }
        buffer.flip()
        StereoEffectsProcessor().apply { configure(48_000) }
            .process(buffer, buffer.limit(), 2, false, 0f, 0, 0f, 0f, 60f, true, 0.9f)
        var changed = 0
        var stereoDifference = 0.0
        var maxAbs = 0
        for (frame in 0 until frames) {
            val left = buffer.getShort(frame * 4).toInt()
            val right = buffer.getShort(frame * 4 + 2).toInt()
            if (left != original[frame * 2].toInt() || right != original[frame * 2 + 1].toInt()) changed++
            stereoDifference += abs((left - right).toDouble())
            maxAbs = maxOf(maxAbs, abs(left), abs(right))
        }
        assertTrue("Audio 8D debe pasar por el HRTF aun con HRTF fijo desactivado", changed > frames / 3)
        assertTrue("el movimiento binaural debe crear diferencia entre oídos", stereoDifference > 1_000.0)
        assertTrue("la salida debe permanecer dentro de PCM16", maxAbs <= Short.MAX_VALUE)
    }

    @Test
    fun activeHrtfChangesStereoPcmWithoutProducingInvalidSamples() {
        loadMeasuredBank()
        val original = ShortArray(4_096) { i ->
            val frame = i / 2
            val wave = (8_000.0 * kotlin.math.sin(2.0 * Math.PI * 440.0 * frame / 48_000.0)).toInt()
            (if (i % 2 == 0) wave else wave / 2).toShort()
        }
        val buffer = ByteBuffer.allocate(original.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        original.forEach { buffer.putShort(it) }
        buffer.flip()
        StereoEffectsProcessor().apply { configure(48_000) }
            .process(buffer, buffer.limit(), 2, false, 0f, 0, 0f, 0.85f, 90f)
        var changed = 0
        var maxAbs = 0
        for (i in original.indices) {
            val sample = buffer.getShort(i * 2).toInt()
            if (sample != original[i].toInt()) changed++
            maxAbs = maxOf(maxAbs, abs(sample))
        }
        assertTrue("el PCM estéreo debe pasar por el renderer HRTF", changed > original.size / 3)
        assertTrue("el procesador debe limitar al rango PCM16", maxAbs <= Short.MAX_VALUE)
    }
}
