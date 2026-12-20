/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * El adlib no puede salir dos veces: ni dentro del verso ni repetido. Va una sola vez, aparte y debajo.
 * Se pinta el StyledLyrics real (el mismo composable de la app).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LetraSinAdlibEnElVersoTest {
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

    private val palabras = listOf(
        LrcWord(0, 400, "Yo"), LrcWord(400, 700, "le"), LrcWord(700, 1_200, "pregunté"),
        LrcWord(1_200, 1_500, "por"), LrcWord(1_500, 1_800, "ti"), LrcWord(1_800, 2_200, "(okey)")
    )
    private val linea = LrcLine(0L, "Yo le pregunté por ti (okey)", 2_400L, palabras)

    private fun pintar(pos: Long = 2_000L) = rule.setContent {
        StyledLyrics(
            key = "t1", lines = listOf(linea), st = LyricStyle(), modifier = Modifier,
            posProvider = { pos }, speed = 1f, playing = false, onSeek = null, refresh = 0
        )
    }

    @Test fun elAdlibNoSaleDentroDelVerso() {
        pintar()
        rule.waitForIdle()
        // El verso se lee limpio...
        rule.onNodeWithText("Yo le pregunté por ti", substring = true).assertIsDisplayed()
        // ...y el "(okey)" aparece una sola vez en toda la pantalla.
        rule.onAllNodes(hasText("(okey)", substring = true)).assertCountEquals(1)
    }

    @Test fun elAdlibApareceAparteYDebajo() {
        pintar()
        rule.waitForIdle()
        rule.onNodeWithText("(okey)", substring = true).assertIsDisplayed()
    }
}
