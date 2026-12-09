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

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Comprueba el contrato que usa Screens.kt para el retroceso predictivo de subpantallas: el progreso del gesto sube,
 * al completarse se ejecuta back() UNA vez, y al cancelarse no se ejecuta y el progreso vuelve a 0.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class RetrocesoPredictivoTest {
    private val registrar = object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()
    val rule get() = compose
    @get:Rule val cadena: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(registrar).around(compose)
    private var progreso by mutableFloatStateOf(0f)
    private var atras by mutableIntStateOf(0)
    private var habilitado by mutableStateOf(true)

    private fun montar() {
        rule.setContent {
            PredictiveBackHandler(habilitado) { p ->
                try { p.collect { progreso = it.progress }; atras++; progreso = 0f }
                catch (e: kotlin.coroutines.cancellation.CancellationException) { progreso = 0f }
            }
        }
        rule.waitForIdle()
    }

    @Test fun completarElGesto_ejecutaAtrasUnaVez() {
        montar()
        val d = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread { d.dispatchOnBackStarted(BackEventCompat(0f, 0.5f, 0f, BackEventCompat.EDGE_LEFT)) }
        rule.runOnUiThread { d.dispatchOnBackProgressed(BackEventCompat(0.1f, 0.5f, 0.6f, BackEventCompat.EDGE_LEFT)) }
        rule.waitForIdle(); assertTrue("el progreso se refleja: $progreso", progreso > 0.5f)
        rule.runOnUiThread { d.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, atras); assertEquals(0f, progreso, 0f)
    }

    @Test fun cancelarElGesto_noEjecutaAtras_yVuelveACero() {
        montar()
        val d = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread { d.dispatchOnBackStarted(BackEventCompat(0f, 0.5f, 0f, BackEventCompat.EDGE_LEFT)) }
        rule.runOnUiThread { d.dispatchOnBackProgressed(BackEventCompat(0.1f, 0.5f, 0.4f, BackEventCompat.EDGE_LEFT)) }
        rule.waitForIdle(); assertTrue(progreso > 0.3f)
        rule.runOnUiThread { d.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(0, atras); assertEquals(0f, progreso, 0f)
    }

    @Test fun deshabilitado_noInterceptaElGesto() {
        habilitado = false; montar()
        val d = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread { d.dispatchOnBackStarted(BackEventCompat(0f, 0.5f, 0f, BackEventCompat.EDGE_LEFT)) }
        rule.runOnUiThread { d.dispatchOnBackProgressed(BackEventCompat(0.1f, 0.5f, 0.5f, BackEventCompat.EDGE_LEFT)) }
        rule.waitForIdle()
        assertEquals(0f, progreso, 0f); assertEquals(0, atras)
    }
}
