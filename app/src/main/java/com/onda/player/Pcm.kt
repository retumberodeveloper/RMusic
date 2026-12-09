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

import java.nio.ByteBuffer

/**
 * Procesado de muestras PCM (16 bits y float) separado del procesador de audio para poder probarlo con audio real fuera del
 * teléfono: la prueba y la app ejecutan exactamente este código.
 *
 * Reglas de seguridad:
 *  - Nunca se lee ni se escribe fuera del búfer; los bytes sobrantes (si el tamaño no es múltiplo de la muestra) pasan SIN tocar.
 *  - Una muestra float no finita (NaN o infinito) se sustituye por 0 en la salida y no entra en el análisis: no puede
 *    contaminar el visualizador ni propagarse por la cadena de audio.
 *  - En float no se recorta la señal (un pico por encima de 1,0 es válido y lo gestiona el sink); solo se limita para el análisis.
 */
object Pcm {
    /** Ganancias por canal para un balance de -1 (todo izquierda) a +1 (todo derecha). */
    fun gainLeft(bal: Float) = if (bal > 0f) 1f - bal else 1f
    fun gainRight(bal: Float) = if (bal < 0f) 1f + bal else 1f

    /**
     * Procesa los bytes de [input] hacia [out] (ya con byteOrder little-endian y capacidad >= size).
     * Solo se consumen TRAMAS COMPLETAS (muestra x canales). Si el búfer termina en mitad de una trama, esa parte NO se
     * consume: se deja en [input] para que el siguiente búfer la complete (contrato de AudioProcessor: lo no consumido
     * se vuelve a presentar). Así nunca se desalinea el audio ni se escriben ceros donde faltan bytes.
     * [sink] recibe, por cada trama completa, la media de canales en escala de 16 bits (-32768..32768) para el análisis.
     * Devuelve los bytes consumidos (escritos en [out] = los mismos).
     */
    fun process(
        input: ByteBuffer, out: ByteBuffer, size: Int, channels: Int, isFloat: Boolean, bal: Float,
        sink: (Float) -> Unit,
    ): Int = process(input, out, size, channels, isFloat, bal, 1f, sink)

    /** Variante con ganancia global aplicada en PCM, antes del sink y sin alterar el volumen del motor. */
    fun process(
        input: ByteBuffer, out: ByteBuffer, size: Int, channels: Int, isFloat: Boolean, bal: Float,
        outputGain: Float, sink: (Float) -> Unit,
    ): Int {
        val bytes = if (isFloat) 4 else 2
        val frame = bytes * channels.coerceAtLeast(1)
        val useBal = channels == 2 && bal != 0f
        val gl = gainLeft(bal); val gr = gainRight(bal)
        val safeOutputGain = outputGain.coerceIn(0f, 1f)
        var i = input.position()
        val consumed = (size / frame) * frame                // solo tramas completas
        val whole = i + consumed
        var ch = 0
        var acc = 0f; var ach = 0
        if (isFloat) {
            while (i < whole) {
                val raw = input.getFloat(i)
                val f = if (raw.isFinite()) raw else 0f
                // Análisis: limitado a ±4,0 (≈ +12 dBFS) para que un pico enorme no desborde la escala del visualizador.
                acc += f.coerceIn(-4f, 4f) * 32768f; ach++
                if (ach == channels) { sink(acc / channels); acc = 0f; ach = 0 }
                val channelGain = if (useBal) (if (ch == 0) gl else gr) else 1f
                out.putFloat(f * channelGain * safeOutputGain)
                ch++; if (ch == channels) ch = 0
                i += 4
            }
        } else {
            while (i < whole) {
                var s = input.getShort(i).toInt()
                acc += s; ach++
                if (ach == channels) { sink(acc / channels); acc = 0f; ach = 0 }
                val channelGain = if (useBal) (if (ch == 0) gl else gr) else 1f
                s = (s * channelGain * safeOutputGain).toInt().coerceIn(-32768, 32767)
                out.putShort(s.toShort())
                ch++; if (ch == channels) ch = 0
                i += 2
            }
        }
        input.position(whole)                                 // lo que queda sin consumir se presenta de nuevo
        return consumed
    }
    /**
     * Convierte PCM entero de alta resolución (24-bit packed o 32-bit signed) a Float32
     * para la cadena DSP. No reduce la resolución a 16-bit y conserva el rate/canales.
     * Los bytes que no completan una trama se dejan sin consumir, igual que en process().
     * [isPacked24]=true usa 3 bytes little-endian por muestra; false usa PCM32 little-endian.
     * Devuelve los bytes Float32 escritos en [out].
     */
    fun highResolutionToFloat(
        input: ByteBuffer,
        out: ByteBuffer,
        size: Int,
        channels: Int,
        isPacked24: Boolean,
        balance: Float,
        outputGain: Float,
        sink: (Float) -> Unit,
    ): Int {
        val chCount = channels.coerceAtLeast(1)
        val sourceBytes = if (isPacked24) 3 else 4
        val frameBytes = sourceBytes * chCount
        if (size <= 0 || frameBytes <= 0) return 0
        val consumed = (size / frameBytes) * frameBytes
        val start = input.position()
        val end = start + consumed
        val useBalance = channels == 2 && balance != 0f
        val leftGain = gainLeft(balance)
        val rightGain = gainRight(balance)
        val safeGain = outputGain.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        var offset = start
        var channel = 0
        var sum = 0f
        var channelSamples = 0

        while (offset < end) {
            val sample = if (isPacked24) {
                val b0 = input.get(offset).toInt() and 0xFF
                val b1 = input.get(offset + 1).toInt() and 0xFF
                val b2 = input.get(offset + 2).toInt() and 0xFF
                var value = b0 or (b1 shl 8) or (b2 shl 16)
                if ((value and 0x00800000) != 0) value = value or -0x01000000
                value.toFloat() / 8_388_608f
            } else {
                input.getInt(offset).toFloat() / 2_147_483_648f
            }
            val channelGain = if (useBalance) (if (channel == 0) leftGain else rightGain) else 1f
            val output = sample * channelGain * safeGain
            out.putFloat(if (output.isFinite()) output else 0f)
            sum += sample.coerceIn(-4f, 4f) * 32768f
            channelSamples++
            if (channelSamples == chCount) {
                sink(sum / chCount)
                sum = 0f
                channelSamples = 0
            }
            channel = (channel + 1) % chCount
            offset += sourceBytes
        }
        input.position(end)
        return consumed / sourceBytes * 4
    }

}
