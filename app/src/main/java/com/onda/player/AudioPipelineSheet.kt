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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Chip técnico del archivo actual. La lectura de metadatos se hace fuera del hilo de interfaz. */
@Composable
internal fun AudioSpecsRow(vm: PlayerVM, track: Track, compact: Boolean = false) {
    val context = LocalContext.current
    val spec by produceState<TrackAudioSpec?>(null, track.id, track.size, track.durationMs, track.uri) {
        value = readTrackAudioSpec(context.applicationContext, track)
    }
    var showInfo by remember(track.id) { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 20.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.10f))
                .softClick(RoundedCornerShape(50)) { showInfo = true }
                .padding(horizontal = if (compact) 12.dp else 15.dp, vertical = if (compact) 6.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.GraphicEq, contentDescription = "Información de audio", tint = Color.White.copy(0.85f), modifier = Modifier.size(14.dp))
            Spacer(Modifier.size(7.dp))
            Text(
                spec?.shortLabel ?: "Consultando formato de audio…",
                fontSize = if (compact) 10.sp else 11.sp,
                color = Color.White.copy(0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (showInfo) AudioPipelineInfoSheet(vm, track, spec) { showInfo = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioPipelineInfoSheet(
    vm: PlayerVM,
    track: Track,
    spec: TrackAudioSpec?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // Mantiene el snapshot de la cola actualizado mientras el inspector está abierto.
    DisposableEffect(vm) {
        vm.watchQueue(true)
        onDispose { vm.watchQueue(false) }
    }
    val output by produceState("Consultando salida de audio…", track.id) {
        value = withContext(Dispatchers.IO) { currentAudioOutputLabel(context.applicationContext) }
    }

    OBottomSheet(
        onDismiss,
        containerColor = Color(0xFF222222),
        contentColor = Color.White,
        forceDark = true,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = Color.White, modifier = Modifier.size(23.dp))
                Spacer(Modifier.size(10.dp))
                Text("Información de audio", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            PipelineSection("Biblioteca", "Cola actual · ${track.title}") {
                val total = vm.queueIds.size
                val pos = if (total > 0) "${(vm.queueIndex + 1).coerceAtMost(total)} / $total" else "Posición no disponible"
                PipelineLine("Posición", pos)
            }
            PipelineSection("Pista", spec?.codec ?: "Leyendo metadatos…") {
                if (spec != null) {
                    PipelineLine("Calidad de origen", when { spec.hiRes -> "Hi-Res sin pérdida"; spec.lossless -> "Sin pérdida"; else -> "Con pérdida o no verificada" })
                    if (spec.channels > 0) PipelineLine("Canales", if (spec.channels == 1) "Mono" else "${spec.channels} canales")
                    if (spec.bitrate > 0) PipelineLine("Bitrate de origen", "${if (spec.bitrateEstimated) "≈" else ""}${spec.bitrate / 1000} kbps${if (spec.bitrateEstimated) " · estimado por tamaño" else ""}")
                    if (spec.sampleRate > 0) PipelineLine("Frecuencia", "${formatHz(spec.sampleRate)} kHz")
                    spec.sourceBits?.let { PipelineLine("Profundidad de origen", "$it bit") }
                    if (spec.mime.isNotBlank()) PipelineLine("MIME", spec.mime)
                } else {
                    PipelineLine("Formato", "El contenedor no expuso los metadatos")
                }
            }
            PipelineSection("Calidad automática", AudioRuntimeInfo.qualityRoute) {
                PipelineLine("Bit-perfect", when {
                    !AudioRuntimeInfo.bitPerfectActive -> "No activo · ruta PCM de alta calidad disponible"
                    AudioRuntimeInfo.bitPerfectVerified -> "Activo · formato exacto confirmado por AudioTrack"
                    else -> "Solicitud aceptada · verificando PCM del decoder y AudioTrack"
                })
                if (AudioRuntimeInfo.bitPerfectActive) {
                    val outputEncoding = when (AudioRuntimeInfo.bitPerfectExpectedEncoding) {
                        C.ENCODING_PCM_16BIT -> "PCM 16-bit"
                        C.ENCODING_PCM_24BIT -> "PCM 24-bit packed"
                        C.ENCODING_PCM_32BIT -> "PCM 32-bit"
                        C.ENCODING_PCM_FLOAT -> "PCM Float32"
                        else -> "PCM"
                    }
                    PipelineLine("Formato solicitado", "$outputEncoding · ${formatHz(AudioRuntimeInfo.bitPerfectExpectedSampleRate)} kHz · ${AudioRuntimeInfo.bitPerfectExpectedChannels} canales")
                    PipelineLine("PCM del decoder", "${AudioRuntimeInfo.bitPerfectInputMismatch.ifBlank { "Coincidencia exacta pendiente de confirmación" }}")
                    PipelineLine("Procesamiento", "EQ, Bass Boost, ReplayGain, HRTF, control de velocidad y crossfade omitidos para conservar las muestras")
                } else {
                    PipelineLine("Hi-Res", "Conserva la profundidad y frecuencia que entrega el decoder; Float32 para DSP cuando la entrada es PCM24/32 y el formato lo permite")
                    PipelineLine("AAC / MP3 / Opus", "Decodificación PCM normal de buena calidad; sin convertir un archivo con pérdida en falso Hi-Res")
                }
            }
            PipelineSection("Decodificador", AudioRuntimeInfo.decoderName) {
                PipelineLine("Motor", "Media3 · Android")
            }
            PipelineSection("DSP de RMusic", "OndaAudioProcessor · Float32 cuando es necesario para Hi-Res") {
                val rate = AudioRuntimeInfo.dspSampleRate
                PipelineLine("PCM procesado", if (rate > 0) "${formatHz(rate)} kHz · ${AudioRuntimeInfo.pcmEncoding}" else "Esperando primera trama PCM")
                PipelineLine("Canales", AudioRuntimeInfo.channelCount.takeIf { it > 0 }?.toString() ?: "No disponible")
                PipelineLine("Ecualizador", if (Fx.eqOn) "Activado · ${Fx.presetName} · 10 bandas" else "Desactivado · 10 bandas disponibles")
                if (Fx.eqOn) PipelineLine("Ganancias", Fx.levels.mapIndexed { i, v -> "${Fx.freqs.getOrElse(i) { 0 }} Hz ${if (v >= 0) "+" else ""}%.1f".format(v / 100f) }.joinToString(" · "))
                PipelineLine("Bass Boost", if (Fx.bassStr > 0) "+%.1f dB hasta ${Fx.bassHz} Hz".format(Fx.bassStr / 1000f * 9f) else "Desactivado")
                PipelineLine("Graves / agudos", "${Fx.toneBass} dB / ${Fx.toneTreble} dB")
                PipelineLine("Balance", "${(Fx.balance * 100).toInt()}%")
                PipelineLine("Anchura estéreo", "${Fx.stereoWidth}%")
                PipelineLine("Reverberación", "${Fx.revNames.getOrElse(Fx.revIdx) { "Desactivada" }} · ${Fx.reverbIntensity}%")
                PipelineLine("HRTF / 8D", when { Fx.audio8dEnabled -> "Audio 8D · ${Fx.audio8dIntensity}%"; Fx.hrtfActive -> "HRTF · ${Fx.hrtfIntensity}%"; else -> "Desactivado" })
            }
            PipelineSection("Transición", "Crossfade") {
                PipelineLine("Duración automática", if (AppSettings.crossfadeSec > 0) "${AppSettings.crossfadeSec} s" else "Desactivada · cambio manual con fundido corto")
            }
            PipelineSection("Control de volumen", "Media3 / AudioTrack") {
                PipelineLine("Preamp / ReplayGain", "${Fx.loudGain / 100f} dB${if (AppSettings.replayGainEnabled) " · ReplayGain activo" else ""}")
                PipelineLine("Volumen", "Controlado por RMusic y Android")
            }
            PipelineSection("Compatibilidad Hi-Res", "Objetivo: hasta ${HiRes.TARGET_MAX_SOURCE_BITRATE_KBPS} kbps · RMusic no recorta el bitrate de origen") {
                PipelineLine("Importante", "El códec del archivo y la salida Android/DAC deben admitir su frecuencia y profundidad. El bitrate de origen no garantiza que la salida sea bit-perfect.")
            }
            PipelineSection("Salida · dispositivos conectados", output) {
                val outRate = AudioRuntimeInfo.outputSampleRate
                val outChannels = AudioRuntimeInfo.outputChannels
                PipelineLine("AudioTrack", if (outRate > 0) "${formatHz(outRate)} kHz · ${AudioRuntimeInfo.outputEncoding} · ${if (outChannels > 0) "$outChannels canales" else "canales no expuestos"}" else "Esperando inicialización de AudioTrack")
                PipelineLine("Búfer configurado", if (AudioRuntimeInfo.outputBufferBytes > 0) "${AudioRuntimeInfo.outputBufferBytes} bytes · aprox. %.1f ms".format(AudioRuntimeInfo.outputBufferMs) else "No disponible")
                PipelineLine("Latencia total", "No equivale al tamaño del búfer; Android no expone una lectura total fiable aquí")
                PipelineLine("Offload", if (AudioRuntimeInfo.outputOffload) "Activado por la ruta de salida" else "Desactivado · procesamiento PCM activo")
            }
        }
    }
}

@Composable
private fun PipelineSection(title: String, headline: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(headline, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.94f))
        Spacer(Modifier.height(3.dp))
        content()
    }
}

@Composable
private fun PipelineLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, fontSize = 11.sp, color = Color.White.copy(0.55f))
        Text(value, fontSize = 13.sp, color = Color.White.copy(0.92f))
    }
}

private fun formatHz(value: Int): String = if (value % 1000 == 0) (value / 1000).toString() else "%.1f".format(value / 1000f)
