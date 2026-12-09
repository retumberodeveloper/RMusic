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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Reproduce la APERTURA del reproductor con el MISMO armazón que Screens.kt (SharedTransitionLayout + hoja que sube + portada
 * compartida con Motion.spatialSlow) y mide, fotograma a fotograma, dónde está la portada grande (límites en pantalla).
 * Reloj de fotogramas manual: sin tiempo real, sin captura de píxeles.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class AperturaReproductorTest {
    private val compose = createComposeRule()
    val rule get() = compose
    private val registrarActividad = object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = org.robolectric.RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(registrarActividad).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }

    /** conSlide = true reproduce Screens.kt v1.17.1 (hoja que sube + portada compartida). false = solo la portada compartida. */
    private fun medir(conSlide: Boolean, nombre: String): List<Rect> {
        AppSettings.systemMotion = true
        rule.mainClock.autoAdvance = false
        var abierto by mutableStateOf(false)
        val muestras = ArrayList<Rect>()
        var limites = Rect.Zero
        var hojaRect = Rect.Zero
        val hojas = ArrayList<Rect>()
        rule.setContent {
            SharedTransitionLayout {
                val sts = this
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AnimatedVisibility(!abierto) {
                        Box(Modifier.size(48.dp).sharedElement(rememberSharedContentState("cover"), this@AnimatedVisibility,
                            boundsTransform = { _, _ -> Motion.spatialSlow() }).background(Color.Red))
                    }
                    AnimatedVisibility(
                        abierto,
                        enter = if (conSlide) slideInVertically(Motion.spatialSlow()) { it } else androidx.compose.animation.EnterTransition.None,
                        exit = if (conSlide) slideOutVertically(Motion.spatialSlow()) { it } else androidx.compose.animation.ExitTransition.None
                    ) {
                        Box(Modifier.fillMaxSize().onGloballyPositioned { hojaRect = it.boundsInRoot() }) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(0.56f)
                                .sharedElement(rememberSharedContentState("cover"), this@AnimatedVisibility, boundsTransform = { _, _ -> Motion.spatialSlow() })
                                .background(Color.White).onGloballyPositioned { limites = it.boundsInRoot() })
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        abierto = true
        for (i in 0..40) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); muestras.add(limites); hojas.add(hojaRect) }
        println("RESULTADO [$nombre] fotograma -> left, top, ancho x alto (px)")
        for (i in listOf(0, 1, 2, 4, 8, 12, 20, 30, 40)) { val r = muestras[i]; println("   f$i: ${r.left.toInt()}, ${r.top.toInt()}, ${r.width.toInt()} x ${r.height.toInt()}") }
        println("   --- la HOJA entera (contenedor de todos los controles) ---")
        for (i in listOf(1, 2, 4, 8, 12, 20, 40)) { val r = hojas[i]; println("   hoja f$i: left=${r.left.toInt()} top=${r.top.toInt()} ${r.width.toInt()} x ${r.height.toInt()}") }
        return muestras
    }

    @Test fun apertura_conHojaQueSubeYPortadaCompartida_midePosicionDePortada() {
        val m = medir(true, "v1.17.1 (hoja + portada compartida)")
        assertTrue(m.isNotEmpty())
    }

    @Test fun apertura_soloPortadaCompartida_midePosicionDePortada() {
        val m = medir(false, "solo portada compartida")
        assertTrue(m.isNotEmpty())
    }
}
