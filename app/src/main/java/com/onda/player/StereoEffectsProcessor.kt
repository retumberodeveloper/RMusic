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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh
import kotlin.math.sin

/**
 * Procesamiento estéreo y reverberación para PCM mono/estéreo.
 * - Anchura M/S con expansión progresiva de medios/agudos y graves más centrados.
 * - Reverberación tipo Schroeder: cuatro combs en paralelo y difusión all-pass.
 *
 * Todas las memorias se reservan en configure(); process() no reserva objetos por bloque.
 */
internal class StereoEffectsProcessor {
    // Ocho tiempos cercanos y no relacionados entre sí forman una cola densa. Los primeros
    // rebotes están por debajo de 50 ms para evitar el slapback de los antiguos taps de 53-89 ms.
    private val roomTimesMs = arrayOf(
        intArrayOf(21, 24, 27, 30, 33, 36, 39, 42),   // Sala pequeña
        intArrayOf(23, 26, 29, 32, 35, 38, 41, 44),   // Sala mediana
        intArrayOf(26, 29, 32, 35, 38, 41, 44, 47),   // Sala grande
        intArrayOf(29, 32, 35, 38, 41, 44, 47, 50),   // Auditorio
        intArrayOf(19, 22, 25, 28, 31, 34, 37, 40),   // Plato
    )
    private val rightOffsetsMs = intArrayOf(1, 2, 1, 2, 3, 2, 3, 4)
    private val roomDecaySeconds = floatArrayOf(0f, 0.55f, 0.92f, 1.75f, 2.25f, 1.10f)
    // Wet nominal por modo. La intensidad escala el retorno, con algo más de cuerpo en salas grandes.
    private val roomWet = floatArrayOf(0f, 0.56f, 0.64f, 0.76f, 0.72f, 0.68f)
    private val roomDampingHz = floatArrayOf(0f, 8_000f, 7_200f, 6_700f, 6_000f, 8_800f)

    private class CombLine(capacity: Int) {
        private val data = FloatArray(capacity)
        private var write = 0
        private var dampingState = 0f

        fun process(input: Float, delaySamples: Int, feedback: Float, dampingAlpha: Float): Float {
            var read = write - delaySamples
            if (read < 0) read += data.size
            val delayed = data[read]
            dampingState += dampingAlpha * (delayed - dampingState)
            data[write] = input + dampingState * feedback
            write++
            if (write == data.size) write = 0
            return delayed
        }

        fun clear() {
            data.fill(0f)
            write = 0
            dampingState = 0f
        }
    }

    private class AllPass(delaySamples: Int) {
        private val data = FloatArray(delaySamples.coerceAtLeast(1))
        private var index = 0

        fun process(input: Float, coefficient: Float): Float {
            val delayed = data[index]
            val output = delayed - coefficient * input
            data[index] = input + coefficient * output
            index++
            if (index == data.size) index = 0
            return output
        }

        fun clear() {
            data.fill(0f)
            index = 0
        }
    }

    private var sampleRate = 44_100
    private val binaural = HrtfBinauralProcessor()
    private var activeHrtf = 0f
    private var audio8dPhase = -Math.PI * 0.5
    private val audio8dSweepHz = 0.10f
    private var capacity = 2_700
    private var leftCombs = Array(8) { CombLine(capacity) }
    private var rightCombs = Array(8) { CombLine(capacity) }
    // Cuatro all-pass en cascada difuminan las reflexiones; eliminan la sensación de rebote aislado.
    private var leftDiffusion = arrayOf(AllPass(245), AllPass(179), AllPass(91), AllPass(53))
    private var rightDiffusion = arrayOf(AllPass(263), AllPass(193), AllPass(101), AllPass(59))

    private val leftDelaySamples = IntArray(8)
    private val rightDelaySamples = IntArray(8)
    private val leftFeedback = FloatArray(8)
    private val rightFeedback = FloatArray(8)
    private var configuredRoom = -1
    private var dampingAlpha = 0.2f

    private var activeWidth = 0f
    private var activeWet = 0f
    private var sideLowState = 0f
    private var tailNeedsClear = false
    private var lastRoom = 1
    private var widthLowAlpha = 0.02f

    fun configure(rate: Int) {
        sampleRate = rate.coerceAtLeast(8_000)
        binaural.configure(sampleRate)
        activeHrtf = 0f
        audio8dPhase = -Math.PI * 0.5
        // Máxima línea de 54 ms más margen para el índice circular.
        capacity = (sampleRate * 0.060f).toInt() + 2
        leftCombs = Array(8) { CombLine(capacity) }
        rightCombs = Array(8) { CombLine(capacity) }
        leftDiffusion = arrayOf(
            AllPass((sampleRate * 0.0051f).toInt()),
            AllPass((sampleRate * 0.0037f).toInt()),
            AllPass((sampleRate * 0.0019f).toInt()),
            AllPass((sampleRate * 0.0011f).toInt()),
        )
        rightDiffusion = arrayOf(
            AllPass((sampleRate * 0.0055f).toInt()),
            AllPass((sampleRate * 0.0040f).toInt()),
            AllPass((sampleRate * 0.0021f).toInt()),
            AllPass((sampleRate * 0.0013f).toInt()),
        )
        widthLowAlpha = (1.0 - exp(-2.0 * Math.PI * 140.0 / sampleRate)).toFloat()
        activeWidth = 0f
        activeWet = 0f
        sideLowState = 0f
        lastRoom = 1
        configuredRoom = -1
        tailNeedsClear = false
        configureRoom(1)
    }

