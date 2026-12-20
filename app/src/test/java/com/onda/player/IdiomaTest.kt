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

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.After
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Idioma de la app: el diccionario, lo que no se traduce y que el texto cambie de verdad en pantalla. */
@RunWith(RobolectricTestRunner::class)
class IdiomaTest {

    private val compose = createComposeRule()

    // El contenido de prueba necesita una actividad registrada en Robolectric.
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)

    @After fun volverAEspanol() { Idioma.set("es") }

    @Test fun enEspanolNoSeTocaNada() {
        Idioma.set("es")
        assertEquals("Biblioteca", Traductor.t("Biblioteca"))
        assertEquals("Configuración", Traductor.t("Configuración"))
    }

    @Test fun enInglesTraduceLaInterfaz() {
        Idioma.set("en")
        assertEquals("Library", Traductor.t("Biblioteca"))
        assertEquals("Settings", Traductor.t("Configuración"))
        assertEquals("App language", Traductor.t("Idioma de la app"))
        assertEquals("Stream over the network", Traductor.t("Transmitir a la red"))
        assertEquals("No songs yet.", Traductor.t("Aún no hay canciones."))
    }

    @Test fun losDatosNoSeTraducen() {
        Idioma.set("en")
        assertEquals("Bohemian Rhapsody", Traductor.t("Bohemian Rhapsody"))
        assertEquals("Queen", Traductor.t("Queen"))
        assertEquals("3:07", Traductor.t("3:07"))
    }

    @Test fun elIdiomaSeGuardaParaLaProximaVez() {
        Idioma.set("en")
        assertEquals("en", AppSettings.idioma)
        Idioma.cargar()
        assertEquals("en", Idioma.actual)
        Idioma.set("es")
        assertEquals("es", AppSettings.idioma)
    }

    @Test fun unIdiomaDesconocidoCaeEnEspanol() {
        Idioma.set("fr")
        assertEquals("es", Idioma.actual)
    }

    @Test fun elDiccionarioEstaCompletoYNoTieneBasura() {
        Idioma.set("en")
        assertTrue("hay bastante vocabulario traducido", Traductor.cantidad >= 300)
        TRADUCCION_INGLES.forEach { (es, en) ->
            assertTrue("la clave no está vacía", es.isNotBlank())
            assertTrue("«$es» tiene traducción", en.isNotBlank())
            assertNotEquals("«$es» no se quedó en español", es, en)
        }
    }

    @Test fun enPantallaSeVeElTextoTraducido() {
        Idioma.set("en")
        compose.setContent { Text("Biblioteca") }
        compose.onNodeWithText("Library").assertIsDisplayed()
    }

    @Test fun enPantallaElEspanolSigueIgual() {
        Idioma.set("es")
        compose.setContent { Text("Biblioteca") }
        compose.onNodeWithText("Biblioteca").assertIsDisplayed()
    }
}
