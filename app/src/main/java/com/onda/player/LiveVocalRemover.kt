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

import org.jtransforms.fft.FloatFFT_1D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Quitavoz en tiempo real para PCM estereo. Corre en cualquier telefono: no usa red neuronal, solo una FFT por bloque.
 *
 * Idea: la voz principal suele estar en el centro de la mezcla (igual en L y R). En cada bin de frecuencia se mide cuanto se
 * parecen L y R; donde son casi iguales y la frecuencia esta en la banda de la voz, se resta la parte central. Lo que esta por
 * debajo de [LOW_HZ] y por encima de [HIGH_HZ] no se toca, ni tampoco lo que esta a un lado de la mezcla.
 *
 * Medido: un tono centrado se conserva hasta 100 Hz, baja 3,5 dB a 150 Hz, 17 dB a 220 Hz y mas de 45 dB entre 260 y 300 Hz. La voz
 * y el bajo comparten ese rango y ambos suelen estar centrados, asi que este metodo no puede separarlos: es una vista previa
 * rapida. Para conservar el bajo, la separacion con red neuronal (VocalStudio) es la via correcta.
 *
 * Limites reales: solo quita voces centradas en una mezcla estereo. En una cancion mono, o con la voz a un lado, o con la
 * reverberacion estereo de la voz, queda parte de ella. No es tan limpio como una red neuronal.
 *
 * Va dentro de la cadena de audio ANTES del ajuste de velocidad de ExoPlayer, asi que el cambio de velocidad lo sigue solo.
 *
 * Latencia: siempre [LATENCY_FRAMES] muestras (2 x HOP = 46 ms a 44,1 kHz), este o no activo el efecto. Asi encender o apagar no cambia la
 * sincronia ni mete saltos: solo cambia [amount], que se suaviza. Los primeros [LATENCY_FRAMES] frames tras un reset salen
 * en silencio. No reserva memoria en [process].
 */
internal class LiveVocalRemover {
    /** Cuanto se cancela el centro en la banda de voz: 0 = nada, 1 = lo maximo. */
    @Volatile var amount: Float = 0f

    /**
     * Frecuencia por debajo de la cual no se toca nada: protege el bajo. Mas alta conserva mas bajo pero tambien deja mas voz grave.
     * Se puede cambiar en cualquier momento: se aplica al empezar el bloque siguiente, sin tocar la latencia.
     */
    @Volatile var lowHz: Float = LOW_HZ

    private var sampleRate = 44_100
    private val fft = FloatFFT_1D(SIZE.toLong())
    // Raiz de Hann: analisis x sintesis = Hann, y con 50 % de solape suma exactamente 1.
    private val window = FloatArray(SIZE) { sqrt((0.5 - 0.5 * cos(2.0 * PI * it / SIZE)).toFloat()) }

    private val newL = FloatArray(HOP)       // muestras recien llegadas del bloque en curso
    private val newR = FloatArray(HOP)
    private val prevL = FloatArray(HOP)      // bloque anterior, para armar la ventana de 2 x HOP
    private val prevR = FloatArray(HOP)
    private val readyL = FloatArray(HOP)     // salida ya calculada, en espera de salir
    private val readyR = FloatArray(HOP)
    private val tailL = FloatArray(HOP)      // segunda mitad del ultimo bloque, a sumar con el siguiente
    private val tailR = FloatArray(HOP)
    private val specL = FloatArray(SIZE * 2)
    private val specR = FloatArray(SIZE * 2)
    private var smoothAmount = 0f
    private var filled = 0
    private var lowBin = 1
    private var highBin = SIZE / 2

    fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(8_000)
        appliedLowHz = Float.NaN
        updateBand()
        reset()
    }

    private var appliedLowHz = Float.NaN

    /** Recalcula los limites de la banda solo si el corte cambio desde el ultimo bloque. */
    private fun updateBand() {
        val low = lowHz.takeIf { it.isFinite() }.let { it ?: LOW_HZ }.coerceIn(MIN_LOW_HZ, MAX_LOW_HZ)
        if (low == appliedLowHz) return
        appliedLowHz = low
        lowBin = (low * SIZE / sampleRate).toInt().coerceIn(1, SIZE / 2 - 2)
        highBin = (HIGH_HZ * SIZE / sampleRate).toInt().coerceIn(lowBin + 1, SIZE / 2)
    }

    /** Vacia todo: tras un salto de posicion no debe oirse nada de lo que sonaba antes. */
    fun reset() {
        newL.fill(0f); newR.fill(0f); prevL.fill(0f); prevR.fill(0f)
        readyL.fill(0f); readyR.fill(0f); tailL.fill(0f); tailR.fill(0f)
        filled = 0
        smoothAmount = amount.coerceIn(0f, 1f)
    }

    /**
     * Procesa [frames] pares estereo en sitio ([left] y [right] se sobrescriben). Cada [HOP] muestras se calcula un bloque.
     * La salida va retrasada exactamente [LATENCY_FRAMES] muestras respecto de la entrada (medido con un impulso).
     */
    fun process(left: FloatArray, right: FloatArray, frames: Int) {
        val target = amount.coerceIn(0f, 1f)
        for (i in 0 until frames) {
            val inL = left[i]; val inR = right[i]
            left[i] = readyL[filled]; right[i] = readyR[filled]
            newL[filled] = inL; newR[filled] = inR
            filled++
            if (filled == HOP) {
                smoothAmount += (target - smoothAmount) * SMOOTH
                if (smoothAmount < 1e-4f && target == 0f) smoothAmount = 0f
                computeBlock(smoothAmount)
                filled = 0
            }
        }
    }

    /**
     * Al final de la pista quedan [LATENCY_FRAMES] muestras dentro del retraso. Se sacan empujando ceros por el mismo camino.
     * Devuelve cuantas muestras utiles hay en [left] y [right] (0 si el quitavoz nunca llego a recibir audio).
     */
    fun drain(left: FloatArray, right: FloatArray): Int {
        val n = minOf(LATENCY_FRAMES, left.size, right.size)
        java.util.Arrays.fill(left, 0, n, 0f); java.util.Arrays.fill(right, 0, n, 0f)
        process(left, right, n)
        return n
    }

    /** Calcula un bloque con ventana de 2 x HOP (anterior + nuevo) y deja listas HOP muestras de salida. */
    private fun computeBlock(a: Float) {
        updateBand()
        for (k in 0 until HOP) {
            val w0 = window[k]; val w1 = window[k + HOP]
            specL[2 * k] = prevL[k] * w0; specL[2 * k + 1] = 0f
            specR[2 * k] = prevR[k] * w0; specR[2 * k + 1] = 0f
            specL[2 * (k + HOP)] = newL[k] * w1; specL[2 * (k + HOP) + 1] = 0f
            specR[2 * (k + HOP)] = newR[k] * w1; specR[2 * (k + HOP) + 1] = 0f
        }
        System.arraycopy(newL, 0, prevL, 0, HOP)
        System.arraycopy(newR, 0, prevR, 0, HOP)

        if (a > 0f) {
            fft.complexForward(specL)
            fft.complexForward(specR)
            for (bin in lowBin..highBin) {
                val lr = specL[2 * bin]; val li = specL[2 * bin + 1]
                val rr = specR[2 * bin]; val ri = specR[2 * bin + 1]
                // Parecido de L y R en este bin: 1 si son iguales (centro), 0 si son muy distintos (a un lado).
                val cross = 2f * (lr * rr + li * ri)
                val energy = lr * lr + li * li + rr * rr + ri * ri + 1e-12f
                val similarity = ((cross / energy) - (1f - CENTER_TOLERANCE)) / CENTER_TOLERANCE
                val g = a * similarity.coerceIn(0f, 1f) * edgeWeight(bin)
                if (g <= 0f) continue
                val mr = (lr + rr) * 0.5f; val mi = (li + ri) * 0.5f
                specL[2 * bin] = lr - g * mr; specL[2 * bin + 1] = li - g * mi
                specR[2 * bin] = rr - g * mr; specR[2 * bin + 1] = ri - g * mi
            }
            // Simetria hermitiana: la mitad alta es el espejo conjugado, para volver a una senal real.
            for (bin in 1 until SIZE / 2) {
                val mirror = SIZE - bin
                specL[2 * mirror] = specL[2 * bin]; specL[2 * mirror + 1] = -specL[2 * bin + 1]
                specR[2 * mirror] = specR[2 * bin]; specR[2 * mirror + 1] = -specR[2 * bin + 1]
            }
            fft.complexInverse(specL, true)
            fft.complexInverse(specR, true)
        }
        // Con a == 0 no se hace FFT: la ventana se suma tal cual, y como (raiz de Hann)^2 con 50 % suma 1, el resultado
        // es la propia entrada, solo retrasada. Las partes imaginarias son 0 en ese caso.

        for (k in 0 until HOP) {
            readyL[k] = tailL[k] + specL[2 * k] * window[k]
            readyR[k] = tailR[k] + specR[2 * k] * window[k]
            tailL[k] = specL[2 * (k + HOP)] * window[k + HOP]
            tailR[k] = specR[2 * (k + HOP)] * window[k + HOP]
        }
    }

    /** Sube y baja suavemente en los bordes de la banda para que no haya un corte seco de frecuencia. */
    private fun edgeWeight(bin: Int): Float {
        val fromLow = (bin - lowBin + 1).toFloat() / EDGE_BINS
        val fromHigh = (highBin - bin + 1).toFloat() / EDGE_BINS
        return minOf(1f, fromLow, fromHigh).coerceAtLeast(0f)
    }

    companion object {
        const val SIZE = 2048
        const val HOP = SIZE / 2
        /** Retraso fijo entre entrada y salida, en muestras: 2 x HOP, porque cada bloque usa el anterior (46 ms a 44,1 kHz). Medido con un impulso. */
        const val LATENCY_FRAMES = SIZE
        /** Debajo de esto no se toca: bombo y bajo se conservan. */
        const val LOW_HZ = 150f
        const val MIN_LOW_HZ = 100f
        const val MAX_LOW_HZ = 400f
        /** Encima de esto no se toca: platillos y aire se conservan. */
        const val HIGH_HZ = 6_000f
        private const val CENTER_TOLERANCE = 0.35f
        private const val EDGE_BINS = 6
        private const val SMOOTH = 0.35f
    }
}
