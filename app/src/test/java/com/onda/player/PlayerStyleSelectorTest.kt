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

class PlayerStyleSelectorTest {
    private val S = PlayerStyleSelector
    private val stride = 300f

    @Test fun elOrdenVisualCoincideConElDeAjustes() {
        assertEquals(listOf("RMusic 1", "Tocadiscos", "Simple", "RMusic 2"), S.NAMES.toList())
        assertEquals(listOf(3, 1, 2, 0), S.CODES.toList())
        assertEquals(4, S.COUNT)
    }
    @Test fun cadaCodigoInternoTieneSuPosicionYVuelve() {
        for (code in S.CODES) assertEquals(code, S.codeAt(S.indexOfCode(code)))
        assertEquals(0, S.indexOfCode(3)); assertEquals(3, S.indexOfCode(0))
    }
    @Test fun unCodigoDesconocidoNoRevienta() {
        assertEquals(0, S.indexOfCode(99)); assertEquals(0, S.indexOfCode(-1))
        assertEquals(3, S.codeAt(-5)); assertEquals(0, S.codeAt(99)); assertEquals("RMusic 2", S.nameAt(99))
    }
    @Test fun sinMoverseQuedaLaMismaTarjeta() {
        for (i in 0..3) assertEquals(i, S.centeredIndex(i, 0f, stride))
    }
    @Test fun arrastrarALaIzquierdaAvanzaYALaDerechaRetrocede() {
        assertEquals(2, S.centeredIndex(1, -stride, stride))
        assertEquals(0, S.centeredIndex(1, stride, stride))
    }
    @Test fun lasTarjetasSeCambianAlPasarLaMitad() {
        assertEquals(1, S.centeredIndex(1, -stride * 0.49f, stride))
        assertEquals(2, S.centeredIndex(1, -stride * 0.51f, stride))
    }
    @Test fun nuncaDevuelveUnIndiceFueraDeRango() {
        for (start in 0..3) for (off in listOf(-99999f, -stride * 10, -1f, 0f, 1f, stride * 10, 99999f)) {
            val i = S.centeredIndex(start, off, stride); assertTrue("start=$start off=$off i=$i", i in 0..3)
        }
    }
    @Test fun valoresRarosNoRompenNada() {
        assertEquals(2, S.centeredIndex(2, Float.NaN, stride))
        assertEquals(2, S.centeredIndex(2, 100f, 0f)); assertEquals(2, S.centeredIndex(2, 100f, -5f))
        assertEquals(0f, S.clampOffset(1, Float.NaN, stride), 0f); assertEquals(0f, S.clampOffset(1, 50f, 0f), 0f)
        assertEquals(1, S.settleIndex(1, 0f, Float.NaN, stride)); assertEquals(1, S.settleIndex(1, 0f, 5000f, 0f))
    }
    @Test fun elBordeTieneResistenciaPeroNoSeSaleDeLaPantalla() {
        // en la primera tarjeta no se puede arrastrar mucho a la derecha
        val over = S.clampOffset(0, 5000f, stride)
        assertTrue(over > 0f); assertTrue("over=$over", over <= stride * 0.25f + 0.001f)
        val overLeft = S.clampOffset(3, -5000f, stride)
        assertTrue(overLeft < 0f); assertTrue(overLeft >= -stride * 0.25f - 0.001f)
    }
    @Test fun dentroDelRangoElOffsetNoSeToca() {
        assertEquals(-123f, S.clampOffset(1, -123f, stride), 0f)
        assertEquals(stride, S.clampOffset(1, stride, stride), 0f)             // llegar justo a la anterior es valido
    }
    @Test fun laResistenciaCreceYSeFrena() {
        val a = S.rubber(10f, 75f); val b = S.rubber(100f, 75f); val c = S.rubber(100000f, 75f)
        assertTrue(a in 0f..b); assertTrue(b < c); assertTrue(c <= 75f)
        assertEquals(0f, S.rubber(-4f, 75f), 0f); assertEquals(0f, S.rubber(4f, 0f), 0f)
    }
    @Test fun alSoltarDespacioGanaLaMasCercana() {
        assertEquals(2, S.settleIndex(1, -stride * 0.7f, 100f, stride))
        assertEquals(1, S.settleIndex(1, -stride * 0.3f, -100f, stride))
    }
    @Test fun unEmpujonRapidoSaltaALaVecinaAunqueElArrastreSeaCorto() {
        assertEquals(2, S.settleIndex(1, -stride * 0.1f, -2500f, stride))      // dedo a la izquierda, rapido: siguiente
        assertEquals(0, S.settleIndex(1, stride * 0.1f, 2500f, stride))        // dedo a la derecha, rapido: anterior
    }
    @Test fun unEmpujonNoRetrocedeSiElArrastreYaIbaMasLejos() {
        assertEquals(3, S.settleIndex(1, -stride * 1.9f, -2500f, stride))      // ya estaba casi en la 3: se queda ahi
    }
    @Test fun unEmpujonContrarioAlArrastreVaALaVecinaDelEmpujon() {
        // arrastro un poco a la izquierda pero lanzo fuerte a la derecha: va a la anterior
        assertEquals(0, S.settleIndex(1, -stride * 0.2f, 3000f, stride))
    }
    @Test fun unEmpujonEnElBordeNoSeSale() {
        assertEquals(0, S.settleIndex(0, 0f, 9000f, stride)); assertEquals(3, S.settleIndex(3, 0f, -9000f, stride))
    }
    @Test fun unEmpujonLentoNoCuentaComoEmpujon() {
        assertEquals(1, S.settleIndex(1, -stride * 0.1f, -400f, stride))
    }
    @Test fun elOffsetDeUnaTarjetaLaDejaCentradaYVuelve() {
        for (a in 0..3) for (b in 0..3) assertEquals("$a->$b", b, S.centeredIndex(a, S.offsetFor(a, b, stride), stride))
    }
    @Test fun mantenerExigeTiempoYQuietud() {
        assertTrue(S.isHold(450, 3f, slopPx = 8f)); assertTrue(S.isHold(900, 0f, slopPx = 8f))
        assertFalse(S.isHold(449, 0f, slopPx = 8f)); assertFalse(S.isHold(900, 9f, slopPx = 8f))
    }
    @Test fun laVibracionSubeDeSuaveAFuerteSinPasarse() {
        val a = (0 until 8).map { S.rampAmplitude(it, 8) }
        assertEquals(a.sorted(), a); assertTrue(a.first() < 40); assertTrue(a.last() == 255)
        assertTrue(a.all { it in 1..255 }); assertEquals(1, S.rampAmplitude(0, 0)); assertEquals(255, S.rampAmplitude(99, 8))
    }
}
