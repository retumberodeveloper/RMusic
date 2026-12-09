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

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Adaptación a la tasa de refresco (Hz) de la pantalla.
 * Detecta los modos REALES que soporta el teléfono y pide a Android el elegido.
 * Android decide en última instancia (ahorro de batería, térmico, etc.), por eso se muestra la tasa activa.
 */
object RefreshRate {
    /** Tasas distintas soportadas (Hz, redondeadas), de menor a mayor. Vacío si no se pudo detectar. */
    var supported: List<Int> = emptyList(); private set
    val max: Int get() = supported.maxOrNull() ?: 60

    fun detect(ctx: Context) {
        val d = display(ctx) ?: return
        val rates = try {
            d.supportedModes.map { it.refreshRate.roundToInt() }
        } catch (e: Exception) { listOf(d.refreshRate.roundToInt()) }
        supported = rates.filter { it >= 24 }.distinct().sorted().ifEmpty { listOf(60) }
    }

    @Suppress("DEPRECATION")
    private fun display(ctx: Context): Display? =
        try {
            if (Build.VERSION.SDK_INT >= 30 && ctx is Activity) ctx.display
            else (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        } catch (e: Exception) { null }

    /** Tasa que realmente está usando la pantalla ahora mismo. */
    fun current(ctx: Context): Int = display(ctx)?.refreshRate?.roundToInt() ?: 60

    /** Etiqueta de calidad según los Hz. */
    fun label(hz: Int) = when {
        hz >= 120 -> "Ultra fluida"
        hz >= 90 -> "Más fluida"
        else -> "Fluida"
    }

    /**
     * Aplica el objetivo a la ventana. target = 0 → automático (el máximo que soporte).
     * Se limita siempre al máximo detectado.
     */
    fun apply(activity: Activity, target: Int) {
        val d = display(activity) ?: return
        if (supported.isEmpty()) detect(activity)
        val lp: WindowManager.LayoutParams = activity.window.attributes

        // AUTO (0): no se pide ningún modo: el sistema gestiona la tasa adaptativa (sube con movimiento y baja en reposo).
        if (target == 0) {
            lp.preferredDisplayModeId = 0
            if (Build.VERSION.SDK_INT >= 30) lp.preferredRefreshRate = 0f
            activity.window.attributes = lp
            return
        }

        // MÁXIMO (-1) o una tasa fija: se pide ese modo a la ventana.
        val wanted = (if (target < 0) max else target).coerceAtMost(max)
        // Elegir el modo con la tasa más cercana y la MISMA resolución que el modo actual (evita parpadeos).
        val cur = d.mode
        val candidates = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .ifEmpty { d.supportedModes.toList() }
        val best = candidates.minByOrNull { abs(it.refreshRate - wanted) }
        if (best != null) lp.preferredDisplayModeId = best.modeId
        if (Build.VERSION.SDK_INT >= 30) lp.preferredRefreshRate = wanted.toFloat()
        activity.window.attributes = lp
    }

    // ───────────── Pedir tasa alta de verdad (pantallas de refresco variable) ─────────────

    private var rootView: android.view.View? = null
    private var activityRef: Activity? = null
    private var motionOn = false

    /**
     * En pantallas de refresco variable (LTPO, 120-165 Hz) Android baja la tasa por su cuenta: va a 165 Hz un momento y
     * cae a 60-90 al siguiente, y se siente como "bajones". Por eso se declara de verdad:
     *  - Android 15+: se desactiva el "ahorro de energía equilibrado" de la tasa (por defecto el sistema se permite bajar
     *    los Hz aunque haya animaciones) y se activa el impulso de tasa al tocar la pantalla.
     *  - Con movimiento (scroll o animación): la vista raíz pide la categoría ALTA; en reposo vuelve a NORMAL (ahorra batería).
     */
    fun bind(activity: Activity, view: android.view.View) {
        activityRef = activity; rootView = view
        applyPolicy()
        declare(false)
    }

    /**
     * Política según el ajuste. AUTO deja al sistema con sus valores por defecto (ahorro equilibrado activo, sin forzar).
     * MÁXIMO o fija: se desactiva el ahorro equilibrado (Android 15+) para que el sistema no baje la tasa por su cuenta.
     * Se reaplica al cambiar el ajuste.
     */
    fun applyPolicy() {
        val a = activityRef ?: return
        if (Build.VERSION.SDK_INT < 35) return
        val forced = AppSettings.refreshHz != 0
        try {
            a.window.setFrameRatePowerSavingsBalanced(!forced)
            a.window.setFrameRateBoostOnTouchEnabled(true)
        } catch (e: Exception) { AppLog.w("Pantalla", "No se pudo ajustar la tasa de refresco", e) }
    }

    fun setMotion(on: Boolean) { if (on != motionOn) { motionOn = on; declare(on) } }

    private fun declare(moving: Boolean) {
        val v = rootView ?: return
        if (Build.VERSION.SDK_INT < 35) return        // en Android 11-14 solo rige preferredRefreshRate (ya se pide en apply())
        if (AppSettings.refreshHz == 0) { try { v.setRequestedFrameRate(android.view.View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT) } catch (e: Exception) { }; return }   // Auto: el sistema decide
        try {
            v.setRequestedFrameRate(
                if (moving) android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                else android.view.View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
            )
        } catch (e: Exception) { AppLog.w("Pantalla", "No se pudo declarar la tasa de refresco", e) }
    }

    /** Tasa REAL medida en vivo con los fotogramas (no la que se pidió): enseña si Android la está bajando. */
    @Volatile var measuredHz: Int = 0; private set
    private var mLast = 0L
    private var mAcc = 0L
    private var mCount = 0

    fun sampleFrame(nowNs: Long) {
        if (mLast != 0L) {
            val dt = nowNs - mLast
            // Se ignoran pausas largas (pantalla quieta): solo cuentan fotogramas consecutivos de movimiento.
            if (dt in 1_000_000L..40_000_000L) { mAcc += dt; mCount++ }
            if (mCount >= 30) { measuredHz = (1_000_000_000.0 * mCount / mAcc).toInt(); mAcc = 0; mCount = 0 }
        }
        mLast = nowNs
    }
    fun resetSample() { mLast = 0L; mAcc = 0; mCount = 0 }
}
