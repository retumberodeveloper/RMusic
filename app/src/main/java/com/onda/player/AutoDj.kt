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
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.pow

/** Modos de selección del Auto DJ. */
enum class AutoDjMode(val title: String, val description: String) {
    FLOW("Fluido", "Prioriza continuidad de tempo, energía y género"),
    PARTY("Fiesta", "Favorece canciones conocidas y una energía alta y estable"),
    CHILL("Chill", "Busca transiciones suaves y energía moderada"),
    DISCOVERY("Descubrimiento", "Da más espacio a canciones poco escuchadas")
}

enum class AutoDjGrid(val beats: Int, val title: String, val detail: String) {
    BEAT(1, "Pulso", "Alinea en el siguiente pulso detectado"),
    BAR(4, "Compás", "Intenta alinear cada grupo de 4 pulsos"),
    PHRASE(16, "Frase", "Intenta alinear grupos estimados de 16 pulsos")
}

/** Curvas de transición del Auto DJ. Los filtros de Bass Swap se aplican por deck en PCM. */
enum class AutoDjTransitionStyle(val title: String, val description: String) {
    AUTO("Automático", "Elige la combinación según tempo, género y diferencia de energía."),
    SMOOTH("Suave", "Mezcla de potencia constante, sin cambios de tono."),
    BASS_SWAP("Intercambio", "Entrega los graves de una canción a la otra durante el cruce."),
    PUNCH("Golpe", "La canción entrante gana presencia antes y la saliente se retira más rápido.")
}

/** Nombre separado para invalidar una sola vez las firmas de BPM/fase anteriores. */
internal const val AUTODJ_PROFILE_PREFS = "rmusic_autodj_profile_v3"

/** Decide el patrón de mezcla usando solo datos medidos; si faltan datos, prefiere la mezcla suave. */
internal object AutoDjTransitionPlanner {
    fun choose(
        outgoingBpm: Int?,
        incomingBpm: Int?,
        outgoingEnergyDbfs: Float?,
        incomingEnergyDbfs: Float?,
        outgoingGenre: String?,
        incomingGenre: String?,
        harmonicCompatibility: Double? = null,
    ): AutoDjTransitionStyle {
        val tempoCompatible = if (outgoingBpm in 60..180 && incomingBpm in 60..180) {
            val a = outgoingBpm!!
            val b = incomingBpm!!
            val alternatives = listOf(b, b / 2, b * 2).filter { it in 60..180 }
            alternatives.minOfOrNull { kotlin.math.abs(a - it).toDouble() / a }?.let { it <= 0.045 } == true
        } else false
        val energyGap = if (
            outgoingEnergyDbfs != null && incomingEnergyDbfs != null &&
            outgoingEnergyDbfs.isFinite() && incomingEnergyDbfs.isFinite() &&
            outgoingEnergyDbfs > -119f && incomingEnergyDbfs > -119f
        ) kotlin.math.abs(outgoingEnergyDbfs - incomingEnergyDbfs) else null
        val sameGenre = !outgoingGenre.isNullOrBlank() && !incomingGenre.isNullOrBlank() &&
            outgoingGenre.trim().equals(incomingGenre.trim(), ignoreCase = true)

        return when {
            harmonicCompatibility != null && harmonicCompatibility >= 0.88 && tempoCompatible -> AutoDjTransitionStyle.BASS_SWAP
            energyGap != null && energyGap >= 5.0f -> AutoDjTransitionStyle.PUNCH
            tempoCompatible && sameGenre -> AutoDjTransitionStyle.BASS_SWAP
            else -> AutoDjTransitionStyle.SMOOTH
        }
    }
}

internal object AutoDjTransitionCurves {
    /** Devuelve las ganancias de salida/entrada normalizadas para no sumar potencia de forma excesiva. */
    fun gains(style: AutoDjTransitionStyle, progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        if (style != AutoDjTransitionStyle.PUNCH) {
            return kotlin.math.cos(p * Math.PI / 2.0).toFloat().coerceIn(0f, 1f) to
                kotlin.math.sin(p * Math.PI / 2.0).toFloat().coerceIn(0f, 1f)
        }
        val outgoing = kotlin.math.cos(p * Math.PI / 2.0).toFloat().coerceIn(0f, 1f).pow(1.35f)
        val incoming = kotlin.math.sin(p * Math.PI / 2.0).toFloat().coerceIn(0f, 1f).pow(0.78f)
        val norm = kotlin.math.sqrt(outgoing * outgoing + incoming * incoming).coerceAtLeast(1e-4f)
        return (outgoing / norm).coerceIn(0f, 1f) to (incoming / norm).coerceIn(0f, 1f)
    }