    private fun configureRoom(roomIndex: Int) {
        val room = roomIndex.coerceIn(1, 5)
        val base = roomTimesMs[room - 1]
        val decay = roomDecaySeconds[room]
        val rt60Ln = ln(0.001f)
        for (tap in 0 until 8) {
            val leftMs = base[tap]
            val rightMs = leftMs + rightOffsetsMs[tap]
            leftDelaySamples[tap] = ((leftMs * sampleRate) / 1000).coerceIn(1, capacity - 1)
            rightDelaySamples[tap] = ((rightMs * sampleRate) / 1000).coerceIn(1, capacity - 1)
            leftFeedback[tap] = exp(rt60Ln * (leftMs / 1000f) / decay).coerceIn(0f, 0.94f)
            rightFeedback[tap] = exp(rt60Ln * (rightMs / 1000f) / decay).coerceIn(0f, 0.94f)
        }
        dampingAlpha = (1.0 - exp(-2.0 * Math.PI * roomDampingHz[room] / sampleRate)).toFloat().coerceIn(0.01f, 0.99f)
        configuredRoom = room
    }

    private fun clearReverbMemory() {
        leftCombs.forEach { it.clear() }
        rightCombs.forEach { it.clear() }
        leftDiffusion.forEach { it.clear() }
        rightDiffusion.forEach { it.clear() }
        tailNeedsClear = false
    }

