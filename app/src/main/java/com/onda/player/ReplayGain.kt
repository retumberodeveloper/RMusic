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
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

/** Lector pequeño de ReplayGain para etiquetas ID3v2 (MP3) y Vorbis comments (FLAC). */
object ReplayGainReader {
    data class Value(val gainDb: Float, val peak: Float?)

    suspend fun read(context: Context, uri: Uri): Value? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val prefix = input.readExact(4) ?: return@withContext null
                when {
                    prefix.contentEquals(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())) -> readFlac(input)
                    prefix.copyOfRange(0, 3).contentEquals(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte())) -> readMp3(input, prefix)
                    else -> null
                }
            }
        } catch (_: Exception) { null }
    }

    private fun readMp3(input: InputStream, first: ByteArray): Value? {
        val header = first + (input.readExact(6) ?: return null)
        val major = header[3].toInt() and 0xff
        if (major !in 3..4) return null
        val tagSize = syncSafe(header, 6).coerceIn(0, 4 * 1024 * 1024)
        val body = input.readExact(tagSize) ?: return null
        var offset = 0
        if ((header[5].toInt() and 0x40) != 0 && body.size >= 4) {
            val ext = if (major == 4) syncSafe(body, 0) else int32(body, 0)
            offset = (4 + ext).coerceAtMost(body.size)
        }
        var gain: Float? = null
        var peak: Float? = null
        while (offset + 10 <= body.size) {
            val id = String(body, offset, 4, Charsets.ISO_8859_1)
            if (id.all { it == '\u0000' }) break
            val size = if (major == 4) syncSafe(body, offset + 4) else int32(body, offset + 4)
            if (size <= 0 || offset + 10 + size > body.size) break
            if (id == "TXXX") {
                val parsed = parseTxxx(body.copyOfRange(offset + 10, offset + 10 + size))
                when (parsed.first.uppercase()) {
                    "REPLAYGAIN_TRACK_GAIN" -> gain = parseDb(parsed.second)
                    "REPLAYGAIN_TRACK_PEAK" -> peak = parsed.second.trim().toFloatOrNull()
                    "REPLAYGAIN_ALBUM_GAIN" -> if (gain == null) gain = parseDb(parsed.second)
                    "REPLAYGAIN_ALBUM_PEAK" -> if (peak == null) peak = parsed.second.trim().toFloatOrNull()
                }
            }
            offset += 10 + size
        }
        return gain?.let { adjusted(it, peak) }
    }

    private fun readFlac(input: InputStream): Value? {
        var gain: Float? = null
        var peak: Float? = null
        var last = false
        var blocks = 0
        while (!last && blocks++ < 128) {
            val header = input.readExact(4) ?: break
            val typeByte = header[0].toInt() and 0xff
            last = (typeByte and 0x80) != 0
            val type = typeByte and 0x7f
            val size = ((header[1].toInt() and 0xff) shl 16) or
                ((header[2].toInt() and 0xff) shl 8) or (header[3].toInt() and 0xff)
            if (size !in 0..4_194_304) return null
            val data = input.readExact(size) ?: return null
            if (type != 4) continue // VORBIS_COMMENT
            var p = 0
            if (data.size < 8) return null
            val vendorLen = uint32le(data, p); p += 4
            if (vendorLen < 0 || p + vendorLen + 4 > data.size) return null
            p += vendorLen
            val count = uint32le(data, p); p += 4
            if (count !in 0..100_000) return null
            repeat(count) {
                if (p + 4 > data.size) return@repeat
                val len = uint32le(data, p); p += 4
                if (len < 0 || p + len > data.size) return@repeat
                val entry = String(data, p, len, Charsets.UTF_8)
                p += len
                val split = entry.indexOf('=')
                if (split <= 0) return@repeat
                val key = entry.substring(0, split).uppercase()
                val value = entry.substring(split + 1).trim()
                when (key) {
                    "REPLAYGAIN_TRACK_GAIN" -> gain = parseDb(value)
                    "REPLAYGAIN_TRACK_PEAK" -> peak = value.toFloatOrNull()
                    "REPLAYGAIN_ALBUM_GAIN" -> if (gain == null) gain = parseDb(value)
                    "REPLAYGAIN_ALBUM_PEAK" -> if (peak == null) peak = value.toFloatOrNull()
                }
            }
        }
        return gain?.let { adjusted(it, peak) }
    }

    private fun parseTxxx(frame: ByteArray): Pair<String, String> {
        if (frame.isEmpty()) return "" to ""
        val encoding = frame[0].toInt() and 0xff
        val charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val text = String(frame, 1, frame.size - 1, charset).trim('\u0000', '\uFEFF', ' ')
        val parts = text.split('\u0000', limit = 2)
        return (parts.firstOrNull() ?: "") to (parts.getOrNull(1) ?: "")
    }

    private fun adjusted(gainDb: Float, peak: Float?): Value {
        // El true peak limita solo las ganancias positivas. Nunca se aplica un boost que supere el pico indicado.
        val safePeak = peak?.takeIf { it.isFinite() && it > 0f }
        // Sin pico de referencia no se permite ganancia positiva: faltan datos para demostrar que no saturará.
        val safeGain = when {
            gainDb <= 0f -> gainDb
            safePeak == null -> 0f
            else -> min(gainDb, -20f * log10(safePeak))
        }
        return Value(safeGain.coerceIn(-30f, 12f), safePeak)
    }

    private fun parseDb(value: String): Float? = Regex("[-+]?[0-9]+(?:\\.[0-9]+)?")
        .find(value)?.value?.toFloatOrNull()?.takeIf { it.isFinite() }

    private fun syncSafe(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0x7f) shl 21) or ((bytes[at + 1].toInt() and 0x7f) shl 14) or
            ((bytes[at + 2].toInt() and 0x7f) shl 7) or (bytes[at + 3].toInt() and 0x7f)

    private fun int32(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xff) shl 24) or ((bytes[at + 1].toInt() and 0xff) shl 16) or
            ((bytes[at + 2].toInt() and 0xff) shl 8) or (bytes[at + 3].toInt() and 0xff)

    private fun uint32le(bytes: ByteArray, at: Int): Int = ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun InputStream.readExact(size: Int): ByteArray? {
        if (size < 0) return null
        val out = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val n = read(out, offset, size - offset)
            if (n <= 0) return null
            offset += n
        }
        return out
    }
}
