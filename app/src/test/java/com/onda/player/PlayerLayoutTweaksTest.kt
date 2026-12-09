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

class PlayerLayoutTweaksTest {
    private val H = 800f

    @Test fun conCeroTodoQuedaIgualQueAntes() {
        assertEquals(0f, PlayerLayoutTweaks.offsetDp(0f), 0f)
        assertEquals(0.46f, PlayerLayoutTweaks.coverFraction(0.46f, 0f, H), 0f)
        assertEquals(0.56f, PlayerLayoutTweaks.coverFraction(0.56f, 0f, H), 0f)
        assertTrue(PlayerLayoutTweaks.isDefault(0f))
    }
    @Test fun elDesplazamientoRespetaSusLimitesEnAmbosSentidos() {
        assertEquals(-PlayerLayoutTweaks.MAX_UP_DP, PlayerLayoutTweaks.offsetDp(-1f), 0.001f)
        assertEquals(PlayerLayoutTweaks.MAX_DOWN_DP, PlayerLayoutTweaks.offsetDp(1f), 0.001f)
        assertEquals(PlayerLayoutTweaks.offsetDp(1f), PlayerLayoutTweaks.offsetDp(5f), 0f)      // se recorta
        assertEquals(PlayerLayoutTweaks.offsetDp(-1f), PlayerLayoutTweaks.offsetDp(-9f), 0f)
    }
    @Test fun valoresRarosNoRompenNada() {
        assertEquals(0f, PlayerLayoutTweaks.clamp(Float.NaN), 0f)
        assertEquals(1f, PlayerLayoutTweaks.clamp(Float.POSITIVE_INFINITY), 0f)
        assertEquals(-1f, PlayerLayoutTweaks.clamp(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0.46f, PlayerLayoutTweaks.coverFraction(0.46f, 0.7f, 0f), 0f)               // alto 0: no divide
        assertEquals(0.46f, PlayerLayoutTweaks.coverFraction(0.46f, 0.7f, -50f), 0f)
    }
    @Test fun siElBloqueSubeLaCaratulaSeAchicaYAlReves() {
        val base = 0.46f
        assertTrue(PlayerLayoutTweaks.coverFraction(base, -0.5f, H) < base)
        assertTrue(PlayerLayoutTweaks.coverFraction(base, 0.5f, H) > base)
    }
    @Test fun laCaratulaPierdeExactamenteLoQueGanaElBloque() {
        // el bloque sube 48 dp en una zona de 800 dp: la caratula pierde 48/800 = 0.06
        val f = PlayerLayoutTweaks.coverFraction(0.46f, -0.5f, H)
        assertEquals(0.46f - 48f / 800f, f, 0.0005f)
    }
    @Test fun laCaratulaNuncaDesapareceNiTapaLosControles() {
        for (s in listOf(-1f, -0.75f, -0.25f, 0f, 0.25f, 0.75f, 1f)) for (base in listOf(0.46f, 0.56f)) for (h in listOf(360f, 640f, 800f, 1000f)) {
            val f = PlayerLayoutTweaks.coverFraction(base, s, h)
            assertTrue("s=$s base=$base h=$h f=$f", f >= PlayerLayoutTweaks.MIN_COVER_FRACTION - 1e-6f && f <= PlayerLayoutTweaks.MAX_COVER_FRACTION + 1e-6f)
        }
    }
    @Test fun enPantallasChicasLosLimitesTambienProtegen() {
        // en una pantalla de 360 dp, subir 96 dp seria 0.27: el minimo lo frena en 0.30
        assertEquals(PlayerLayoutTweaks.MIN_COVER_FRACTION, PlayerLayoutTweaks.coverFraction(0.46f, -1f, 220f), 0.0001f)
    }
    @Test fun unaBaseFueraDeRangoNoSeEmpeoraPorLosLimites() {
        assertEquals(0.20f, PlayerLayoutTweaks.coverFraction(0.20f, 0f, H), 0f)
        assertEquals(0.80f, PlayerLayoutTweaks.coverFraction(0.80f, 0f, H), 0f)
    }
    @Test fun arrastrarHaciaArribaSubeElBloque_yHaciaAbajoLoBaja() {
        val d = 3f
        val sube = PlayerLayoutTweaks.shiftAfterDrag(0f, -d * 48f, d)       // 48 dp hacia arriba
        val baja = PlayerLayoutTweaks.shiftAfterDrag(0f, d * 20f, d)        // 20 dp hacia abajo
        assertEquals(-0.5f, sube, 0.001f)
        assertEquals(0.5f, baja, 0.001f)
    }
    @Test fun arrastrarMuchoNoPasaDeLosTopes() {
        assertEquals(-1f, PlayerLayoutTweaks.shiftAfterDrag(0f, -100000f, 3f), 0f)
        assertEquals(1f, PlayerLayoutTweaks.shiftAfterDrag(0f, 100000f, 3f), 0f)
        assertEquals(0f, PlayerLayoutTweaks.shiftAfterDrag(0f, 0f, 3f), 0f)
    }
    @Test fun elArrastreParteDeLaPosicionActual() {
        val s0 = -0.5f                                                        // ya esta 48 dp arriba
        val s1 = PlayerLayoutTweaks.shiftAfterDrag(s0, 3f * 48f, 3f)          // lo bajo 48 dp: vuelve al centro
        assertEquals(0f, s1, 0.001f)
    }
    @Test fun densidadInvalidaNoDividePorCero() {
        assertEquals(0.3f, PlayerLayoutTweaks.shiftAfterDrag(0.3f, 500f, 0f), 0f)
        assertEquals(0.3f, PlayerLayoutTweaks.shiftAfterDrag(0.3f, 500f, -2f), 0f)
    }
    @Test fun idaYVueltaDelArrastreEsConsistenteConElOffset() {
        for (s in listOf(-1f, -0.6f, -0.1f, 0f, 0.2f, 0.9f, 1f)) {
            val dp = PlayerLayoutTweaks.offsetDp(s)
            val back = PlayerLayoutTweaks.shiftAfterDrag(0f, dp * 2.5f, 2.5f)
            assertEquals("s=$s", s, back, 0.001f)
        }
    }
    @Test fun restablecerSoloSeMuestraSiHayCambio() {
        assertTrue(PlayerLayoutTweaks.isDefault(0.001f)); assertFalse(PlayerLayoutTweaks.isDefault(0.2f)); assertFalse(PlayerLayoutTweaks.isDefault(-0.2f))
        assertTrue(PlayerLayoutTweaks.isDefault(Float.NaN))
    }
}
