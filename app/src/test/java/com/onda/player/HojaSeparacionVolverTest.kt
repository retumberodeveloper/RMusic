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

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Salir de la hoja y volver: tiene que mostrar el progreso real del servicio, no empezar de cero. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class HojaSeparacionVolverTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app); SeparationState.resetForTest()
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)
    @After fun limpiar() { SeparationState.resetForTest(); modelo().delete() }

    private val cancion = Track(7, "Mi cancion", "Mi artista", "Album", 1, 112_000, Uri.parse("content://media/7"), "/x/7.mp3", 0, "", 2020, 1234)
    private val otra = Track(8, "Otra", "Otro", "Album", 1, 90_000, Uri.parse("content://media/8"), "/x/8.mp3", 0, "", 2020, 1)
    private fun modelo() = File(File(RuntimeEnvironment.getApplication().filesDir, "models"), "uvr_mdx_voc_ft_fp32.tflite")
    private fun ponerModelo() { modelo().apply { parentFile?.mkdirs(); writeBytes(ByteArray(11 * 1024 * 1024)) } }
    private fun textos(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().size
    private fun montar(t: Track = cancion, onStart: () -> Unit = {}, onCancel: () -> Unit = {}) {
        rule.setContent { SeparateCurrentContent(t, onStart, onCancel) }; rule.waitForIdle()
    }

    @Test fun sinTrabajoMuestraElBotonDeSiempre() {
        ponerModelo(); montar()
        assertEquals(1, textos("Separar esta canción")); assertEquals(0, textos("Cancelar"))
    }
    @Test fun alVolverConUnTrabajoEnMarchaMuestraSuProgresoYNoElBotonDeEmpezar() {
        ponerModelo()
        SeparationState.begin(7, "Mi cancion", "Mi artista"); SeparationState.progress(0.55f, "Separando con GPU… 55% · faltan unos 2 min")
        montar()
        assertEquals(1, textos("Separando con GPU… 55%"))
        assertEquals(1, textos("faltan unos 2 min"))
        assertEquals(0, textos("Separar esta canción"))
        assertEquals(1, textos("Cancelar"))
    }
    @Test fun avisaDeQueSigueEnSegundoPlano() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista"); montar()
        assertTrue(textos("Sigue en segundo plano") >= 1)
    }
    @Test fun elProgresoSeActualizaEnVivoMientrasLaHojaEstaAbierta() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista"); SeparationState.progress(0.2f, "Separando… 20%")
        montar(); assertEquals(1, textos("Separando… 20%"))
        SeparationState.progress(0.8f, "Separando… 80%"); rule.waitForIdle()
        assertEquals(1, textos("Separando… 80%")); assertEquals(0, textos("Separando… 20%"))
    }
    @Test fun siTerminoMientrasEstabaFueraMuestraElResultado() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista")
        SeparationState.finish(Uri.parse("content://media/v"), Uri.parse("content://media/i"))
        montar()
        assertEquals(1, textos("Las dos pistas están en Música/RMusic Stems"))
        assertEquals(0, textos("Cancelar"))
    }
    @Test fun unErrorMientrasEstabaFueraSeVeAlVolver() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista"); SeparationState.fail("El modelo no coincide")
        montar(); assertEquals(1, textos("El modelo no coincide"))
    }
    @Test fun cancelarNoSeMuestraComoError() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista"); SeparationState.fail("Cancelado.")
        montar(); assertEquals(1, textos("Cancelado."))
    }
    @Test fun unTrabajoDeOtraCancionNoSeMezclaConEstaYAvisa() {
        ponerModelo(); SeparationState.begin(8, "Otra", "Otro"); SeparationState.progress(0.4f, "Separando otra… 40%")
        montar(cancion)
        assertEquals(0, textos("Separando otra… 40%"))                 // no es de esta cancion
        assertEquals(1, textos("Ya se está separando otra canción"))
        assertEquals(0, textos("Cancelar"))
    }
    @Test fun elBotonDeEmpezarLlamaAlServicio() {
        ponerModelo(); var arrancado = 0
        montar(onStart = { arrancado++ })
        rule.onNodeWithText("Separar esta canción").performClick(); rule.waitForIdle()
        assertEquals(1, arrancado)
    }
    @Test fun elBotonCancelarLlamaAlServicio() {
        ponerModelo(); SeparationState.begin(7, "Mi cancion", "Mi artista"); var cancelado = 0
        montar(onCancel = { cancelado++ })
        rule.onNodeWithText("Cancelar").performClick(); rule.waitForIdle()
        assertEquals(1, cancelado)
    }
    @Test fun sinModeloYSinRedNoLlamaAlServicioYExplicaElMotivo() {
        modelo().delete()
        val cm = RuntimeEnvironment.getApplication().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        org.robolectric.Shadows.shadowOf(cm).setActiveNetworkInfo(null)
        var arrancado = 0; montar(onStart = { arrancado++ })
        rule.onNodeWithText("Descargar modelo y separar").performClick(); rule.waitForIdle()
        assertEquals(0, arrancado)
        assertEquals(1, textos("Sin conexión a internet"))
    }
}