    /** Par de cortes (salida LP, entrada HP) para un intercambio gradual de graves. */
    fun bassSwapCutoffs(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        val eased = p * p * (3f - 2f * p)
        val outgoingLowPass = 18_000f + (180f - 18_000f) * eased
        val incomingHighPass = 180f + (24f - 180f) * eased
        return outgoingLowPass.coerceIn(20f, 20_000f) to incomingHighPass.coerceIn(20f, 2_000f)
    }
}

data class AutoDjPick(
    val track: Track,
    val bpm: Int?,
    val reason: String,
    val compatibilityPercent: Int? = null,
    val energyMatchPercent: Int? = null,
    val structureMatchPercent: Int? = null,
)

internal data class AutoDjTrackProfile(
    val bpm: Int?,
    val beatOffsetMs: Long?,
    val openingEnergyDbfs: Float?,
    val endingEnergyDbfs: Float?,
    /** Positive means the opening segment builds in level. */
    val openingBuildDb: Float?,
    /** Positive means the ending segment fades down in level. */
    val endingFadeDb: Float?,
    val harmonicKey: HarmonicKey? = null,
)

/** Combina estimaciones armónicas de dos ventanas para evitar confiar ciegamente en una sola. */
internal object AutoDjKeyConsensus {
    fun choose(opening: HarmonicKey?, ending: HarmonicKey?): HarmonicKey? {
        if (opening == null) return ending?.copy(confidence = ending.confidence * 0.80f)
        if (ending == null) return opening.copy(confidence = opening.confidence * 0.80f)
        val a = opening.confidence.coerceIn(0f, 1f)
        val b = ending.confidence.coerceIn(0f, 1f)
        if (opening.root == ending.root && opening.major == ending.major) {
            return opening.copy(confidence = ((a + b) / 2f).coerceIn(0f, 1f))
        }
        // Si dos ventanas discrepan y sus confianzas son parecidas, se marca como incierta.
        return when {
            a - b >= 0.18f -> opening.copy(confidence = a * 0.72f)
            b - a >= 0.18f -> ending.copy(confidence = b * 0.72f)
            else -> null
        }
    }
}

/** Puntuación determinista y balanceada; la tonalidad, estructura y energía pesan más que BPM. */
internal object AutoDjProfessionalScore {
    fun calculate(
        mode: AutoDjMode,
        bpm: Double,
        harmony: Double,
        energy: Double,
        structure: Double,
        genre: Double,
        artist: Double,
        familiarity: Double,
        freshness: Double,
        confidentKeyConflict: Boolean = false,
        poorTempoAndGroove: Boolean = false,
    ): Double {
        val f = if (mode == AutoDjMode.DISCOVERY) 1.0 - familiarity else familiarity
        val weights = when (mode) {
            AutoDjMode.FLOW -> doubleArrayOf(.14, .24, .15, .16, .11, .07, .07, .06)
            AutoDjMode.PARTY -> doubleArrayOf(.14, .20, .18, .17, .08, .06, .09, .08)
            AutoDjMode.CHILL -> doubleArrayOf(.12, .22, .20, .19, .12, .05, .05, .07)
            AutoDjMode.DISCOVERY -> doubleArrayOf(.12, .22, .12, .12, .10, .07, .14, .15)
        }
        val values = doubleArrayOf(bpm, harmony, energy, structure, genre, artist, f, freshness)
        val base = values.indices.sumOf { values[it].coerceIn(0.0, 1.0) * weights[it] }
        val keyPenalty = if (confidentKeyConflict) 0.76 else 1.0
        val groovePenalty = if (poorTempoAndGroove) 0.84 else 1.0
        return (base * keyPenalty * groovePenalty).coerceIn(0.0, 1.0)
    }
}

