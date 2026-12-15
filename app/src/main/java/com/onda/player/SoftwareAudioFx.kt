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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal const val EQ_BAND_COUNT = 10

/** Migra perfiles/preajustes antiguos a diez bandas exactas, sin índices inválidos. */
internal fun normalizeEqBandLevels(values: List<Int>?, minDb: Int = -1500, maxDb: Int = 1500): List<Int> =
    List(EQ_BAND_COUNT) { index -> values?.getOrNull(index)?.coerceIn(minDb, maxDb) ?: 0 }

/** Configuración inmutable publicada por Fx y consumida sin bloqueos por cada deck de Media3. */
internal data class SoftwareAudioFxConfig(
    val generation: Int,
    val enabled: Boolean,
    val bandGainsDb: FloatArray,
    val bassBoostDb: Float,
    /** Frecuencia donde el realce de graves llega a la mitad de su ganancia. */
    val bassCutoffHz: Float = BASS_CUTOFF_DEFAULT_HZ,
) {
    companion object {
        val OFF = SoftwareAudioFxConfig(0, false, FloatArray(EQ_BAND_COUNT), 0f)
        const val BASS_CUTOFF_MIN_HZ = 60f
        const val BASS_CUTOFF_MAX_HZ = 200f
        const val BASS_CUTOFF_DEFAULT_HZ = 130f
    }
}

/**
 * EQ paramétrico de 10 bandas + estante de graves. Corre en PCM dentro del AudioProcessor,
 * no crea efectos de audio del fabricante y mantiene estado independiente por canal/deck.
 */
internal class PcmToneStack {
    private data class Coeff(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float)
    private class State(var z1: Float = 0f, var z2: Float = 0f) {
        fun run(x: Float, c: Coeff): Float {
            val y = c.b0 * x + z1
            z1 = c.b1 * x - c.a1 * y + z2
            z2 = c.b2 * x - c.a2 * y
            return if (y.isFinite()) y else 0f
        }
    }

    private var generation = Int.MIN_VALUE
    private var rate = 0
    private var channelCount = 0
    private var filters: Array<Array<Coeff>> = emptyArray()
    private var states: Array<Array<State>> = emptyArray()
    private var bassCoeff = Coeff(1f, 0f, 0f, 0f, 0f)
    private var bassStates = emptyArray<State>()
    private var headroom = 1f
    private var active = false

