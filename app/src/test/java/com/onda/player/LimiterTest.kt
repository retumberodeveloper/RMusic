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
import kotlin.math.abs
import kotlin.math.sin

/** El limitador tiene que evitar que la señal pase del techo, sin tocar lo que ya está por debajo. */
class LimiterTest {
    private fun seno(amplitud: Float, frames: Int, sampleRate: Int = 44_100): Pair<FloatArray, FloatArray> {
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        for (i in 0 until frames) {
            val v = (amplitud * sin(2.0 * PI * 440.0 * i / sampleRate)).toFloat()
            l[i] = v
            r[i] = v
        }
        return l to r
    }

    private fun pico(a: FloatArray, b: FloatArray) = (0 until a.size).maxOf { maxOf(abs(a[it]), abs(b[it])) }

    @Test fun sinEncenderNoTocaNada() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = false
        val (l, r) = seno(1.6f, 4096)
        val copiaL = l.copyOf()
        lim.process(l, r, l.size)
        assertEquals("con el limitador apagado la señal no cambia", copiaL.toList(), l.toList())
    }

    @Test fun elPicoNuncaPasaDelTecho() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = true
        lim.ceilingDb = -1f
        val (l, r) = seno(2.4f, 44_100)          // señal muy por encima del techo
        lim.process(l, r, l.size)
        val techo = Math.pow(10.0, -1.0 / 20.0).toFloat()
        assertTrue("el pico queda por debajo del techo", pico(l, r) <= techo + 0.01f)
        assertTrue("el limitador informa que está trabajando", LimiterMeter.reductionDb > 0f)
    }

    @Test fun loQueYaEstaBajoNoSeToca() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = true
        lim.ceilingDb = -0.3f
        val (l, r) = seno(0.2f, 8192)            // señal suave: no hay nada que limitar
        val copia = l.copyOf()
        lim.process(l, r, l.size)
        assertEquals("una señal suave sale igual", copia.toList(), l.toList())
        assertEquals("no hay reducción", 0f, LimiterMeter.reductionDb, 0.001f)
    }

    @Test fun elEstereoSeBajaJunto() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = true
        lim.ceilingDb = -3f
        // Canal izquierdo fuerte y derecho flojo: el limitador debe bajar los dos para no mover la imagen estéreo.
        val l = FloatArray(2048) { 1.5f }
        val r = FloatArray(2048) { 0.5f }
        lim.process(l, r, l.size)
        val ratioAntes = 0.5f / 1.5f
        val ratioDespues = r[2047] / l[2047]
        assertEquals("la proporción entre canales se mantiene", ratioAntes, ratioDespues, 0.02f)
        assertTrue("el canal fuerte quedó bajo el techo", l[2047] <= Math.pow(10.0, -3.0 / 20.0).toFloat() + 0.02f)
    }

    @Test fun elMedidorVuelveASilencio() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = true
        val (l, r) = seno(3f, 8192)
        lim.process(l, r, l.size)
        assertTrue(LimiterMeter.reductionDb > 0f)
        lim.reset()
        assertEquals(0f, LimiterMeter.reductionDb, 0.001f)
        assertEquals(1f, lim.currentGain(), 0.001f)
    }

    @Test fun elTechoSeRespetaEnPcm16() {
        val lim = PeakLimiter()
        lim.configure(44_100, 2)
        lim.enabled = true
        lim.ceilingDb = -2f
        val frames = 8192
        val buf = java.nio.ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            buf.putShort((1.9f * 32767).toInt().coerceIn(-32768, 32767).toShort())
            buf.putShort((1.9f * 32767).toInt().coerceIn(-32768, 32767).toShort())
        }
        lim.processPcm16(buf, buf.capacity())
        buf.rewind()
        var pico = 0
        for (i in 0 until frames * 2) pico = maxOf(pico, abs(buf.getShort(i * 2).toInt()))
        val techo = (Math.pow(10.0, -2.0 / 20.0) * 32767).toInt()
        assertTrue("PCM 16-bit también queda bajo el techo ($pico <= $techo)", pico <= techo + 400)
    }
}