/** Funciones matemáticas del beatmatching; no dependen de Android y pueden probarse por separado. */
internal object AutoDjBeatMatch {
    /** Busca también interpretaciones a mitad/doble tiempo, sin forzar saltos audibles de tempo. */
    fun playbackSpeed(
        baseSpeed: Float,
        currentBpm: Int,
        incomingBpm: Int,
        maxAdjustmentPercent: Int = 6,
    ): Float? {
        if (baseSpeed <= 0f || currentBpm !in 60..180 || incomingBpm !in 60..180) return null
        val interpretations = buildList {
            add(incomingBpm)
            if (incomingBpm * 2 in 60..180) add(incomingBpm * 2)
            if (incomingBpm / 2 in 60..180) add(incomingBpm / 2)
        }.distinct()
        val bestRatio = interpretations
            .map { currentBpm.toDouble() / it.toDouble() }
            .filter { it.isFinite() && it > 0.0 }
            .minByOrNull { abs(ln(it)) }
            ?: return null
        val tolerance = maxAdjustmentPercent.coerceIn(2, 8) / 100.0
        if (abs(bestRatio - 1.0) > tolerance) return null
        val matched = baseSpeed * bestRatio.toFloat()
        val minimum = baseSpeed * (1f - tolerance.toFloat())
        val maximum = baseSpeed * (1f + tolerance.toFloat())
        return matched.takeIf { it in minimum..maximum }
    }

    /**
     * Milisegundos hasta el siguiente pulso, compás o frase estimada. La fase del analizador no
     * conoce el downbeat musical; por eso la alineación de compás/frase es aproximada, no una
     * garantía de mezcla por estructura musical.
     */
    fun delayToGridMs(
        positionMs: Long,
        beatOffsetMs: Long,
        bpm: Int,
        gridBeats: Int,
    ): Long? {
        if (positionMs < 0L || beatOffsetMs < 0L || bpm !in 60..180 || gridBeats !in setOf(1, 4, 16)) return null
        val period = 60_000.0 / bpm
        val beatPosition = (positionMs - beatOffsetMs) / period
        if (beatPosition < 0.0) return (beatOffsetMs - positionMs).coerceAtLeast(0L)

        val nearestGridBeat = (beatPosition / gridBeats).roundToLong() * gridBeats
        val nearestGridTime = beatOffsetMs + (nearestGridBeat * period).roundToLong()
        if (abs(nearestGridTime - positionMs) <= 75L) return 0L

        var nextGridBeat = ceil(beatPosition / gridBeats).toLong() * gridBeats
        if (nextGridBeat <= beatPosition + 1e-6) nextGridBeat += gridBeats
        val targetTime = beatOffsetMs + (nextGridBeat * period).roundToLong()
        return (targetTime - positionMs).takeIf { it >= 0L }
    }
}

/** Comparación de energía RMS en dBFS. Es una pista orientativa, no una medición perceptual LUFS. */
internal object AutoDjEnergyMatch {
    fun affinity(outgoingDbfs: Float?, incomingDbfs: Float?): Double {
        if (outgoingDbfs == null || incomingDbfs == null || !outgoingDbfs.isFinite() || !incomingDbfs.isFinite()) return 0.5
        if (outgoingDbfs <= -119f || incomingDbfs <= -119f) return 0.5
        return (1.0 - abs(outgoingDbfs - incomingDbfs) / 18.0).coerceIn(0.0, 1.0)
    }

    fun percent(outgoingDbfs: Float?, incomingDbfs: Float?): Int? {
        if (outgoingDbfs == null || incomingDbfs == null || !outgoingDbfs.isFinite() || !incomingDbfs.isFinite() || outgoingDbfs <= -119f || incomingDbfs <= -119f) return null
        return (affinity(outgoingDbfs, incomingDbfs) * 100.0).roundToLong().toInt().coerceIn(0, 100)
    }
}

/** Ganancias de cruce calculadas desde RMS del final de la saliente y el inicio de la entrante. */
internal data class AutoDjVolumeGains(val outgoing: Float, val incoming: Float)

/**
 * Ajuste conservador de nivel para el crossfade: solo atenúa el tramo que llega más fuerte,
 * nunca aumenta por encima de 1.0 ni modifica el volumen multimedia del teléfono.
 */
