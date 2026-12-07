package com.onda.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mide la geometria real del pulgar del interruptor, incluido el rebote del resorte (pos fuera de 0..1). */
class InterruptorTest {
    private val dp = 3f; private val W = 52f * dp; private val H = 32f * dp

    @Test fun apagado_pulgarPequenoPegadoALaIzquierda() {
        val t = switchThumbRect(W, H, 0f, 0f, dp)
        assertEquals(16f * dp, t.bottom - t.top, 0.001f)
        assertEquals(8f * dp, t.left, 0.001f)              // (32-16)/2 dp de margen
        assertEquals(t.left + 16f * dp, t.right, 0.001f)
    }

    @Test fun encendido_pulgarGrandePegadoALaDerecha() {
        val t = switchThumbRect(W, H, 1f, 0f, dp)
        assertEquals(24f * dp, t.bottom - t.top, 0.001f)
        assertEquals(W - 4f * dp, t.right, 0.001f)         // margen (32-24)/2 = 4 dp
    }

    @Test fun alPulsar_elPulgarCreceCuatroDp() {
        val a = switchThumbRect(W, H, 0f, 0f, dp); val b = switchThumbRect(W, H, 0f, 1f, dp)
        assertEquals(4f * dp, (b.bottom - b.top) - (a.bottom - a.top), 0.001f)
    }

    @Test fun nuncaSaleDeLaPista_ni_conRebote_ni_conPulsacion() {
        for (grow in listOf(0f, 0.5f, 1f)) for (i in -40..140) {
            val t = switchThumbRect(W, H, i / 100f, grow, dp)       // -0.40 .. 1.40: rebote exagerado
            assertTrue("izq pos=${i / 100f} grow=$grow", t.left >= 0f)
            assertTrue("der pos=${i / 100f} grow=$grow", t.right <= W + 0.001f)
            assertTrue("arriba", t.top >= 0f); assertTrue("abajo", t.bottom <= H + 0.001f)
            assertTrue("ancho positivo", t.right > t.left)
        }
    }

    @Test fun elViajeEsMonotonoYSeEstiraAMitadDelRecorrido() {
        val rs = (0..100).map { switchThumbRect(W, H, it / 100f, 0f, dp) }
        assertTrue(rs.zipWithNext().all { (a, b) -> b.right >= a.right - 0.001f })
        val anchoMedio = rs[50].right - rs[50].left; val anchoIni = rs[0].right - rs[0].left
        assertTrue("se estira a mitad: $anchoMedio > $anchoIni", anchoMedio > anchoIni + 5f * dp)
    }
}
