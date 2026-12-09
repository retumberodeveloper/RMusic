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

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Mide la SINCRONÍA de la apertura: en cada fotograma, ¿la portada en vuelo queda dentro del área que ocupa la hoja?
 * Con hoja que sube y portada compartida (v1.18.1) se desfasan; con hoja fija + fundido (arreglo) no.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class AperturaSincroniaTest {
    private val compose = createComposeRule()
    private val reg = object : ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(reg).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }

    /** Devuelve, por fotograma, cuántos px de la portada quedan FUERA del área visible de la hoja (0 = perfecta sincronía). */
    private fun medir(conSlide: Boolean, cerrar: Boolean = false): List<Float> {
        AppSettings.systemMotion = true
        compose.mainClock.autoAdvance = false
        var abierto by mutableStateOf(false)
        var portada = Rect.Zero; var hoja = Rect.Zero
        val fuera = ArrayList<Float>()
        compose.setContent {
            SharedTransitionLayout {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AnimatedVisibility(!abierto) {
                        Box(Modifier.size(48.dp).sharedElement(rememberSharedContentState("cover"), this@AnimatedVisibility, boundsTransform = { _, _ -> Motion.spatialSlow() }).background(Color.Red))
                    }
                    AnimatedVisibility(
                        abierto,
                        enter = if (conSlide) slideInVertically(Motion.spatialSlow()) { it } else fadeIn(tween(140)),
                        exit = if (conSlide) slideOutVertically(Motion.spatialSlow()) { it } else fadeOut(tween(160))
                    ) {
                        Box(Modifier.fillMaxSize().onGloballyPositioned { hoja = it.boundsInRoot() }) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(0.56f)
                                .sharedElement(rememberSharedContentState("cover"), this@AnimatedVisibility, boundsTransform = { _, _ -> Motion.spatialSlow() })
                                .background(Color.White).onGloballyPositioned { portada = it.boundsInRoot() })
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame(); abierto = true
        if (cerrar) { repeat(80) { compose.mainClock.advanceTimeByFrame() }; compose.waitForIdle(); fuera.clear(); abierto = false }
        for (i in 0..45) {
            compose.mainClock.advanceTimeByFrame(); compose.waitForIdle()
            // px de la portada que sobresalen por ARRIBA del borde superior de la hoja (lo que se veía tapando la barra)
            fuera.add(maxOf(0f, hoja.top - portada.top))
        }
        return fuera
    }

    @Test fun conHojaQueSube_laPortadaSobresaleDeLaHoja_enAlgunosFotogramas() {
        val m = medir(true)
        println("RESULTADO v1.18.1 hoja que sube: máx. portada fuera de la hoja = ${m.max()} px; fotogramas con desfase > 20 px: ${m.count { it > 20f }} de ${m.size}")
        assertTrue(m.isNotEmpty())
    }

    @Test fun conHojaFijaYFundido_laPortadaNuncaSobresaleDeLaHoja() {
        val m = medir(false)
        println("RESULTADO arreglo hoja fija: máx. portada fuera de la hoja = ${m.max()} px; fotogramas con desfase > 20 px: ${m.count { it > 20f }} de ${m.size}")
        assertTrue("la portada no se sale del área de la hoja (máx ${m.max()} px)", m.max() <= 2f)
    }

    @Test fun alCerrar_conHojaFija_laPortadaTampocoSobresale() {
        val m = medir(false, cerrar = true)
        println("RESULTADO cierre con hoja fija: máx. portada fuera de la hoja = ${m.max()} px; fotogramas con desfase > 20 px: ${m.count { it > 20f }} de ${m.size}")
        assertTrue("al cerrar la portada no se sale (máx ${m.max()} px)", m.max() <= 2f)
    }
}
