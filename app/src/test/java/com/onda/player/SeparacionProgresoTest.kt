package com.onda.player

import org.junit.Assert.*
import org.junit.Test

/** El tiempo restante que se muestra al separar: tiene que ser un numero creible y legible, no un salto raro. */
class SeparacionProgresoTest {
    @Test fun sinTrozosHechosNoInventaUnNumero() {
        assertNull(estimateRemainingMs(0, 22, 5_000))
        assertNull(estimateRemainingMs(3, 0, 5_000))
        assertNull(estimateRemainingMs(3, 22, 0))
    }
    @Test fun alTerminarNoQuedaNada() {
        assertEquals(0L, estimateRemainingMs(22, 22, 90_000))
    }
    @Test fun repartePorLaMediaDeLosTrozosHechos() {
        // 2 trozos en 20 s => 10 s por trozo; faltan 20 => 200 s
        assertEquals(200_000L, estimateRemainingMs(2, 22, 20_000))
    }
    @Test fun noDaNegativosSiSePasaDelTotal() {
        assertEquals(0L, estimateRemainingMs(30, 22, 90_000))
    }
    @Test fun elTextoEsLegible() {
        assertEquals("menos de 10 s", formatRemaining(4_000))
        assertEquals("unos 40 s", formatRemaining(42_000))
        assertEquals("unos 3 min", formatRemaining(180_000))
        assertEquals("unos 8 min", formatRemaining(7 * 60_000L + 40_000L))
        assertEquals("mas de 1 h", formatRemaining(4_000_000))
    }
    @Test fun elTextoNuncaDiceCeroNiNegativo() {
        assertEquals("menos de 10 s", formatRemaining(0))
        assertEquals("menos de 10 s", formatRemaining(-5_000))
    }

    @Test fun sinContarElPrimerTrozoConUnSoloTrozoNoHayMedida() {
        assertNull(estimateRemainingSkippingFirst(1, 22, 60_000, 60_000))
        assertNull(estimateRemainingSkippingFirst(0, 22, 0, 0))
    }
    @Test fun elPrimerTrozoLentoNoInflaLaEstimacion() {
        // primer trozo 60 s (con la comparacion GPU/CPU), luego 5 s por trozo; 3 hechos, faltan 19
        val conPrimero = estimateRemainingMs(3, 22, 70_000)!!
        val sinPrimero = estimateRemainingSkippingFirst(3, 22, 60_000, 70_000)!!
        assertEquals(5_000L * 19, sinPrimero)
        assertTrue("debe ser mucho menor que la estimacion que cuenta el primero", sinPrimero < conPrimero / 3)
    }
    @Test fun alTerminarNoQuedaNadaSinContarElPrimero() {
        assertEquals(0L, estimateRemainingSkippingFirst(22, 22, 60_000, 160_000))
    }
    @Test fun nuncaDaNegativosSiElPrimerTrozoEsMasLargoQueElTotal() {
        val r = estimateRemainingSkippingFirst(3, 22, 90_000, 80_000)!!
        assertTrue(r >= 0)
    }
}
