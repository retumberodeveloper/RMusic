package com.onda.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeakLimiterTest {
    private val rate = 44_100

    private fun floatBuffer(l: FloatArray, r: FloatArray): ByteBuffer {
        val b = ByteBuffer.allocate(l.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in l.indices) { b.putFloat(l[i]); b.putFloat(r[i]) }
        b.flip(); return b
    }
    private fun readFloat(b: ByteBuffer, ch: Int): FloatArray = FloatArray(b.limit() / 8) { b.getFloat(it * 8 + ch * 4) }

    private fun thd(y: FloatArray, hz: Double, from: Int, to: Int): Double {
        var sc = 0.0; var ss = 0.0; var cc = 0.0; var sy = 0.0; var cy = 0.0; var yy = 0.0
        for (i in from until to) { val s = sin(2 * PI * hz * i / rate); val c = cos(2 * PI * hz * i / rate); val v = y[i].toDouble()
            ss += s * s; cc += c * c; sc += s * c; sy += s * v; cy += c * v; yy += v * v }
        val det = ss * cc - sc * sc; val a = (sy * cc - cy * sc) / det; val b = (cy * ss - sy * sc) / det
        val fund = a * a * ss + b * b * cc + 2 * a * b * sc
        return 10 * log10((yy - fund).coerceAtLeast(1e-18) / fund)
    }

    @Test fun conSenalPorDebajoDelTecho_noCambiaNiUnaMuestra() {
        val n = rate; val l = FloatArray(n) { (0.6 * sin(2 * PI * 200 * it / rate)).toFloat() }
        val b = floatBuffer(l, l); PeakLimiter().process(b, b.limit(), 2, true, rate)
        val y = readFloat(b, 0)
        for (i in l.indices) assertEquals("muestra $i", l[i], y[i], 0f)
    }

    @Test fun nuncaSuperaElTecho_ConUnTonoDe281VecesLaEscala() {
        for (hz in doubleArrayOf(60.0, 125.0, 1000.0, 8000.0)) {
            val n = rate * 2; val l = FloatArray(n) { (1.405 * sin(2 * PI * hz * it / rate)).toFloat() }
            val b = floatBuffer(l, l); PeakLimiter().process(b, b.limit(), 2, true, rate)
            val pico = readFloat(b, 0).maxOf { abs(it) }
            assertTrue("hz=$hz pico=$pico", pico <= PeakLimiter.CEILING + 1e-4f)
        }
    }

    @Test fun distorsionaMuchoMenosQueElRecorteDuro() {
        for (hz in doubleArrayOf(60.0, 125.0, 1000.0)) {
            val n = rate * 3; val x = FloatArray(n) { (1.405 * sin(2 * PI * hz * it / rate)).toFloat() }
            val recortada = FloatArray(n) { max(-1f, min(1f, x[it])) }
            val b = floatBuffer(x, x); PeakLimiter().process(b, b.limit(), 2, true, rate); val y = readFloat(b, 0)
            val dRecorte = thd(recortada, hz, rate, n - 2048); val dLimitador = thd(y, hz, rate, n - 2048)
            assertTrue("hz=$hz recorte=$dRecorte limitador=$dLimitador", dLimitador < dRecorte - 15.0)
        }
    }

    @Test fun laGananciaSeRecuperaDespuesDeUnPico() {
        val l = FloatArray(rate * 2) { if (it < 100) 1.6f else 0.3f }
        val lim = PeakLimiter(); val b = floatBuffer(l, l); lim.process(b, b.limit(), 2, true, rate)
        assertTrue("sin recuperar: ${lim.currentGain}", lim.currentGain > 0.999f)
    }

    @Test fun usaUnaSolaGananciaParaLosDosCanales_ConservaLaImagenEstereo() {
        val n = 4000; val l = FloatArray(n) { 1.5f }; val r = FloatArray(n) { 0.75f }
        val b = floatBuffer(l, r); PeakLimiter().process(b, b.limit(), 2, true, rate)
        val yl = readFloat(b, 0); val yr = readFloat(b, 1)
        for (i in 0 until n) assertEquals("relacion L/R en $i", 2f, yl[i] / yr[i], 1e-3f)
    }

    @Test fun conEnteros16Bits_NuncaDesbordaYRespetaElTecho() {
        val n = 20_000; val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { val v = (if ((i / 50) % 2 == 0) 32767 else -32768).toShort(); b.putShort(v); b.putShort(v) }
        b.flip(); PeakLimiter().process(b, b.limit(), 2, false, rate)
        var pico = 0
        for (i in 0 until n * 2) pico = max(pico, abs(b.getShort(i * 2).toInt()))
        assertTrue("pico=$pico", pico <= (PeakLimiter.CEILING * 32768f).toInt() + 1)
    }

    @Test fun lasMuestrasNoFinitasSeTratanComoSilencioYNoContaminanLaGanancia() {
        val l = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, 0.5f, -0.5f); val b = floatBuffer(l, l)
        val lim = PeakLimiter(); lim.process(b, b.limit(), 2, true, rate)
        assertTrue(lim.currentGain.isFinite() && lim.currentGain > 0.99f)
        assertTrue(readFloat(b, 0).all { it.isFinite() })
    }

    @Test fun conMonoYMasDeDosCanales_Funciona() {
        for (ch in intArrayOf(1, 6)) {
            val n = 2000; val b = ByteBuffer.allocate(n * ch * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(n * ch) { b.putFloat(1.9f) }; b.flip()
            PeakLimiter().process(b, b.limit(), ch, true, rate)
            var pico = 0f; for (i in 0 until n * ch) pico = max(pico, abs(b.getFloat(i * 4)))
            assertTrue("canales=$ch pico=$pico", pico <= PeakLimiter.CEILING + 1e-4f)
        }
    }

    @Test fun reiniciarDevuelveLaGananciaAUno() {
        val l = FloatArray(500) { 2f }; val lim = PeakLimiter(); val b = floatBuffer(l, l); lim.process(b, b.limit(), 2, true, rate)
        assertTrue(lim.currentGain < 1f); lim.reset(); assertEquals(1f, lim.currentGain, 0f)
    }
}
