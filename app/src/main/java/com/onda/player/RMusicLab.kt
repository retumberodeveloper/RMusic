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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.onda.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class AudioScanResult(
    val mime: String,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Int,
    val peakDbfs: Float,
    val rmsDbfs: Float,
    val firstHalfRmsDbfs: Float,
    val secondHalfRmsDbfs: Float,
    val estimatedBpm: Int?,
    val beatOffsetMs: Long?,
    val waveform: List<Float>,
    val analyzedSeconds: Float,
    val integratedLufs: Float?,
    val truePeakDbtp: Float,
    val loudnessSupported: Boolean,
    val fingerprint: ByteArray,
    val harmonicKey: HarmonicKey?,
    /** 10 ms RMS frames. Filled only for feature consumers such as Best Part to keep normal scans light. */
    val envelope: List<Float> = emptyList(),
    /** Time-ordered 12-bin chroma frames (~256 ms). Captured only for Best Part analysis. */
    val harmonicProfile: List<FloatArray> = emptyList(),
)

internal object RMusicAudioAnalyzer {
    /** Decodes a bounded segment of a local track. The caller must run this away from the UI thread. */
    fun analyze(
        context: Context,
        uri: Uri,
        maxSeconds: Int = 45,
        collectFingerprint: Boolean = false,
        startAtMs: Long = 0L,
        includeEnvelope: Boolean = false,
    ): AudioScanResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioIndex = i
                    audioFormat = f
                    break
                }
            }
            val inputFormat = audioFormat ?: error("No se encontró una pista de audio.")
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: "audio/desconocido"
            extractor.selectTrack(audioIndex)
            // Seek before configuring the decoder so the same bounded analyzer can inspect
            // both the opening and the ending of a long local track.
            var actualStartMs = 0L
            if (startAtMs > 0L) {
                extractor.seekTo(startAtMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                actualStartMs = (extractor.sampleTime / 1000L).takeIf { it >= 0L } ?: startAtMs
            }
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = inputFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, 44100).coerceAtLeast(8000)
            var channels = inputFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceIn(1, 8)
            val bitrate = inputFormat.intOr(MediaFormat.KEY_BIT_RATE, 0).coerceAtLeast(0)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            val safeSeconds = maxSeconds.coerceIn(10, MAX_SECONDS)
            val targetSamples = sampleRate.toLong() * channels * safeSeconds
            var inputDone = false
            var outputDone = false
            var totalSamples = 0L
            var peak = 0f
            var sumSquares = 0.0
            var sampleCount = 0L
            var windowSquares = 0.0
            var windowCount = 0
            var frameSize = (sampleRate / 100).coerceAtLeast(1)
            val envelope = ArrayList<Float>(safeSeconds * 100 + 4)
            var metrics = AudioMetricsAccumulator(sampleRate, channels)
            var frameValues = FloatArray(channels)
            var fingerprint = if (collectFingerprint) SpectralFingerprintAccumulator(sampleRate, channels) else null
            var chroma = MatchMixChromaAccumulator(sampleRate, channels, captureProfile = includeEnvelope)
            val info = MediaCodec.BufferInfo()
            var idleLoops = 0

            while (!outputDone && totalSamples < targetSamples && idleLoops < 2000) {
                var didWork = false
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: error("El decodificador no entregó un búfer de entrada.")
                        inputBuffer.clear()
                        val size = extractor.readSampleData(inputBuffer, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val timeUs = extractor.sampleTime.coerceAtLeast(0L)
                            codec.queueInputBuffer(inputIndex, 0, size, timeUs, extractor.sampleFlags)
                            extractor.advance()
                        }
                        didWork = true
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outputIndex >= 0 -> {
                        didWork = true
                        if (info.size > 0) {
                            val output = codec.getOutputBuffer(outputIndex)
                            if (output != null) {
                                val data = output.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                data.position(info.offset.coerceAtLeast(0))
                                data.limit((info.offset + info.size).coerceAtMost(data.capacity()))
                                val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                                val sampleCountInBuffer = data.remaining() / bytesPerSample
                                val frames = sampleCountInBuffer / channels
                                for (frame in 0 until frames) {
                                    var frameSquares = 0.0
                                    for (channel in 0 until channels) {
                                        val value = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                            data.float.coerceIn(-1f, 1f)
                                        } else {
                                            (data.short.toInt() / 32768f).coerceIn(-1f, 1f)
                                        }
                                        frameValues[channel] = value
                                        val magnitude = abs(value)
                                        if (magnitude > peak) peak = magnitude
                                        sumSquares += value.toDouble() * value
                                        sampleCount++
                                        frameSquares += value.toDouble() * value
                                        totalSamples++
                                    }
                                    metrics.accept(frameValues)
                                    fingerprint?.accept(frameValues)
                                    chroma.accept(frameValues)
                                    val frameRms = sqrt(frameSquares / channels).toFloat()
                                    windowSquares += frameRms.toDouble() * frameRms
                                    windowCount++
                                    if (windowCount >= frameSize) {
                                        envelope.add(sqrt(windowSquares / windowCount).toFloat())
                                        windowSquares = 0.0
                                        windowCount = 0
                                    }
                                    if (totalSamples >= targetSamples) break
                                }
                            }
                        }
                        outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        val newSampleRate = outFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate).coerceAtLeast(8000)
                        val newChannels = outFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceIn(1, 8)
                        pcmEncoding = outFormat.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        if (newSampleRate != sampleRate || newChannels != channels) {
                            sampleRate = newSampleRate
                            channels = newChannels
                            metrics = AudioMetricsAccumulator(sampleRate, channels)
                            frameValues = FloatArray(channels)
                            fingerprint = if (collectFingerprint) SpectralFingerprintAccumulator(sampleRate, channels) else null
                            chroma = MatchMixChromaAccumulator(sampleRate, channels, captureProfile = includeEnvelope)
                        }
                        frameSize = (sampleRate / 100).coerceAtLeast(1)
                        didWork = true
                    }
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                }
                idleLoops = if (didWork) 0 else idleLoops + 1
            }

            if (sampleCount == 0L) error("El decodificador no entregó audio PCM compatible.")
            if (windowCount > 0) envelope.add(sqrt(windowSquares / windowCount).toFloat())
            val rms = sqrt(sumSquares / sampleCount).toFloat().coerceIn(0f, 1f)
            val peakDb = toDb(peak)
            val rmsDb = toDb(rms)
            val midpoint = (envelope.size / 2).coerceAtLeast(1)
            val firstHalfRmsDb = envelopeRmsDbfs(envelope, 0, midpoint)
            val secondHalfRmsDb = envelopeRmsDbfs(envelope, midpoint, envelope.size)
            val waveform = buildWaveform(envelope)
            val tempo = detectTempo(envelope)
            val bpm = tempo?.bpm
            val seconds = (sampleCount.toDouble() / (sampleRate.toDouble() * channels)).toFloat()
            val audioMetrics = metrics.result()
            return AudioScanResult(
                mime = mime,
                sampleRate = sampleRate,
                channels = channels,
                bitrate = bitrate,
                peakDbfs = peakDb,
                rmsDbfs = rmsDb,
                firstHalfRmsDbfs = firstHalfRmsDb,
                secondHalfRmsDbfs = secondHalfRmsDb,
                estimatedBpm = bpm,
                // Keep phase relative to the complete file, even when this scan starts near its end.
                beatOffsetMs = tempo?.let { estimate ->
                    val periodMs = 60_000.0 / estimate.bpm
                    ((actualStartMs + estimate.beatOffsetMs) % periodMs).roundToInt().toLong()
                },
                waveform = waveform,
                analyzedSeconds = seconds,
                integratedLufs = audioMetrics.integratedLufs,
                truePeakDbtp = audioMetrics.truePeakDbtp,
                loudnessSupported = audioMetrics.loudnessSupported,
                fingerprint = fingerprint?.finish() ?: byteArrayOf(),
                harmonicKey = chroma.finish(),
                envelope = if (includeEnvelope) envelope.toList() else emptyList(),
                harmonicProfile = chroma.profileFrames(),
            )
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            try { extractor.release() } catch (_: Exception) { }
        }
    }

    private const val MAX_SECONDS = 600

    private fun MediaFormat.intOr(key: String, fallback: Int): Int =
        try { getInteger(key) } catch (_: Exception) { fallback }

    private fun toDb(value: Float): Float =
        if (value <= 0.000001f) -120f else (20.0 * ln(value.toDouble()) / ln(10.0)).toFloat().coerceAtLeast(-120f)

    private fun envelopeRmsDbfs(envelope: List<Float>, start: Int, end: Int): Float {
        if (start >= end || start !in envelope.indices) return -120f
        var sum = 0.0
        var count = 0
        for (index in start until min(end, envelope.size)) {
            val value = envelope[index].toDouble()
            sum += value * value
            count++
        }
        if (count == 0) return -120f
        return toDb(sqrt(sum / count).toFloat())
    }

    private fun buildWaveform(envelope: List<Float>): List<Float> {
        if (envelope.isEmpty()) return emptyList()
        val buckets = 160
        val step = envelope.size.toDouble() / buckets
        val values = (0 until buckets).map { bucket ->
            val start = (bucket * step).toInt()
            val end = min(envelope.size, max(start + 1, ((bucket + 1) * step).toInt()))
            var peak = 0f
            for (i in start until end) peak = max(peak, envelope[i])
            peak
        }
        val maxValue = values.maxOrNull()?.coerceAtLeast(0.0001f) ?: 1f
        return values.map { (it / maxValue).coerceIn(0.04f, 1f) }
    }

    internal data class TempoEstimate(val bpm: Int, val beatOffsetMs: Long)

    /** Autocorrelación de ataques + fase aproximada del pulso respecto al inicio del archivo. */
    internal fun detectTempo(envelope: List<Float>): TempoEstimate? {
        if (envelope.size < 900) return null // menos de 9 s: insuficiente
        val onset = FloatArray(envelope.size - 1) { i -> max(0f, envelope[i + 1] - envelope[i]) }
        val mean = onset.average().toFloat()
        for (i in onset.indices) onset[i] = max(0f, onset[i] - mean)
        val candidates = ArrayList<Triple<Int, Int, Double>>(121)
        for (bpm in 60..180) {
            val lag = (6000.0 / bpm).roundToInt().coerceAtLeast(1)
            if (lag >= onset.size / 2) continue
            var cross = 0.0
            var aa = 0.0
            var bb = 0.0
            for (i in lag until onset.size) {
                val a = onset[i].toDouble()
                val b = onset[i - lag].toDouble()
                cross += a * b
                aa += a * a
                bb += b * b
            }
            val score = cross / sqrt(aa * bb + 1e-12)
            if (score.isFinite()) candidates.add(Triple(bpm, lag, score))
        }
        var best = candidates.maxByOrNull { it.third } ?: return null
        // Si dos hipótesis equivalentes (mitad/doble tiempo) puntúan prácticamente igual,
        // prefiere la subdivisión más rápida solo cuando sus ataques también se repiten ahí.
        val halfDoubleAlternative = candidates.asSequence().filter { (bpm, _, score) ->
            (bpm == best.first * 2 || bpm * 2 == best.first) && score >= best.third - 0.003
        }.maxByOrNull { it.first }
        if (halfDoubleAlternative != null && halfDoubleAlternative.first > best.first) best = halfDoubleAlternative
        val bestBpm = best.first
        val bestLag = best.second
        val bestScore = best.third
        if (bestBpm <= 0 || bestScore < 0.18 || bestLag <= 0) return null
        // Rechaza BPM ambiguos: se ignoran vecinos cercanos y la mitad/doble velocidad, que son
        // interpretaciones musicales equivalentes para el planificador de mezcla.
        val runnerUp = candidates.asSequence().filter { (bpm, _, _) ->
            abs(bpm - bestBpm) > 3 && abs(bpm * 2 - bestBpm) > 3 && abs(bpm - bestBpm * 2) > 3
        }.maxOfOrNull { it.third } ?: 0.0
        if (bestScore - runnerUp < 0.015) return null

        val phaseEnergy = DoubleArray(bestLag)
        for (i in onset.indices) phaseEnergy[i % bestLag] += onset[i].toDouble()
        val phasePeak = phaseEnergy.maxOrNull() ?: 0.0
        val phaseMean = phaseEnergy.average().coerceAtLeast(1e-12)
        // Si los ataques están repartidos por todas las fases, no se inventa un downbeat.
        if (phasePeak / phaseMean < 1.18) return null
        val phase = phaseEnergy.indices.maxByOrNull { phaseEnergy[it] } ?: 0
        // onset[i] representa el incremento entre los frames i e i+1; desplazar un frame
        // evita publicar la fase 10 ms antes del ataque real.
        return TempoEstimate(bestBpm, (phase + 1L) * 10L)
    }
}

