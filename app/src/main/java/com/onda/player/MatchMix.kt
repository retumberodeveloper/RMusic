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
import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val MixBg: Color get() = you(Color(0xFF111216)) { surface }
private val MixCard: Color get() = you(Color(0xFF1D2026)) { surfaceContainerHigh }
private val DeckA: Color get() = you(Color(0xFF7DE6B0)) { primary }
private val DeckB: Color get() = you(Color(0xFFFFB66E)) { tertiary }

/** Persiste el perfil calculado sin exponer AudioScanResult en una API pública. */
private fun persistMatchMixAnalysisCache(
    profiles: SharedPreferences,
    track: Track,
    result: AudioScanResult,
) {
    val openingBuild = (result.secondHalfRmsDbfs - result.firstHalfRmsDbfs)
        .takeIf { it.isFinite() } ?: 0f
    val endingFade = -openingBuild
    val key = result.harmonicKey
    val raw = "${track.size}:${result.estimatedBpm ?: 0}:${result.beatOffsetMs ?: -1L}:" +
        "${result.firstHalfRmsDbfs}:${result.secondHalfRmsDbfs}:$openingBuild:$endingFade:" +
        "${key?.root ?: -1}:${if (key?.major == true) 1 else 0}:${key?.confidence ?: 0f}"
    profiles.edit().putString(track.id.toString(), raw).apply()
}

