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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Estimación armónica ligera desde PCM local. No sustituye una etiqueta de tonalidad de estudio. */
internal data class HarmonicKey(val root: Int, val major: Boolean, val confidence: Float)

/**
 * Downsamplea a 8 kHz y calcula un cromagrama de 12 clases de nota con FFT.
 * El perfil resultante se usa para compatibilidad armónica, no para reconocer canciones.
 */
internal class MatchMixChromaAccumulator(
    sourceRate: Int,
    private val channels: Int,
    private val captureProfile: Boolean = false,
) {
    private val targetRate = 8_000.0
    private val sourceStep = sourceRate.coerceAtLeast(8_000) / targetRate
    private var sourceFrames = 0L
    private var nextSampleAt = 0.0
    private val frame = FloatArray(2048)
    private var frameCount = 0
    private val chroma = DoubleArray(12)
    private var analyzedFrames = 0
    private val capturedProfileFrames = ArrayList<FloatArray>()

    /** Time-ordered 12-bin chroma frames (~256 ms each), used only by Best Part. */
    fun profileFrames(): List<FloatArray> = if (captureProfile) capturedProfileFrames.toList() else emptyList()

    fun accept(interleavedFrame: FloatArray) {
        if (interleavedFrame.isEmpty()) return
        var mono = 0.0
        val count = min(channels, interleavedFrame.size).coerceAtLeast(1)
        for (i in 0 until count) mono += interleavedFrame[i]
        mono /= count
        if (sourceFrames.toDouble() + 1e-9 >= nextSampleAt) {
            frame[frameCount++] = mono.toFloat()
            nextSampleAt += sourceStep
            if (frameCount == frame.size) {
                analyzeFrame()
                frameCount = 0
            }
        }
        sourceFrames++
    }

    fun finish(): HarmonicKey? {
        if (analyzedFrames < 3) return null
        val total = chroma.sum()
        if (!total.isFinite() || total <= 1e-15) return null
        val normalized = DoubleArray(12) { chroma[it] / total }
        return estimateKey(normalized)
    }

    private fun analyzeFrame() {
        val real = DoubleArray(frame.size)
        val imaginary = DoubleArray(frame.size)
        for (i in frame.indices) {
            val window = 0.5 - 0.5 * cos(2.0 * PI * i / (frame.size - 1))
            real[i] = frame[i] * window
        }
        fft(real, imaginary)
        val nyquist = targetRate / 2.0
        val localChroma = if (captureProfile) DoubleArray(12) else null
        for (bin in 1 until frame.size / 2) {
            val hz = bin * targetRate / frame.size
            if (hz !in 55.0..nyquist) continue
            val midi = (69.0 + 12.0 * log2(hz / 440.0)).roundToInt()
            if (midi !in 28..96) continue
            val pitchClass = ((midi % 12) + 12) % 12
            val magnitude = real[bin] * real[bin] + imaginary[bin] * imaginary[bin]
            // Atenúa armónicos muy altos para que el perfil dependa más de la armonía que del brillo.
            val octaveWeight = when (midi) {
                in 28..47 -> 1.0
                in 48..71 -> 1.15
                else -> 0.72
            }
            val weightedMagnitude = magnitude * octaveWeight
            chroma[pitchClass] += weightedMagnitude
            if (localChroma != null) localChroma[pitchClass] += weightedMagnitude
        }
        if (localChroma != null) {
            val total = localChroma.sum().coerceAtLeast(1e-15)
            capturedProfileFrames += FloatArray(12) { (localChroma[it] / total).toFloat() }
        }
        analyzedFrames++
    }

    private fun estimateKey(values: DoubleArray): HarmonicKey? {
        val major = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        val minor = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
        val results = ArrayList<Triple<Int, Boolean, Double>>(24)
        val mean = values.average()
        val centered = DoubleArray(12) { values[it] - mean }
        val norm = sqrt(centered.sumOf { it * it }).coerceAtLeast(1e-12)
        for (root in 0 until 12) {
            for ((isMajor, template) in listOf(true to major, false to minor)) {
                val tMean = template.average()
                val t = DoubleArray(12) { i -> template[(i - root + 12) % 12] - tMean }
                val tNorm = sqrt(t.sumOf { it * it }).coerceAtLeast(1e-12)
                val correlation = centered.indices.sumOf { centered[it] * t[it] } / (norm * tNorm)
                if (correlation.isFinite()) results += Triple(root, isMajor, correlation)
            }
        }
        val sorted = results.sortedByDescending { it.third }
        val best = sorted.firstOrNull() ?: return null
        val runner = sorted.getOrNull(1)?.third ?: 0.0
        val confidence = ((best.third - runner).coerceAtLeast(0.0) / max(0.08, abs(best.third))).toFloat().coerceIn(0f, 1f)
        // La tonalidad estimada se conserva con confianza baja, pero el planificador le da poco peso.
        return HarmonicKey(best.first, best.second, confidence)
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
            val wrLength = cos(angle)
            val wiLength = sin(angle)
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
                    val nextWr = wr * wrLength - wi * wiLength
                    wi = wr * wiLength + wi * wrLength
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }
}

