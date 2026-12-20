/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La traducción avanza palabra por palabra con el mismo tiempo que el verso original. */
class TraduccionKaraokeTest {

    private fun verso(): List<LrcWord> = listOf(
        LrcWord(10_000, 10_400, "Welcome"),
        LrcWord(10_400, 10_800, "to"),
        LrcWord(10_800, 11_600, "New"),
        LrcWord(11_600, 12_000, "York"),
    )

    @Test fun cadaPalabraTraducidaTieneSuTramoDentroDelVerso() {
        val t = tiemposTraducidos(verso(), "Bienvenido a Nueva York", 10_000, 12_000)
        assertEquals(4, t.size)
        assertEquals("la primera empieza con el verso", 10_000L, t.first().startMs)
        assertEquals("la última termina con el verso", 12_000L, t.last().endMs)
        t.zipWithNext().forEach { (a, b) ->
            assertTrue("los tramos no se pisan", a.endMs <= b.startMs)
            assertTrue("cada palabra dura algo", b.startMs > a.startMs)
        }
    }

    @Test fun lasPalabrasLargasDuranMas() {
        val t = tiemposTraducidos(verso(), "Sí extraordinariamente no", 0, 3_000)
        assertTrue("la palabra larga ocupa más tiempo", t[1].endMs - t[1].startMs > t[0].endMs - t[0].startMs)
    }

    @Test fun sinTiemposDelVersoUsaLaVentanaDeLaLinea() {
        val t = tiemposTraducidos(emptyList(), "Mierda hice que el sombrero", 5_000, 8_000)
        assertEquals(5_000L, t.first().startMs)
        assertEquals(8_000L, t.last().endMs)
    }

    @Test fun unaTraduccionVaciaNoDevuelveNada() {
        assertTrue(tiemposTraducidos(verso(), "   ", 0, 1_000).isEmpty())
    }

    @Test fun laLineaTraducidaSeIluminaPalabraPorPalabra() {
        val st = LyricStyle(accent = 0xFFFFFFFF)
        val palabras = tiemposTraducidos(verso(), "Bienvenido a Nueva York", 10_000, 12_000)
        val apagado = Color.White.copy(alpha = 0.38f)
        val encendido = Color.White.copy(alpha = 0.90f)

        val alEmpezar = karaokeTraducido(palabras, 9_000, st)
        assertTrue("antes de cantar todo está apagado", alEmpezar.spanStyles.all { it.item.color == apagado })

        val aLaMitad = karaokeTraducido(palabras, 11_000, st)
        val colores = aLaMitad.spanStyles.map { it.item.color }
        assertTrue("ya se cantó parte", colores.any { it == encendido })
        assertTrue("y queda parte por cantar", colores.any { it == apagado })

        val alFinal = karaokeTraducido(palabras, 13_000, st)
        assertTrue("al terminar el verso está todo encendido", alFinal.spanStyles.all { it.item.color == encendido })
    }
}
