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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.ensureActive

/** Local spectral signature for matching copies inside one device library. Not Chromaprint/AcoustID. */
internal class SpectralFingerprintAccumulator(private val sourceRate: Int, private val channels: Int) {
    private val targetRate = 8000.0
    private val inputStep = sourceRate.coerceAtLeast(8000) / targetRate
    private var sourceFrames = 0L
    private var nextSampleAt = 0.0
    private val frame = FloatArray(1024)
    private var frameCount = 0
    private val signatures = ArrayList<Short>(512)
    private var previousBands: DoubleArray? = null

    fun accept(interleavedFrame: FloatArray) {
        if (interleavedFrame.isEmpty()) return
        var mono = 0.0
        val count = min(channels, interleavedFrame.size).coerceAtLeast(1)
        for (i in 0 until count) mono += interleavedFrame[i]
        mono /= count
        if (sourceFrames.toDouble() + 1e-9 >= nextSampleAt) {
            frame[frameCount++] = mono.toFloat()
            nextSampleAt += inputStep
            if (frameCount == frame.size) {
                analyzeFrame()
                frameCount = 0
            }
        }
        sourceFrames++
    }

    fun finish(): ByteArray {
        // Ignore a partial FFT block; all signatures have an identical time resolution.
        val result = ByteArray(signatures.size * 2)
        signatures.forEachIndexed { index, value ->
            result[index * 2] = (value.toInt() and 0xff).toByte()
            result[index * 2 + 1] = ((value.toInt() ushr 8) and 0xff).toByte()
        }
        return result
    }

    private fun analyzeFrame() {
        val real = DoubleArray(frame.size)
        val imaginary = DoubleArray(frame.size)
        for (i in frame.indices) {
            val window = 0.5 - 0.5 * cos(2.0 * PI * i / (frame.size - 1))
            real[i] = frame[i] * window
        }
        fft(real, imaginary)
        val bands = DoubleArray(8)
        for (bin in 1 until frame.size / 2) {
            val hz = bin * targetRate / frame.size
            val band = when {
                hz < 125.0 -> 0
                hz < 250.0 -> 1
                hz < 500.0 -> 2
                hz < 1000.0 -> 3
                hz < 1500.0 -> 4
                hz < 2300.0 -> 5
                hz < 3200.0 -> 6
                hz <= 3950.0 -> 7
                else -> -1
            }
            if (band >= 0) bands[band] += real[bin] * real[bin] + imaginary[bin] * imaginary[bin]
        }
        val logs = DoubleArray(8) { ln(bands[it] + 1e-18) }
        var bits = 0
        for (i in 0 until 7) if (logs[i] > logs[i + 1]) bits = bits or (1 shl i)
        val previous = previousBands
        if (previous != null) {
            for (i in 0 until 8) if (logs[i] > previous[i]) bits = bits or (1 shl (i + 7))
        }
        signatures.add(bits.toShort())
        previousBands = logs
    }

    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
            }
        }
        var length = 2
        while (length <= n) {
            val angle = -2.0 * PI / length
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val tr = real[odd] * wr - imaginary[odd] * wi
                    val ti = real[odd] * wi + imaginary[odd] * wr
                    real[odd] = real[even] - tr
                    imaginary[odd] = imaginary[even] - ti
                    real[even] += tr
                    imaginary[even] += ti
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }
}

internal data class FingerprintMatch(
    val first: Track,
    val second: Track,
    val similarity: Int,
)

internal data class FingerprintReport(
    val scanned: Int,
    val failed: Int,
    val matches: List<FingerprintMatch>,
)

internal object RMusicFingerprint {
    private const val ANALYSIS_SECONDS = 45
    private const val MIN_SIGNATURE_BYTES = 80
    private const val SIMILARITY_THRESHOLD = 88

    suspend fun scanLibrary(
        context: android.content.Context,
        tracks: List<Track>,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ): FingerprintReport = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val cache = java.io.File(context.filesDir, "rmusic_fingerprints").apply { mkdirs() }
        val candidates = tracks.distinctBy { it.id }.filter { it.durationMs >= 30_000L }
        val signatures = LinkedHashMap<Long, Pair<Track, ByteArray>>()
        var failed = 0
        candidates.forEachIndexed { index, track ->
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val file = java.io.File(cache, "${track.id}_${track.size}.rfp")
            val signature = try {
                if (file.isFile && file.length() >= MIN_SIGNATURE_BYTES) file.readBytes()
                else {
                    val result = RMusicAudioAnalyzer.analyze(
                        context, track.uri, maxSeconds = ANALYSIS_SECONDS, collectFingerprint = true
                    )
                    result.fingerprint.also { bytes ->
                        if (bytes.size >= MIN_SIGNATURE_BYTES) {
                            val temp = java.io.File(cache, "${file.name}.tmp")
                            temp.writeBytes(bytes)
                            if (!temp.renameTo(file)) {
                                temp.copyTo(file, overwrite = true)
                                temp.delete()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                failed++
                byteArrayOf()
            }
            if (signature.size >= MIN_SIGNATURE_BYTES) signatures[track.id] = track to signature
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                onProgress(index + 1, candidates.size, track.title)
            }
        }

        val pairs = ArrayList<FingerprintMatch>()
        val values = signatures.values.toList()
        for (i in values.indices) {
            val (firstTrack, firstSignature) = values[i]
            for (j in i + 1 until values.size) {
                val (secondTrack, secondSignature) = values[j]
                val durationTolerance = max(2500L, (firstTrack.durationMs * 0.025).toLong())
                if (kotlin.math.abs(firstTrack.durationMs - secondTrack.durationMs) > durationTolerance) continue
                val score = similarity(firstSignature, secondSignature)
                if (score >= SIMILARITY_THRESHOLD) {
                    pairs.add(FingerprintMatch(firstTrack, secondTrack, score))
                }
            }
        }
        FingerprintReport(signatures.size, failed, pairs.sortedByDescending { it.similarity }.take(30))
    }

    internal fun similarity(first: ByteArray, second: ByteArray): Int {
        val a = decodeWords(first)
        val b = decodeWords(second)
        if (a.size < 40 || b.size < 40) return 0
        var best = 0.0
        for (offset in -4..4) {
            val aStart = max(0, -offset)
            val bStart = max(0, offset)
            val count = min(a.size - aStart, b.size - bStart)
            if (count < 40) continue
            var equal = 0
            var total = 0
            for (i in 0 until count) {
                val x = a[aStart + i]
                val y = b[bStart + i]
                equal += 15 - Integer.bitCount((x xor y) and 0x7fff)
                total += 15
            }
            best = max(best, equal.toDouble() / total)
        }
        return (best * 100.0).toInt()
    }

    private fun decodeWords(data: ByteArray): IntArray {
        val count = data.size / 2
        return IntArray(count) { i ->
            (data[i * 2].toInt() and 0xff) or ((data[i * 2 + 1].toInt() and 0xff) shl 8)
        }
    }
}