internal object HarmonicCompatibility {
    private val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

    fun label(key: HarmonicKey?): String = key?.let { "${names[it.root]} ${if (it.major) "mayor" else "menor"}" } ?: "sin tonalidad fiable"

    /** Relación por tonalidad exacta, relativa mayor/menor y vecindad de quinta. */
    fun score(a: HarmonicKey?, b: HarmonicKey?): Double {
        if (a == null || b == null) return 0.50
        val d = ((b.root - a.root) % 12 + 12) % 12
        val base = when {
            d == 0 && a.major == b.major -> 1.00
            (d == 9 && a.major && !b.major) || (d == 3 && !a.major && b.major) -> 0.96
            d == 5 || d == 7 -> if (a.major == b.major) 0.88 else 0.78
            d == 2 || d == 10 -> 0.66
            d == 1 || d == 11 -> 0.56
            d == 4 || d == 8 -> 0.50
            else -> 0.28
        }
        val confidence = (a.confidence.coerceIn(0f, 1f) * b.confidence.coerceIn(0f, 1f)).toDouble().let { sqrt(it) }
        return (0.50 + (base - 0.50) * confidence).coerceIn(0.0, 1.0)
    }
}

internal data class MatchMixAutoRecommendation(
    val track: Track,
    val outgoingPointMs: Long,
    val incomingPointMs: Long,
    val scorePercent: Int,
    val bpmPercent: Int,
    val harmonyPercent: Int,
    val energyPercent: Int,
    val structurePercent: Int,
    val groovePercent: Int,
    val explanation: String,
    val phasePercent: Int = 50,
    val sectionPercent: Int = 50,
)

/** Compara la forma de los envolventes de energía para aproximar compatibilidad de groove. */
internal object MatchMixGrooveAffinity {
    fun score(a: List<Float>, b: List<Float>): Double {
        if (a.size < 12 || b.size < 12) return 0.45
        val count = min(96, min(a.size, b.size))
        fun resample(values: List<Float>): DoubleArray = DoubleArray(count) { i ->
            val index = (i.toDouble() * (values.size - 1) / (count - 1)).roundToInt().coerceIn(values.indices)
            values[index].toDouble()
        }
        fun normalize(values: DoubleArray): DoubleArray {
            val mean = values.average()
            val centered = DoubleArray(values.size) { values[it] - mean }
            val norm = sqrt(centered.sumOf { it * it }).coerceAtLeast(1e-9)
            return DoubleArray(values.size) { centered[it] / norm }
        }
        val x = normalize(resample(a))
        val y = normalize(resample(b))
        var best = -1.0
        // Una desviación de hasta 180 ms evita castigar ligeramente distintos ataques del mismo groove.
        for (shift in -6..6) {
            val fromA = max(0, -shift)
            val fromB = max(0, shift)
            val overlap = count - abs(shift)
            if (overlap < count * 3 / 4) continue
            var correlation = 0.0
            for (i in 0 until overlap) correlation += x[fromA + i] * y[fromB + i]
            best = max(best, correlation.coerceIn(-1.0, 1.0))
        }
        return ((best + 1.0) / 2.0).coerceIn(0.0, 1.0)
    }

