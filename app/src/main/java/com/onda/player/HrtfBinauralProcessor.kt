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
import kotlin.math.floor

/**
 * Renderer binaural FIR con HRIR medidos, no crossfeed ni simple retardo entre canales.
 * Interpreta L/R como dos altavoces virtuales delanteros y filtra cada fuente hacia ambos oídos.
 * processFrame() no crea objetos y trabaja con búferes reservados en configure().
 */
internal class HrtfBinauralProcessor {
    companion object {
        private const val HISTORY_SIZE = 256
        private const val FILTER_CAPACITY = 128
    }

    private var bank: HrtfMeasuredData.RateBank? = null
    private var taps = 0
    private val historyL = FloatArray(HISTORY_SIZE)
    private val historyR = FloatArray(HISTORY_SIZE)
    private var writeIndex = 0

    private val targetNear = FloatArray(FILTER_CAPACITY)
    private val targetFar = FloatArray(FILTER_CAPACITY)
    private val currentNear = FloatArray(FILTER_CAPACITY)
    private val currentFar = FloatArray(FILTER_CAPACITY)
    private var targetNearDelay = 0f
    private var targetFarDelay = 0f
    private var currentNearDelay = 0f
    private var currentFarDelay = 0f
    private var targetOutputGain = 1f
    private var currentOutputGain = 1f
    private var configuredWidth = Float.NaN
    private var sourceAzimuthSide = 0f

    private var nearDelayInteger = 0
    private var farDelayInteger = 0
    private var nearDelayFraction = 0f
    private var farDelayFraction = 0f

    var leftOut: Float = 0f
        private set
    var rightOut: Float = 0f
        private set

    val isAvailable: Boolean get() = bank != null

    fun configure(sampleRate: Int) {
        bank = HrtfMeasuredData.bankFor(sampleRate)
        taps = bank?.tapCount ?: 0
        historyL.fill(0f)
        historyR.fill(0f)
        targetNear.fill(0f)
        targetFar.fill(0f)
        currentNear.fill(0f)
        currentFar.fill(0f)
        writeIndex = 0
        configuredWidth = Float.NaN
        sourceAzimuthSide = 0f
        if (bank != null) {
            prepareWidth(60f)
            for (i in 0 until taps) {
                currentNear[i] = targetNear[i]
                currentFar[i] = targetFar[i]
            }
            currentNearDelay = targetNearDelay
            currentFarDelay = targetFarDelay
            currentOutputGain = targetOutputGain
            updateDelayIndices()
        }
    }

    /** Ángulo total entre altavoces virtuales: 30°..120°. */
    fun setVirtualSpeakerWidth(widthDegrees: Float) {
        val safe = widthDegrees.coerceIn(30f, 120f)
        if (abs(safe - configuredWidth) < 0.01f || bank == null) return
        prepareWidth(safe)
        configuredWidth = safe
    }

    /**
     * Coloca una fuente mono en el arco horizontal medido por el banco SADIE II.
     * El banco disponible cubre ±60°; no se inventan HRIR para la parte posterior.
     * El mismo par near/far se interpola y se usa después en processMonoFrame().
     */
    fun setSourceAzimuthDegrees(azimuthDegrees: Float) {
        val safe = azimuthDegrees.coerceIn(-60f, 60f)
        sourceAzimuthSide = safe / 60f
        setVirtualSpeakerWidth((abs(safe) * 2f).coerceIn(30f, 120f))
    }

    /**
     * Renderiza una fuente móvil mono a dos oídos con los HRIR medidos existentes.
     * Se escriben ambos historiales para poder cambiar entre modo fijo y 8D sin
     * introducir un salto de memoria al alternar los modos.
     */
    fun processMonoFrame(sample: Float) {
        if (bank == null || taps <= 0) {
            leftOut = sample
            rightOut = sample
            return
        }
        historyL[writeIndex] = sample
        historyR[writeIndex] = sample

        val near = convolve(historyL, currentNear, nearDelayInteger, nearDelayFraction)
        val far = convolve(historyL, currentFar, farDelayInteger, farDelayFraction)
        val position = sourceAzimuthSide
        val nearWeight = 0.5f + 0.5f * abs(position)
        val farWeight = 1f - nearWeight
        if (position >= 0f) {
            // Fuente a la derecha: oído derecho cercano, izquierdo lejano.
            leftOut = (far * nearWeight + near * farWeight) * currentOutputGain
            rightOut = (near * nearWeight + far * farWeight) * currentOutputGain
        } else {
            // Fuente a la izquierda: espejo binaural del mismo HRIR medido.
            leftOut = (near * nearWeight + far * farWeight) * currentOutputGain
            rightOut = (far * nearWeight + near * farWeight) * currentOutputGain
        }

        writeIndex++
        if (writeIndex == HISTORY_SIZE) writeIndex = 0
    }