    fun process(
        buffer: ByteBuffer,
        bytes: Int,
        channels: Int,
        isFloat: Boolean,
        sampleRate: Int,
        config: SoftwareAudioFxConfig,
    ) {
        if (bytes <= 0 || channels <= 0) return
        if (generation != config.generation || rate != sampleRate || channelCount != channels) {
            configure(sampleRate, channels, config)
        }
        if (!active) return
        val sampleBytes = if (isFloat) 4 else 2
        val frameBytes = sampleBytes * channels
        val whole = bytes / frameBytes * frameBytes
        if (whole <= 0) return

        var offset = 0
        while (offset < whole) {
            for (ch in 0 until channels) {
                val at = offset + ch * sampleBytes
                val raw = if (isFloat) buffer.getFloat(at).let { if (it.isFinite()) it else 0f }
                    else buffer.getShort(at).toFloat() / 32768f
                var value = raw * headroom
                if (bassCoeff != IDENTITY) value = bassStates[ch].run(value, bassCoeff)
                val chFilters = filters[ch]
                val chStates = states[ch]
                for (band in chFilters.indices) value = chStates[band].run(value, chFilters[band])
                value = softLimit(value)
                if (isFloat) buffer.putFloat(at, value)
                else buffer.putShort(at, (value * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            }
            offset += frameBytes
        }
    }

    private fun configure(sampleRate: Int, channels: Int, config: SoftwareAudioFxConfig) {
        this.rate = sampleRate.coerceAtLeast(8_000)
        this.channelCount = channels
        this.generation = config.generation
        val nyquist = this.rate * 0.49f
        val gains = if (config.enabled) config.bandGainsDb else FloatArray(EQ_BAND_COUNT)
        val freqs = BAND_FREQUENCIES
        val coeffs = ArrayList<Coeff>(freqs.size)
        for (i in freqs.indices) {
            val f = freqs[i].toFloat().coerceAtMost(nyquist)
            val g = gains.getOrElse(i) { 0f }.coerceIn(-15f, 15f)
            coeffs += if (g == 0f || f >= nyquist) IDENTITY else peaking(this.rate, f, 1.0f, g)
        }
        filters = Array(channels) { coeffs.toTypedArray() }
        states = Array(channels) { Array(coeffs.size) { State() } }
        val bassDb = config.bassBoostDb.coerceIn(0f, 10f)
        bassCoeff = if (bassDb > 0.01f) lowShelf(this.rate, config.bassCutoffHz.takeIf { it.isFinite() }.let { it ?: SoftwareAudioFxConfig.BASS_CUTOFF_DEFAULT_HZ }.coerceIn(SoftwareAudioFxConfig.BASS_CUTOFF_MIN_HZ, SoftwareAudioFxConfig.BASS_CUTOFF_MAX_HZ).coerceAtMost(nyquist), bassDb) else IDENTITY
        bassStates = Array(channels) { State() }
        val maxEq = if (config.enabled) gains.maxOrNull()?.coerceAtLeast(0f) ?: 0f else 0f
        val requestedHeadroomDb = (maxEq * 0.22f + bassDb * 0.10f)
        headroom = 10.0.pow((-requestedHeadroomDb.coerceAtMost(5.5f) / 20f).toDouble()).toFloat()
        active = config.enabled || bassDb > 0.01f
    }

    private fun peaking(rate: Int, frequency: Float, q: Float, gainDb: Float): Coeff {
        val a = 10.0.pow((gainDb / 40.0).toDouble()).toFloat()
        val w = (2.0 * PI * frequency / rate).toFloat()
        val c = cos(w)
        val alpha = sin(w) / (2f * q)
        val a0 = 1f + alpha / a
        return Coeff(
            (1f + alpha * a) / a0,
            (-2f * c) / a0,
            (1f - alpha * a) / a0,
            (-2f * c) / a0,
            (1f - alpha / a) / a0,
        )
    }

    private fun lowShelf(rate: Int, frequency: Float, gainDb: Float): Coeff {
        val a = 10.0.pow((gainDb / 40.0).toDouble()).toFloat()
        val w = (2.0 * PI * frequency / rate).toFloat()
        val c = cos(w)
        val s = sin(w)
        val slope = 0.75f
        val alpha = s / 2f * sqrt((a + 1f / a) * (1f / slope - 1f) + 2f)
        val beta = 2f * sqrt(a) * alpha
        val b0 = a * ((a + 1f) - (a - 1f) * c + beta)
        val b1 = 2f * a * ((a - 1f) - (a + 1f) * c)
        val b2 = a * ((a + 1f) - (a - 1f) * c - beta)
        val a0 = (a + 1f) + (a - 1f) * c + beta
        val a1 = -2f * ((a - 1f) + (a + 1f) * c)
        val a2 = (a + 1f) + (a - 1f) * c - beta
        return Coeff(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun softLimit(x: Float): Float {
        val a = abs(x)
        if (a <= 0.94f) return x
        val limited = 0.94f + 0.06f * kotlin.math.tanh(((a - 0.94f) / 0.06f).toDouble()).toFloat()
        return if (x < 0f) -limited else limited
    }

    companion object {
        val BAND_FREQUENCIES = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
        private val IDENTITY = Coeff(1f, 0f, 0f, 0f, 0f)
    }
}

/** Datos reales recibidos en la cadena PCM de RMusic, para el inspector de audio. */
object AudioRuntimeInfo {
    @Volatile var decodedSampleRate: Int = 0; internal set
    @Volatile var channelCount: Int = 0; internal set
    @Volatile var pcmEncoding: String = "Desconocido"; internal set
    @Volatile var dspSampleRate: Int = 0; internal set
    @Volatile var decoderName: String = "Media3 / esperando decodificador"; internal set
    @Volatile var outputSampleRate: Int = 0; internal set
    @Volatile var outputChannels: Int = 0; internal set
    @Volatile var outputEncoding: String = "No disponible"; internal set
    @Volatile var outputBufferBytes: Int = 0; internal set
    @Volatile var outputBufferMs: Float = 0f; internal set
    @Volatile var outputOffload: Boolean = false; internal set
    @Volatile var qualityRoute: String = "Calidad automática · esperando pista"; internal set
    @Volatile var bitPerfectActive: Boolean = false; internal set
    @Volatile var bitPerfectExpectedSampleRate: Int = 0; internal set
    @Volatile var bitPerfectExpectedChannels: Int = 0; internal set
    @Volatile var bitPerfectExpectedEncoding: Int = 0; internal set
    @Volatile var bitPerfectVerified: Boolean = false; internal set
    @Volatile var bitPerfectInputMismatch: String = ""; internal set

    internal fun update(sampleRate: Int, channels: Int, encoding: String) {
        decodedSampleRate = sampleRate
        channelCount = channels
        pcmEncoding = encoding
        dspSampleRate = sampleRate
    }

    internal fun updateOutput(sampleRate: Int, channels: Int, encoding: String, bufferBytes: Int, bytesPerSample: Int, offload: Boolean) {
        outputSampleRate = sampleRate
        outputChannels = channels
        outputEncoding = encoding
        outputBufferBytes = bufferBytes
        outputOffload = offload
        outputBufferMs = if (sampleRate > 0 && channels > 0 && bytesPerSample > 0 && bufferBytes > 0)
            bufferBytes * 1000f / (sampleRate * channels * bytesPerSample) else 0f
    }
}

/** Ganancia de fundido de pausa aplicada en muestras PCM, independiente del volumen del sistema. */
object PlaybackAudioFade {
    @Volatile var gain: Float = 1f
        internal set
}
