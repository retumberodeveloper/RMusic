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

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pantalla REAL de Personalización (Compose) con clics reales sobre los chips. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class PersonalizacionTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)
    @After fun restaurar() { AppSettings.setLibraryLayout(0); AppSettings.setRowGap(0); AppSettings.setPlayerArtworkLayout(0); AppSettings.setHomeLayout(0) }

    private var abrioApariencia = false
    private fun montar() { compose.setContent { PersonalizeScreen(onBack = {}, openAppearance = { abrioApariencia = true }) }; compose.waitForIdle() }

    @Test fun muestraTodasLasSecciones() {
        montar()
        for (t in listOf("Personalización", "Fondo de pantalla y temas", "Diseño de la biblioteca", "Diseño del reproductor", "Diseño de la pantalla de inicio"))
            compose.onNodeWithText(t).performScrollTo().assertIsDisplayed()
    }

    @Test fun elFondoAbreLaPantallaDeApariencia_queYaExistia() {
        montar(); compose.onNodeWithText("Fondo de pantalla y temas").performScrollTo().performClick()
        assertTrue("abre Apariencia (fondo, temas, intensidad)", abrioApariencia)
    }

    @Test fun cambiarLibreriaAReloj_yVolverALista_guardaElAjuste() {
        assertEquals(0, AppSettings.libraryLayout)
        montar()
        compose.onNodeWithText("Reloj").performScrollTo().performClick(); compose.waitForIdle()
        println("RESULTADO biblioteca tras pulsar Reloj: libraryLayout=${AppSettings.libraryLayout}")
        assertEquals(1, AppSettings.libraryLayout)
        compose.onNodeWithText("Lista").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(0, AppSettings.libraryLayout)
    }

    @Test fun separacion_muyJuntas_guardaElAjuste() {
        montar()
        compose.onNodeWithText("Muy juntas").performScrollTo().performClick(); compose.waitForIdle()
        println("RESULTADO separación tras pulsar Muy juntas: rowGap=${AppSettings.rowGap}")
        assertEquals(1, AppSettings.rowGap)
        compose.onNodeWithText("Normal").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(0, AppSettings.rowGap)
    }

    @Test fun selectorDeReproductorCambiaEntreRMusic1TocadiscosSimpleYRMusic2() {
        montar()
        // El diseño principal es "RMusic 1" (código interno 3) y "RMusic 2" es el diseño anterior (código 0).
        compose.onNodeWithText("RMusic 1").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(3, AppSettings.playerArtworkLayout)
        compose.onNodeWithText("Tocadiscos").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(1, AppSettings.playerArtworkLayout)
        compose.onNodeWithText("Simple").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(2, AppSettings.playerArtworkLayout)
        compose.onNodeWithText("RMusic 2").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(0, AppSettings.playerArtworkLayout)
    }

    @Test fun selectorDeInicioCambiaEntreClasicoYRuedaSmartwatch() {
        montar()
        assertEquals(0, AppSettings.homeLayout)
        // La sección de inicio es la última: queda fuera de pantalla, así que se desplaza el contenedor vertical
        // (performScrollTo() solo movería la fila de chips, que no tiene desbordamiento horizontal).
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Rueda smartwatch"))
        compose.onNodeWithText("Rueda smartwatch").performClick(); compose.waitForIdle()
        assertEquals(1, AppSettings.homeLayout)
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Clásico"))
        compose.onNodeWithText("Clásico").performClick(); compose.waitForIdle()
        assertEquals(0, AppSettings.homeLayout)
    }
}