    /** Se invoca una vez por bloque para suavizar cambios de ángulo sin clics. */
    fun advanceFilterMorph() {
        if (bank == null) return
        var largestDifference = 0f
        for (i in 0 until taps) {
            val nearDiff = targetNear[i] - currentNear[i]
            val farDiff = targetFar[i] - currentFar[i]
            currentNear[i] += nearDiff * 0.35f
            currentFar[i] += farDiff * 0.35f
            largestDifference = maxOf(largestDifference, abs(nearDiff), abs(farDiff))
        }
        currentNearDelay += (targetNearDelay - currentNearDelay) * 0.35f
        currentFarDelay += (targetFarDelay - currentFarDelay) * 0.35f
        currentOutputGain += (targetOutputGain - currentOutputGain) * 0.35f
        updateDelayIndices()
        if (largestDifference < 0.000002f &&
            abs(targetNearDelay - currentNearDelay) < 0.0002f &&
            abs(targetFarDelay - currentFarDelay) < 0.0002f &&
            abs(targetOutputGain - currentOutputGain) < 0.0002f) {
            for (i in 0 until taps) {
                currentNear[i] = targetNear[i]
                currentFar[i] = targetFar[i]
            }
            currentNearDelay = targetNearDelay
            currentFarDelay = targetFarDelay
            currentOutputGain = targetOutputGain
            updateDelayIndices()
        }
    }

    fun processFrame(left: Float, right: Float) {
        if (bank == null || taps <= 0) {
            leftOut = left
            rightOut = right
            return
        }
        historyL[writeIndex] = left
        historyR[writeIndex] = right

        // Fuente izquierda: near -> oído izquierdo, far -> oído derecho.
        val leftNear = convolve(historyL, currentNear, nearDelayInteger, nearDelayFraction)
        val leftFar = convolve(historyL, currentFar, farDelayInteger, farDelayFraction)
        // Fuente derecha: simetría del mismo conjunto medido.
        val rightFar = convolve(historyR, currentFar, farDelayInteger, farDelayFraction)
        val rightNear = convolve(historyR, currentNear, nearDelayInteger, nearDelayFraction)

        leftOut = (leftNear + rightFar) * currentOutputGain
        rightOut = (leftFar + rightNear) * currentOutputGain

        writeIndex++
        if (writeIndex == HISTORY_SIZE) writeIndex = 0
    }

    private fun prepareWidth(widthDegrees: Float) {
        val source = bank ?: return
        val halfAngle = (widthDegrees * 0.5f).coerceIn(15f, 60f)
        val position = ((halfAngle - source.angles.first()) / 5f).coerceIn(0f, (source.angles.size - 1).toFloat())
        val low = floor(position).toInt().coerceIn(0, source.angles.lastIndex)
        val high = (low + 1).coerceAtMost(source.angles.lastIndex)
        val fraction = position - low
        targetNear.fill(0f)
        targetFar.fill(0f)
        for (i in 0 until taps) {
            targetNear[i] = source.nearFilters[low][i] * (1f - fraction) + source.nearFilters[high][i] * fraction
            targetFar[i] = source.farFilters[low][i] * (1f - fraction) + source.farFilters[high][i] * fraction
        }
        targetNearDelay = source.nearDelay[low] * (1f - fraction) + source.nearDelay[high] * fraction
        targetFarDelay = source.farDelay[low] * (1f - fraction) + source.farDelay[high] * fraction
        var filterEnergy = 0.0
        for (i in 0 until taps) {
            filterEnergy += targetNear[i].toDouble() * targetNear[i]
            filterEnergy += targetFar[i].toDouble() * targetFar[i]
        }
        // Conserva aproximadamente el RMS de fuentes L/R no correlacionadas. La ganancia
        // se calcula por sample rate/ángulo para que 96 kHz no reciba el mismo makeup que 32 kHz.
        targetOutputGain = if (filterEnergy > 1e-8) (1.0 / kotlin.math.sqrt(filterEnergy)).toFloat().coerceIn(0.75f, 2.2f) else 1f
        configuredWidth = widthDegrees
    }

    private fun updateDelayIndices() {
        val nearWhole = floor(currentNearDelay).toInt().coerceIn(0, 127)
        val farWhole = floor(currentFarDelay).toInt().coerceIn(0, 127)
        nearDelayInteger = nearWhole
        farDelayInteger = farWhole
        nearDelayFraction = (currentNearDelay - nearWhole).coerceIn(0f, 0.9999f)
        farDelayFraction = (currentFarDelay - farWhole).coerceIn(0f, 0.9999f)
    }

    private fun convolve(history: FloatArray, filter: FloatArray, delayInteger: Int, delayFraction: Float): Float {
        var sum = 0f
        var index = writeIndex - delayInteger
        if (index < 0) index += HISTORY_SIZE
        val nearWeight = 1f - delayFraction
        for (tap in 0 until taps) {
            val i0 = index - tap
            val wrapped0 = if (i0 < 0) i0 + HISTORY_SIZE else i0
            val i1 = wrapped0 - 1
            val wrapped1 = if (i1 < 0) i1 + HISTORY_SIZE else i1
            val delayed = history[wrapped0] * nearWeight + history[wrapped1] * delayFraction
            sum += delayed * filter[tap]
        }
        return sum
    }
}