/** Editor de dos decks accesible directamente desde la pantalla del reproductor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchMixSheet(vm: PlayerVM, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mixPrefs = remember(context) { context.getSharedPreferences("onda", Context.MODE_PRIVATE) }
    val library = vm.tracks
    var trackA by remember(vm.currentId, vm.matchMixRevision, library) {
        val savedId = mixPrefs.getLong("matchmix_track_a_id", Long.MIN_VALUE)
        mutableStateOf(
            vm.currentId?.let { current -> library.firstOrNull { it.id == current } }
                ?: library.firstOrNull { it.id == savedId }
                ?: library.firstOrNull()
        )
    }
    var trackB by remember(vm.currentId, vm.matchMixRevision, library) {
        val savedId = mixPrefs.getLong("matchmix_track_b_id", Long.MIN_VALUE)
        val outgoingId = trackA?.id ?: vm.currentId
        mutableStateOf(
            library.firstOrNull { it.id == savedId && it.id != outgoingId }
                ?: library.firstOrNull { it.id != outgoingId }
        )
    }
    var autoMixMode by remember { mutableStateOf(mixPrefs.getBoolean("matchmix_automix", false)) }
    var autoMixContinuous by remember { mutableStateOf(mixPrefs.getBoolean("matchmix_auto_continue", true)) }
    var autoMixAnalyzing by remember { mutableStateOf(false) }
    var autoMixProgress by remember { mutableIntStateOf(0) }
    var autoMixTotal by remember { mutableIntStateOf(0) }
    var autoMixTitle by remember { mutableStateOf("") }
    var autoMixRecommendation by remember { mutableStateOf<MatchMixAutoRecommendation?>(null) }
    var autoMixRequest by remember { mutableIntStateOf(mixPrefs.getInt("matchmix_auto_request", 0)) }
    var pickerDeck by remember { mutableIntStateOf(0) }
    var pickerOpen by remember { mutableStateOf(false) }
    var startA by remember(trackA?.id) {
        val belongsToThisTrack = mixPrefs.getLong("matchmix_track_a_id", Long.MIN_VALUE) == trackA?.id
        val saved = if (belongsToThisTrack) mixPrefs.getLong("matchmix_start_a_ms", -1L) else -1L
        mutableLongStateOf(if (saved >= 0L && trackA != null) saved.coerceIn(0L, (trackA!!.durationMs - 1L).coerceAtLeast(0L)) else if (trackA?.id == vm.currentId) (vm.position() + 2_000L).coerceAtMost((trackA?.durationMs ?: 2_000L) - 500L) else ((trackA?.durationMs ?: 0L) * 0.64).toLong())
    }
    var startB by remember(trackB?.id) {
        val belongsToThisTrack = mixPrefs.getLong("matchmix_track_b_id", Long.MIN_VALUE) == trackB?.id
        val saved = if (belongsToThisTrack) mixPrefs.getLong("matchmix_start_b_ms", -1L) else -1L
        mutableLongStateOf(if (saved >= 0L && trackB != null) saved.coerceIn(0L, (trackB!!.durationMs - 1L).coerceAtLeast(0L)) else ((trackB?.durationMs ?: 0L) * 0.07).toLong())
    }
    var durationMode by remember { mutableStateOf(mixPrefs.getString("matchmix_duration_mode", "Segundos") ?: "Segundos") }
    var bars by remember { mutableIntStateOf(mixPrefs.getInt("matchmix_bars", 2).coerceIn(1, 8)) }
    // Duración editable cada 0.5 s. Se guarda al mover el control, sin depender de "Probar mezcla".
    var durationMsSetting by remember { mutableIntStateOf(mixPrefs.getInt("matchmix_duration_ms", 6_000).coerceIn(500, 20_000)) }
    var style by remember {
        mutableStateOf(
            AutoDjTransitionStyle.entries.firstOrNull { it.name == mixPrefs.getString("matchmix_style", null) }
                ?: AutoDjTransitionStyle.AUTO
        )
    }
    var analyzing by remember { mutableStateOf(false) }
    var volumeCorrection by remember { mutableIntStateOf(mixPrefs.getInt("matchmix_volume_correction_db", 4).coerceIn(0, 8)) }
    val scope = rememberCoroutineScope()
    var resultA by remember { mutableStateOf<AudioScanResult?>(null) }
    var resultB by remember { mutableStateOf<AudioScanResult?>(null) }
    var analyzedA by remember { mutableLongStateOf(-1L) }
    var analyzedB by remember { mutableLongStateOf(-1L) }
    var analysisError by remember { mutableStateOf<String?>(null) }

    fun persistDuration(valueMs: Int = durationMsSetting) {
        mixPrefs.edit().putInt("matchmix_duration_ms", valueMs.coerceIn(500, 20_000)).apply()
    }
    fun persistPair(a: Track?, b: Track?) {
        mixPrefs.edit()
            .putLong("matchmix_track_a_id", a?.id ?: Long.MIN_VALUE)
            .putLong("matchmix_track_b_id", b?.id ?: Long.MIN_VALUE)
            .apply()
    }
    fun persistStartA(value: Long) { mixPrefs.edit().putLong("matchmix_start_a_ms", value.coerceAtLeast(0L)).apply() }
    fun persistStartB(value: Long) { mixPrefs.edit().putLong("matchmix_start_b_ms", value.coerceAtLeast(0L)).apply() }

    suspend fun analyzeSelectedPair(a: Track, b: Track, atA: Long, atB: Long): Pair<AudioScanResult, AudioScanResult> = withContext(Dispatchers.IO) {
        val first = RMusicAudioAnalyzer.analyze(context, a.uri, maxSeconds = 10, startAtMs = atA)
        val second = RMusicAudioAnalyzer.analyze(context, b.uri, maxSeconds = 10, startAtMs = atB)
        val profiles = context.getSharedPreferences(AUTODJ_PROFILE_PREFS, 0)
        persistMatchMixAnalysisCache(profiles, a, first)
        persistMatchMixAnalysisCache(profiles, b, second)
        first to second
    }

    // Las ondas y el análisis aparecen automáticamente al abrir o cambiar una canción/punto.
    // El debounce evita decodificar audio repetidamente mientras el usuario arrastra los controles.
    LaunchedEffect(trackA?.id, trackB?.id, startA, startB) {
        val a = trackA
        val b = trackB
        if (a == null || b == null || a.id == b.id) {
            resultA = null; resultB = null; analyzedA = -1L; analyzedB = -1L
            return@LaunchedEffect
        }
        delay(400)
        analyzing = true
        analysisError = null
        resultA = null
        resultB = null
        val requestedA = startA
        val requestedB = startB
        try {
            val pair = analyzeSelectedPair(a, b, requestedA, requestedB)
            resultA = pair.first
            resultB = pair.second
            analyzedA = requestedA
            analyzedB = requestedB
            if (pair.first.estimatedBpm == null && pair.second.estimatedBpm == null) {
                analysisError = "No se detectó un pulso estable. Las ondas siguen disponibles para mezclar manualmente."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            analysisError = "No se pudieron analizar las ondas: ${error.message ?: "archivo no compatible"}"
        } finally {
            analyzing = false
        }
    }


    val bpmA = resultA?.estimatedBpm
    val bpmB = resultB?.estimatedBpm
    val averageBpm = when {
        bpmA != null && bpmB != null -> (bpmA + bpmB) / 2f
        bpmA != null -> bpmA.toFloat()
        bpmB != null -> bpmB.toFloat()
        else -> null
    }
    val mixDurationMs = if (durationMode == "Compases") {
        MatchMixMath.durationForBars(bpmA, bpmB, bars) ?: durationMsSetting.toLong()
    } else durationMsSetting.toLong()
    val pointsAnalyzed = resultA != null && resultB != null && analyzedA == startA && analyzedB == startB
    val tempoDelta = if (bpmA != null && bpmB != null) abs(bpmA - bpmB) else null
    val suggestedSpeed = if (bpmA != null && bpmB != null) {
        AutoDjBeatMatch.playbackSpeed(1f, bpmA, bpmB, 6)
    } else null
    val suggestedAdjustment = suggestedSpeed?.let { (it * 100f - 100f).toInt() }

    // AutoMix compara varias ventanas internas de salida y de introducción, incluyendo fase de pulso,
    // armonía, contorno de energía, groove y calidad de sección. No fuerza una pareja débil.
    LaunchedEffect(vm.matchMixEnabled, autoMixMode, autoMixContinuous, trackA?.id, autoMixRequest, library.size) {
        if (!vm.matchMixEnabled || !autoMixMode) return@LaunchedEffect
        val alreadyPlannedRequest = mixPrefs.getInt("matchmix_auto_planned_request", Int.MIN_VALUE)
        if (autoMixContinuous && mixPrefs.getBoolean("matchmix_auto_session_initialized", false) &&
            alreadyPlannedRequest == autoMixRequest) return@LaunchedEffect
        val outgoing = trackA ?: return@LaunchedEffect
        if (library.size < 2) {
            analysisError = "Se necesitan al menos dos canciones locales para AutoMix."
            return@LaunchedEffect
        }
        autoMixAnalyzing = true
        PlaybackService.disarmMatchMix()
        autoMixRecommendation = null
        analysisError = null
        autoMixProgress = 0
        autoMixTotal = 0
        try {
            val recentToAvoid = vm.history.take(3).map { it.first }.filter { it != outgoing.id }.toSet()
            val initialCandidates = library.filter { it.id != outgoing.id && it.id !in recentToAvoid }
                .ifEmpty { library.filter { it.id != outgoing.id } }
            val recommendation = RMusicMatchMixAutoPlanner.choose(
                context, outgoing, initialCandidates, excludedIds = recentToAvoid
            ) { done, total, title ->
                autoMixProgress = done
                autoMixTotal = total
                autoMixTitle = title
            }
            if (recommendation == null) {
                analysisError = "No se pudo analizar una combinación fiable. Puedes elegir B manualmente."
            } else {
                autoMixRecommendation = recommendation
                trackB = recommendation.track
                startA = recommendation.outgoingPointMs
                startB = recommendation.incomingPointMs
                persistPair(outgoing, recommendation.track)
                persistStartA(recommendation.outgoingPointMs)
                persistStartB(recommendation.incomingPointMs)
                if (autoMixContinuous) {
                    mixPrefs.edit().putBoolean("matchmix_auto_continue", true)
                        .putBoolean("matchmix_auto_session_initialized", true)
                        .putInt("matchmix_auto_planned_request", autoMixRequest).apply()
                    vm.setMatchMixAutoContinue(true)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            analysisError = "AutoMix no pudo analizar la biblioteca: ${error.message ?: "error de lectura"}"
        } finally {
            autoMixAnalyzing = false
        }
    }

    // Cada cambio relevante guarda y arma la mezcla. No hay botón "Hacer mezcla".
    LaunchedEffect(vm.matchMixEnabled, trackA?.id, trackB?.id, startA, startB, mixDurationMs, style, durationMode, bars, volumeCorrection, autoMixMode, autoMixContinuous, autoMixAnalyzing, durationMsSetting) {
        if (!vm.matchMixEnabled) {
            PlaybackService.disarmMatchMix()
            return@LaunchedEffect
        }
        val a = trackA
        val b = trackB
        if (a == null || b == null || a.id == b.id || autoMixAnalyzing) return@LaunchedEffect
        delay(180)
        mixPrefs.edit()
            .putInt("matchmix_volume_correction_db", volumeCorrection)
            .putInt("matchmix_duration_ms", durationMsSetting)
            .putString("matchmix_duration_mode", durationMode)
            .putInt("matchmix_bars", bars)
            .putString("matchmix_style", style.name)
            .putLong("matchmix_start_a_ms", startA)
            .putLong("matchmix_start_b_ms", startB)
            .putLong("matchmix_track_a_id", a.id)
            .putLong("matchmix_track_b_id", b.id)
            .putBoolean("matchmix_automix", autoMixMode)
            .putBoolean("matchmix_auto_continue", autoMixMode && autoMixContinuous)
            .apply()
        vm.startMatchMix(a, b, startA, startB, mixDurationMs, style)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MixBg,
        contentColor = Color.White,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.28f)) },
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.94f).verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("MATCHMIX STUDIO", color = DeckA, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Text("Editor de mezcla", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Text("Elige dos canciones y diseña cómo se cruzan.", color = Color.White.copy(0.62f), fontSize = 13.sp)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White.copy(0.8f))
                }
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MixCard).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("MatchMix", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (vm.matchMixEnabled) "Mezclas automáticas y manuales activas" else "Desactivado · el reproductor sigue normalmente",
                            color = Color.White.copy(0.58f), fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = vm.matchMixEnabled,
                        onCheckedChange = { enabled ->
                            vm.setMatchMixEnabled(enabled)
                            if (!enabled) {
                                autoMixMode = false
                                autoMixContinuous = false
                                autoMixAnalyzing = false
                                mixPrefs.edit().putBoolean("matchmix_automix", false)
                                    .putBoolean("matchmix_auto_continue", false).apply()
                            }
                        },
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                Text("Modo de mezcla", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !autoMixMode,
                        enabled = vm.matchMixEnabled,
                        onClick = {
                            autoMixMode = false
                            autoMixContinuous = false
                            vm.setMatchMixAutoContinue(false)
                            mixPrefs.edit().putBoolean("matchmix_automix", false).putBoolean("matchmix_auto_continue", false).apply()
                        },
                        label = { Text("Manual") },
                    )
                    FilterChip(
                        selected = autoMixMode,
                        enabled = vm.matchMixEnabled,
                        onClick = {
                            autoMixMode = true
                            autoMixContinuous = true
                            mixPrefs.edit().putBoolean("matchmix_automix", true)
                                .putBoolean("matchmix_auto_continue", true)
                                .putBoolean("matchmix_auto_session_initialized", false)
                                .remove("matchmix_auto_last_planned_a").apply()
                            vm.setMatchMixAutoContinue(true)
                            autoMixRequest++
                            mixPrefs.edit().putInt("matchmix_auto_request", autoMixRequest).apply()
                        },
                        label = { Text("AutoMix inteligente") },
                        leadingIcon = if (autoMixMode) ({ Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp)) }) else null,
                    )
                }
                if (!vm.matchMixEnabled) {
                    Text("Activa MatchMix para volver a armar transiciones. Las canciones normales y la cola del reproductor no se detienen.", color = DeckB, fontSize = 12.sp)
                }
                Text(
                    if (autoMixMode) "AutoMix busca secciones útiles de salida y entrada. Compara tonalidad, groove, energía, estabilidad de sección y fase del pulso; BPM no decide por sí solo. Si no encuentra una pareja suficientemente compatible, deja seguir la cola normal."
                    else "Selecciona A y B. La configuración se guarda y queda armada automáticamente; no necesitas iniciar la mezcla desde aquí.",
                    color = Color.White.copy(0.62f), fontSize = 12.sp
                )
                if (autoMixMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Continuar AutoMix automáticamente", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("Al terminar cada cruce, buscará otra pareja y actualizará A/B.", color = Color.White.copy(0.55f), fontSize = 11.sp)
                        }
                        Switch(
                            checked = autoMixContinuous,
                            enabled = vm.matchMixEnabled,
                            onCheckedChange = { enabled ->
                                autoMixContinuous = enabled
                                mixPrefs.edit().putBoolean("matchmix_auto_continue", enabled)
                                    .putBoolean("matchmix_auto_session_initialized", false).apply()
                                vm.setMatchMixAutoContinue(enabled)
                                if (enabled) {
                                    autoMixRequest++
                                    mixPrefs.edit().putInt("matchmix_auto_request", autoMixRequest).apply()
                                }
                            },
                        )
                    }
                    Text(vm.matchMixAutoStatus, color = DeckA.copy(alpha = 0.9f), fontSize = 11.sp)
                    if (autoMixAnalyzing) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = DeckA, strokeWidth = 2.dp)
                            Text("Buscando una combinación ${autoMixProgress}/${autoMixTotal.coerceAtLeast(1)} ${autoMixTitle}", color = Color.White.copy(0.72f), fontSize = 11.sp)
                        }
                    } else if (autoMixRecommendation != null) {
                        val rec = autoMixRecommendation!!
                        Text("Compatibilidad musical: ${rec.scorePercent}%", color = DeckA, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("${rec.explanation} · BPM ${rec.bpmPercent}% · armonía ${rec.harmonyPercent}% · fase ${rec.phasePercent}% · groove ${rec.groovePercent}% · energía ${rec.energyPercent}% · sección ${rec.sectionPercent}%", color = Color.White.copy(0.62f), fontSize = 11.sp)
                        TextButton(onClick = {
                            mixPrefs.edit().putBoolean("matchmix_auto_session_initialized", false).apply()
                            autoMixRequest++
                            mixPrefs.edit().putInt("matchmix_auto_request", autoMixRequest).apply()
                        }) { Text("Buscar otra combinación") }
                    } else if (analysisError != null) {
                        Text(analysisError!!, color = DeckB, fontSize = 11.sp)
                    }
                }
            }

            if (library.isEmpty()) {
                Text("No hay canciones locales disponibles para crear una mezcla.", color = DeckB, fontSize = 13.sp)
            }
            DeckSelectorCard("DECK A · SALE", trackA, DeckA, startA, onChoose = {
                pickerDeck = 0; pickerOpen = true
            })
            DeckSelectorCard("DECK B · ENTRA", trackB, DeckB, startB, onChoose = {
                pickerDeck = 1; pickerOpen = true
            })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    val oldA = trackA; trackA = trackB; trackB = oldA
                    val oldStart = startA; startA = startB; startB = oldStart
                    resultA = null; resultB = null; analyzedA = -1L; analyzedB = -1L
                    persistPair(trackA, trackB); persistStartA(startA); persistStartB(startB)
                }, enabled = trackA != null && trackB != null) {
                    Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp)); Text("Intercambiar canciones")
                }
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MixCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = DeckA)
                    Spacer(Modifier.width(8.dp))
                    Text("Vista de transición", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(if (resultA != null && resultB != null) "2 fragmentos" else "Vista previa", color = Color.White.copy(0.48f), fontSize = 11.sp)
                }
                MatchMixWaveform(
                    waveformA = resultA?.waveform.orEmpty(),
                    waveformB = resultB?.waveform.orEmpty(),
                    startAFraction = (startA.toFloat() / (trackA?.durationMs?.coerceAtLeast(1L) ?: 1L)).coerceIn(0f, 1f),
                    startBFraction = (startB.toFloat() / (trackB?.durationMs?.coerceAtLeast(1L) ?: 1L)).coerceIn(0f, 1f),
                    durationFractionA = (mixDurationMs.toFloat() / (trackA?.durationMs?.coerceAtLeast(1L) ?: 1L)).coerceIn(0.005f, 0.70f),
                    durationFractionB = (mixDurationMs.toFloat() / (trackB?.durationMs?.coerceAtLeast(1L) ?: 1L)).coerceIn(0.005f, 0.70f),
                    trackADurationMs = trackA?.durationMs ?: 1L,
                    trackBDurationMs = trackB?.durationMs ?: 1L,
                    analyzed = pointsAnalyzed,
                    seedA = trackA?.id ?: 1L,
                    seedB = trackB?.id ?: 2L,
                    onStartAChange = { fraction ->
                        val value = MatchMixMath.positionForWaveformDrag(fraction, trackA?.durationMs ?: 1L)
                        startA = value; persistStartA(value); analyzedA = -1L
                    },
                    onStartBChange = { fraction ->
                        val value = MatchMixMath.positionForWaveformDrag(fraction, trackB?.durationMs ?: 1L)
                        startB = value; persistStartB(value); analyzedB = -1L
                    },
                )
                Text(
                    when {
                        pointsAnalyzed -> "Ondas reales · A sale / B entra · duración ${String.format("%.1f", mixDurationMs / 1000f)} s"
                        analyzing -> "Generando las dos ondas automáticamente…"
                        resultA != null && resultB != null -> "Ondas reales disponibles · BPM no concluyente"
                        analysisError != null -> "Vista de referencia · ${analysisError}"
                        else -> "Cargando mini espectro de las dos pistas…"
                    },
                    color = Color.White.copy(0.55f), fontSize = 11.sp
                )
                Text("Arrastra la línea verde para mover A y la naranja para mover B.", color = Color.White.copy(0.48f), fontSize = 10.sp)
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MixCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Puntos de entrada", fontWeight = FontWeight.SemiBold)
                Text("La mezcla empieza en A · ${fmt(startA)}", color = DeckA, fontSize = 13.sp)
                Slider(
                    value = startA.toFloat(),
                    onValueChange = { value -> startA = value.toLong(); persistStartA(value.toLong()); analyzedA = -1L },
                    valueRange = 0f..(trackA?.durationMs?.coerceAtLeast(1L)?.toFloat() ?: 1f),
                    colors = SliderDefaults.colors(thumbColor = DeckA, activeTrackColor = DeckA, inactiveTrackColor = Color.White.copy(0.18f)),
                    enabled = trackA != null,
                )
                Text("B entra desde · ${fmt(startB)}", color = DeckB, fontSize = 13.sp)
                Slider(
                    value = startB.toFloat(),
                    onValueChange = { value -> startB = value.toLong(); persistStartB(value.toLong()); analyzedB = -1L },
                    valueRange = 0f..(trackB?.durationMs?.coerceAtLeast(1L)?.toFloat() ?: 1f),
                    colors = SliderDefaults.colors(thumbColor = DeckB, activeTrackColor = DeckB, inactiveTrackColor = Color.White.copy(0.18f)),
                    enabled = trackB != null,
                )
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MixCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Crossfade", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${String.format("%.1f", mixDurationMs / 1000f)} s", color = DeckA, fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Segundos", "Compases").forEach { option ->
                        FilterChip(
                            selected = durationMode == option,
                            onClick = {
                                durationMode = option
                                mixPrefs.edit().putString("matchmix_duration_mode", option).apply()
                            },
                            label = { Text(option) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = DeckA.copy(0.2f), selectedLabelColor = DeckA),
                        )
                    }
                }
                if (durationMode == "Segundos") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Duración de la mezcla", color = Color.White.copy(0.78f), fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${String.format("%.1f", durationMsSetting / 1000f)} s", color = DeckA, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = durationMsSetting / 1000f,
                        onValueChange = { raw ->
                            val snapped = MatchMixMath.snapDurationMs(raw)
                            durationMsSetting = snapped
                            persistDuration(snapped)
                        },
                        valueRange = 0.5f..20f,
                        steps = 38,
                        colors = SliderDefaults.colors(thumbColor = DeckA, activeTrackColor = DeckA, inactiveTrackColor = Color.White.copy(0.18f)),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("0.5 s", color = Color.White.copy(0.42f), fontSize = 10.sp)
                        Text("20 s", color = Color.White.copy(0.42f), fontSize = 10.sp)
                    }
                } else {
                    Text("Duración por compases", color = Color.White.copy(0.78f), fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1, 2, 4, 8).forEach { count ->
                            FilterChip(
                                selected = bars == count,
                                onClick = {
                                    bars = count
                                    mixPrefs.edit().putInt("matchmix_bars", count).apply()
                                },
                                label = { Text("$count") },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = DeckA.copy(0.2f), selectedLabelColor = DeckA),
                            )
                        }
                    }
                    Text(
                        if (bpmA != null || bpmB != null) "$bars compases · ${String.format("%.1f", mixDurationMs / 1000f)} s · según el tempo detectado"
                        else "Esperando BPM. Se utilizará la duración manual guardada de ${String.format("%.1f", durationMsSetting / 1000f)} s.",
                        color = Color.White.copy(0.6f), fontSize = 12.sp
                    )
                    // El tiempo de reserva también es editable aquí si el análisis no encuentra BPM.
                    if (bpmA == null && bpmB == null) {
                        Slider(
                            value = durationMsSetting / 1000f,
                            onValueChange = { raw ->
                                val snapped = MatchMixMath.snapDurationMs(raw)
                                durationMsSetting = snapped
                                persistDuration(snapped)
                            },
                            valueRange = 0.5f..20f,
                            steps = 38,
                            colors = SliderDefaults.colors(thumbColor = DeckA, activeTrackColor = DeckA, inactiveTrackColor = Color.White.copy(0.18f)),
                        )
                    }
                }
                Text("Compensación de volumen", fontSize = 13.sp, color = Color.White.copy(0.72f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hasta $volumeCorrection dB", color = DeckA, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text("Sin amplificar por encima del nivel normal", color = Color.White.copy(0.42f), fontSize = 10.sp)
                }
                Slider(
                    value = volumeCorrection.toFloat(),
                    onValueChange = {
                        volumeCorrection = it.toInt().coerceIn(0, 8)
                        mixPrefs.edit().putInt("matchmix_volume_correction_db", volumeCorrection).apply()
                    },
                    valueRange = 0f..8f,
                    steps = 7,
                    colors = SliderDefaults.colors(thumbColor = DeckA, activeTrackColor = DeckA, inactiveTrackColor = Color.White.copy(0.18f)),
                )
                Text("Tipo de mezcla", fontSize = 13.sp, color = Color.White.copy(0.72f))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(
                        AutoDjTransitionStyle.AUTO to "Auto · decide según BPM y energía",
                        AutoDjTransitionStyle.SMOOTH to "Suave · fundido equilibrado",
                        AutoDjTransitionStyle.BASS_SWAP to "Bass Swap · intercambio gradual de graves",
                        AutoDjTransitionStyle.PUNCH to "Punch · entrada con más impacto",
                    ).forEach { (option, label) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (style == option) Color.White.copy(0.08f) else Color.Transparent)
                                .clickable {
                                    style = option
                                    mixPrefs.edit().putString("matchmix_style", option.name).apply()
                                }.padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = style == option, onClick = {
                                style = option
                                mixPrefs.edit().putString("matchmix_style", option.name).apply()
                            }, colors = RadioButtonDefaults.colors(selectedColor = DeckA, unselectedColor = Color.White.copy(0.45f)))
                            Spacer(Modifier.width(5.dp))
                            Text(label, fontSize = 13.sp, color = Color.White.copy(if (style == option) 0.95f else 0.68f))
                        }
                    }
                }
                Text("Los cambios se guardan automáticamente; no necesitas probar la mezcla para conservarlos.", color = DeckA.copy(alpha = 0.82f), fontSize = 11.sp)
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MixCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Análisis de compatibilidad", fontWeight = FontWeight.SemiBold)
                        Text("BPM, fragmento y balance de nivel", color = Color.White.copy(0.55f), fontSize = 12.sp)
                    }
                    Icon(Icons.Rounded.Analytics, null, tint = DeckA)
                }
                if (bpmA != null || bpmB != null) {
                    Text("A: ${bpmA?.let { "$it BPM" } ?: "sin dato"}     B: ${bpmB?.let { "$it BPM" } ?: "sin dato"}", color = Color.White.copy(0.85f), fontSize = 13.sp)
                    if (tempoDelta != null) Text(
                        if (suggestedAdjustment != null) "Tempo compatible · ajuste sugerido ${if (suggestedAdjustment >= 0) "+" else ""}$suggestedAdjustment%"
                        else "Diferencia de tempo alta · se mezclará sin forzar la velocidad",
                        color = if (suggestedSpeed != null) DeckA else DeckB, fontSize = 12.sp
                    )
                } else {
                    Text("Todavía no hay un análisis para estas canciones.", color = Color.White.copy(0.56f), fontSize = 12.sp)
                }
                if (analysisError != null) Text(analysisError!!, color = DeckB, fontSize = 12.sp)
                Text("El análisis se actualiza automáticamente cuando cambias las canciones o sus puntos. No necesitas pulsar analizar.", color = DeckA.copy(alpha = 0.82f), fontSize = 11.sp)
                if (pointsAnalyzed) Text("Análisis correspondiente a los puntos seleccionados.", color = DeckA, fontSize = 11.sp)
                else if (resultA != null || resultB != null) Text("Cambiaste un punto de entrada; vuelve a analizar para actualizar BPM y ondas.", color = DeckB, fontSize = 11.sp)
            }

            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MixCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = DeckA)
                    Spacer(Modifier.width(8.dp))
                    Text("Configuración guardada automáticamente", fontWeight = FontWeight.SemiBold, color = DeckA, fontSize = 14.sp)
                }
                val a = trackA
                val b = trackB
                Text(
                    if (a != null && b != null && a.id != b.id)
                        "${a.title} → ${b.title}. La pareja queda guardada y armada automáticamente. RMusic carga A en el reproductor; cuando llegue a ${fmt(startA)}, entra B sin pulsar «Hacer mezcla»."
                    else "Selecciona dos canciones diferentes para armar una transición automática.",
                    color = Color.White.copy(0.66f), fontSize = 12.sp
                )
            }
        }
    }

    if (pickerOpen) {
        TrackPickerDialog(
            title = if (pickerDeck == 0) "Elegir canción A" else "Elegir canción B",
            tracks = library,
            excludedId = if (pickerDeck == 0) trackB?.id else trackA?.id,
            onSelect = { selected ->
                if (pickerDeck == 0) {
                    trackA = selected
                    startA = if (selected.id == vm.currentId) (vm.position() + 2_000L).coerceAtMost((selected.durationMs - 500L).coerceAtLeast(0L)) else (selected.durationMs * 0.64).toLong()
                    persistStartA(startA); resultA = null; analyzedA = -1L
                } else {
                    trackB = selected
                    startB = (selected.durationMs * 0.07).toLong()
                    persistStartB(startB); resultB = null; analyzedB = -1L
                }
                persistPair(if (pickerDeck == 0) selected else trackA, if (pickerDeck == 1) selected else trackB)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun DeckSelectorCard(
    label: String,
    track: Track?,
    tint: Color,
    positionMs: Long,
    onChoose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MixCard)
            .border(1.dp, Color.White.copy(0.055f), RoundedCornerShape(20.dp)).softClick(RoundedCornerShape(20.dp), onClick = onChoose).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(4.dp, 54.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(0.15f)), Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, null, tint = tint, modifier = Modifier.size(23.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text(track?.title ?: "Selecciona una canción", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track?.artist ?: "Biblioteca local", color = Color.White.copy(0.56f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(fmt(positionMs), color = tint, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("Cambiar", color = Color.White.copy(0.48f), fontSize = 10.sp)
        }
    }
}

@Composable
private fun MatchMixWaveform(
    waveformA: List<Float>,
    waveformB: List<Float>,
    startAFraction: Float,
    startBFraction: Float,
    durationFractionA: Float,
    durationFractionB: Float,
    trackADurationMs: Long,
    trackBDurationMs: Long,
    analyzed: Boolean,
    seedA: Long,
    seedB: Long,
    onStartAChange: (Float) -> Unit,
    onStartBChange: (Float) -> Unit,
) {
    // Las ondas de referencia son un esqueleto visual mientras llega el análisis PCM real.
    fun placeholder(seed: Long): List<Float> = List(96) { index ->
        val raw = kotlin.math.abs(((seed * 31L + index * 67L + index * index * 13L) xor (seed ushr (index % 13))) % 997L).toFloat() / 997f
        (0.14f + raw * 0.72f).coerceIn(0.12f, 0.92f)
    }
    val visibleA = waveformA.ifEmpty { placeholder(seedA) }
    val visibleB = waveformB.ifEmpty { placeholder(seedB) }
    val latestStartAChange = rememberUpdatedState(onStartAChange)
    val latestStartBChange = rememberUpdatedState(onStartBChange)

    Canvas(
        Modifier.fillMaxWidth().height(184.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(Color(0xFF07080A))
            .pointerInput(trackADurationMs, trackBDurationMs) {
                var activeDeck = -1
                fun updateAt(x: Float, deck: Int) {
                    val fraction = ((x - 8f) / (size.width.toFloat() - 16f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    if (deck == 0) latestStartAChange.value(fraction) else if (deck == 1) latestStartBChange.value(fraction)
                }
                detectDragGestures(
                    onDragStart = { offset ->
                        activeDeck = if (offset.y < size.height * 0.56f) 0 else 1
                        updateAt(offset.x, activeDeck)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (activeDeck >= 0) updateAt(change.position.x, activeDeck)
                    },
                    onDragEnd = { activeDeck = -1 },
                    onDragCancel = { activeDeck = -1 },
                )
            }
    ) {
        val top = 18f
        val bottom = size.height - 15f
        val centerA = size.height * 0.34f
        val centerB = size.height * 0.77f
        val dividerY = size.height * 0.56f
        val waveLeft = 8f
        val waveRight = size.width - 8f
        val range = (waveRight - waveLeft).coerceAtLeast(1f)
        val columns = 96
        val gap = 1.25f
        val barWidth = ((range - columns * gap) / columns).coerceAtLeast(1f)
        val maxHeight = size.height * 0.105f
        val markerA = waveLeft + startAFraction.coerceIn(0f, 1f) * range
        val markerB = waveLeft + startBFraction.coerceIn(0f, 1f) * range
        val mixEndA = (markerA + durationFractionA.coerceIn(0f, 0.70f) * range).coerceAtMost(waveRight)
        val mixEndB = (markerB + durationFractionB.coerceIn(0f, 0.70f) * range).coerceAtMost(waveRight)

        // Zonas de solapamiento de cada deck, según la duración real de A y B.
        drawRect(DeckA.copy(alpha = 0.12f), Offset(markerA, top), androidx.compose.ui.geometry.Size((mixEndA - markerA).coerceAtLeast(0f), dividerY - top - 4f))
        drawRect(DeckB.copy(alpha = 0.12f), Offset(markerB, dividerY + 4f), androidx.compose.ui.geometry.Size((mixEndB - markerB).coerceAtLeast(0f), bottom - dividerY - 4f))
        drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, dividerY), Offset(size.width, dividerY), 1f)
        drawLine(Color.White.copy(alpha = 0.09f), Offset(0f, centerA + maxHeight + 8f), Offset(size.width, centerA + maxHeight + 8f), 1f)
        drawLine(Color.White.copy(alpha = 0.09f), Offset(0f, centerB + maxHeight + 8f), Offset(size.width, centerB + maxHeight + 8f), 1f)

        for (i in 0 until columns) {
            val x = waveLeft + i * (barWidth + gap)
            val indexA = (i * visibleA.size / columns).coerceIn(0, visibleA.lastIndex)
            val indexB = (i * visibleB.size / columns).coerceIn(0, visibleB.lastIndex)
            val amplitudeA = visibleA[indexA].coerceIn(0.04f, 1f)
            val amplitudeB = visibleB[indexB].coerceIn(0.04f, 1f)
            val alpha = if (analyzed) 0.92f else 0.45f
            drawLine(Color(0xFFC4CBD4).copy(alpha = alpha), Offset(x, centerA - amplitudeA * maxHeight), Offset(x, centerA + amplitudeA * maxHeight), strokeWidth = barWidth)
            drawLine(Color(0xFFFFB66E).copy(alpha = alpha), Offset(x, centerB - amplitudeB * maxHeight), Offset(x, centerB + amplitudeB * maxHeight), strokeWidth = barWidth)
        }

        // Marcadores táctiles: A en la onda superior y B en la inferior.
        drawLine(DeckA, Offset(markerA, top), Offset(markerA, dividerY - 4f), strokeWidth = 2.8f)
        drawLine(DeckB, Offset(markerB, dividerY + 4f), Offset(markerB, bottom), strokeWidth = 2.8f)
        drawCircle(DeckA, radius = 8f, center = Offset(markerA, centerA))
        drawCircle(Color(0xFF07110D), radius = 3.2f, center = Offset(markerA, centerA))
        drawCircle(DeckB, radius = 8f, center = Offset(markerB, centerB))
        drawCircle(Color(0xFF1A1008), radius = 3.2f, center = Offset(markerB, centerB))

        drawContext.canvas.nativeCanvas.apply {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.rgb(205, 209, 216)
                textSize = 10f * density
                textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                letterSpacing = 2.2f
            }
            drawText("TRANSICIÓN", size.width / 2f, 13f * density, paint)
            paint.textSize = 9f * density
            paint.letterSpacing = 0f
            paint.textAlign = android.graphics.Paint.Align.LEFT
            paint.color = android.graphics.Color.rgb(125, 230, 176)
            drawText("A", (markerA + 7f).coerceAtMost(size.width - 14f), centerA - 12f, paint)
            paint.color = android.graphics.Color.rgb(255, 182, 110)
            drawText("B", (markerB + 7f).coerceAtMost(size.width - 14f), centerB - 12f, paint)
        }
    }
}


@Composable
private fun TrackPickerDialog(
    title: String,
    tracks: List<Track>,
    excludedId: Long?,
    onSelect: (Track) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(tracks, query, excludedId) {
        tracks.filter { it.id != excludedId && (query.isBlank() || it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)) }
            .take(600)
    }
    OAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MixCard,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    singleLine = true, placeholder = { Text("Buscar canción o artista") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = DeckA, unfocusedBorderColor = Color.White.copy(0.2f),
                        focusedLabelColor = DeckA, cursorColor = DeckA,
                    ),
                )
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(filtered, key = { it.id }) { track ->
                        Column(
                            Modifier.fillMaxWidth().softClick(RoundedCornerShape(12.dp)) { onSelect(track) }.padding(vertical = 9.dp, horizontal = 5.dp),
                        ) {
                            Text(track.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track.artist, color = Color.White.copy(0.55f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { DialogAction(onClick = onDismiss) { Text("Cerrar") } },
    )
}
