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
}
