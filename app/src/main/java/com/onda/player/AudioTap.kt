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

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.exp
import kotlin.math.abs

/** Espectro real de la señal que está sonando (32 bandas, 0..1). */
object Viz {
    const val BANDS = 32
    /** Doble búfer: el procesador escribe en uno y la interfaz lee el otro; no se crea ningún array por análisis. */
    private val a = FloatArray(BANDS)
    private val b = FloatArray(BANDS)
    @Volatile var bands: FloatArray = a; internal set
    internal fun spare(): FloatArray = if (bands === a) b else a

    /** Cuántas pantallas están mostrando el espectro ahora mismo. Con 0 no se calcula la FFT. */
    @Volatile var watchers = 0
    /** true con la app en segundo plano: aunque quede alguna pantalla suscrita, no se calcula nada. */
    @Volatile var paused = false
    fun watch(on: Boolean) { watchers = (watchers + if (on) 1 else -1).coerceAtLeast(0) }
}

/**
 * Procesador que va dentro de la cadena de audio de ExoPlayer:
 *  - aplica el balance izquierda/derecha a la señal real,
 *  - calcula la FFT del audio que suena para el visualizador,
 *  - aplica el crossover independiente por deck durante el modo Bass Swap del Auto DJ.
 * Acepta PCM 16-bit, Float32 y PCM entero 24/32-bit (expandido a Float32) para Hi-Res.
 * La expansión M/S, la reverberación y el renderer HRTF/Audio 8D se aplican aquí sobre PCM real.
 */