internal object AutoDjVolumeMatch {
    fun calculate(
        outgoingEndDbfs: Float?,
        incomingOpenDbfs: Float?,
        maxCorrectionDb: Int = 4,
    ): AutoDjVolumeGains {
        val valid = listOf(outgoingEndDbfs, incomingOpenDbfs).all { value ->
            value != null && value.isFinite() && value in -119f..0f
        }
        if (!valid) return AutoDjVolumeGains(1f, 1f)
        val outgoing = outgoingEndDbfs!!
        val incoming = incomingOpenDbfs!!
        val difference = incoming - outgoing
        val attenuationDb = minOf(kotlin.math.abs(difference), maxCorrectionDb.coerceIn(0, 8).toFloat())
        val attenuation = 10.0.pow((-attenuationDb / 20.0).toDouble()).toFloat().coerceIn(0f, 1f)
        return if (difference > 0f) AutoDjVolumeGains(1f, attenuation)
        else if (difference < 0f) AutoDjVolumeGains(attenuation, 1f)
        else AutoDjVolumeGains(1f, 1f)
    }

    /**
     * Da forma a cada mitad del crossfade según las tendencias RMS analizadas.
     * Los exponentes son deliberadamente suaves: no intentan sustituir un detector de frases.
     */
    fun outgoingProgress(progress: Float, endingFadeDb: Float?): Float {
        val p = progress.coerceIn(0f, 1f)
        val exponent = when {
            endingFadeDb == null || !endingFadeDb.isFinite() -> 1f
            endingFadeDb >= 3f -> 0.88f  // la pista ya viene cayendo: acompañar el descenso
            endingFadeDb <= -3f -> 1.12f // la salida todavía crece: sostenerla un poco más
            else -> 1f
        }
        return p.toDouble().pow(exponent.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun incomingProgress(progress: Float, openingBuildDb: Float?): Float {
        val p = progress.coerceIn(0f, 1f)
        val exponent = when {
            openingBuildDb == null || !openingBuildDb.isFinite() -> 1f
            openingBuildDb >= 3f -> 1.18f // respetar una introducción que está construyendo energía
            openingBuildDb <= -3f -> 0.88f
            else -> 1f
        }
        return p.toDouble().pow(exponent.toDouble()).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * Selector local del Auto DJ Pro. Analiza el inicio y el tramo final de un máximo de 13 temas
 * por sesión, guarda los perfiles por ID/tamaño y compara BPM, fase, energía RMS, género,
 * artistas recientes e historial. No necesita servicios externos.
 */
internal object RMusicAutoDj {
    private const val BPM_SCAN_LIMIT = 12
    private const val PLAN_SIZE = 12
    private const val OPENING_SCAN_SECONDS = 12
    private const val ENDING_SCAN_SECONDS = 10

    suspend fun createPlan(
        context: Context,
        library: List<Track>,
        current: Track?,
        mode: AutoDjMode,
        plays: Map<Long, Int>,
        favorites: Set<Long>,
        recentIds: List<Long>,
        queuedIds: Set<Long>,
        energyMatchEnabled: Boolean = true,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ): List<AutoDjPick> = withContext(Dispatchers.IO) {
        val byId = library.associateBy { it.id }
        val recent = recentIds.take(18).toSet()
        val excluded = queuedIds + (current?.id?.let { setOf(it) } ?: emptySet())
        var candidates = library.asSequence()
            .filter { it.id !in excluded && it.durationMs >= 45_000L }
            .distinctBy { it.id }
            .toList()
        if (candidates.size < 4) {
            candidates = library.filter { it.id !in excluded && it.durationMs >= 45_000L }.distinctBy { it.id }
        }
        if (candidates.isEmpty()) return@withContext emptyList()

        val prefs = context.getSharedPreferences(AUTODJ_PROFILE_PREFS, Context.MODE_PRIVATE)
        val profiles = HashMap<Long, AutoDjTrackProfile>()
        val analyzedIds = HashSet<Long>()

        fun decodeCached(track: Track): AutoDjTrackProfile? {
            val raw = prefs.getString(track.id.toString(), null) ?: return null
            val parts = raw.split(':')
            if (parts.size < 7 || parts[0].toLongOrNull() != track.size) return null
            val bpm = parts[1].toIntOrNull()?.takeIf { it in 60..180 }
            val phase = parts[2].toLongOrNull()?.takeIf { it >= 0L }
            fun energy(index: Int): Float? = parts.getOrNull(index)?.toFloatOrNull()
                ?.takeIf { it.isFinite() && it > -119f }
            val keyRoot = parts.getOrNull(7)?.toIntOrNull()?.takeIf { it in 0..11 }
            val keyMajor = parts.getOrNull(8)?.toIntOrNull()?.let { it == 1 }
            val keyConfidence = parts.getOrNull(9)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            val key = if (keyRoot != null && keyMajor != null && keyConfidence != null && keyConfidence > 0f) {
                HarmonicKey(keyRoot, keyMajor, keyConfidence)
            } else null
            return AutoDjTrackProfile(bpm, phase, energy(3), energy(4), energy(5), energy(6), key)
        }

        if (current != null) decodeCached(current)?.let { profiles[current.id] = it; analyzedIds.add(current.id) }
        candidates.forEach { track -> decodeCached(track)?.let { profiles[track.id] = it; analyzedIds.add(track.id) } }

        fun familiarity(track: Track): Double {
            val count = (plays[track.id] ?: 0).coerceAtLeast(0)
            val playScore = (ln(count + 1.0) / ln(21.0)).coerceIn(0.0, 1.0)
            return (playScore * 0.72 + if (track.id in favorites) 0.28 else 0.0).coerceIn(0.0, 1.0)
        }

        val currentGenre = current?.genre?.trim()?.lowercase().orEmpty()
        val currentProfile = current?.let { profiles[it.id] }
        // Prioriza claves/tempos ya medidos, género y variedad; el orden es determinista.
        val preselected = candidates.sortedWith(
            compareByDescending<Track> { track ->
                val profile = profiles[track.id]
                val harmony = HarmonicCompatibility.score(currentProfile?.harmonicKey, profile?.harmonicKey)
                val tempo = tempoAffinity(currentProfile?.bpm, profile?.bpm)
                harmony * 0.46 + tempo * 0.18 +
                    (if (currentGenre.isNotBlank() && track.genre.equals(currentGenre, true)) 0.18 else 0.0) +
                    (if (track.id !in recent) 0.12 else 0.0) + familiarity(track) * 0.06
            }
                .thenBy { it.title.lowercase() }
                .thenBy { it.id }
        ).take(36)

        val toAnalyze = ArrayList<Track>()
        current?.let { if (it.id !in analyzedIds) toAnalyze.add(it) }
        preselected.filter { it.id !in analyzedIds }.take(BPM_SCAN_LIMIT).forEach(toAnalyze::add)
        val total = toAnalyze.size
        toAnalyze.forEachIndexed { index, track ->
            val opening = runCatching {
                RMusicAudioAnalyzer.analyze(context, track.uri, maxSeconds = OPENING_SCAN_SECONDS, startAtMs = 0L)
            }.getOrNull()
            val endingStart = (track.durationMs - ENDING_SCAN_SECONDS * 1000L).coerceAtLeast(0L)
            val ending = if (track.durationMs >= 25_000L) runCatching {
                RMusicAudioAnalyzer.analyze(context, track.uri, maxSeconds = ENDING_SCAN_SECONDS, startAtMs = endingStart)
            }.getOrNull() else null

            val profile = AutoDjTrackProfile(
                bpm = opening?.estimatedBpm,
                beatOffsetMs = opening?.beatOffsetMs,
                openingEnergyDbfs = opening?.rmsDbfs?.takeIf { it > -119f },
                endingEnergyDbfs = ending?.rmsDbfs?.takeIf { it > -119f },
                openingBuildDb = opening?.let { (it.secondHalfRmsDbfs - it.firstHalfRmsDbfs).takeIf { value -> value.isFinite() } },
                endingFadeDb = ending?.let { (it.firstHalfRmsDbfs - it.secondHalfRmsDbfs).takeIf { value -> value.isFinite() } },
                harmonicKey = AutoDjKeyConsensus.choose(opening?.harmonicKey, ending?.harmonicKey),
            )
            profiles[track.id] = profile
            analyzedIds.add(track.id)
            // -120 marca energía no disponible; los perfiles anteriores se vuelven a analizar una vez.
            val startEnergy = profile.openingEnergyDbfs ?: -120f
            val endEnergy = profile.endingEnergyDbfs ?: -120f
            val openingBuild = profile.openingBuildDb ?: -120f
            val endingFade = profile.endingFadeDb ?: -120f
            prefs.edit().putString(
                track.id.toString(),
                "${track.size}:${profile.bpm ?: 0}:${profile.beatOffsetMs ?: -1L}:$startEnergy:$endEnergy:$openingBuild:$endingFade:${profile.harmonicKey?.root ?: -1}:${if (profile.harmonicKey?.major == true) 1 else 0}:${profile.harmonicKey?.confidence ?: 0f}"
            ).apply()
            withContext(Dispatchers.Main.immediate) { onProgress(index + 1, total, track.title) }
        }

        // Only offer tracks whose opening/ending profile was loaded or analyzed this session.
        // That keeps the displayed BPM/energy and the later transition metadata consistent.
        val available = preselected.filter { it.id in analyzedIds }.toMutableList()
        val result = ArrayList<AutoDjPick>(PLAN_SIZE)
        var previous = current
        val recentArtists = ArrayDeque<String>()
        recent.mapNotNull(byId::get).map { it.artist.trim().lowercase() }
            .filter { it.isNotBlank() }.take(3).forEach { recentArtists.add(it) }

        if (previous == null) {
            val seed = available.maxWithOrNull(compareBy<Track> { familiarity(it) }.thenBy { -it.id })
                ?: return@withContext emptyList()
            available.removeAll { it.id == seed.id }
            result.add(AutoDjPick(seed, profiles[seed.id]?.bpm, "Inicio según tus preferencias"))
            previous = seed
        }

        while (available.isNotEmpty() && result.size < PLAN_SIZE) {
            val last = previous ?: break
            val selected = available.maxWithOrNull(
                compareBy<Track> { candidate -> score(candidate, last, mode, profiles, recentArtists, recent, familiarity(candidate), energyMatchEnabled) }
                    .thenBy { -it.id }
            ) ?: break
            val profile = profiles[selected.id]
            val previousProfile = profiles[last.id]
            val energyPercent = if (energyMatchEnabled) AutoDjEnergyMatch.percent(
                previousProfile?.endingEnergyDbfs, profile?.openingEnergyDbfs
            ) else null
            val structurePercent = if (energyMatchEnabled) structureAffinity(previousProfile, profile)?.let { (it * 100.0).roundToLong().toInt() } else null
            val why = explain(selected, last, mode, profiles, recentArtists, energyPercent, structurePercent)
            val compatibility = (score(selected, last, mode, profiles, recentArtists, recent, familiarity(selected), energyMatchEnabled) * 100.0)
                .roundToLong().toInt().coerceIn(0, 100)
            result.add(AutoDjPick(selected, profile?.bpm, why, compatibility, energyPercent, structurePercent))
            available.removeAll { it.id == selected.id }
            previous = selected
            val artist = selected.artist.trim().lowercase()
            if (artist.isNotBlank()) {
                recentArtists.add(artist)
                while (recentArtists.size > 3) recentArtists.removeFirst()
            }
        }
        result
    }

    internal fun tempoAffinity(a: Int?, b: Int?): Double {
        if (a == null || b == null) return 0.42
        return AutoDjTempoScore.affinity(a, b)
    }

    internal fun structureAffinity(previous: AutoDjTrackProfile?, incoming: AutoDjTrackProfile?): Double? {
        val outgoingFade = previous?.endingFadeDb?.takeIf { it.isFinite() && it > -119f } ?: return null
        val incomingBuild = incoming?.openingBuildDb?.takeIf { it.isFinite() && it > -119f } ?: return null
        // Positive values mean the outgoing tail is easing down and the incoming opening is building.
        val fadeScore = (outgoingFade.coerceIn(0f, 8f) / 8f).toDouble()
        val buildScore = (incomingBuild.coerceIn(0f, 8f) / 8f).toDouble()
        return (0.45 + (fadeScore + buildScore) * 0.275).coerceIn(0.0, 1.0)
    }

    private fun score(
        candidate: Track,
        last: Track,
        mode: AutoDjMode,
        profiles: Map<Long, AutoDjTrackProfile>,
        recentArtists: ArrayDeque<String>,
        recentIds: Set<Long>,
        familiarity: Double,
        energyMatchEnabled: Boolean,
    ): Double {
        val previous = profiles[last.id]
        val incoming = profiles[candidate.id]
        val bpmFit = tempoAffinity(incoming?.bpm, previous?.bpm)
        val harmonyFit = HarmonicCompatibility.score(previous?.harmonicKey, incoming?.harmonicKey)
        val genreA = candidate.genre.trim()
        val genreB = last.genre.trim()
        val genreFit = when {
            genreA.isBlank() || genreB.isBlank() -> 0.50 // metadatos ausentes = neutral, no castigo
            genreA.equals(genreB, true) -> 1.0
            else -> 0.34
        }
        val artist = candidate.artist.trim().lowercase()
        val previousArtist = last.artist.trim().lowercase()
        val artistFit = when {
            artist.isBlank() -> 0.5
            artist == previousArtist -> 0.10
            artist in recentArtists -> 0.24
            else -> 1.0
        }
        val energyFit = if (energyMatchEnabled) AutoDjEnergyMatch.affinity(
            previous?.endingEnergyDbfs, incoming?.openingEnergyDbfs
        ) else 0.5
        val structureFit = if (energyMatchEnabled) structureAffinity(previous, incoming) ?: 0.5 else 0.5
        val energyDelta = if (previous?.endingEnergyDbfs != null && incoming?.openingEnergyDbfs != null) {
            incoming.openingEnergyDbfs - previous.endingEnergyDbfs
        } else 0f
        val modeEnergy = if (!energyMatchEnabled) 0.5 else when (mode) {
            AutoDjMode.PARTY -> (1.0 - abs(energyDelta - 1.0f) / 13.0).coerceIn(0.0, 1.0)
            AutoDjMode.CHILL -> (1.0 - abs(energyDelta + 1.0f) / 13.0).coerceIn(0.0, 1.0)
            else -> energyFit
        }
        val fresh = if (candidate.id in recentIds) 0.05 else 1.0
        val confidentKeys = (previous?.harmonicKey?.confidence ?: 0f) >= 0.58f &&
            (incoming?.harmonicKey?.confidence ?: 0f) >= 0.58f
        val confidentKeyConflict = confidentKeys && harmonyFit < 0.34
        val poorTempoAndGroove = bpmFit < 0.16 && structureFit < 0.35 && genreFit < 0.5
        return AutoDjProfessionalScore.calculate(
            mode = mode,
            bpm = bpmFit,
            harmony = harmonyFit,
            energy = modeEnergy,
            structure = structureFit,
            genre = genreFit,
            artist = artistFit,
            familiarity = familiarity,
            freshness = fresh,
            confidentKeyConflict = confidentKeyConflict,
            poorTempoAndGroove = poorTempoAndGroove,
        )
    }

    private fun explain(
        track: Track,
        previous: Track,
        mode: AutoDjMode,
        profiles: Map<Long, AutoDjTrackProfile>,
        recentArtists: ArrayDeque<String>,
        energyPercent: Int?,
        structurePercent: Int?,
    ): String {
        val a = profiles[track.id]?.bpm
        val b = profiles[previous.id]?.bpm
        val incomingKey = profiles[track.id]?.harmonicKey
        val outgoingKey = profiles[previous.id]?.harmonicKey
        return when {
            incomingKey != null && outgoingKey != null && incomingKey.confidence >= 0.58f && outgoingKey.confidence >= 0.58f && HarmonicCompatibility.score(outgoingKey, incomingKey) >= 0.82 -> "Armonía compatible · ${HarmonicCompatibility.label(incomingKey)}"
            a != null && b != null && tempoAffinity(a, b) >= 0.76 -> "Tempo compatible: $a BPM"
            energyPercent != null && energyPercent >= 78 -> "Energía RMS compatible · $energyPercent%"
            structurePercent != null && structurePercent >= 72 -> "Intro progresiva / salida suave · $structurePercent%"
            track.genre.isNotBlank() && track.genre.equals(previous.genre, true) -> "Continúa el género ${track.genre}"
            track.artist.trim().equals(previous.artist.trim(), true) -> "Mismo artista" // solo con bibliotecas pequeñas
            track.artist.trim().lowercase() !in recentArtists -> "Variedad de artistas"
            mode == AutoDjMode.DISCOVERY -> "Exploración de tu biblioteca"
            else -> "Selección según el modo ${mode.title}"
        }
    }
}
