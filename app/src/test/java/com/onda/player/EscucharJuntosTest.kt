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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** «Escuchar juntos»: códigos de sala, mensajes que viajan y la cuenta que alinea los dos relojes. */
class EscucharJuntosTest {

    @Test fun elCodigoDeSalaTieneSeisLetrasYNoSeConfunde() {
        val codigo = nuevaSala(Random(7))
        assertEquals(6, codigo.length)
        assertTrue("solo letras y números claros", codigo.all { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" })
        assertTrue("no usa la O ni el 0", !codigo.contains('O') && !codigo.contains('0'))
        assertNotEquals("cada sala es distinta", codigo, nuevaSala(Random(9)))
    }

    @Test fun laMismaCancionDaLaMismaClaveEnLosDosTelefonos() {
        assertEquals(clavePista("Natanael Cano", "OLIVIA LA FLAKA"), clavePista(" natanael  cano ", "olivia la flaka"))
        assertNotEquals(clavePista("Uno", "Cancion"), clavePista("Dos", "Cancion"))
    }

    @Test fun losMensajesSobrevivenAUnTituloConSimbolos() {
        val m = mapOf("tipo" to "estado", "t" to "Rock & Roll = vida | (okey)", "quien" to "Tele de Romero", "p" to "1234")
        val texto = codificarMensaje(m)
        val vuelta = mensaje(texto)
        assertEquals(m, vuelta)
    }

    @Test fun elEstadoSeLeeDeVueltaCompleto() {
        val enviado = 1_700_000_000_000L
        val e = estadoDe(
            mapOf(
                "tipo" to "estado", "k" to "artista|titulo", "t" to "Titulo", "a" to "Artista",
                "p" to "45000", "s" to "1", "ts" to enviado.toString(), "quien" to "Mac"
            )
        )
        assertEquals("artista|titulo", e.clave)
        assertEquals("Titulo", e.titulo)
        assertEquals("Artista", e.artista)
        assertEquals(45_000L, e.ms)
        assertTrue(e.sonando)
        assertEquals(enviado, e.enviado)
    }

    @Test fun elQueEscuchaCuentaElTiempoQueTardoElMensaje() {
        val enviado = 1_700_000_000_000L
        val e = EstadoSala(clave = "a|b", ms = 10_000, sonando = true, enviado = enviado)
        assertEquals("un segundo después va un segundo más adelante", 11_000L, posicionEsperada(e, enviado + 1_000))
        assertEquals("en pausa se queda quieto", 10_000L, posicionEsperada(e.copy(sonando = false), enviado + 5_000))
        assertEquals("un reloj raro no inventa tiempo", 10_000L, posicionEsperada(e, enviado - 3_000))
        assertEquals("un mensaje viejísimo no adelanta más de 5 s", 15_000L, posicionEsperada(e, enviado + 60_000))
    }

    @Test fun elDesfasePequenoNoSeTocaYElGrandeSeSalta() {
        assertEquals(Correccion.NADA, correccion(0))
        assertEquals(Correccion.NADA, correccion(90))
        assertEquals(Correccion.NADA, correccion(-90))
        assertEquals("vamos adelantados: hay que esperar", Correccion.FRENAR, correccion(250))
        assertEquals("vamos atrasados: hay que apurar", Correccion.ACELERAR, correccion(-250))
        assertEquals(Correccion.SALTAR, correccion(700))
        assertEquals(Correccion.SALTAR, correccion(-700))
    }

    @Test fun apurarOFrenarEsSoloUnSeisPorCiento() {
        // Un poco más que antes: con el 3 % el desfase tardaba demasiado en corregirse y se notaba la deriva.
        assertEquals(1.06f, velocidadPara(Correccion.ACELERAR, 1f), 0.0001f)
        assertEquals(0.94f, velocidadPara(Correccion.FRENAR, 1f), 0.0001f)
        assertEquals(1f, velocidadPara(Correccion.NADA, 1f), 0.0001f)
        assertEquals(0.5f * 1.06f, velocidadPara(Correccion.ACELERAR, 0.5f), 0.0001f)
    }

    @Test fun dosRelojesDistintosNoRompenLaAlineacion() {
        // El teléfono del invitado va 40 s adelantado: antes eso daba un desfase enorme y nunca alineaba.
        val e = EstadoSala(clave = "a|b", ms = 30_000, sonando = true, enviado = 1_000_000)
        assertEquals("recién enviado: va por el segundo 30", 30_000L, posicionEsperada(e, 1_040_000, 40_000L))
        assertEquals("un mensaje de hace 2 s suma 2 s", 32_000L, posicionEsperada(e, 1_042_000, 40_000L))
    }

    @Test fun dosTelefonosQueSeDesalineanVuelvenAlMismoSegundo() {
        // El que manda va por el segundo 30 y su mensaje tarda 120 ms en llegar.
        val enviado = 1_700_000_000_000L
        val sala = EstadoSala(clave = "a|b", ms = 30_000, sonando = true, enviado = enviado)
        val ahora = enviado + 120

        // El invitado va 1,5 s adelantado: se salta al segundo exacto.
        val adelantado = 30_000L + 120 + 1_500
        val esperado = posicionEsperada(sala, ahora)
        assertEquals(30_120L, esperado)
        assertEquals(Correccion.SALTAR, correccion(adelantado - esperado))

        // Va 200 ms atrasado: se arregla apurando, sin saltos que se oigan.
        val atrasado = 30_120L - 200
        assertEquals(Correccion.ACELERAR, correccion(atrasado - esperado))

        // Ya está en el segundo: no se toca.
        assertEquals(Correccion.NADA, correccion(esperado - esperado))
    }
}