@UnstableApi
class OndaAudioProcessor : BaseAudioProcessor() {
    /** True solo mientras el PCM coincide exactamente con el formato BIT_PERFECT negociado. */
    @Volatile var bitPerfectPassThrough: Boolean = false
    /** El PCM que entrega el decoder debe coincidir con la fuente, no solo el formato de AudioTrack. */
    @Volatile var bitPerfectInputMatches: Boolean = false
        private set
    @Volatile var bitPerfectInputDescription: String = "Esperando formato PCM del decodificador"
        private set
    private var channels = 2
    private var isFloat = false
    /** PCM recibido del decoder antes de expandirlo a Float32 si es 24/32-bit entero. */
    private var sourceEncoding = C.ENCODING_PCM_16BIT
    private var sampleRate = 44_100
    private val stereoEffects = StereoEffectsProcessor()
    private val toneStack = PcmToneStack()
    private val vocalRemover = LiveVocalRemover()
    private val limiter = PeakLimiter()
    private var vocalRemoverEngaged = false
    private var vocalWorkL = FloatArray(0)
    private var vocalWorkR = FloatArray(0)
    // Filtros por deck, independientes entre el ExoPlayer principal y el auxiliar.
    @Volatile private var targetLowPassHz = 0f
    @Volatile private var targetHighPassHz = 0f
    private var activeLowPassHz = 0f
    private var activeHighPassHz = 0f
    private var lowPassState = FloatArray(2)
    private var highPassPreviousInput = FloatArray(2)
    private var highPassPreviousOutput = FloatArray(2)
    private val n = 1024
    private val ring = FloatArray(n)
    private var ri = 0
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / (n - 1))).toFloat() }
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2.0 * PI * it / n).toFloat() }
    private val edges = IntArray(Viz.BANDS + 1).also { e ->
        e[0] = 1
        for (b in 1..Viz.BANDS) e[b] = max(e[b - 1] + 1, (512.0.pow(b / Viz.BANDS.toDouble())).toInt())
        e[Viz.BANDS] = 512
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (inputAudioFormat.channelCount < 1) return AudioProcessor.AudioFormat.NOT_SET
        val highResolutionInteger = enc == C.ENCODING_PCM_24BIT || enc == C.ENCODING_PCM_32BIT
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT && !highResolutionInteger) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sourceEncoding = enc
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        isFloat = enc == C.ENCODING_PCM_FLOAT || highResolutionInteger
        val inputLabel = when (enc) {
            C.ENCODING_PCM_24BIT -> "PCM 24-bit packed"
            C.ENCODING_PCM_32BIT -> "PCM 32-bit"
            C.ENCODING_PCM_FLOAT -> "PCM Float32"
            C.ENCODING_PCM_16BIT -> "PCM 16-bit"
            else -> "PCM encoding $enc"
        }
        bitPerfectInputDescription = "$inputLabel · ${inputAudioFormat.sampleRate} Hz · ${inputAudioFormat.channelCount} ch"
        bitPerfectInputMatches = bitPerfectPassThrough &&
            inputAudioFormat.sampleRate == AudioRuntimeInfo.bitPerfectExpectedSampleRate &&
            inputAudioFormat.channelCount == AudioRuntimeInfo.bitPerfectExpectedChannels &&
            enc == AudioRuntimeInfo.bitPerfectExpectedEncoding
        if (bitPerfectPassThrough && !bitPerfectInputMatches) {
            // El decoder no entregó el PCM original solicitado. No afirmar Bit-perfect:
            // volvemos a la ruta Hi-Res procesada, sin fingir que el formato coincide.
            bitPerfectPassThrough = false
            AudioRuntimeInfo.bitPerfectInputMismatch = bitPerfectInputDescription
        }
        lowPassState = FloatArray(channels)
        highPassPreviousInput = FloatArray(channels)
        highPassPreviousOutput = FloatArray(channels)
        AudioRuntimeInfo.update(
            sampleRate,
            channels,
            when {
                bitPerfectPassThrough -> "$inputLabel · paso directo"
                highResolutionInteger -> "$inputLabel → Float32 para DSP"
                else -> inputLabel
            }
        )
        // Bit-perfect conserva el formato entero que entregó el decoder. No se expande
        // a float, no se aplica EQ/balance/ganancia y no se altera ni una muestra.
        if (bitPerfectPassThrough) return inputAudioFormat
        stereoEffects.configure(sampleRate)
        vocalRemover.configure(sampleRate)
        limiter.configure(sampleRate, channels)
        // En la ruta DSP de Hi-Res se expande PCM24/PCM32 a Float32 sin truncar a 16-bit.
        return if (highResolutionInteger) {
            AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_FLOAT)
        } else inputAudioFormat
    }

    internal fun resetBitPerfectInputCheck() {
        bitPerfectInputMatches = false
        bitPerfectInputDescription = "Esperando formato PCM del decodificador"
    }

    /** Ajusta el crossover de este deck sin tocar el motor ni los efectos globales del teléfono. */
    fun setMixFilter(lowPassHz: Float = 0f, highPassHz: Float = 0f) {
        targetLowPassHz = lowPassHz.takeIf { it.isFinite() && it > 0f }?.coerceIn(20f, 20_000f) ?: 0f
        targetHighPassHz = highPassHz.takeIf { it.isFinite() && it > 0f }?.coerceIn(20f, 2_000f) ?: 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        // La ruta bit-perfect no toca muestras, ganancia, análisis, EQ, Bass Boost,
        // balance, HRTF, reverberación ni fade. El sink conserva el PCM entero
        // original (16/24/32-bit) y su frecuencia; no se hace conversión a Float32.
        if (bitPerfectPassThrough) {
            val out = replaceOutputBuffer(size)
            out.order(ByteOrder.LITTLE_ENDIAN)
            out.put(inputBuffer)
            out.flip()
            return
        }
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val highResolutionInteger = sourceEncoding == C.ENCODING_PCM_24BIT || sourceEncoding == C.ENCODING_PCM_32BIT
        val sourceBytes = if (sourceEncoding == C.ENCODING_PCM_24BIT) 3 else 4
        val frameBytes = if (highResolutionInteger) sourceBytes * channels else if (isFloat) 4 * channels else 2 * channels
        val completeInputBytes = (size / frameBytes) * frameBytes
        val outputCapacity = if (highResolutionInteger) (completeInputBytes / sourceBytes) * 4 else size
        val out = replaceOutputBuffer(outputCapacity)
        out.order(ByteOrder.LITTLE_ENDIAN)
        // El flujo Hi-Res entero de 24/32-bit se expande a Float32. El resto sigue por el camino original.
        val written = if (highResolutionInteger) {
            Pcm.highResolutionToFloat(
                inputBuffer, out, size, channels,
                isPacked24 = sourceEncoding == C.ENCODING_PCM_24BIT,
                balance = Fx.balanceRaw,
                outputGain = SleepTimer.audioGain.coerceIn(0f, 1f),
            ) { push(it) }
        } else {
            Pcm.process(inputBuffer, out, size, channels, isFloat, Fx.balanceRaw, SleepTimer.audioGain.coerceIn(0f, 1f)) { push(it) }
        }
        if (written > 0) {
            applyVocalRemoval(out, written)
            toneStack.process(out, written, channels, isFloat, sampleRate, Fx.softwareFxConfig)
            applyMixFilter(out, written)
            stereoEffects.process(
                out, written, channels, isFloat,
                Fx.stereoWidthRaw, Fx.reverbPresetRaw, Fx.reverbIntensityRaw,
                Fx.hrtfIntensityRaw, Fx.hrtfWidthDegreesRaw,
                Fx.audio8dEnabledRaw, Fx.audio8dIntensityRaw,
            )
            // El limitador va justo antes del fundido: es lo último que toca la señal, así nada de lo que
            // hicieron el EQ, los graves o la reverberación puede pasarse del techo y distorsionar.
            limiter.ceilingDb = Fx.limiterCeilingRaw
            limiter.enabled = Fx.limiterOnRaw
            limiter.processPcm(out, written, isFloat)
            // El fundido va al FINAL de la cadena: EQ, graves y reverberación tampoco pueden
            // volver a levantar la señal mientras el usuario pausa.
            applyPauseFade(out, written)
        }
        out.flip()
    }

    /**
     * Quita la voz del PCM ya convertido, antes de EQ, graves, estereo y reverberacion, y antes del ajuste de velocidad de
     * ExoPlayer: asi el cambio de velocidad actua sobre el resultado y lo sigue solo. Solo estereo; con la voz apagada (0)
     * no cuesta nada y no cambia ni una muestra.
     */
    private fun applyVocalRemoval(buffer: ByteBuffer, bytes: Int) {
        val amount = Fx.vocalRemoveRaw
        vocalRemover.amount = amount
        if (channels != 2) return
        // Mientras nunca se haya activado en esta pista no se toca nada (ni retraso ni CPU). Una vez activado, se sigue
        // pasando por el retraso fijo aunque la voz vuelva a 0: asi encender y apagar no cambia la sincronia ni mete saltos.
        if (amount > 0f) vocalRemoverEngaged = true
        if (!vocalRemoverEngaged) return
        val sampleBytes = if (isFloat) 4 else 2
        val frames = bytes / (sampleBytes * 2)
        if (frames <= 0) return
        if (vocalWorkL.size < frames) { vocalWorkL = FloatArray(frames); vocalWorkR = FloatArray(frames) }
        for (i in 0 until frames) {
            val at = i * sampleBytes * 2
            if (isFloat) {
                vocalWorkL[i] = buffer.getFloat(at).let { if (it.isFinite()) it else 0f }
                vocalWorkR[i] = buffer.getFloat(at + 4).let { if (it.isFinite()) it else 0f }
            } else {
                vocalWorkL[i] = buffer.getShort(at) / 32768f
                vocalWorkR[i] = buffer.getShort(at + 2) / 32768f
            }
        }
        vocalRemover.process(vocalWorkL, vocalWorkR, frames)
        for (i in 0 until frames) {
            val at = i * sampleBytes * 2
            if (isFloat) {
                buffer.putFloat(at, vocalWorkL[i]); buffer.putFloat(at + 4, vocalWorkR[i])
            } else {
                buffer.putShort(at, (vocalWorkL[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                buffer.putShort(at + 2, (vocalWorkR[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
    }

    /**
     * Fin de la pista: si el quitavoz estuvo activo, aun retiene [LiveVocalRemover.LATENCY_FRAMES] muestras. Sin esto se
     * perderian los ultimos 46 ms de cada cancion. Se entregan como una ultima salida, en el mismo formato de entrada.
     */
    override fun onQueueEndOfStream() {
        if (!vocalRemoverEngaged || channels != 2) return
        val n = LiveVocalRemover.LATENCY_FRAMES
        if (vocalWorkL.size < n) { vocalWorkL = FloatArray(n); vocalWorkR = FloatArray(n) }
        vocalRemover.amount = Fx.vocalRemoveRaw
        val frames = vocalRemover.drain(vocalWorkL, vocalWorkR)
        val sampleBytes = if (isFloat) 4 else 2
        val out = replaceOutputBuffer(frames * sampleBytes * 2)
        out.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            if (isFloat) { out.putFloat(vocalWorkL[i]); out.putFloat(vocalWorkR[i]) }
            else {
                out.putShort((vocalWorkL[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort((vocalWorkR[i] * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        out.flip()
    }

    override fun onFlush() { vocalRemover.reset(); limiter.reset() }
    override fun onReset() { vocalRemover.reset(); vocalRemoverEngaged = false; limiter.reset() }

    private fun applyPauseFade(buffer: ByteBuffer, bytes: Int) {
        val gain = PlaybackAudioFade.gain.coerceIn(0f, 1f)
        if (gain >= 0.9999f) return
        val sampleBytes = if (isFloat) 4 else 2
        val samples = bytes / sampleBytes
        for (i in 0 until samples) {
            val offset = i * sampleBytes
            if (isFloat) {
                val sample = buffer.getFloat(offset)
                buffer.putFloat(offset, (if (sample.isFinite()) sample else 0f) * gain)
            } else {
                val sample = buffer.getShort(offset).toInt()
                buffer.putShort(offset, (sample * gain).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
    }

    /** Filtros pasa-bajos/pasa-altos de primer orden con estado por canal y parámetros suavizados. */
    private fun applyMixFilter(buffer: ByteBuffer, bytes: Int) {
        val targetLow = targetLowPassHz
        val targetHigh = targetHighPassHz
        activeLowPassHz += (targetLow - activeLowPassHz) * 0.28f
        activeHighPassHz += (targetHigh - activeHighPassHz) * 0.28f
        if (abs(targetLow - activeLowPassHz) < 0.5f) activeLowPassHz = targetLow
        if (abs(targetHigh - activeHighPassHz) < 0.5f) activeHighPassHz = targetHigh

        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0 || bytes < frameBytes) return
        val lowEnabled = activeLowPassHz >= 20f
        val highEnabled = activeHighPassHz >= 20f
        if (!lowEnabled && !highEnabled) return

        val lowAlpha = if (lowEnabled)
            (1.0 - exp(-2.0 * Math.PI * activeLowPassHz / sampleRate)).toFloat().coerceIn(0f, 1f)
        else 1f
        val highAlpha = if (highEnabled)
            exp(-2.0 * Math.PI * activeHighPassHz / sampleRate).toFloat().coerceIn(0f, 1f)
        else 0f

        var frame = 0
        while (frame + frameBytes <= bytes) {
            for (channel in 0 until channels) {
                val offset = frame + channel * bytesPerSample
                val input = if (isFloat) {
                    buffer.getFloat(offset).let { if (it.isFinite()) it else 0f }
                } else buffer.getShort(offset).toFloat() / 32768f

                var value = input
                if (lowEnabled) {
                    val low = lowPassState[channel] + lowAlpha * (value - lowPassState[channel])
                    lowPassState[channel] = low
                    value = low
                } else {
                    lowPassState[channel] = value
                }
                if (highEnabled) {
                    val high = highAlpha * (highPassPreviousOutput[channel] + value - highPassPreviousInput[channel])
                    highPassPreviousInput[channel] = value
                    highPassPreviousOutput[channel] = high
                    value = high
                } else {
                    highPassPreviousInput[channel] = value
                    highPassPreviousOutput[channel] = 0f
                }

                if (isFloat) {
                    buffer.putFloat(offset, value)
                } else {
                    buffer.putShort(offset, (value * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
            frame += frameBytes
        }
    }

    private fun push(v: Float) {
        // Sin nadie mirando (o con la app en segundo plano) no se toca el búfer: es trabajo por muestra en el hilo de audio.
        if (Viz.paused || Viz.watchers <= 0) { if (ri != 0) ri = 0; return }
        ring[ri++] = v / 32768f
        if (ri == n) { ri = 0; if (Viz.watchers > 0) analyze() }
    }

    private fun analyze() {
        for (k in 0 until n) { re[k] = ring[k] * win[k]; im[k] = 0f }
        fft()
        val old = Viz.bands
        val nb = Viz.spare()
        for (b in 0 until Viz.BANDS) {
            var m = 0f
            for (k in edges[b] until edges[b + 1]) m = max(m, sqrt(re[k] * re[k] + im[k] * im[k]) / (n / 2f))
            val db = 20f * log10(m + 1e-6f)
            val v = ((db + 66f) / 66f).coerceIn(0f, 1f)
            nb[b] = max(v, old[b] * 0.82f)
        }
        Viz.bands = nb
    }

    private fun fft() {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]
                    val wi = -sinT[k * step]
                    val a = i + k
                    val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
    }
}