private data class LibraryHealthReport(
    val total: Int,
    val missingTitle: Int,
    val missingArtist: Int,
    val missingAlbum: Int,
    val invalidDuration: Int,
    val unreadable: Int,
    val possibleDuplicates: Int,
    val examples: List<String>,
)

private object RMusicLibraryDoctor {
    suspend fun inspect(context: Context, tracks: List<Track>): LibraryHealthReport = withContext(Dispatchers.IO) {
        var missingTitle = 0
        var missingArtist = 0
        var missingAlbum = 0
        var invalidDuration = 0
        var unreadable = 0
        val examples = ArrayList<String>()
        tracks.forEachIndexed { index, track ->
            if (track.title.isBlank() || !MusicFilter.hasRealTitle(track)) {
                missingTitle++
                if (examples.size < 8) examples.add("Título incompleto: ${track.path.substringAfterLast('/')}")
            }
            if (!MusicFilter.hasArtist(track)) missingArtist++
            if (track.album.isBlank()) missingAlbum++
            if (track.durationMs <= 0L) invalidDuration++
            val readable = try {
                context.contentResolver.openAssetFileDescriptor(track.uri, "r")?.use { true } ?: false
            } catch (_: Exception) { false }
            if (!readable) {
                unreadable++
                if (examples.size < 8) examples.add("No se puede abrir: ${track.title}")
            }
            if (index % 32 == 0) kotlinx.coroutines.yield()
        }
        val duplicateGroups = Duplicates.find(tracks, emptySet())
        LibraryHealthReport(
            total = tracks.size,
            missingTitle = missingTitle,
            missingArtist = missingArtist,
            missingAlbum = missingAlbum,
            invalidDuration = invalidDuration,
            unreadable = unreadable,
            possibleDuplicates = duplicateGroups.sumOf { it.extras.size },
            examples = examples,
        )
    }
}

