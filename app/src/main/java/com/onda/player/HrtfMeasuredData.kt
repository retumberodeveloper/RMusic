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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Banco compacto de HRIR medidos SADIE II D1 (KU100), derivados del conjunto de la
 * University of York. El binario contiene ángulos horizontales de 15° a 60° y varios
 * formatos de muestreo para evitar resampling y asignaciones en el hilo de audio.
 */
internal object HrtfMeasuredData {
    private const val ASSET_PATH = "hrtf/sadie_ii_d1_bank.bin"
    private const val MAGIC = 0x46424852 // bytes "RHBF" en little-endian
    private const val MAX_TAPS = 128

    internal class RateBank(
        val sampleRate: Int,
        val tapCount: Int,
        val angles: IntArray,
        val nearDelay: FloatArray,
        val farDelay: FloatArray,
        val nearFilters: Array<FloatArray>,
        val farFilters: Array<FloatArray>,
    )

    @Volatile private var banks: Array<RateBank> = emptyArray()
    @Volatile var isLoaded: Boolean = false
        private set

    /** Se llama durante la inicialización del servicio, nunca desde el hilo de audio. */
    fun load(context: Context): Boolean {
        if (isLoaded) return banks.isNotEmpty()
        synchronized(this) {
            if (isLoaded) return banks.isNotEmpty()
            val parsed = runCatching {
                context.applicationContext.assets.open(ASSET_PATH).use { stream ->
                    parse(stream.readBytes())
                }
            }.getOrNull()
            banks = parsed ?: emptyArray()
            isLoaded = true
            return banks.isNotEmpty()
        }
    }

    internal fun installForTest(bytes: ByteArray): Boolean {
        synchronized(this) {
            val parsed = runCatching { parse(bytes) }.getOrNull() ?: return false
            banks = parsed
            isLoaded = true
            return true
        }
    }

    fun bankFor(sampleRate: Int): RateBank? {
        val current = banks
        if (current.isEmpty() || sampleRate <= 0) return null
        val candidate = current.minByOrNull { abs(it.sampleRate - sampleRate) } ?: return null
        // No se usan filtros de 48 kHz a 96 kHz por aproximación: se exige un banco cercano.
        return candidate.takeIf { abs(it.sampleRate - sampleRate) <= maxOf(150, sampleRate / 100) }
    }

    private fun parse(bytes: ByteArray): Array<RateBank> {
        require(bytes.size >= 16) { "Banco HRTF incompleto" }
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(input.getInt() == MAGIC) { "Firma HRTF inválida" }
        val version = input.int
        val rateCount = input.int
        val angleCount = input.int
        require(version == 1 && rateCount in 1..8 && angleCount in 2..24) { "Versión HRTF no compatible" }

        val result = Array(rateCount) {
            require(input.remaining() >= 8) { "Cabecera HRTF truncada" }
            val rate = input.int
            val taps = input.int
            require(rate in 8_000..192_000 && taps in 1..MAX_TAPS) { "Formato HRTF inválido" }
            val angles = IntArray(angleCount)
            val nearDelay = FloatArray(angleCount)
            val farDelay = FloatArray(angleCount)
            val near = Array(angleCount) { FloatArray(taps) }
            val far = Array(angleCount) { FloatArray(taps) }
            for (a in 0 until angleCount) {
                require(input.remaining() >= 12 + taps * 8) { "Datos HRTF truncados" }
                angles[a] = input.int
                nearDelay[a] = input.float
                farDelay[a] = input.float
                require(angles[a] in 1..89 && nearDelay[a].isFinite() && farDelay[a].isFinite() &&
                    nearDelay[a] in 0f..128f && farDelay[a] in 0f..128f) { "Parámetros HRTF inválidos" }
                for (i in 0 until taps) {
                    near[a][i] = input.float
                    require(near[a][i].isFinite() && abs(near[a][i]) <= 2f) { "Coeficiente HRTF inválido" }
                }
                for (i in 0 until taps) {
                    far[a][i] = input.float
                    require(far[a][i].isFinite() && abs(far[a][i]) <= 2f) { "Coeficiente HRTF inválido" }
                }
            }
            RateBank(rate, taps, angles, nearDelay, farDelay, near, far)
        }
        require(!input.hasRemaining()) { "Hay datos extra en el banco HRTF" }
        require(result.map { it.sampleRate }.distinct().size == result.size) { "Frecuencias duplicadas" }
        return result
    }
}