    /** widthLevel/intensityLevel: 0..1; roomPreset: 0=off, 1..5=ambientes. */
    fun process(
        buffer: ByteBuffer,
        byteCount: Int,
        channels: Int,
        isFloat: Boolean,
        widthLevel: Float,
        roomPreset: Int,
        intensityLevel: Float = 0.75f,
        hrtfIntensityLevel: Float = 0f,
        hrtfWidthDegrees: Float = 60f,
        audio8dEnabled: Boolean = false,
        audio8dIntensity: Float = 0f,
    ) {
        if (channels !in 1..2) return
        val stereo = channels == 2
        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = bytesPerSample * channels
        val frames = byteCount / frameBytes
        if (frames <= 0) return

        val audio8dTarget = if (stereo && binaural.isAvailable && audio8dEnabled)
            audio8dIntensity.coerceIn(0f, 1f) else 0f
        val useAudio8d = audio8dTarget > 0.0005f
        // Audio 8D no tiene un panner propio: mueve una fuente dentro del mismo renderer
        // HRTF SADIE II. Al apagarlo, vuelve al HRTF fijo configurado por el usuario.
        val hrtfTarget = if (useAudio8d) audio8dTarget
            else if (stereo && binaural.isAvailable) hrtfIntensityLevel.coerceIn(0f, 1f) else 0f
        val hrtfInTransition = hrtfTarget > 0.0005f || activeHrtf > 0.0005f
        // No se apilan expansión M/S y HRTF (incluido el modo 8D).
        val widthTarget = if (stereo && !hrtfInTransition) widthLevel.coerceIn(0f, 1f) else 0f
        if (hrtfTarget > 0.0005f) {
            if (useAudio8d) {
                val azimuth = (sin(audio8dPhase) * 60.0).toFloat()
                binaural.setSourceAzimuthDegrees(azimuth)
            } else {
                binaural.setVirtualSpeakerWidth(hrtfWidthDegrees)
            }
            binaural.advanceFilterMorph()
        }
        val room = roomPreset.coerceIn(0, 5)
        val intensity = intensityLevel.coerceIn(0f, 1f)
        if (room > 0) {
            lastRoom = room
            tailNeedsClear = true
            if (configuredRoom != room) configureRoom(room)
        }
        val wetTarget = if (room == 0) 0f else roomWet[room] * intensity
        val active = widthTarget > 0.0005f || wetTarget > 0.0005f ||
            activeWet > 0.0005f || activeWidth > 0.0005f ||
            hrtfTarget > 0.0005f || activeHrtf > 0.0005f
        if (!active) {
            if (tailNeedsClear) clearReverbMemory()
            return
        }

        val activeRoom = lastRoom.coerceIn(1, 5)
        if (configuredRoom != activeRoom) configureRoom(activeRoom)
        var offset = 0
        repeat(frames) {
            val left = if (isFloat) {
                buffer.getFloat(offset).let { if (it.isFinite()) it else 0f }
            } else buffer.getShort(offset).toFloat() / 32768f
            val right = if (!stereo) left else if (isFloat) {
                buffer.getFloat(offset + bytesPerSample).let { if (it.isFinite()) it else 0f }
            } else buffer.getShort(offset + bytesPerSample).toFloat() / 32768f

            // Ataque y liberación suaves: evita clics al mover los controles durante la música.
            activeWidth += (widthTarget - activeWidth) * 0.0035f
            activeWet += (wetTarget - activeWet) * 0.0018f
            // Fundido gradual para evitar clics al activar/desactivar el HRTF.
            activeHrtf += (hrtfTarget - activeHrtf) * 0.0016f
            if (abs(hrtfTarget - activeHrtf) < 0.00001f) activeHrtf = hrtfTarget

            var outL = left
            var outR = right
            if (stereo) {
                val mid = (left + right) * 0.5f
                val side = (left - right) * 0.5f
                sideLowState += widthLowAlpha * (side - sideLowState)
                val sideHigh = side - sideLowState
                // Mantiene más centrado el grave y amplía con fuerza los medios/agudos.
                val lowGain = 1f + activeWidth * 0.24f
                val highGain = 1f + activeWidth * 1.42f
                val widenedSide = sideLowState * lowGain + sideHigh * highGain
                outL = mid + widenedSide
                outR = mid - widenedSide
            }

            // HRTF medido. En Audio 8D, el mid de la canción se convierte en una fuente
            // móvil dentro del arco ±60° y se renderiza con los mismos HRIR SADIE II.
            // Se conserva una parte del Side original para no colapsar guitarras/ambientes.
            if (stereo && activeHrtf > 0.0005f) {
                if (useAudio8d) {
                    val mid = (outL + outR) * 0.5f
                    val side = (outL - outR) * 0.5f
                    binaural.processMonoFrame(mid)
                    val sideKeep = 1f - activeHrtf * 0.72f
                    val spatialL = binaural.leftOut + side * sideKeep
                    val spatialR = binaural.rightOut - side * sideKeep
                    outL += (spatialL - outL) * activeHrtf
                    outR += (spatialR - outR) * activeHrtf
                    audio8dPhase += (2.0 * Math.PI * audio8dSweepHz / sampleRate)
                    if (audio8dPhase >= Math.PI * 2.0) audio8dPhase -= Math.PI * 2.0
                } else {
                    binaural.processFrame(outL, outR)
                    val amount = activeHrtf
                    outL += (binaural.leftOut - outL) * amount
                    outR += (binaural.rightOut - outR) * amount
                }
            }

            if (room > 0 || activeWet > 0.0005f) {
                val sendL = outL * 0.88f + outR * 0.12f
                val sendR = outR * 0.88f + outL * 0.12f
                var lateL = 0f
                var lateR = 0f
                for (tap in 0 until 8) {
                    lateL += leftCombs[tap].process(sendL, leftDelaySamples[tap], leftFeedback[tap], dampingAlpha)
                    lateR += rightCombs[tap].process(sendR, rightDelaySamples[tap], rightFeedback[tap], dampingAlpha)
                }
                // Normaliza ocho combs paralelos por sqrt(8) y aplica difusión de cuatro etapas.
                // El retorno wet tiene más nivel que antes, pero la cola es densa y no repite taps.
                lateL *= 0.35355338f
                lateR *= 0.35355338f
                for (stage in leftDiffusion.indices) {
                    val coefficient = when (stage) { 0 -> 0.68f; 1 -> 0.61f; 2 -> 0.54f; else -> 0.47f }
                    lateL = leftDiffusion[stage].process(lateL, coefficient)
                    lateR = rightDiffusion[stage].process(lateR, coefficient)
                }
                val wet = activeWet
                val dryGain = 1f - wet * 0.24f
                val wetGain = wet * 1.28f
                val roomMakeup = 1f + wet * 0.045f
                outL = (outL * dryGain + lateL * wetGain) * roomMakeup
                outR = (outR * dryGain + lateR * wetGain) * roomMakeup
            }

            // Limitación suave solo cerca de 0 dBFS para evitar recorte al sumar la reverberación.
            outL = softLimit(outL)
            outR = softLimit(outR)
            if (isFloat) {
                buffer.putFloat(offset, outL)
                if (stereo) buffer.putFloat(offset + bytesPerSample, outR)
            } else {
                buffer.putShort(offset, (outL * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                if (stereo) buffer.putShort(offset + bytesPerSample, (outR * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            }
            offset += frameBytes
        }

        if (room == 0 && activeWet <= 0.0005f && tailNeedsClear) clearReverbMemory()
    }

    private fun softLimit(value: Float): Float {
        val magnitude = abs(value)
        if (magnitude <= 0.96f) return value
        val limited = 0.96f + 0.04f * (1f - exp(-((magnitude - 0.96f) / 0.04f)))
        return if (value < 0f) -min(limited, 1f) else min(limited, 1f)
    }
}
