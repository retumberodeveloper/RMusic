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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Mantener presionado -> selector -> "Editar botones" -> editor -> lo elegido queda guardado, igual que lo cablea el reproductor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class FlujoEditarBotonesTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
            AppSettings.setPlayerBlocks(PlayerBlockLayout())
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private val cancion = Track(1, "T", "A", "Al", 1, 1000, Uri.parse("content://media/1"), "/x/1.mp3", 0, "", 2020, 1)
    private fun n(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    /** Las dos capas tal como las enlaza Player.kt: el selector abre el editor, y el editor escribe en AppSettings. */
    private fun montar() {
        rule.setContent {
            var editor by androidx.compose.runtime.remember { mutableStateOf(false) }
            if (!editor) PlayerStylePicker(cancion, 0, onPick = { }, onDismiss = { }, onEditBlocks = { editor = true })
            else PlayerBlocksEditor(AppSettings.playerBlocks, onChange = { AppSettings.setPlayerBlocks(it) }, onDone = { editor = false })
        }
        rule.waitForIdle()
    }

    @Test fun elSelectorOfreceEditarBotones() {
        montar()
        assertEquals(1, n("editar_botones"))
        assertEquals(0, n("editor_piezas"))
    }
    @Test fun alPulsarEditarBotonesSeAbreElEditor() {
        montar()
        rule.onNodeWithTag("editar_botones").performClick(); rule.waitForIdle()
        assertEquals(1, n("editor_piezas"))
        assertEquals(0, n("editar_botones"))
    }
    @Test fun ocultarUnaPiezaQuedaGuardadoEnLosAjustes() {
        montar()
        rule.onNodeWithTag("editar_botones").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("ver_volume").performClick(); rule.waitForIdle()
        assertFalse(AppSettings.playerBlocks.isVisible(PlayerBlock.Volume))
        assertTrue(AppSettings.playerBlocks.isVisible(PlayerBlock.Seek))
    }
    @Test fun moverUnaPiezaQuedaGuardadoYSobreviveAReabrirLaApp() {
        montar()
        rule.onNodeWithTag("editar_botones").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("subir_volume").performClick(); rule.waitForIdle()
        val guardado = AppSettings.playerBlocks
        assertTrue(guardado.order.indexOf(PlayerBlock.Volume) < guardado.order.indexOf(PlayerBlock.Controls))
        // "Reabrir la app": se vuelve a leer todo desde las preferencias.
        AppSettings.init(RuntimeEnvironment.getApplication())
        assertEquals(guardado, AppSettings.playerBlocks)
    }
    @Test fun restablecerDejaTodoComoVenia() {
        montar()
        rule.onNodeWithTag("editar_botones").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("ver_eq").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("editor_restablecer").performClick(); rule.waitForIdle()
        assertTrue(AppSettings.playerBlocks.isDefault)
    }
    @Test fun listoVuelveAlSelector() {
        montar()
        rule.onNodeWithTag("editar_botones").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("editor_listo").performClick(); rule.waitForIdle()
        assertEquals(1, n("editar_botones"))
        assertEquals(0, n("editor_piezas"))
    }
}
