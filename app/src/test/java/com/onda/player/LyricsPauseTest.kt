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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * Prueba el StyledLyrics REAL (el mismo composable de la app) dentro de Compose, con el reloj de fotogramas controlado a mano.
 * Cuenta cuántas veces se consulta la posición: en pausa no debe haber consultas periódicas, y al reproducir deben reanudarse.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LyricsPauseTest {
    private val compose = createComposeRule()
    val rule get() = compose

    /** createComposeRule lanza androidx.activity.ComponentActivity: se registra solo para las pruebas, ANTES de la regla de Compose. */
    private val registrarActividad = object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(registrarActividad).around(compose)

    private val lines = (0 until 40).map { LrcLine(it * 3000L, "Línea $it") }
    private val reads = AtomicInteger()
    private var playing by mutableStateOf(false)
    private var refresh by mutableIntStateOf(0)
    private var clockPos = 0L

    private fun content() = rule.setContent {
        StyledLyrics(
            key = "t1", lines = lines, st = LyricStyle(), modifier = Modifier,
            posProvider = { reads.incrementAndGet(); clockPos }, speed = 1f, playing = playing, onSeek = null, refresh = refresh
        )
    }

    /** Avanza el reloj de fotogramas de Compose [ms] milisegundos, fotograma a fotograma (16 ms). */
    private fun advance(ms: Long) { repeat((ms / 16).toInt()) { rule.mainClock.advanceTimeByFrame(); clockPos += if (playing) 16 else 0 } ; rule.waitForIdle() }

    /** Cambia un estado y deja que Compose lo procese (2 fotogramas) antes de medir. */
    private fun settle() { repeat(3) { rule.mainClock.advanceTimeByFrame() }; rule.waitForIdle() }

    @Test fun enPausaNoHayConsultasPeriodicas() {
        rule.mainClock.autoAdvance = false
        playing = false; content(); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle()
        val inicial = reads.get()
        advance(5_000)
        assertTrue("lectura inicial esperada (>=1), fue $inicial", inicial >= 1)
        assertEquals("en pausa NO debe consultar la posición durante 5 s de fotogramas", inicial, reads.get())
    }

    @Test fun alReproducirSeReanudaYAlPausarSeDetiene() {
        rule.mainClock.autoAdvance = false
        playing = false; content(); advance(500)
        val enPausa = reads.get()
        playing = true; settle(); advance(3_000)
        val sonando = reads.get()
        assertTrue("al reproducir debe volver a consultar (pausa=$enPausa, sonando=$sonando)", sonando > enPausa)
        playing = false; settle(); advance(200)             // margen para que Compose cancele el efecto
        val trasPausa = reads.get()
        advance(5_000)
        assertEquals("tras pausar NO debe seguir consultando", trasPausa, reads.get())
    }

    @Test fun unSaltoEnPausaRelee_UnaSolaVez() {
        rule.mainClock.autoAdvance = false
        playing = false; content(); advance(500)
        val antes = reads.get()
        clockPos = 90_000; refresh++; settle(); advance(3_000)
        assertEquals("un salto en pausa lee exactamente una vez más", antes + 1, reads.get())
    }

    @Test fun pausarYReanudarMuchasVecesNoDuplicaTareas() {
        rule.mainClock.autoAdvance = false
        playing = false; content(); advance(200)
        repeat(30) { playing = !playing; settle(); advance(64) }
        playing = false; settle(); advance(200)
        val fin = reads.get()
        advance(3_000)
        assertEquals("tras 30 cambios y quedar en pausa no debe haber ninguna tarea viva consultando", fin, reads.get())
    }
}
