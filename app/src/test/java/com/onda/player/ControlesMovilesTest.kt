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

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.up
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** El gesto del bloque de controles: mantener y arrastrar lo mueve; tocar o arrastrar sin mantener, NO. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class ControlesMovilesTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private val shift = Animatable(0f)
    private val editing = mutableStateOf(false)
    private var guardado: Float? = null
    private var toques = 0

    private fun montar(inicial: Float = 0f) {
        guardado = null; toques = 0
        rule.runOnIdle { kotlinx.coroutines.runBlocking { shift.snapTo(inicial) } }
        rule.setContent {
            Column(Modifier.testTag("bloque").size(300.dp).movableControls(shift, editing) { guardado = it }) {
                Box(Modifier.testTag("boton").size(100.dp).clickable { toques++ })
            }
        }
        rule.waitForIdle()
    }

    @Test fun mantenerYArrastrarHaciaArribaSubeElBloqueYLoGuardaAlSoltar() {
        montar()
        rule.onNodeWithTag("bloque").performTouchInput {
            down(center); advanceEventTime(700)                       // mantener (mas que el tiempo de pulsacion larga)
            moveBy(Offset(0f, -density * 48f), delayMillis = 50)      // 48 dp hacia arriba
            up()
        }
        rule.waitForIdle()
        assertEquals(-0.5f, shift.value, 0.06f)
        assertNotNull("al soltar se guarda", guardado); assertEquals(shift.value, guardado!!, 0.0001f)
        assertFalse(editing.value)
    }
    @Test fun mantenerYArrastrarHaciaAbajoLoBaja() {
        montar()
        rule.onNodeWithTag("bloque").performTouchInput { down(center); advanceEventTime(700); moveBy(Offset(0f, density * 20f), delayMillis = 50); up() }
        rule.waitForIdle()
        assertTrue("debe bajar: ${shift.value}", shift.value > 0.3f)
    }
    @Test fun arrastrarSinMantenerNoMueveNada() {
        montar()
        rule.onNodeWithTag("bloque").performTouchInput { swipeUp(startY = bottom * 0.9f, endY = bottom * 0.2f, durationMillis = 120) }
        rule.waitForIdle()
        assertEquals(0f, shift.value, 0f); assertNull(guardado)
    }
    @Test fun unToqueNormalNoMueveElBloqueYElBotonSiRecibeElToque() {
        montar()
        rule.onNodeWithTag("boton").performClick(); rule.waitForIdle()
        assertEquals(1, toques); assertEquals(0f, shift.value, 0f); assertNull(guardado)
    }
    @Test fun noPasaDeLosTopesAunqueSeArrastreMuchisimo() {
        montar()
        rule.onNodeWithTag("bloque").performTouchInput { down(center); advanceEventTime(700); moveBy(Offset(0f, -density * 5000f), delayMillis = 50); up() }
        rule.waitForIdle()
        assertEquals(-1f, shift.value, 0f)
    }
    @Test fun partiendoDeUnaPosicionGuardadaElArrastreContinuaDesdeAhi() {
        montar(inicial = -0.5f)
        rule.onNodeWithTag("bloque").performTouchInput { down(center); advanceEventTime(700); moveBy(Offset(0f, density * 48f), delayMillis = 50); up() }
        rule.waitForIdle()
        assertEquals(0f, shift.value, 0.06f)
    }
    @Test fun mientrasSeSostieneElBloqueEstaEnModoEdicion() {
        montar()
        var mientras = false
        rule.onNodeWithTag("bloque").performTouchInput {
            down(center); advanceEventTime(700); moveBy(Offset(0f, -10f), delayMillis = 50)
        }
        rule.runOnIdle { mientras = editing.value }
        rule.onNodeWithTag("bloque").performTouchInput { up() }
        rule.waitForIdle()
        assertTrue("durante el gesto debe estar en edicion", mientras); assertFalse("al soltar ya no", editing.value)
    }
}
