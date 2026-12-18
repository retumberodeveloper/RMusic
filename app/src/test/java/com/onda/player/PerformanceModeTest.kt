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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PerformanceModeTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun limpiar() {
        ctx.getSharedPreferences("onda_settings", 0).edit().clear().commit()
        PerformanceMode.init(false)
    }
    @After fun restaurar() { PerformanceMode.init(false) }

    // --- Estado del ahorro de bateria ---

    @Test fun elAhorroDelTelefonoTienePrioridad() {
        assertEquals(BatteryRestriction.SystemSaver, batteryRestrictionOf(ignoringOptimizations = true, powerSaveOn = true))
        assertEquals(BatteryRestriction.SystemSaver, batteryRestrictionOf(ignoringOptimizations = false, powerSaveOn = true))
    }
    @Test fun excluidaDelAhorro_estaSinRestriccion() {
        assertEquals(BatteryRestriction.Unrestricted, batteryRestrictionOf(true, false))
    }
    @Test fun sinExcluir_estaOptimizada() {
        assertEquals(BatteryRestriction.Optimized, batteryRestrictionOf(false, false))
    }

    @Test fun conRobolectric_laAppNoEstaExcluida_yDaOptimizada() {
        assertEquals(BatteryRestriction.Optimized, PerformanceMode.restriction(ctx))
    }

    // --- Pedir la exclusion ---

    @Test fun laPeticionApuntaAlPaqueteDeLaApp() {
        val i = PerformanceMode.requestExemptionIntent(ctx)
        // Con el dialogo directo, o con la lista general si el telefono no lo resuelve: nunca una accion inventada.
        assertTrue(i.action == android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS ||
            i.action == android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (i.action == android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) assertEquals("package:${ctx.packageName}", i.dataString)
    }
    @Test fun losAjustesDeLaAppApuntanAlPaquete() {
        val i = PerformanceMode.appBatterySettingsIntent(ctx)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.action)
        assertEquals("package:${ctx.packageName}", i.dataString)
    }
    @Test fun elPermisoEstaDeclaradoEnElManifiesto() {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions?.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS") == true)
    }

    // --- Interfaz aligerada ---

    @Test fun conLaInterfazAligerada_noHayAnimaciones_peroElAjusteDelUsuarioNoCambia() {
        AppSettings.init(ctx); AppSettings.setAnimations(true); AppSettings.systemMotion = true
        assertTrue(AppSettings.motion)
        PerformanceMode.setLightUi(true)
        assertFalse("con la interfaz ligera no debe haber movimiento", AppSettings.motion)
        assertTrue("el ajuste guardado del usuario no se toca", AppSettings.animations)
        PerformanceMode.setLightUi(false)
        assertTrue("al desactivar todo vuelve a estar como estaba", AppSettings.motion)
    }

    @Test fun aligerarNoTocaElFondoNiElDesenfoqueGuardados() {
        AppSettings.init(ctx)
        AppSettings.setBackground(BackdropStore.VIDEO, "mi_fondo.mp4"); AppSettings.setBgBlur(0.6f)
        PerformanceMode.setLightUi(true)
        assertEquals(BackdropStore.VIDEO, AppSettings.bgMode)
        assertEquals("mi_fondo.mp4", AppSettings.bgFile)
        assertEquals(0.6f, AppSettings.bgBlur, 0f)
        PerformanceMode.setLightUi(false)
        assertEquals(BackdropStore.VIDEO, AppSettings.bgMode); assertEquals("mi_fondo.mp4", AppSettings.bgFile); assertEquals(0.6f, AppSettings.bgBlur, 0f)
    }

    @Test fun elFondoAnimadoOVideoDejaDeContarComoFondoConLaInterfazLigera_peroUnaImagenFijaSi() {
        AppSettings.init(ctx)
        for (mode in intArrayOf(BackdropStore.ANIMATED, BackdropStore.VIDEO)) {
            AppSettings.setBackground(mode, "f"); PerformanceMode.setLightUi(false); assertTrue("modo $mode normal", hasBackdrop)
            PerformanceMode.setLightUi(true); assertFalse("modo $mode ligero", hasBackdrop)
        }
        AppSettings.setBackground(BackdropStore.IMAGE, "foto.jpg"); PerformanceMode.setLightUi(true)
        assertTrue("una imagen fija es barata y se conserva", hasBackdrop)
    }

    /** Las preferencias que AppSettings realmente usa (es un singleton: guarda las de la primera prueba que lo inicializo). */
    private fun settingsPrefs(): android.content.SharedPreferences {
        val f = AppSettings::class.java.getDeclaredField("prefs").apply { isAccessible = true }
        return f.get(AppSettings) as android.content.SharedPreferences
    }

    @Test fun laInterfazLigeraSeGuardaEnDisco_ConLaClaveQueLeeAlAbrirLaApp() {
        AppSettings.init(ctx)
        PerformanceMode.setLightUi(true)
        assertTrue(settingsPrefs().getBoolean("light_ui", false))
        PerformanceMode.setLightUi(false)
        assertFalse(settingsPrefs().getBoolean("light_ui", true))
    }

    @Test fun porDefectoLaInterfazNoEstaAligerada() {
        AppSettings.init(ctx)
        assertFalse(PerformanceMode.lightUi)
    }
}