@Composable
fun RMusicLabScreen(vm: PlayerVM, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selected by remember(vm.tracks) { mutableStateOf(vm.tracks.firstOrNull()) }
    var scan by remember { mutableStateOf<AudioScanResult?>(null) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var analyzing by remember { mutableStateOf(false) }
    var fullWaveformAnalyzing by remember { mutableStateOf(false) }
    var doctor by remember { mutableStateOf<LibraryHealthReport?>(null) }
    var checkingLibrary by remember { mutableStateOf(false) }
    var fingerprintReport by remember { mutableStateOf<FingerprintReport?>(null) }
    var fingerprintScanning by remember { mutableStateOf(false) }
    var fingerprintDone by remember { mutableIntStateOf(0) }
    var fingerprintTotal by remember { mutableIntStateOf(0) }
    var fingerprintTitle by remember { mutableStateOf("") }
    val tracks = remember(vm.tracks, query) {
        val q = query.trim()
        if (q.isBlank()) vm.tracks.take(12)
        else vm.tracks.filter { it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true) }.take(30)
    }
    val allTracks = remember(vm.tracks, vm.hiddenTracks) { vm.allLibraryTracks() }
    val memories = remember(vm.history, vm.plays) {
        MusicMemories.calculate(vm.history, vm.plays)
    }
    val trackById = remember(allTracks) { allTracks.associateBy { it.id } }
    val dna = remember(allTracks, vm.plays, vm.favs, vm.history) {
        val weighted = allTracks.associate { t ->
            t.id to ((vm.plays[t.id] ?: 0) + if (t.id in vm.favs) 2 else 0)
        }
        val artists = allTracks.groupBy { it.artist.trim().ifBlank { "Artista desconocido" } }
            .mapValues { (_, list) -> list.sumOf { weighted[it.id] ?: 0 } }
            .filterKeys { it != "Artista desconocido" }
            .toList().filter { it.second > 0 }.sortedByDescending { it.second }.take(5)
        val genres = allTracks.groupBy { it.genre.trim().ifBlank { "Sin género" } }
            .mapValues { (_, list) -> list.sumOf { weighted[it.id] ?: 0 } }
            .filterKeys { it != "Sin género" }
            .toList().filter { it.second > 0 }.sortedByDescending { it.second }.take(5)
        Triple(artists, genres, weighted.values.sum())
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, "Volver")
            }
            Column(Modifier.weight(1f)) {
                Text("RMusic Lab", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Análisis local de tu biblioteca y tus archivos", color = Tx2, fontSize = 12.sp)
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LabHeader(Icons.Rounded.AutoAwesome, "Auto DJ Pro")
            Text(
                "Construye una secuencia usando BPM, fase aproximada, energía RMS, género, variedad de artistas e historial. Puede alinear la entrada al pulso y ofrecer combinaciones suaves, intercambio gradual de graves por filtros PCM independientes o una entrada con más golpe. La detección de compases sigue siendo estimada, no un downbeat neuronal.",
                color = Tx2, fontSize = 13.sp
            )
            Column(
                Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Estilo de mezcla", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutoDjMode.values().take(2).forEach { mode ->
                        FilterChip(
                            selected = vm.autoDjMode == mode,
                            onClick = { vm.chooseAutoDjMode(mode) },
                            label = { Text(mode.title, fontSize = 12.sp) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutoDjMode.values().drop(2).forEach { mode ->
                        FilterChip(
                            selected = vm.autoDjMode == mode,
                            onClick = { vm.chooseAutoDjMode(mode) },
                            label = { Text(mode.title, fontSize = 12.sp) }
                        )
                    }
                }
                Text(vm.autoDjMode.description, color = Tx2, fontSize = 12.sp)
                Text("Alineación de entrada", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutoDjGrid.values().forEach { grid ->
                        FilterChip(
                            selected = vm.autoDjGrid == grid,
                            onClick = { vm.chooseAutoDjGrid(grid) },
                            label = { Text(grid.title, fontSize = 12.sp) }
                        )
                    }
                }
                Text(vm.autoDjGrid.detail, color = Tx2, fontSize = 11.sp)
                Text("Tolerancia de tempo", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(3, 6, 8).forEach { percent ->
                        FilterChip(
                            selected = vm.autoDjTempoTolerance == percent,
                            onClick = { vm.chooseAutoDjTempoTolerance(percent) },
                            label = { Text("±${percent}%", fontSize = 12.sp) }
                        )
                    }
                }
                Text("Tipo de combinación", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutoDjTransitionStyle.values().forEach { style ->
                        FilterChip(
                            selected = vm.autoDjTransitionStyle == style,
                            onClick = { vm.chooseAutoDjTransitionStyle(style) },
                            label = { Text(style.title, fontSize = 11.sp) }
                        )
                    }
                }
                Text(vm.autoDjTransitionStyle.description, color = Tx2, fontSize = 11.sp)
                FilterChip(
                    selected = vm.autoDjEnergyMatchEnabled,
                    onClick = { vm.setAutoDjEnergyMatch(!vm.autoDjEnergyMatchEnabled) },
                    label = { Text(if (vm.autoDjEnergyMatchEnabled) "Ajuste de energía/estructura activo" else "Ajuste de energía/estructura desactivado", fontSize = 12.sp) }
                )
                Text(
                    "La energía compara RMS estimado del tramo inicial y final. No equivale a LUFS ni garantiza que dos másteres suenen igual de fuertes.",
                    color = Tx2, fontSize = 11.sp
                )
                FilterChip(
                    selected = vm.autoDjVolumeMatchEnabled,
                    onClick = { vm.setAutoDjVolumeMatch(!vm.autoDjVolumeMatchEnabled) },
                    label = { Text(if (vm.autoDjVolumeMatchEnabled) "Balance automático de volumen activo" else "Balance automático de volumen desactivado", fontSize = 12.sp) }
                )
                Text("Corrección máxima durante la mezcla", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2, 4, 6).forEach { db ->
                        FilterChip(
                            selected = vm.autoDjVolumeMaxCorrectionDb == db,
                            onClick = { vm.chooseAutoDjVolumeMaxCorrection(db) },
                            label = { Text("${db} dB", fontSize = 12.sp) }
                        )
                    }
                }
                Text(
                    "Compara el RMS del final y el inicio. Atenúa el tramo más fuerte, nunca amplifica por encima de la ganancia normal y suaviza la entrada/salida según su tendencia de energía. No cambia el volumen físico del teléfono.",
                    color = Tx2, fontSize = 11.sp
                )
                Text("Duración de la transición automática", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 4, 5).forEach { seconds ->
                        FilterChip(
                            selected = vm.autoDjCrossfadeSec == seconds,
                            onClick = { vm.chooseAutoDjCrossfade(seconds) },
                            label = { Text(if (seconds == 0) "Sin mezcla" else "${seconds}s", fontSize = 12.sp) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(6, 8).forEach { seconds ->
                        FilterChip(
                            selected = vm.autoDjCrossfadeSec == seconds,
                            onClick = { vm.chooseAutoDjCrossfade(seconds) },
                            label = { Text("${seconds}s", fontSize = 12.sp) }
                        )
                    }
                }
                Text(
                    "Predeterminado: 5 s. Es independiente del crossfade normal. Si BPM, fase y límite de tempo son compatibles, intenta la alineación elegida; si no, usa una transición suave normal.",
                    color = Tx2, fontSize = 11.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !vm.autoDjWorking && vm.tracks.size >= 2,
                        onClick = { vm.startAutoDj(vm.autoDjMode) },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (vm.autoDjEnabled) "Actualizar sesión" else "Iniciar Auto DJ") }
                    androidx.compose.material3.OutlinedButton(
                        enabled = vm.autoDjEnabled,
                        onClick = { vm.stopAutoDj() }
                    ) { Text("Detener") }
                }
                if (vm.autoDjWorking) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (vm.autoDjProgressTotal > 0) "Analizando ${vm.autoDjProgress}/${vm.autoDjProgressTotal}" else "Preparando sesión",
                                fontSize = 12.sp, fontWeight = FontWeight.Medium
                            )
                            if (vm.autoDjProgressTitle.isNotBlank()) Text(vm.autoDjProgressTitle, color = Tx2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text(vm.autoDjStatus, color = if (vm.autoDjEnabled) Fg else Tx2, fontSize = 12.sp)
                if (vm.autoDjPicks.isNotEmpty()) {
                    Text("Siguiente secuencia", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    vm.autoDjPicks.take(10).forEachIndexed { index, pick ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}.", color = Tx2, fontSize = 12.sp, modifier = Modifier.width(22.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pick.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text("${pick.track.artist} · ${pick.reason}", color = Tx2, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                            }
                            Text(pick.bpm?.let { "$it BPM" } ?: "BPM —", color = Tx2, fontSize = 11.sp)
                        }
                    }
                }
            }

            VocalStudioSection(allTracks, vm)

            LabHeader(Icons.Rounded.GraphicEq, "Audio Inspector")
            Text("Selecciona una canción para inspeccionar su formato y decodificar hasta 45 segundos de audio. El análisis se hace en el teléfono.", color = Tx2, fontSize = 13.sp)
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Buscar canción") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) }
            )
            tracks.forEach { track ->
                Row(
                    Modifier.fillMaxWidth()
                        .softClick(RoundedCornerShape(16.dp)) { selected = track; scan = null; scanError = null; fullWaveformAnalyzing = false }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.MusicNote, null, tint = if (selected?.id == track.id) Fg else Tx2)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (selected?.id == track.id) FontWeight.Bold else FontWeight.Normal)
                        Text(track.artist, color = Tx2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (selected?.id == track.id) Text("Elegida", color = Tx2, fontSize = 11.sp)
                }
            }
            selected?.let { track ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !analyzing && !fullWaveformAnalyzing,
                        onClick = {
                            scan = null
                            scanError = null
                            analyzing = true
                            scope.launch {
                                val result = runCatching { withContext(Dispatchers.IO) { RMusicAudioAnalyzer.analyze(context, track.uri) } }
                                result.onSuccess { if (selected?.id == track.id) scan = it }.onFailure {
                                    if (selected?.id == track.id) scanError = it.message ?: "No se pudo analizar este archivo."
                                }
                                analyzing = false
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.Analytics, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Analizar audio")
                    }
                    if (analyzing) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            } ?: Text("No hay canciones disponibles en la biblioteca.", color = Tx2)
            scanError?.let { Text(it, color = Tx2, fontSize = 13.sp) }
            scan?.let { result -> selected?.let { track ->
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Resultado del análisis", fontWeight = FontWeight.Bold)
                    Text("${result.mime} · ${result.sampleRate} Hz · ${result.channels} canales", color = Tx2, fontSize = 12.sp)
                    Text(if (result.bitrate > 0) "Bitrate declarado: ${result.bitrate / 1000} kb/s" else "Bitrate: no informado por el archivo", color = Tx2, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LabMetric("Pico de muestra", "%.1f dBFS".format(result.peakDbfs))
                        LabMetric("True Peak 4×", "%.1f dBTP".format(result.truePeakDbtp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LabMetric("Loudness integrada", result.integratedLufs?.let { "%.1f LUFS".format(it) } ?: "No disponible")
                        LabMetric("RMS", "%.1f dBFS".format(result.rmsDbfs))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LabMetric("BPM estimado", result.estimatedBpm?.toString() ?: "Sin estimación")
                        LabMetric("Fase inicial", result.beatOffsetMs?.let { "${it} ms" } ?: "Sin fase")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LabMetric("Analizado", "%.0f s".format(result.analyzedSeconds))
                        LabMetric("Canales", result.channels.toString())
                    }
                    if (!result.loudnessSupported) {
                        Text("LUFS integrado disponible en mono y estéreo. Este archivo tiene más de 2 canales y no se calcula para evitar una lectura engañosa.", color = Tx2, fontSize = 11.sp)
                    }
                    Text("LUFS usa ponderación K y compuertas de 400 ms. True Peak usa interpolación FIR 4×; ambas lecturas son estimaciones de RMusic, no una certificación de laboratorio.", color = Tx2, fontSize = 11.sp)
                    val durationSeconds = (track.durationMs / 1000.0).toFloat()
                    val waveformCoversTrack = result.analyzedSeconds >= durationSeconds - 1.5f
                    val canSeekThisTrack = vm.currentId == track.id && (waveformCoversTrack || result.analyzedSeconds > 46f)
                    val seekableDuration = min(track.durationMs, (result.analyzedSeconds * 1000f).toLong())
                    Text(if (waveformCoversTrack) "Forma de onda completa" else "Forma de onda del fragmento", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    WaveformPreview(
                        result.waveform,
                        onFractionTap = if (canSeekThisTrack) { fraction ->
                            vm.seek((fraction * seekableDuration).toLong().coerceIn(0L, seekableDuration))
                        } else null
                    )
                    if (canSeekThisTrack) {
                        Text(
                            if (waveformCoversTrack) "Toca la forma de onda para buscar en toda la canción."
                            else "Toca la forma de onda para buscar dentro del fragmento analizado.",
                            color = Tx2, fontSize = 11.sp
                        )
                    } else if (!waveformCoversTrack) {
                        androidx.compose.material3.OutlinedButton(
                            enabled = !fullWaveformAnalyzing,
                            onClick = {
                                fullWaveformAnalyzing = true
                                scanError = null
                                scope.launch {
                                    val seconds = (track.durationMs / 1000L + 1L).coerceIn(10L, 600L).toInt()
                                    val resultFull = runCatching {
                                        withContext(Dispatchers.IO) { RMusicAudioAnalyzer.analyze(context, track.uri, maxSeconds = seconds) }
                                    }
                                    resultFull.onSuccess { if (selected?.id == track.id) scan = it }.onFailure {
                                        if (selected?.id == track.id) scanError = it.message ?: "No se pudo crear la forma de onda completa."
                                    }
                                    fullWaveformAnalyzing = false
                                }
                            }
                        ) {
                            if (fullWaveformAnalyzing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Rounded.GraphicEq, null)
                            Spacer(Modifier.width(7.dp))
                            Text(if (track.durationMs > 600_000L) "Analizar primeros 10 minutos" else "Crear forma de onda completa")
                        }
                        Text(
                            if (vm.currentId == track.id) "Cuando termine, podrás tocar la onda para buscar." else "Para usar la búsqueda, primero reproduce esta canción.",
                            color = Tx2, fontSize = 11.sp
                        )
                    } else {
                        Text("Para buscar con la onda, reproduce esta canción.", color = Tx2, fontSize = 11.sp)
                    }
                    Text("El BPM es una estimación automática y puede equivocarse con música sincopada, cambios de tempo o intros largas.", color = Tx2, fontSize = 11.sp)
                }
            } }

            LabHeader(Icons.Rounded.Build, "Library Doctor")
            Text("Revisa etiquetas incompletas, duración no válida, archivos que Android no deja abrir y posibles duplicados por título, artista y duración. No borra ni modifica nada.", color = Tx2, fontSize = 13.sp)
            Button(
                enabled = !checkingLibrary && allTracks.isNotEmpty(),
                onClick = {
                    checkingLibrary = true
                    doctor = null
                    scope.launch {
                        val result = runCatching { RMusicLibraryDoctor.inspect(context, allTracks) }
                        result.onSuccess { doctor = it }
                        checkingLibrary = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (checkingLibrary) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.LibraryMusic, null)
                Spacer(Modifier.width(8.dp))
                Text("Analizar biblioteca (${allTracks.size})")
            }
            doctor?.let { report ->
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("${report.total} canciones revisadas", fontWeight = FontWeight.Bold)
                    LabMetric("Títulos incompletos", report.missingTitle.toString())
                    LabMetric("Artistas desconocidos", report.missingArtist.toString())
                    LabMetric("Álbumes vacíos", report.missingAlbum.toString())
                    LabMetric("Duración inválida", report.invalidDuration.toString())
                    LabMetric("Archivos inaccesibles", report.unreadable.toString())
                    LabMetric("Posibles duplicados", report.possibleDuplicates.toString())
                    report.examples.forEach { Text("• $it", color = Tx2, fontSize = 11.sp) }
                }
            }

            LabHeader(Icons.Rounded.GraphicEq, "RMusic Fingerprint")
            Text(
                "Compara firmas espectrales calculadas en este teléfono para encontrar copias de audio aunque tengan nombres distintos. No sube canciones, no borra archivos y no usa Chromaprint ni AcoustID.",
                color = Tx2, fontSize = 13.sp
            )
            Button(
                enabled = !fingerprintScanning && allTracks.count { it.durationMs >= 30_000L } >= 2,
                onClick = {
                    fingerprintScanning = true
                    fingerprintDone = 0
                    fingerprintTotal = 0
                    fingerprintTitle = "Preparando biblioteca…"
                    fingerprintReport = null
                    scope.launch {
                        val result = runCatching {
                            RMusicFingerprint.scanLibrary(context, allTracks) { done, total, title ->
                                fingerprintDone = done
                                fingerprintTotal = total
                                fingerprintTitle = title
                            }
                        }
                        result.onSuccess { fingerprintReport = it }
                            .onFailure { scanError = it.message ?: "No se pudo comparar la huella acústica." }
                        fingerprintScanning = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (fingerprintScanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Search, null)
                Spacer(Modifier.width(8.dp))
                Text(if (fingerprintScanning) "Analizando firmas…" else "Buscar copias por audio")
            }
            if (fingerprintScanning) {
                Text(
                    if (fingerprintTotal > 0) "${fingerprintDone}/${fingerprintTotal} · $fingerprintTitle" else fingerprintTitle,
                    color = Tx2, fontSize = 12.sp
                )
            }
            fingerprintReport?.let { report ->
                Column(
                    Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("${report.scanned} firmas comparadas · ${report.failed} archivos no analizados", fontWeight = FontWeight.SemiBold)
                    if (report.matches.isEmpty()) {
                        Text("No se encontraron copias con suficiente similitud. Esto no garantiza que no existan duplicados.", color = Tx2, fontSize = 12.sp)
                    } else {
                        Text("Posibles copias (${report.matches.size})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        report.matches.forEach { match ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(match.first.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(match.first.artist.ifBlank { "Artista desconocido" }, color = Tx2, fontSize = 11.sp)
                                Text("≈ ${match.similarity}% de similitud · ${match.second.title}", fontSize = 12.sp, color = Tx2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(match.second.artist.ifBlank { "Artista desconocido" }, color = Tx2, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            LabHeader(Icons.Rounded.AutoAwesome, "Music DNA")
            Text("Perfil calculado a partir de reproducciones y favoritos guardados localmente. No usa nube ni envía tu historial.", color = Tx2, fontSize = 13.sp)
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LabMetric("Reproducciones registradas", dna.third.toString())
                Text("Artistas más escuchados", fontWeight = FontWeight.SemiBold)
                if (dna.first.isEmpty()) Text("Aún no hay suficientes datos. Reproduce y guarda canciones en favoritos.", color = Tx2, fontSize = 12.sp)
                dna.first.forEachIndexed { i, pair -> LabRank(i + 1, pair.first, pair.second) }
                Text("Géneros destacados", fontWeight = FontWeight.SemiBold)
                if (dna.second.isEmpty()) Text("Tu biblioteca todavía no tiene géneros suficientes para crear un perfil.", color = Tx2, fontSize = 12.sp)
                dna.second.forEachIndexed { i, pair -> LabRank(i + 1, pair.first, pair.second) }
            }

            LabHeader(Icons.Rounded.AutoAwesome, "Music Memories")
            Text("Tu resumen de escucha, calculado en este teléfono con el historial reciente y los contadores guardados. El historial visible está limitado a las últimas 300 reproducciones.", color = Tx2, fontSize = 13.sp)
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LabMetric("Hoy", memories.todayPlays.toString())
                    LabMetric("7 días", memories.last7DaysPlays.toString())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LabMetric("30 días", memories.last30DaysPlays.toString())
                    LabMetric("Total registrado", memories.lifetimePlays.toString())
                }
                LabMetric("Días activos (30 días)", memories.activeDays30.toString())
                Text("Canciones más reproducidas en los últimos 30 días", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (memories.topTrackIds30.isEmpty()) {
                    Text("Todavía no hay reproducciones recientes suficientes.", color = Tx2, fontSize = 12.sp)
                } else memories.topTrackIds30.forEachIndexed { index, item ->
                    val track = trackById[item.first]
                    if (track != null) LabRank(index + 1, "${track.title} · ${track.artist}", item.second)
                    else LabRank(index + 1, "Canción de la biblioteca no disponible", item.second)
                }
                Text(
                    memories.busiestHour?.let { "Hora con más actividad: ${it.toString().padStart(2, '0')}:00 (${memories.busiestHourCount} reproducciones registradas)" }
                        ?: "Aún no hay suficiente historial para detectar tu hora de escucha más activa.",
                    color = Tx2, fontSize = 12.sp
                )
            }

            Text("Pendiente de esta línea de desarrollo: integración Chromaprint/AcoustID, Chromecast, control remoto entre dispositivos, sincronización local y fuentes SMB/WebDAV. La firma espectral de RMusic es una comparación experimental local y no sustituye esos servicios.", color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun LabHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Fg, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(9.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
private fun LabMetric(label: String, value: String) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, color = Tx2, fontSize = 11.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

@Composable
private fun LabRank(rank: Int, name: String, score: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$rank.", color = Tx2, modifier = Modifier.width(24.dp), fontSize = 12.sp)
        Text(name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        Text(score.toString(), color = Tx2, fontSize = 12.sp)
    }
}

@Composable
private fun WaveformPreview(values: List<Float>, onFractionTap: ((Float) -> Unit)? = null) {
    val fgColor = Fg
    val gesture = if (onFractionTap != null) Modifier.pointerInput(values, onFractionTap) {
        detectTapGestures { tap ->
            if (size.width > 0) onFractionTap((tap.x / size.width).coerceIn(0f, 1f))
        }
    } else Modifier
    Canvas(Modifier.fillMaxWidth().height(76.dp).then(gesture)) {
        if (values.isEmpty()) return@Canvas
        val step = size.width / values.size
        val barWidth = max(1f, step * 0.58f)
        values.forEachIndexed { index, value ->
            val h = size.height * value.coerceIn(0.04f, 1f) * 0.9f
            val x = index * step + (step - barWidth) / 2f
            drawLine(
                color = fgColor.copy(alpha = 0.38f + value * 0.62f),
                start = Offset(x + barWidth / 2f, (size.height - h) / 2f),
                end = Offset(x + barWidth / 2f, (size.height + h) / 2f),
                strokeWidth = barWidth,
                cap = StrokeCap.Round
            )
        }
    }
}
