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
import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Rendimiento adaptado al teléfono.
 *
 * Idea: gastar más CPU SOLO cuando se nota, y nunca a costa de la interfaz.
 *  - Núcleos reales -> tamaño de los grupos de hilos de fondo (portadas, Hi-Res, agrupaciones).
 *  - Android 12+: PerformanceHintManager le dice al sistema "este hilo tiene 1 fotograma de plazo", y el sistema
 *    sube la frecuencia de la CPU a tiempo (y la baja cuando no hace falta, sin gastar batería de más).
 *  - Mientras la interfaz está ocupada (deslizando o animando), el trabajo de fondo se pausa por completo.
 */
object Perf {
    /** Núcleos disponibles para la app. */
    val cores: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 16)

    /** Grupo de fondo conservador: deja núcleos disponibles para Compose, decodificación y audio. */
    val workers: Int = (cores / 3).coerceIn(1, 3)

    /** Decodificación acotada: evita que varias portadas/Hi-Res compitan a la vez con los fotogramas. */
    val coverSlots: Int = (cores / 4).coerceIn(1, 3)
    val hiResSlots: Int = (cores / 6).coerceIn(1, 2)

    private val seq = AtomicInteger()
    /** Grupo de hilos propio para el trabajo de fondo: no comparte con la interfaz ni con el resto de corrutinas. */
    val bg: ExecutorCoroutineDispatcher by lazy {
        Executors.newFixedThreadPool(workers) { r ->
            Thread({
                // Prioridad algo menor que la de la interfaz, pero NO "background": ese nivel recibe ~5 % de CPU
                // cuando hay un hilo de interfaz activo y el relleno nunca terminaba.
                Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE)
                r.run()
            }, "rm-bg-${seq.incrementAndGet()}")
        }.asCoroutineDispatcher()
    }

    /** true mientras se desliza una lista o corre una animación: el trabajo de fondo espera. */
    @Volatile var uiBusy: Boolean = false

    /**
     * Espera a que la interfaz esté libre. NO tiene tope: si el usuario desliza 30 segundos seguidos, el trabajo masivo
     * de fondo espera los 30 segundos (antes salía a los 4 s y seguía compitiendo con el scroll). Es cancelable: si el
     * Job se cancela, la espera termina al instante. No es espera ocupada: duerme 60 ms entre comprobaciones.
     */
    suspend fun yieldToUi() {
        while (uiBusy) delay(60)
    }

    // ───────────── Sugerencias de rendimiento al sistema (Android 12+) ─────────────

    private var session: PerformanceHintManager.Session? = null
    private var hintSupported = false
    var modeLabel by mutableStateOf("estándar"); private set

    /** Crea la sesión para el hilo de interfaz. Plazo objetivo: un fotograma a la tasa real de la pantalla. */
    fun start(activity: Activity) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val m = activity.getSystemService(Context.PERFORMANCE_HINT_SERVICE) as? PerformanceHintManager ?: return
            val hz = RefreshRate.current(activity).coerceAtLeast(30)
            val frameNs = 1_000_000_000L / hz
            session = m.createHintSession(intArrayOf(Process.myTid()), frameNs)
            hintSupported = session != null
            if (hintSupported) modeLabel = "acelerado (${hz} Hz)"
        } catch (e: Exception) { AppLog.w("Rendimiento", "No se pudo crear la sesión de rendimiento", e) }
    }

    /** Se llama con la duración real de cada fotograma pesado: el sistema ajusta la CPU a lo que de verdad hace falta. */
    fun reportFrame(actualNs: Long) {
        if (!hintSupported || Build.VERSION.SDK_INT < 31) return
        try { session?.reportActualWorkDuration(actualNs) } catch (e: Exception) { }
    }

    /** Pide al sistema que mantenga la CPU alta mientras dure un gesto (deslizar) o una animación larga. */
    fun boost(hz: Int = 60) {
        if (!hintSupported || Build.VERSION.SDK_INT < 31) return
        try { session?.updateTargetWorkDuration(1_000_000_000L / hz.coerceAtLeast(30)) } catch (e: Exception) { }
    }

    private var frameCb: android.view.Choreographer.FrameCallback? = null
    private var lastFrame = 0L
    private var idleFrames = 0
    private var frameBudget = 16_666_667L
    private var hzNow = 60

    /** Guarda los Hz de la pantalla. NO arranca ningún callback: el medidor solo corre mientras hay movimiento. */
    fun watchFrames(hz: Int) { hzNow = hz.coerceAtLeast(30); frameBudget = 1_000_000_000L / hzNow }

    /** Arranca el medidor de fotogramas. Se apaga solo tras ~12 fotogramas sin movimiento (no gasta batería en reposo). */
    private fun startMeter() {
        if (frameCb != null) return
        idleFrames = 0; lastFrame = 0L
        val cb = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (lastFrame != 0L) {
                    val dt = now - lastFrame
                    // Un fotograma bastante más largo que el plazo = tirón: se avisa al sistema con la duración real.
                    if (dt > frameBudget * 13 / 10) reportFrame(dt) else reportFrame(minOf(dt, frameBudget))
                }
                lastFrame = now
                RefreshRate.sampleFrame(now)
                if (scrollBusy) idleFrames = 0 else idleFrames++
                uiBusy = scrollBusy
                if (idleFrames > 12) { frameCb = null; lastFrame = 0L; uiBusy = false; RefreshRate.setMotion(false); RefreshRate.resetSample(); return }   // quieto: se apaga solo
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
        frameCb = cb
        android.view.Choreographer.getInstance().postFrameCallback(cb)
    }

    /** Lo activa/desactiva cada lista mientras se desliza. */
    @Volatile var scrollBusy: Boolean = false
    fun setScrolling(on: Boolean) {
        scrollBusy = on
        if (on) { boost(hzNow); RefreshRate.setMotion(true); startMeter() } else uiBusy = false
    }

    fun unwatch() { frameCb?.let { android.view.Choreographer.getInstance().removeFrameCallback(it) }; frameCb = null; lastFrame = 0L; uiBusy = false; scrollBusy = false }

    fun stop() {
        unwatch()
        try { if (Build.VERSION.SDK_INT >= 31) session?.close() } catch (e: Exception) { }
        session = null; hintSupported = false
    }
}
