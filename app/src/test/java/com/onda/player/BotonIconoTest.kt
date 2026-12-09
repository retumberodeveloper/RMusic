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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * IconButton de la app: un toque = una accion; deshabilitado no actua; y la funcion que se resuelve en el paquete
 * es la propia (com.onda.player.IconButton), no la de Material.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class BotonIconoTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }
    private var toques by mutableIntStateOf(0)

    private fun tocar(mov: Boolean) {
        toques = 0; AppSettings.systemMotion = mov
        compose.setContent { IconButton({ toques++ }) { Icon(Icons.Rounded.Close, "cerrar") } }
        compose.waitForIdle(); compose.onNodeWithContentDescription("cerrar").performClick(); compose.waitForIdle()
    }
    @Test fun unToqueEjecutaUnaVez_conAnimacion() { tocar(true); assertEquals(1, toques) }
    @Test fun unToqueEjecutaUnaVez_sinAnimacion() { tocar(false); assertEquals(1, toques) }

    @Test fun deshabilitado_noEjecuta() {
        toques = 0
        compose.setContent { IconButton({ toques++ }, enabled = false) { Icon(Icons.Rounded.Close, "cerrar") } }
        compose.waitForIdle()
        runCatching { compose.onNodeWithContentDescription("cerrar").performClick() }
        compose.waitForIdle(); assertEquals(0, toques)
    }

    @Test fun laFuncionResueltaEsLaPropiaDeLaApp() {
        // Reflexion: existe com.onda.player.NativeControlsKt.IconButton (la de Material vive en otro paquete).
        val m = Class.forName("com.onda.player.NativeControlsKt").declaredMethods.map { it.name }
        assertEquals(true, m.any { it == "IconButton" })
    }
}
