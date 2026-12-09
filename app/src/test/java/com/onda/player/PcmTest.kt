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

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pruebas de Pcm (el mismo código que usa OndaAudioProcessor). El audio se SINTETIZA aquí (tono 1 kHz + barrido + ruido
 * determinista), así no depende de archivos externos: cualquiera puede ejecutar `./gradlew testDebugUnitTest`.
 */
class PcmTest {
    private val frames = 48000                                   // 1 s estéreo a 48 kHz

    /** Señal estéreo determinista en float: L = tono 1 kHz + barrido + ruido, R = 0,6·L. Rango ±0,9. */
    private val src: FloatArray = FloatArray(frames * 2).also {
        var seed = 12345L
        for (i in 0 until frames) {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            val noise = ((seed shr 33).toInt() / 2147483648.0 - 0.5) * 0.1
            val sweep = sin(2 * PI * (40.0 + 5980.0 * i / frames) * i / 48000.0) * 0.3
            val l = (sin(2 * PI * 1000.0 * i / 48000.0) * 0.45 + sweep + noise).toFloat().coerceIn(-0.9f, 0.9f)
            it[i * 2] = l; it[i * 2 + 1] = l * 0.6f
        }
    }

    private fun floatBytes(a: FloatArray) = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> a.forEach { b.putFloat(it) } }.array()
    private fun shortBytes(a: ShortArray) = ByteBuffer.allocate(a.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> a.forEach { b.putShort(it) } }.array()
    private val s16: ShortArray = ShortArray(src.size) { (src[it] * 32767f).toInt().toShort() }
    private val f32: ByteArray = floatBytes(src)
    private val b16: ByteArray = shortBytes(s16)

    /** Reproduce el contrato de AudioProcessor: lo que el procesador NO consume se vuelve a presentar con los datos siguientes. */
    private fun run(all: ByteArray, isFloat: Boolean, bal: Float, chunk: Int, channels: Int = 2, outputGain: Float = 1f, sink: (Float) -> Unit = {}): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var pend = ByteArray(0); var pos = 0
        while (pos < all.size || pend.isNotEmpty()) {
            val n = minOf(chunk, all.size - pos)
            val data = pend + all.copyOfRange(pos, pos + n); pos += n
            val inp = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val o = ByteBuffer.allocate(data.size).order(ByteOrder.LITTLE_ENDIAN)
            val used = Pcm.process(inp, o, data.size, channels, isFloat, bal, outputGain, sink)
            o.flip(); out.write(o.array(), 0, o.limit())
            pend = data.copyOfRange(used, data.size)
            if (n == 0 && used == 0) break
        }
        return out.toByteArray()
    }
    private fun f(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).let { x -> FloatArray(b.size / 4) { x.getFloat(it * 4) } }
    private fun s(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).let { x -> ShortArray(b.size / 2) { x.getShort(it * 2) } }
    private fun rmsDb(x: DoubleArray) = 20 * log10(sqrt(x.sumOf { it * it } / x.size) + 1e-12)

    // ── 16 bit ──
    @Test fun pcm16_sinBalance_esIdenticoBitABit() = assertArrayEquals(b16, run(b16, false, 0f, 4096))
    @Test fun pcm16_balance_bajaElIzquierdo6dB() {
        val o = s(run(b16, false, 0.5f, 4096)); val ref = s(b16)
        val l0 = rmsDb(DoubleArray(frames) { ref[it * 2] / 32768.0 }); val l1 = rmsDb(DoubleArray(frames) { o[it * 2] / 32768.0 })
        val r0 = rmsDb(DoubleArray(frames) { ref[it * 2 + 1] / 32768.0 }); val r1 = rmsDb(DoubleArray(frames) { o[it * 2 + 1] / 32768.0 })
        assertEquals(-6.02, l1 - l0, 0.1); assertEquals(0.0, r1 - r0, 0.001)
    }
    @Test fun pcm16_balanceDerecho_bajaElDerecho() {
        val o = s(run(b16, false, -0.5f, 4096)); val ref = s(b16)
        assertEquals(0.0, rmsDb(DoubleArray(frames) { o[it * 2] / 32768.0 }) - rmsDb(DoubleArray(frames) { ref[it * 2] / 32768.0 }), 0.001)
        assertEquals(-6.02, rmsDb(DoubleArray(frames) { o[it * 2 + 1] / 32768.0 }) - rmsDb(DoubleArray(frames) { ref[it * 2 + 1] / 32768.0 }), 0.1)
    }
    @Test fun pcm16_noSeSaturaConPicosMaximos() {
        val pico = shortBytes(shortArrayOf(32767, -32768, 32767, -32768))
        val o = s(run(pico, false, 0.3f, 4)); assertTrue(o.all { it in -32768..32767 })
    }
    @Test fun pcm16_gananciaGlobalReduceLaAmplitudSinRomperLaTrama() {
        val source = shortBytes(shortArrayOf(20_000, -20_000, 10_000, -10_000))
        assertArrayEquals(shortArrayOf(10_000, -10_000, 5_000, -5_000), s(run(source, false, 0f, 8, outputGain = 0.5f)))
    }

    // ── Float ──
    @Test fun float_sinBalance_esIdenticoBitABit() = assertArrayEquals(f32, run(f32, true, 0f, 4096))
    @Test fun float_vs16bit_mismoResultadoConBalance() {
        val a = s(run(b16, false, 0.5f, 4096)); val b = f(run(f32, true, 0.5f, 4096))
        var m = 0.0; for (i in a.indices) m = maxOf(m, abs(a[i] / 32768.0 - b[i]))
        assertTrue("diferencia máxima $m", m < 1e-4)
    }
    @Test fun float_picoDe9dB_noSeRecorta() {
        val pico = floatBytes(FloatArray(2000) { (3.0 * sin(2 * PI * 440 * (it / 2) / 48000.0)).toFloat() })
        val o = f(run(pico, true, 0f, 4096)); assertEquals(3.0f, o.maxOf { abs(it) }, 0.01f)
    }
    @Test fun float_gananciaGlobalAtenuaLaSalida() {
        val source = floatBytes(floatArrayOf(0.8f, -0.8f, 0.4f, -0.4f))
        assertArrayEquals(floatArrayOf(0.4f, -0.4f, 0.2f, -0.2f), f(run(source, true, 0f, 16, outputGain = 0.5f)), 1e-6f)
    }
    @Test fun float_elAnalisisQuedaAcotado() {
        val pico = floatBytes(FloatArray(2000) { 50f }); var mx = 0f
        run(pico, true, 0f, 4096) { mx = maxOf(mx, abs(it)) }
        assertTrue("análisis acotado a ±4,0 FS, fue $mx", mx <= 4f * 32768f + 1)
    }
    @Test fun float_silencioSigueSiendoSilencio() = assertTrue(f(run(ByteArray(4000), true, 0.7f, 4000)).all { it == 0f })

    // ── Búferes incompletos ──
    @Test fun float_buferesPartidos_salidaIdentica() { for (c in intArrayOf(1, 2, 3, 5, 7, 4097, 9999)) assertArrayEquals("chunk $c", f32, run(f32, true, 0f, c)) }
    @Test fun pcm16_buferesPartidos_salidaIdentica() { for (c in intArrayOf(1, 3, 5, 4097, 9999)) assertArrayEquals("chunk $c", b16, run(b16, false, 0f, c)) }
    @Test fun buferesPartidos_conBalance_noIntercambianCanales() {
        val r16 = run(b16, false, 0.5f, 1 shl 20); val rf = run(f32, true, 0.5f, 1 shl 20)
        for (c in intArrayOf(1, 3, 7, 4097)) { assertArrayEquals("16 bit chunk $c", r16, run(b16, false, 0.5f, c)); assertArrayEquals("float chunk $c", rf, run(f32, true, 0.5f, c)) }
    }
    @Test fun noConsumeUnaTramaIncompleta() {
        val inp = ByteBuffer.wrap(ByteArray(7)).order(ByteOrder.LITTLE_ENDIAN); val o = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
        val used = Pcm.process(inp, o, 7, 2, true, 0f) { }
        assertEquals("7 bytes float estéreo = 0 tramas completas (trama = 8 B)", 0, used); assertEquals(0, inp.position()); assertEquals(0, o.position())
    }

    // ── NaN e infinitos ──
    @Test fun float_nanEInfinitos_noLlegaNiASalidaNiAlAnalisis() {
        // Tramas (L,R): (NaN,0.5) (+Inf,-0.25) (-Inf,0.1) (NaN,0.2) (0.4,0.4)
        val bad = floatBytes(floatArrayOf(Float.NaN, 0.5f, Float.POSITIVE_INFINITY, -0.25f, Float.NEGATIVE_INFINITY, 0.1f, Float.NaN, 0.2f, 0.4f, 0.4f))
        val an = ArrayList<Float>(); val o = f(run(bad, true, 0.3f, 40) { an.add(it) })   // balance 0,3 => L x0,7, R intacto
        assertTrue("salida finita", o.all { it.isFinite() }); assertTrue("análisis finito", an.all { it.isFinite() })
        assertEquals("NaN en L -> 0", 0f, o[0], 0f); assertEquals("+Inf en L -> 0", 0f, o[2], 0f)
        assertEquals("-Inf en L -> 0", 0f, o[4], 0f); assertEquals("NaN en L -> 0", 0f, o[6], 0f)
        assertEquals("R conserva su valor", 0.5f, o[1], 1e-6f); assertEquals(-0.25f, o[3], 1e-6f)
        assertEquals("L finito recibe el balance", 0.4f * 0.7f, o[8], 1e-6f); assertEquals("R finito intacto", 0.4f, o[9], 1e-6f)
        assertEquals("5 tramas analizadas", 5, an.size)
    }
    @Test fun float_nanNoContaminaElAnalisisPosterior() {
        val a = FloatArray(400) { if (it == 10) Float.NaN else 0.3f }
        val an = ArrayList<Float>(); run(floatBytes(a), true, 0f, 1600) { an.add(it) }
        assertTrue(an.all { it.isFinite() }); assertTrue("el análisis posterior sigue vivo", an.last() > 1000f)
    }

    // ── Otros canales ──
    @Test fun mono_noAplicaBalance() = assertArrayEquals(f32.copyOf(4000), run(f32.copyOf(4000), true, 0.8f, 4000, channels = 1))
    @Test fun surround_6canales_conservaAlineacion() {
        val x = floatBytes(FloatArray(6 * 100) { it.toFloat() / 1000f })
        for (c in intArrayOf(7, 24, 25, 4097)) assertArrayEquals("chunk $c", x, run(x, true, 0.5f, c, channels = 6))
    }
}