    /** Evalúa si A está estable/retirándose y B estable/creciendo durante las ventanas candidatas. */
    fun transitionShape(outgoing: AudioScanResult, incoming: AudioScanResult): Double {
        val outgoingFall = (outgoing.firstHalfRmsDbfs - outgoing.secondHalfRmsDbfs).coerceIn(-10f, 10f)
        val incomingRise = (incoming.secondHalfRmsDbfs - incoming.firstHalfRmsDbfs).coerceIn(-10f, 10f)
        val direction = (0.5 + (outgoingFall + incomingRise) / 28.0).coerceIn(0.0, 1.0)
        val outStability = stability(outgoing)
        val inStability = stability(incoming)
        return (direction * 0.55 + sqrt(outStability * inStability) * 0.45).coerceIn(0.0, 1.0)
    }

    /** Mide si una ventana tiene señal útil y una dinámica que no parece silencio ni un pico aislado. */
    fun sectionQuality(scan: AudioScanResult, outgoing: Boolean): Double {
        // Un tramo por debajo de -60 dBFS suele ser silencio o ambiente residual: no lo elijas como cue.
        if (!scan.rmsDbfs.isFinite() || scan.rmsDbfs <= -60f) return 0.0
        val activity = ((scan.rmsDbfs + 58f) / 34f).coerceIn(0f, 1f).toDouble()
        val trend = (scan.secondHalfRmsDbfs - scan.firstHalfRmsDbfs).coerceIn(-10f, 10f)
        val targetTrend = if (outgoing) -1.0 else 1.0
        val trendFit = (1.0 - abs(trend - targetTrend) / 12.0).coerceIn(0.0, 1.0)
        val rhythmicEvidence = if (scan.estimatedBpm != null && scan.beatOffsetMs != null) 1.0 else 0.35
        val dynamicStability = stability(scan)
        return (activity * 0.30 + trendFit * 0.25 + rhythmicEvidence * 0.25 + dynamicStability * 0.20)
            .coerceIn(0.0, 1.0)
    }

    private fun stability(scan: AudioScanResult): Double {
        if (scan.waveform.size < 12) return 0.45
        val values = scan.waveform.map { it.toDouble().coerceIn(0.0, 1.0) }
        val mean = values.average().coerceAtLeast(1e-6)
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        val coefficient = sqrt(variance) / mean
        // Evita preferir un silencio plano o una ventana dominada por golpes aislados.
        return when {
            coefficient < 0.08 -> 0.35
            coefficient <= 0.55 -> 1.0
            else -> (1.0 - (coefficient - 0.55) / 1.25).coerceIn(0.25, 1.0)
        }
    }
}

/** Compara la fase de pulso estimada en los puntos de mezcla, no solo el número de BPM. */
internal object MatchMixPhaseAffinity {
    fun score(
        bpmA: Int?, offsetA: Long?, pointA: Long,
        bpmB: Int?, offsetB: Long?, pointB: Long,
    ): Double? {
        if (bpmA !in 60..180 || bpmB !in 60..180 || offsetA == null || offsetB == null) return null
        val periodA = 60_000.0 / bpmA!!.toDouble()
        val periodB = 60_000.0 / bpmB!!.toDouble()
        fun phase(point: Long, offset: Long, period: Double): Double {
            val raw = (point.toDouble() - offset.toDouble()) % period
            return ((if (raw < 0.0) raw + period else raw) / period).coerceIn(0.0, 1.0)
        }
        val a = phase(pointA, offsetA, periodA)
        val b = phase(pointB, offsetB, periodB)
        val linear = abs(a - b)
        val circular = min(linear, 1.0 - linear)
        return (1.0 - circular * 2.4).coerceIn(0.0, 1.0)
    }
}

