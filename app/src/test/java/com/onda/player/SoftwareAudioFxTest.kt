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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class SoftwareAudioFxTest {
    @Test
    fun legacyFiveBandProfileIsPaddedToTenBands() {
        val migrated = normalizeEqBandLevels(listOf(100, 200, 300, 400, 500))
        assertTrue("Los perfiles antiguos deben migrarse a diez bandas", migrated.size == 10)
        assertTrue("Las bandas antiguas deben conservarse", migrated.take(5) == listOf(100, 200, 300, 400, 500))
        assertTrue("Las bandas nuevas deben iniciar planas", migrated.drop(5).all { it == 0 })
    }

    @Test
    fun oversizedOrOutOfRangeProfileIsClampedToTenBands() {
        val migrated = normalizeEqBandLevels((0..15).map { it * 500 })
        assertTrue("Nunca deben quedar más de diez bandas", migrated.size == 10)
        assertTrue("Los niveles deben respetar el rango del EQ", migrated.all { it in -1500..1500 })
    }

    private fun tone(frequencyHz: Double, sampleRate: Int = 44_100, seconds: Int = 1): ByteBuffer {
        val frames = sampleRate * seconds
        return ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(frames) { i -> putFloat((0.04 * sin(2.0 * PI * frequencyHz * i / sampleRate)).toFloat()) }
        }
    }

    private fun rms(buffer: ByteBuffer): Double {
        val frames = buffer.capacity() / 4
        var sum = 0.0
        repeat(frames) { i ->
            val sample = buffer.getFloat(i * 4).toDouble()
            sum += sample * sample
        }
        return sqrt(sum / frames)
    }

    @Test
    fun bassBoostRaisesLowFrequencyEnergyInRMusicPcmPath() {
        val reference = tone(80.0)
        val boosted = tone(80.0)
        PcmToneStack().process(reference, reference.capacity(), 1, true, 44_100, SoftwareAudioFxConfig.OFF)
        PcmToneStack().process(boosted, boosted.capacity(), 1, true, 44_100, SoftwareAudioFxConfig(1, false, FloatArray(10), 9f))
        assertTrue("Bass Boost debe aumentar la energía alrededor de 80 Hz", rms(boosted) > rms(reference) * 1.5)
    }

    @Test
    fun tenBandEqualizerRaisesSelectedFrequencyBand() {
        val reference = tone(1_000.0)
        val equalized = tone(1_000.0)
        val gains = FloatArray(10).also { it[5] = 8f }
        PcmToneStack().process(reference, reference.capacity(), 1, true, 44_100, SoftwareAudioFxConfig.OFF)
        PcmToneStack().process(equalized, equalized.capacity(), 1, true, 44_100, SoftwareAudioFxConfig(2, true, gains, 0f))
        assertTrue("La banda de 1 kHz debe aumentar su energía", rms(equalized) > rms(reference) * 1.5)
    }

    // --- Alcance ajustable del Bass Boost ---

    /** Ganancia en dB que el Bass Boost da a un tono, medida con el procesador real. */
    private fun bassGainDb(hz: Double, cutoff: Float, boostDb: Float = 9f): Double {
        val reference = tone(hz); val boosted = tone(hz)
        PcmToneStack().process(reference, reference.capacity(), 1, true, 44_100, SoftwareAudioFxConfig.OFF)
        PcmToneStack().process(boosted, boosted.capacity(), 1, true, 44_100, SoftwareAudioFxConfig(1, false, FloatArray(10), boostDb, cutoff))
        return 20 * kotlin.math.log10(rms(boosted) / rms(reference))
    }

    @Test
    fun elAlcanceMueveHastaDondeSubenLosGraves() {
        // Medido con el filtro real: a 90 Hz un corte de 200 Hz da claramente mas que uno de 60 Hz.
        val corto = bassGainDb(90.0, 60f); val largo = bassGainDb(90.0, 200f)
        assertTrue("corte 60 Hz: $corto dB, corte 200 Hz: $largo dB", largo > corto + 3.0)
    }

    @Test
    fun conCualquierAlcance_elSubgraveSigueSubiendoCasiTodoElRealce() {
        for (cutoff in floatArrayOf(60f, 90f, 130f, 200f)) {
            val g = bassGainDb(40.0, cutoff)
            assertTrue("corte $cutoff Hz: $g dB a 40 Hz", g > 5.5)
        }
    }

    @Test
    fun masAlLaDelCorte_elRealceSeApaga() {
        assertTrue(bassGainDb(1_000.0, 200f) < 0.5)
        assertTrue(bassGainDb(500.0, 130f) < 0.8)
    }

    @Test
    fun elAlcancePorDefecto_EsElDeSiempre_ParaNoCambiarElSonidoDeLosPerfilesAntiguos() {
        for (hz in doubleArrayOf(40.0, 80.0, 130.0, 300.0)) {
            val antes = bassGainDb(hz, 130f); val porDefecto = run {
                val a = tone(hz); PcmToneStack().process(a, a.capacity(), 1, true, 44_100, SoftwareAudioFxConfig(1, false, FloatArray(10), 9f))
                val r = tone(hz); PcmToneStack().process(r, r.capacity(), 1, true, 44_100, SoftwareAudioFxConfig.OFF)
                20 * kotlin.math.log10(rms(a) / rms(r))
            }
            assertEquals("hz=$hz", antes, porDefecto, 1e-6)
        }
    }

    @Test
    fun unAlcanceFueraDeRango_SeAcota_YNuncaDaNaNNiInfinito() {
        for (cutoff in floatArrayOf(-50f, 0f, 10f, 5_000f, 1e9f, Float.NaN)) {
            val b = tone(80.0)
            PcmToneStack().process(b, b.capacity(), 1, true, 44_100, SoftwareAudioFxConfig(1, false, FloatArray(10), 9f, cutoff))
            assertTrue("corte $cutoff", rms(b).isFinite() && rms(b) > 0.0)
        }
    }

    @Test
    fun elFiltroEsEstableConTodosLosAlcancesYFrecuenciasDeMuestreo() {
        for (rate in intArrayOf(22_050, 44_100, 48_000, 96_000, 192_000)) for (cutoff in floatArrayOf(60f, 200f)) {
            val n = rate / 2; val b = java.nio.ByteBuffer.allocate(n * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            repeat(n) { i -> b.putFloat((0.5 * kotlin.math.sin(2 * Math.PI * 50 * i / rate)).toFloat()) }; b.rewind()
            PcmToneStack().process(b, b.capacity(), 1, true, rate, SoftwareAudioFxConfig(1, false, FloatArray(10), 10f, cutoff))
            val r = rms(b); assertTrue("fs=$rate corte=$cutoff rms=$r", r.isFinite() && r < 2.0)
        }
    }
}
