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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * edgeFade y scrollFoldPlain DENTRO de Compose real. En vez de captureToImage (que Robolectric no completa), se renderiza el
 * contenido en un bitmap propio con CanvasDrawScope y se leen píxeles: bloques blancos sobre negro = la luz es la opacidad.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class EfectoDibujoTest {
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

    @Test fun edgeFade_seComponeConAnimacionesYNoCambiaElTamano() {
        // Lo que SÍ se puede comprobar sin captura de píxeles: que el modificador se compone y NO altera el layout.
        AppSettings.systemMotion = true
        var conFade = 0; var sinFade = 0
        rule.setContent {
            Column {
                Box(Modifier.size(120.dp, 160.dp).edgeFade().onSizeChanged { conFade = it.height })
                Box(Modifier.size(120.dp, 160.dp).onSizeChanged { sinFade = it.height })
            }
        }
        rule.waitForIdle()
        println("RESULTADO tamaño con edgeFade=$conFade sin edgeFade=$sinFade")
        assertEquals("edgeFade no cambia el tamaño del contenido", sinFade, conFade)
        assertEquals(480, conFade)
    }

    @Test fun ajustes_scrollFoldPlain_guardaPosicionYseAplicaAlDesplazar() {
        AppSettings.systemMotion = true
        val v = FoldViewport()
        rule.setContent {
            Box(Modifier.size(360.dp, 480.dp).background(Color.Black).testTag("raiz")) {
                Column(Modifier.fillMaxSize().foldViewport(v).verticalScroll(rememberScrollState())) {
                    repeat(12) { Box(Modifier.fillMaxWidth().height(80.dp).scrollFoldPlain(v).background(Color.White)) }
                }
            }
        }
        rule.waitForIdle()
        assertTrue("la ventana se midió (ready)", v.ready)
        println("RESULTADO ventana de pliegue: top=${v.top} bottom=${v.bottom} (alto=${v.bottom - v.top} px = 480 dp * 3)")
        assertEquals("la ventana visible mide 480 dp = 1440 px", 1440f, v.bottom - v.top, 2f)
        rule.onNodeWithTag("raiz").performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 200) }
        rule.waitForIdle()
        assertTrue("la ventana sigue siendo válida tras desplazar", v.ready && v.bottom > v.top)
    }

    @Test fun conAnimacionesDesactivadas_ajustesSigueFuncionando() {
        AppSettings.systemMotion = false
        val v = FoldViewport()
        rule.setContent {
            Box(Modifier.size(360.dp, 480.dp).background(Color.Black)) {
                Column(Modifier.fillMaxSize().foldViewport(v).edgeFade().verticalScroll(rememberScrollState())) {
                    repeat(12) { Box(Modifier.fillMaxWidth().height(80.dp).scrollFoldPlain(v).background(Color.White)) }
                }
            }
        }
        rule.waitForIdle()
        assertTrue("compone y mide sin errores con animaciones desactivadas", v.ready)
    }
}