/** Pesos explícitos: compatibilidad armónica, groove, fase y secciones mandan más que BPM. */
internal object MatchMixAutoScore {
    fun calculate(
        bpm: Double, harmony: Double, energy: Double, structure: Double,
        groove: Double, phase: Double, section: Double, genre: Double, artist: Double,
        confidentKeyConflict: Boolean = false,
        weakRhythmAndGroove: Boolean = false,
        poorPhaseAlignment: Boolean = false,
    ): Double {
        val raw = (bpm.coerceIn(0.0, 1.0) * 0.10 + harmony.coerceIn(0.0, 1.0) * 0.20 +
            energy.coerceIn(0.0, 1.0) * 0.10 + structure.coerceIn(0.0, 1.0) * 0.10 +
            groove.coerceIn(0.0, 1.0) * 0.16 + phase.coerceIn(0.0, 1.0) * 0.12 +
            section.coerceIn(0.0, 1.0) * 0.10 + genre.coerceIn(0.0, 1.0) * 0.08 +
            artist.coerceIn(0.0, 1.0) * 0.04)
        val keyPenalty = if (confidentKeyConflict) 0.72 else 1.0
        val rhythmPenalty = if (weakRhythmAndGroove) 0.80 else 1.0
        val phasePenalty = if (poorPhaseAlignment) 0.88 else 1.0
        return (raw * keyPenalty * rhythmPenalty * phasePenalty).coerceIn(0.0, 1.0)
    }
}

/**
 * Busca una pareja de secciones compatibles, no un par de canciones con BPM parecido.
 * La estrategia toma como referencia los cue points de intro/outro usados por Auto DJ profesional:
 * analiza varias ventanas, favorece secciones activas y evita cruces de baja confianza.
 */
internal object RMusicMatchMixAutoPlanner {
    private data class OutgoingWindow(val pointMs: Long, val scan: AudioScanResult, val quality: Double)
    private data class IncomingWindow(val pointMs: Long, val fraction: Double, val scan: AudioScanResult, val quality: Double)

