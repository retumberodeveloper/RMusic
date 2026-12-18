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
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Como esta la app respecto al ahorro de bateria de Android. */
internal enum class BatteryRestriction {
    /** Android no la limita: puede seguir sonando con la pantalla apagada sin que el sistema la duerma. */
    Unrestricted,
    /** Android puede limitarla en segundo plano. Conviene pedir que la excluya. */
    Optimized,
    /** El telefono tiene el ahorro de energia general encendido ahora mismo (afecta a todas las apps). */
    SystemSaver,
}

/** Decide el estado a partir de lo que informa Android. Funcion pura para poder probarla. */
internal fun batteryRestrictionOf(ignoringOptimizations: Boolean, powerSaveOn: Boolean): BatteryRestriction = when {
    powerSaveOn -> BatteryRestriction.SystemSaver
    ignoringOptimizations -> BatteryRestriction.Unrestricted
    else -> BatteryRestriction.Optimized
}

/**
 * Modo rendimiento: evita que Android duerma la app y aligera la interfaz.
 *
 * Lo que hace, y lo que NO hace:
 *  - Pide a Android, con el dialogo oficial, que excluya la app del ahorro de bateria. Sin eso, algunos fabricantes cierran o
 *    ralentizan la reproduccion en segundo plano.
 *  - "Aligerar la interfaz" apaga animaciones, fondo animado o de video y desenfoque, que son lo que mas cuesta dibujar en un
 *    telefono modesto. No toca los ajustes guardados del usuario: al desactivarlo todo vuelve tal como estaba.
 *  - NO multiplica los fotogramas por segundo ni acelera la CPU: la tasa maxima la fija la pantalla y la app ya la pide.
 */
object PerformanceMode {
    /** true mientras la interfaz esta aligerada. Lo leen las pantallas; no sustituye a los ajustes del usuario. */
    var lightUi by mutableStateOf(false); private set

    fun init(enabled: Boolean) { lightUi = enabled }

    @JvmName("applyLightUi")
    fun setLightUi(enabled: Boolean) { lightUi = enabled; AppSettings.setLightUiSaved(enabled) }

    internal fun restriction(ctx: Context): BatteryRestriction {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return BatteryRestriction.Optimized
        val ignoring = try { pm.isIgnoringBatteryOptimizations(ctx.packageName) } catch (_: Exception) { false }
        val saver = try { pm.isPowerSaveMode } catch (_: Exception) { false }
        return batteryRestrictionOf(ignoring, saver)
    }

    /**
     * Intent para pedir la exclusion del ahorro de bateria. Se prefiere el dialogo directo (una sola pulsacion); si el telefono
     * no lo admite, se abre la lista general de optimizacion, desde donde el usuario puede elegir la app.
     */
    fun requestExemptionIntent(ctx: Context): Intent {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:${ctx.packageName}"))
        if (direct.resolveActivity(ctx.packageManager) != null) return direct
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    }

    /** Pantalla de ajustes de bateria de la app, por si el dialogo directo no existe o el usuario quiere revisarlo. */
    fun appBatterySettingsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${ctx.packageName}"))

    val supportsDirectRequest: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
}
