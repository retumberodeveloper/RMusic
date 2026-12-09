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
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TrackAudioSpec(
    val codec: String,
    val mime: String,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Int,
    val bitrateEstimated: Boolean,
    val sourceBits: Int?,
    val lossless: Boolean = false,
    val hiRes: Boolean = false,
    val trackId: Long = -1L,
    val sourceEncoding: Int = 0,
) {
    val shortLabel: String
        get() = buildList {
            if (hiRes) add("Hi-Res") else if (lossless) add("Lossless")
            if (sampleRate > 0) add("${formatRate(sampleRate)} kHz")
            if (bitrate > 0) add("${if (bitrateEstimated) "≈" else ""}${bitrate / 1000} kbps")
            add(codec)
        }.joinToString(" · ")
}

private fun formatRate(hz: Int): String = if (hz % 1000 == 0) (hz / 1000).toString() else "%.1f".format(hz / 1000f)

internal suspend fun readTrackAudioSpec(context: Context, track: Track): TrackAudioSpec = withContext(Dispatchers.IO) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, track.uri, null)
        var audio: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                audio = f
                break
            }
        }
        val f = audio ?: return@withContext TrackAudioSpec("Audio desconocido", "", 0, 0, 0, false, null)
        fun intValue(key: String): Int = runCatching { if (f.containsKey(key)) f.getInteger(key) else 0 }.getOrDefault(0).coerceAtLeast(0)
        val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
        val ext = track.path.substringAfterLast('.', "").lowercase()
        val codec = when {
            mime.contains("mp4a-latm") -> {
                val profile = intValue("aac-profile")
                if (profile == 2 || profile == 0) "AAC LC" else "AAC"
            }
            mime.contains("mpeg") || ext == "mp3" -> "MP3"
            mime.contains("flac") || ext == "flac" -> "FLAC"
            mime.contains("opus") || ext == "opus" -> "Opus"
            mime.contains("vorbis") || ext == "ogg" -> "Vorbis"
            mime.contains("alac") || ext == "m4a" -> "ALAC / M4A"
            mime.contains("raw") || ext == "wav" -> "PCM / WAV"
            else -> mime.substringAfterLast('/').ifBlank { "Audio" }.uppercase()
        }
        val sampleRate = intValue(MediaFormat.KEY_SAMPLE_RATE)
        val channels = intValue(MediaFormat.KEY_CHANNEL_COUNT)
        val declaredBitrate = intValue(MediaFormat.KEY_BIT_RATE)
        val estimatedBitrate = if (declaredBitrate <= 0 && track.durationMs > 0L) {
            ((track.size * 8_000L) / track.durationMs).toInt().coerceAtLeast(0)
        } else declaredBitrate
        val q = runCatching { HiRes.of(context, track) }.getOrNull()
        val pcmEncoding = intValue(MediaFormat.KEY_PCM_ENCODING)
        val sourceEncoding = when (pcmEncoding) {
            android.media.AudioFormat.ENCODING_PCM_16BIT,
            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,
            android.media.AudioFormat.ENCODING_PCM_32BIT,
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> pcmEncoding
            else -> 0
        }
        val bits = q?.takeIf { it.lossless && it.bits > 0 }?.bits
            ?: when (sourceEncoding) {
                android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                android.media.AudioFormat.ENCODING_PCM_32BIT,
                android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                else -> 0
            }.takeIf { it > 0 }
        TrackAudioSpec(
            codec, mime, sampleRate, channels, estimatedBitrate, declaredBitrate <= 0, bits,
            lossless = q?.lossless == true,
            hiRes = q?.hiRes == true,
            trackId = track.id,
            sourceEncoding = sourceEncoding,
        )
    } catch (_: Exception) {
        TrackAudioSpec("Formato no disponible", "", 0, 0, 0, false, null, trackId = track.id)
    } finally {
        runCatching { extractor.release() }
    }
}

internal fun currentAudioOutputLabel(context: Context): String {
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Android no reportó dispositivos de salida"
    val devices = runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
    if (devices.isEmpty()) return "Sin dispositivos de salida enumerados"
    val labels = devices.map { device ->
        val name = runCatching { device.productName?.toString()?.takeIf { it.isNotBlank() } }.getOrNull()
        val type = when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Audio"
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altavoz del teléfono"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Auricular interno"
            else -> "Salida Android"
        }
        if (name.isNullOrBlank()) type else "$type · $name"
    }.distinct().take(4)
    return labels.joinToString(" · ")
}
