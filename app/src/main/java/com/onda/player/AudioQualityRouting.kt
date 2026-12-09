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
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import java.util.concurrent.ConcurrentHashMap

/** Selección automática y conservadora de la ruta de calidad por pista. */
internal data class AudioQualityDecision(
    val bitPerfect: Boolean,
    val label: String,
    val expectedSampleRate: Int = 0,
    val expectedChannels: Int = 0,
    val expectedEncoding: Int = 0,
    val preferredDevice: AudioDeviceInfo? = null,
)

/**
 * Bit-perfect solo se solicita cuando un DAC USB anuncia explícitamente el modo
 * MIXER_BEHAVIOR_BIT_PERFECT para el MISMO PCM, frecuencia y número de canales de
 * la pista. No se convierte a Float32 ni se cambia la profundidad para conseguirlo.
 *
 * Los archivos normales con pérdida (AAC/MP3/Opus) siguen por la ruta PCM común de
 * Media3 con DSP de RMusic. Los Hi-Res sin DAC compatible siguen en PCM de alta
 * resolución, sin sobremuestreo forzado y con DSP disponible.
 */
internal object AudioQualityRouting {
    private val tracks = ConcurrentHashMap<Long, Track>()
    @Volatile private var preferredDevice: AudioDeviceInfo? = null

    private val platformAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }

    fun registerTrack(track: Track) {
        tracks[track.id] = track
    }

    fun trackFor(id: Long): Track? = tracks[id]

    /** Consulta previa sin cambiar el formato que está sonando ahora. */
    fun canRequestBitPerfect(context: Context, spec: TrackAudioSpec): Boolean {
        if (!spec.lossless || spec.sampleRate <= 0 || spec.channels <= 0 || Build.VERSION.SDK_INT < 34) return false
        val encoding = sourcePcmEncoding(spec)
        if (encoding == C.ENCODING_INVALID) return false
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val devices = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        return devices.asSequence()
            .filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
            .any { device ->
                runCatching { manager.getSupportedMixerAttributes(device) }.getOrDefault(emptyList()).any { mixer ->
                    mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                        mixer.format.encoding == encoding && mixer.format.sampleRate == spec.sampleRate &&
                        mixer.format.channelCount == spec.channels
                }
            }
    }

    fun configure(context: Context, spec: TrackAudioSpec): AudioQualityDecision {
        clearPrevious(context)
        if (!spec.lossless) {
            val codec = spec.codec.ifBlank { "Audio" }
            return AudioQualityDecision(
                false,
                "Calidad estándar · $codec decodificado por Media3 · PCM normal sin sobremuestreo forzado"
            )
        }
        val expectedEncoding = sourcePcmEncoding(spec)
        if (spec.sampleRate <= 0 || spec.channels <= 0 || expectedEncoding == C.ENCODING_INVALID) {
            return AudioQualityDecision(
                false,
                "Hi-Res / Lossless · PCM de alta resolución · formato de origen no confirmado"
            )
        }
        if (Build.VERSION.SDK_INT < 34) {
            return AudioQualityDecision(
                false,
                "Hi-Res / Lossless · PCM de alta resolución · Bit-perfect USB requiere Android 14+"
            )
        }
        return runCatching { requestUsbBitPerfect(context, spec, expectedEncoding) }
            .getOrElse {
                AudioQualityDecision(false, "Hi-Res / Lossless · PCM de alta calidad · Android/HAL no aceptó Bit-perfect")
            }
    }

    /** Usa las mismas constantes PCM de Media3/AudioFormat (16, 21, 22 y 4). */
    private fun sourcePcmEncoding(spec: TrackAudioSpec): Int {
        val declared = spec.sourceEncoding
        if (declared == C.ENCODING_PCM_16BIT || declared == C.ENCODING_PCM_24BIT ||
            declared == C.ENCODING_PCM_32BIT || declared == C.ENCODING_PCM_FLOAT) return declared
        return when (spec.sourceBits) {
            16 -> C.ENCODING_PCM_16BIT
            24 -> C.ENCODING_PCM_24BIT
            32 -> C.ENCODING_PCM_32BIT
            else -> C.ENCODING_INVALID
        }
    }

    fun clear(context: Context) = clearPrevious(context)

    private fun clearPrevious(context: Context) {
        if (Build.VERSION.SDK_INT < 34) return
        val old = preferredDevice ?: return
        runCatching {
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            manager.clearPreferredMixerAttributes(platformAttributes, old)
        }
        preferredDevice = null
    }

    @RequiresApi(34)
    private fun requestUsbBitPerfect(
        context: Context,
        spec: TrackAudioSpec,
        expectedEncoding: Int,
    ): AudioQualityDecision {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AudioQualityDecision(false, "Hi-Res / Lossless · AudioManager no disponible")
        val usbDevices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (usbDevices.isEmpty()) {
            return AudioQualityDecision(false, "Hi-Res / Lossless · PCM de alta resolución · conecta un DAC USB compatible para Bit-perfect")
        }

        for (device in usbDevices) {
            val supported = runCatching { manager.getSupportedMixerAttributes(device) }.getOrDefault(emptyList())
            val exact = supported.firstOrNull { mixer ->
                val format = mixer.format
                mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    format.encoding == expectedEncoding &&
                    format.sampleRate == spec.sampleRate &&
                    format.channelCount == spec.channels
            } ?: continue

            val accepted = runCatching {
                manager.setPreferredMixerAttributes(platformAttributes, device, exact)
            }.getOrDefault(false)
            if (!accepted) continue

            val readBack = runCatching { manager.getPreferredMixerAttributes(platformAttributes, device) }.getOrNull()
            val readBackFormat = readBack?.format
            val confirmed = readBack?.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                readBackFormat?.encoding == expectedEncoding &&
                readBackFormat.sampleRate == spec.sampleRate &&
                readBackFormat.channelCount == spec.channels
            if (!confirmed) {
                runCatching { manager.clearPreferredMixerAttributes(platformAttributes, device) }
                continue
            }

            preferredDevice = device
            val name = device.productName?.toString()?.takeIf { it.isNotBlank() } ?: "DAC USB"
            val rate = if (spec.sampleRate % 1000 == 0) "${spec.sampleRate / 1000}" else "%.1f".format(spec.sampleRate / 1000f)
            val pcm = when (expectedEncoding) {
                C.ENCODING_PCM_16BIT -> "PCM 16-bit"
                C.ENCODING_PCM_24BIT -> "PCM 24-bit"
                C.ENCODING_PCM_32BIT -> "PCM 32-bit"
                C.ENCODING_PCM_FLOAT -> "PCM Float32"
                else -> "PCM"
            }
            return AudioQualityDecision(
                bitPerfect = true,
                label = "Solicitud Bit-perfect aceptada · $name · $pcm · ${rate} kHz · verificando AudioTrack",
                expectedSampleRate = spec.sampleRate,
                expectedChannels = spec.channels,
                expectedEncoding = expectedEncoding,
                preferredDevice = device,
            )
        }
        val pcm = when (expectedEncoding) {
            C.ENCODING_PCM_16BIT -> "PCM 16-bit"
            C.ENCODING_PCM_24BIT -> "PCM 24-bit"
            C.ENCODING_PCM_32BIT -> "PCM 32-bit"
            C.ENCODING_PCM_FLOAT -> "PCM Float32"
            else -> "PCM"
        }
        return AudioQualityDecision(
            false,
            "Hi-Res / Lossless · salida PCM de alta calidad · el DAC no anunció Bit-perfect para $pcm/${spec.sampleRate} Hz/${spec.channels} ch"
        )
    }
}