    suspend fun choose(
        context: Context,
        outgoing: Track,
        library: List<Track>,
        excludedIds: Set<Long> = emptySet(),
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ): MatchMixAutoRecommendation? = withContext(Dispatchers.IO) {
        val outgoingFractions = listOf(0.53, 0.63, 0.73, 0.83, 0.88)
        val incomingFractions = listOf(0.025, 0.07, 0.13, 0.20)
        val outgoingWindows = outgoingFractions.mapNotNull { fraction ->
            val point = (outgoing.durationMs * fraction).toLong()
                .coerceIn(0L, (outgoing.durationMs - 18_000L).coerceAtLeast(0L))
            val scan = runCatching {
                RMusicAudioAnalyzer.analyze(context, outgoing.uri, maxSeconds = 10, startAtMs = point)
            }.getOrNull() ?: return@mapNotNull null
            val quality = MatchMixGrooveAffinity.sectionQuality(scan, outgoing = true)
            OutgoingWindow(point, scan, quality)
        }.distinctBy { it.pointMs }
        if (outgoingWindows.isEmpty()) return@withContext null

        val profilePrefs = context.getSharedPreferences(AUTODJ_PROFILE_PREFS, Context.MODE_PRIVATE)
        outgoingWindows.maxByOrNull { it.quality }?.let { cacheProfile(profilePrefs, outgoing, it.scan) }
        val outgoingBest = outgoingWindows.maxByOrNull { it.quality } ?: return@withContext null

        // Preselección por perfiles ya medidos y metadatos. Evita sesgo alfabético: antes solo se
        // analizaban las primeras canciones por título, aunque hubiera mejores candidatas después.
        fun cachedBpm(track: Track): Int? = profilePrefs.getString(track.id.toString(), null)
            ?.split(':')?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 60..180 }
        fun cachedKey(track: Track): HarmonicKey? {
            val p = profilePrefs.getString(track.id.toString(), null)?.split(':') ?: return null
            val root = p.getOrNull(7)?.toIntOrNull()?.takeIf { it in 0..11 } ?: return null
            val major = p.getOrNull(8)?.toIntOrNull()?.let { it == 1 } ?: return null
            val confidence = p.getOrNull(9)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            return HarmonicKey(root, major, confidence.coerceIn(0f, 1f))
        }
        fun preScore(track: Track): Double {
            val referenceBpm = outgoingBest.scan.estimatedBpm
            val bpm = if (referenceBpm != null) {
                cachedBpm(track)?.let { AutoDjTempoScore.affinity(referenceBpm, it) } ?: 0.45
            } else 0.45
            val harmony = HarmonicCompatibility.score(outgoingBest.scan.harmonicKey, cachedKey(track))
            val genre = when {
                outgoing.genre.isBlank() || track.genre.isBlank() -> 0.48
                outgoing.genre.equals(track.genre, true) -> 1.0
                else -> 0.30
            }
            val artist = if (outgoing.artist.isNotBlank() && track.artist.equals(outgoing.artist, true)) 0.30 else 0.90
            val keyConflict = (outgoingBest.scan.harmonicKey?.confidence ?: 0f) >= 0.62f &&
                (cachedKey(track)?.confidence ?: 0f) >= 0.62f && harmony < 0.34
            return (bpm * 0.18 + harmony * 0.48 + genre * 0.19 + artist * 0.15) * if (keyConflict) 0.72 else 1.0
        }
        val candidates = library.asSequence()
            .filter { it.id != outgoing.id && it.id !in excludedIds && it.durationMs >= 45_000L }
            .distinctBy { it.id }
            .map { it to preScore(it) }
            .sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenBy { it.first.id })
            .take(10)
            .map { it.first }
            .toList()
        if (candidates.isEmpty()) return@withContext null

        val total = outgoingWindows.size + candidates.size * incomingFractions.size
        var completed = outgoingWindows.size
        var best: MatchMixAutoRecommendation? = null
        var bestScore = Double.NEGATIVE_INFINITY
        val incomingWindowsByTrack = candidates.associateWith { track ->
            incomingFractions.mapNotNull { fraction ->
                val point = (track.durationMs * fraction).toLong()
                    .coerceIn(0L, (track.durationMs - 18_000L).coerceAtLeast(0L))
                val scan = runCatching {
                    RMusicAudioAnalyzer.analyze(context, track.uri, maxSeconds = 10, startAtMs = point)
                }.getOrNull()
                completed++
                withContext(Dispatchers.Main.immediate) {
                    onProgress(completed, total, "${track.title} · introducción ${(fraction * 100).toInt()}%")
                }
                scan?.let {
                    cacheProfile(profilePrefs, track, it)
                    IncomingWindow(point, fraction, it, MatchMixGrooveAffinity.sectionQuality(it, outgoing = false))
                }
            }.distinctBy { it.pointMs }
        }

        for ((track, windows) in incomingWindowsByTrack) {
            for (outWindow in outgoingWindows) {
                for (inWindow in windows) {
                    val bpm = if (outWindow.scan.estimatedBpm != null && inWindow.scan.estimatedBpm != null) {
                        AutoDjTempoScore.affinity(outWindow.scan.estimatedBpm, inWindow.scan.estimatedBpm)
                    } else 0.45
                    val harmony = HarmonicCompatibility.score(outWindow.scan.harmonicKey, inWindow.scan.harmonicKey)
                    val energy = AutoDjEnergyMatch.affinity(outWindow.scan.rmsDbfs, inWindow.scan.rmsDbfs)
                    val structure = MatchMixGrooveAffinity.transitionShape(outWindow.scan, inWindow.scan)
                    val groove = MatchMixGrooveAffinity.score(outWindow.scan.waveform, inWindow.scan.waveform)
                    val phase = MatchMixPhaseAffinity.score(
                        outWindow.scan.estimatedBpm, outWindow.scan.beatOffsetMs, outWindow.pointMs,
                        inWindow.scan.estimatedBpm, inWindow.scan.beatOffsetMs, inWindow.pointMs,
                    ) ?: 0.45
                    val section = sqrt(outWindow.quality * inWindow.quality)
                    val genre = when {
                        outgoing.genre.isBlank() || track.genre.isBlank() -> 0.48
                        outgoing.genre.equals(track.genre, true) -> 1.0
                        else -> 0.30
                    }
                    val artist = if (outgoing.artist.isNotBlank() && track.artist.equals(outgoing.artist, true)) 0.30 else 0.90
                    val trustedKeys = (outWindow.scan.harmonicKey?.confidence ?: 0f) >= 0.62f &&
                        (inWindow.scan.harmonicKey?.confidence ?: 0f) >= 0.62f
                    val keyConflict = trustedKeys && harmony < 0.34
                    val weakRhythmAndGroove = outWindow.scan.estimatedBpm != null && inWindow.scan.estimatedBpm != null &&
                        bpm < 0.13 && groove < 0.30 && structure < 0.34
                    val poorPhaseAlignment = outWindow.scan.beatOffsetMs != null && inWindow.scan.beatOffsetMs != null &&
                        phase < 0.10 && bpm >= 0.65
                    val score = MatchMixAutoScore.calculate(
                        bpm = bpm, harmony = harmony, energy = energy, structure = structure,
                        groove = groove, phase = phase, section = section, genre = genre, artist = artist,
                        confidentKeyConflict = keyConflict,
                        weakRhythmAndGroove = weakRhythmAndGroove,
                        poorPhaseAlignment = poorPhaseAlignment,
                    )
                    val rejected = keyConflict || weakRhythmAndGroove || poorPhaseAlignment ||
                        (outWindow.quality < 0.28 && inWindow.quality < 0.28)
                    // No fuerza una mezcla mediocre: si ninguna pareja supera el mínimo, queda la cola normal.
                    if (rejected || score < 0.61) continue
                    if (score > bestScore) {
                        bestScore = score
                        best = MatchMixAutoRecommendation(
                            track = track,
                            outgoingPointMs = outWindow.pointMs,
                            incomingPointMs = inWindow.pointMs,
                            scorePercent = (score * 100).roundToInt().coerceIn(0, 100),
                            bpmPercent = (bpm * 100).roundToInt(),
                            harmonyPercent = (harmony * 100).roundToInt(),
                            energyPercent = (energy * 100).roundToInt(),
                            structurePercent = (structure * 100).roundToInt(),
                            groovePercent = (groove * 100).roundToInt(),
                            phasePercent = (phase * 100).roundToInt(),
                            sectionPercent = (section * 100).roundToInt(),
                            explanation = "Tonalidad ${HarmonicCompatibility.label(outWindow.scan.harmonicKey)} → ${HarmonicCompatibility.label(inWindow.scan.harmonicKey)} · salida ${(outWindow.pointMs * 100 / outgoing.durationMs).toInt()}% · entrada ${(inWindow.fraction * 100).toInt()}%",
                        )
                    }
                }
            }
        }
        best
    }

    private fun cacheProfile(prefs: android.content.SharedPreferences, track: Track, scan: AudioScanResult) {
        val key = scan.harmonicKey
        val build = (scan.secondHalfRmsDbfs - scan.firstHalfRmsDbfs).takeIf { it.isFinite() } ?: 0f
        val fade = (scan.firstHalfRmsDbfs - scan.secondHalfRmsDbfs).takeIf { it.isFinite() } ?: 0f
        val raw = "${track.size}:${scan.estimatedBpm ?: 0}:${scan.beatOffsetMs ?: -1L}:${scan.firstHalfRmsDbfs}:${scan.secondHalfRmsDbfs}:$build:$fade:${key?.root ?: -1}:${if (key?.major == true) 1 else 0}:${key?.confidence ?: 0f}"
        prefs.edit().putString(track.id.toString(), raw).apply()
    }
}

/** Afinidad tempo a mitad/doble tiempo, suavizada para el ranking de AutoMix. */
internal object AutoDjTempoScore {
    fun affinity(a: Int, b: Int): Double {
        if (a !in 60..180 || b !in 60..180) return 0.35
        val options = listOf(b, b / 2, b * 2).filter { it in 60..180 }
        val ratioDistance = options.minOfOrNull { abs(ln(a.toDouble() / it.toDouble())) } ?: 1.0
        return (1.0 - ratioDistance / ln(1.22)).coerceIn(0.0, 1.0)
    }
}
