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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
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

/** En una fila con interruptor, tocar la fila O el interruptor cambia el ajuste UNA vez (nunca dos, que lo dejaria igual). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class FilaConInterruptorTest {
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
    @After fun restaurar() { AppSettings.resetMotion(); AppSettings.systemMotion = true }

    private fun montar() { compose.setContent { PersonalizeScreen(onBack = {}, openAppearance = {}) }; compose.waitForIdle() }
    private val esInterruptor = SemanticsMatcher("rol Switch") { node ->
        SemanticsProperties.Role in node.config && node.config[SemanticsProperties.Role] == Role.Switch
    }

    @Test fun tocarLaFila_cambiaElAjusteUnaVez() {
        montar(); assertEquals(true, AppSettings.playerStagger)
        compose.onNodeWithText("Contenido escalonado").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(false, AppSettings.playerStagger)
    }

    @Test fun tocarElInterruptor_cambiaElAjusteUnaVez() {
        montar(); assertEquals(true, AppSettings.playerStagger)
        // El interruptor de esa fila: el unico con rol Switch en la pantalla de Personalizar.
        compose.onNode(esInterruptor).performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(false, AppSettings.playerStagger)
    }
}
