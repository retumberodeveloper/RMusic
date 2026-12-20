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

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Medidor del limitador, compartido entre el hilo de audio y la pantalla.
 * El procesador escribe la reducción de ganancia y la pantalla la lee: no se crea nada por fotograma.
 */
object LimiterMeter {
    /** Cuántos dB está bajando el limitador ahora mismo (0 = no está tocando nada). */
    @Volatile var reductionDb: Float = 0f
        internal set

    /** Techo efectivo en dBFS de la última pasada. */
    @Volatile var ceilingDb: Float = -0.3f
        internal set

    /** Pico de entrada de la última pasada, en dBFS (para el medidor de entrada). */
    @Volatile var inputPeakDb: Float = -96f
        internal set
}

/**
 * Limitador de picos estéreo vinculado, pensado para que el ecualizador y los efectos no distorsionen.
 *
 * Cómo trabaja: mira el pico de cada muestra (el mayor de los dos canales, así el estéreo no se abre), calcula la
 * ganancia que hace falta para no pasar del techo y la aplica a los dos canales a la vez. Baja en cuanto hay un pico
 * (ataque inmediato, suavizado en una ventana corta para no chasquear) y vuelve poco a poco (liberación), que es lo
 * que evita el bombeo audible. Al final la señal nunca pasa del techo, así que no hay recorte duro ni distorsión.
 */
class PeakLimiter {
    /** Techo en dBFS: por encima de esto no se deja pasar nada. -0.3 dB deja aire para el conversor. */
    @Volatile var ceilingDb: Float = -0.3f

    /** Liberación en milisegundos: cuánto tarda en volver a subir la ganancia. */
    @Volatile var releaseMs: Float = 140f

    /** Ataque en milisegundos: cuánto se tarda en bajar la ganancia al pico. Muy corto para que no se escape nada. */
    @Volatile var attackMs: Float = 1.2f

    /** Con false el limitador no toca ni una muestra. */
    @Volatile var enabled: Boolean = false

    private var sampleRate = 44_100
    private var channels = 2
    private var gain = 1f
    private var attackCoef = 0.5f
    private var releaseCoef = 0.001f
    /** Peor ganancia de la ventana de medición, para que el medidor no parpadee. */
    private var windowMinGain = 1f
    private var windowFrames = 0
    private var windowSize = 1024
    private var peakWindow = 0f

    fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(8_000)
        this.channels = channels.coerceAtLeast(1)
        val atk = (attackMs / 1000f * this.sampleRate).coerceAtLeast(1f)
        val rel = (releaseMs / 1000f * this.sampleRate).coerceAtLeast(1f)
        attackCoef = (1.0 - kotlin.math.exp(-1.0 / atk)).toFloat()
        releaseCoef = (1.0 - kotlin.math.exp(-1.0 / rel)).toFloat()
        windowSize = (this.sampleRate / 20).coerceAtLeast(256)      // 50 ms de medición
        reset()
    }

    fun reset() {
        gain = 1f
        windowMinGain = 1f
        windowFrames = 0
        peakWindow = 0f
        LimiterMeter.reductionDb = 0f
        LimiterMeter.inputPeakDb = -96f
    }

    /** Ganancia que corresponde a un pico dado, sin pasar del techo. */
    internal fun gainFor(peak: Float): Float {
        val ceiling = 10f.pow(ceilingDb / 20f)
        if (peak <= ceiling) return 1f
        return ceiling / peak
    }

    /**
     * Procesa [frames] muestras intercaladas ya normalizadas (-1..1) y deja el resultado en el mismo sitio.
     * [left]/[right] no se usan si el audio es mono.
     */
    fun process(left: FloatArray, right: FloatArray, frames: Int) {
        if (!enabled || frames <= 0) return
        val ceiling = 10f.pow(ceilingDb / 20f)
        for (i in 0 until frames) {
            val l = left[i]
            val r = if (channels >= 2) right[i] else l
            val peak = max(abs(l), abs(r))
            if (peak > peakWindow) peakWindow = peak
            val target = if (peak > ceiling) ceiling / peak else 1f
            // Ataque inmediato (es lo único que garantiza que un pico no se escape) y liberación lenta.
            gain = if (target < gain) target else gain + (target - gain) * releaseCoef
            if (gain > 1f) gain = 1f
            if (gain < windowMinGain) windowMinGain = gain
            left[i] = (l * gain).coerceIn(-ceiling, ceiling)
            if (channels >= 2) right[i] = (r * gain).coerceIn(-ceiling, ceiling)
        }
        windowFrames += frames
        if (windowFrames >= windowSize) {
            LimiterMeter.reductionDb = if (windowMinGain >= 1f) 0f else (-20f * log10(windowMinGain.toDouble())).toFloat()
            LimiterMeter.ceilingDb = ceilingDb
            LimiterMeter.inputPeakDb = if (peakWindow <= 0f) -96f else (20f * log10(peakWindow.toDouble())).toFloat()
            windowMinGain = 1f
            peakWindow = 0f
            windowFrames = 0
        }
    }

    /** Igual que [process] pero sobre PCM 16-bit intercalado, en su sitio. */
    fun processPcm16(buffer: java.nio.ByteBuffer, bytes: Int) {
        if (!enabled || bytes <= 0) return
        val sampleBytes = 2
        val frames = bytes / (sampleBytes * channels)
        if (frames <= 0) return
        val ceiling = 10f.pow(ceilingDb / 20f)
        for (i in 0 until frames) {
            val at = i * sampleBytes * channels
            val l = buffer.getShort(at) / 32768f
            val r = if (channels >= 2) buffer.getShort(at + 2) / 32768f else l
            val peak = max(abs(l), abs(r))
            if (peak > peakWindow) peakWindow = peak
            val target = if (peak > ceiling) ceiling / peak else 1f
            gain = if (target < gain) target else gain + (target - gain) * releaseCoef
            if (gain > 1f) gain = 1f
            if (gain < windowMinGain) windowMinGain = gain
            val limite = (ceiling * 32767f).toInt()
            buffer.putShort(at, (l * gain * 32768f).toInt().coerceIn(-limite, limite).toShort())
            if (channels >= 2) buffer.putShort(at + 2, (r * gain * 32768f).toInt().coerceIn(-limite, limite).toShort())
        }
        windowFrames += frames
        if (windowFrames >= windowSize) {
            LimiterMeter.reductionDb = if (windowMinGain >= 1f) 0f else (-20f * log10(windowMinGain.toDouble())).toFloat()
            LimiterMeter.ceilingDb = ceilingDb
            LimiterMeter.inputPeakDb = if (peakWindow <= 0f) -96f else (20f * log10(peakWindow.toDouble())).toFloat()
            windowMinGain = 1f
            peakWindow = 0f
            windowFrames = 0
        }
    }

    /** Procesa el búfer de ExoPlayer en su sitio, sea Float32 o PCM 16-bit. */
    fun processPcm(buffer: java.nio.ByteBuffer, bytes: Int, isFloat: Boolean) {
        if (!enabled || bytes <= 0) return
        val sampleBytes = if (isFloat) 4 else 2
        val frames = bytes / (sampleBytes * channels)
        if (frames <= 0) return
        val ceiling = 10f.pow(ceilingDb / 20f)
        for (i in 0 until frames) {
            val at = i * sampleBytes * channels
            val l = if (isFloat) buffer.getFloat(at).let { if (it.isFinite()) it else 0f } else buffer.getShort(at) / 32768f
            val r = if (channels >= 2) {
                if (isFloat) buffer.getFloat(at + 4).let { if (it.isFinite()) it else 0f } else buffer.getShort(at + 2) / 32768f
            } else l
            val peak = max(abs(l), abs(r))
            if (peak > peakWindow) peakWindow = peak
            val target = if (peak > ceiling) ceiling / peak else 1f
            gain = if (target < gain) target else gain + (target - gain) * releaseCoef
            if (gain > 1f) gain = 1f
            if (gain < windowMinGain) windowMinGain = gain
            if (isFloat) {
                buffer.putFloat(at, (l * gain).coerceIn(-ceiling, ceiling))
                if (channels >= 2) buffer.putFloat(at + 4, (r * gain).coerceIn(-ceiling, ceiling))
            } else {
                val limite = (ceiling * 32767f).toInt()
                buffer.putShort(at, (l * gain * 32768f).toInt().coerceIn(-limite, limite).toShort())
                if (channels >= 2) buffer.putShort(at + 2, (r * gain * 32768f).toInt().coerceIn(-limite, limite).toShort())
            }
        }
        windowFrames += frames
        if (windowFrames >= windowSize) {
            LimiterMeter.reductionDb = if (windowMinGain >= 1f) 0f else (-20f * log10(windowMinGain.toDouble())).toFloat()
            LimiterMeter.ceilingDb = ceilingDb
            LimiterMeter.inputPeakDb = if (peakWindow <= 0f) -96f else (20f * log10(peakWindow.toDouble())).toFloat()
            windowMinGain = 1f
            peakWindow = 0f
            windowFrames = 0
        }
    }

    /** Solo para pruebas: la ganancia que está aplicando. */
    internal fun currentGain(): Float = min(gain, 1f)
}
