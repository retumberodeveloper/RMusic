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

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mide, con números, que los ajustes de movimiento hacen algo real y que el escalonado y el cierre por lanzamiento
 * se comportan como se espera. No juzga cómo "se siente": comprueba valores y monotonía.
 */
class MovimientoPersonalizableTest {
    @After fun restaurar() { AppSettings.resetMotion(); AppSettings.systemMotion = true }

    @Test fun velocidad_escalaRigidezYDuracion() {
        AppSettings.setMotionSpeed(0)
        val suave = Motion.spatial<Float>().stiffness
        val tSuave = Motion.playerMorphMillis()
        AppSettings.setMotionSpeed(1)
        val normal = Motion.spatial<Float>().stiffness
        val tNormal = Motion.playerMorphMillis()
        AppSettings.setMotionSpeed(2)
        val agil = Motion.spatial<Float>().stiffness
        val tAgil = Motion.playerMorphMillis()
        assertEquals(420f, normal, 0.001f)
        assertEquals(620, tNormal)
        assertTrue("suave debe ser más blando que normal", suave < normal)
        assertTrue("ágil debe ser más rígido que normal", agil > normal)
        assertTrue("suave debe durar más", tSuave > tNormal)
        assertTrue("ágil debe durar menos", tAgil < tNormal)
    }

    @Test fun rebote_sinReboteEsCriticoYElasticoRebotaMas() {
        AppSettings.setMotionBounce(0)
        assertEquals(Spring.DampingRatioNoBouncy, Motion.spatial<Float>().dampingRatio, 0f)
        assertEquals(Spring.DampingRatioNoBouncy, Motion.press<Float>().dampingRatio, 0f)
        AppSettings.setMotionBounce(1)
        val normal = Motion.spatial<Float>().dampingRatio
        assertEquals(0.82f, normal, 0.0001f)
        AppSettings.setMotionBounce(2)
        val elastico = Motion.spatial<Float>().dampingRatio
        assertTrue(elastico < normal)
        assertTrue("nunca por debajo de 0.25", Motion.damping(0.3f, 2) >= 0.25f)
    }

    @Test fun efectosDeOpacidadNuncaRebotan_enNingunPerfil() {
        for (b in 0..2) {
            AppSettings.setMotionBounce(b)
            assertEquals(Spring.DampingRatioNoBouncy, Motion.effects<Float>().dampingRatio, 0f)
        }
    }

    @Test fun perfilNormal_conservaLosValoresOriginales() {
        AppSettings.resetMotion()
        val sp: SpringSpec<Float> = Motion.spatialSlow()
        assertEquals(0.86f, sp.dampingRatio, 0.0001f)
        assertEquals(300f, sp.stiffness, 0.001f)
        assertEquals(650f, Motion.press<Float>().stiffness, 0.001f)
        assertEquals(0.55f, Motion.press<Float>().dampingRatio, 0.0001f)
        assertEquals(620, Motion.playerMorphMillis())
    }

    @Test fun ajustes_seLimitanAlRangoValido() {
        AppSettings.setMotionSpeed(99); assertEquals(2, AppSettings.motionSpeed)
        AppSettings.setMotionSpeed(-5); assertEquals(0, AppSettings.motionSpeed)
        AppSettings.setMotionBounce(7); assertEquals(2, AppSettings.motionBounce)
        AppSettings.setPlayerEntry(9); assertEquals(2, AppSettings.playerEntry)
        AppSettings.setPlayerEntry(-1); assertEquals(0, AppSettings.playerEntry)
    }

    @Test fun restablecer_vuelveALosValoresPorDefecto() {
        AppSettings.setMotionSpeed(2); AppSettings.setMotionBounce(0); AppSettings.setPlayerEntry(2); AppSettings.setPlayerStagger(false)
        AppSettings.resetMotion()
        assertEquals(1, AppSettings.motionSpeed); assertEquals(1, AppSettings.motionBounce)
        assertEquals(0, AppSettings.playerEntry); assertTrue(AppSettings.playerStagger)
    }

    @Test fun escalonado_cadaElementoEmpiezaDespuesYTodosTerminanEn1() {
        // Orden de entrada: portada/arriba (índice 9) primero, pie (índice 0) último.
        val indices = listOf(9, 7, 5, 3, 1, 0)
        indices.forEach { i ->
            assertEquals("en 0 todos ocultos (índice $i)", 0f, playerRevealProgress(0f, i), 0f)
            assertEquals("en 1 todos visibles (índice $i)", 1f, playerRevealProgress(1f, i), 0f)
            val serie = (0..100).map { playerRevealProgress(it / 100f, i) }
            assertTrue("monotónico (índice $i)", serie.zipWithNext().all { (a, b) -> b >= a })
            assertTrue(serie.all { it in 0f..1f })
        }
        // A mitad del recorrido, un elemento tardío va más atrás que uno temprano.
        val mitad = indices.map { playerRevealProgress(0.45f, it) }
        assertTrue("el pie va por detrás de la portada: $mitad", mitad.zipWithNext().all { (a, b) -> a >= b })
        assertTrue(mitad.first() > mitad.last())
        // Retraso máximo acotado: el último elemento ya empezó antes del 40 % del recorrido.
        assertTrue(playerRevealProgress(0.40f, 0) > 0f)
    }

    @Test fun escalonado_indicePorDefectoEsLaCurvaOriginal() {
        assertEquals(0f, playerRevealProgress(0.10f), 0f)
        assertEquals(0.5f, playerRevealProgress(0.55f), 0.0001f)
        assertEquals(playerRevealProgress(0.37f), playerRevealProgress(0.37f, 9), 0f)
    }

    @Test fun cierre_porDistancia() {
        assertTrue(shouldCloseSheet(dist = 200f, vy = 0f, minDist = 110f, minFlingVelocity = 900f))
        assertFalse(shouldCloseSheet(dist = 60f, vy = 0f, minDist = 110f, minFlingVelocity = 900f))
    }

    @Test fun cierre_porLanzamientoRapidoPeroCorto() {
        assertTrue(shouldCloseSheet(dist = 40f, vy = 2500f, minDist = 110f, minFlingVelocity = 900f))
        assertFalse("lento y corto no cierra", shouldCloseSheet(dist = 40f, vy = 300f, minDist = 110f, minFlingVelocity = 900f))
        assertFalse("un roce mínimo, aunque rápido, no cierra", shouldCloseSheet(dist = 5f, vy = 5000f, minDist = 110f, minFlingVelocity = 900f))
        assertFalse("lanzamiento hacia arriba nunca cierra", shouldCloseSheet(dist = 40f, vy = -3000f, minDist = 110f, minFlingVelocity = 900f))
    }
}
