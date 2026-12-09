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
import android.os.Handler
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * Crossfade de dos motores. En Auto DJ puede alinear la entrada a la cuadrícula de pulsos
 * disponible, ajustar el nivel por RMS y publicar el punto de mezcla para la barra de progreso.
 * La estimación de BPM/fase es orientativa: no garantiza downbeats ni compases de estudio.
 */
class CrossfadeController(
    private val context: Context,
    private val main: ExoPlayer,
    private val makeHelper: () -> ExoPlayer,
    private val setDeckFilter: (ExoPlayer, Float, Float) -> Unit = { _, _, _ -> },
) {
    private data class TrackMixData(
        val bpm: Int?,
        val offsetMs: Long?,
        val openingEnergyDbfs: Float?,
        val endingEnergyDbfs: Float?,
        val openingBuildDb: Float?,
        val endingFadeDb: Float?,
        val harmonicKey: HarmonicKey?,
    )

    private enum class BeatStart { NOT_AVAILABLE, WAITING, STARTED }

    private val handler = Handler(Looper.getMainLooper())
    private var helperPlayer: ExoPlayer? = null
    private var released = false
    private var fading = false
    private var fadeAudioStarted = false
    private var handingOff = false
    private var fromId: String? = null
    private var toId: String? = null
    private var span = 1L
    private var lastRemaining = Long.MAX_VALUE
    private var running = false
    @Volatile private var bitPerfectBlocked = false

    // Ganancia base + corrección de loudness, aplicadas únicamente durante el cruce.
    private var autoDjTransition = false
    private var activeTransitionStyle = AutoDjTransitionStyle.SMOOTH
    private var outgoingBaseVolume = 1f
    private var outgoingMatchGain = 1f
    private var incomingMatchGain = 1f
    private var outgoingEndingFadeDb: Float? = null
    private var incomingOpeningBuildDb: Float? = null
    private var transitionStartPositionMs = 0L
    private var volumeReturnRunnable: Runnable? = null
    private var preloadedMediaId: String? = null

    /** Mezcla manual solicitada desde MatchMix Studio (dos canciones elegidas por el usuario). */
    private data class ManualMix(
        val incoming: MediaItem,
        val incomingStartMs: Long,
        val continuation: List<MediaItem>,
        val durationMs: Long,
        val style: AutoDjTransitionStyle,
        val outgoingGain: Float,
        val incomingGain: Float,
        val loadingStartedAtMs: Long = SystemClock.elapsedRealtime(),
        var decksStarted: Boolean = false,
        var playedMs: Long = 0L,
        var lastTickAtMs: Long = 0L,
    )
    private var manualMix: ManualMix? = null

    /** Cambio solicitado por el usuario: cruza desde la posición actual, no espera al final del tema. */
    private data class ManualSwitch(
        val targetIndex: Int,
        val replacementQueue: List<MediaItem>?,
        val durationMs: Long,
        val outgoingVolume: Float,
        val startedAtMs: Long = 0L,
        var playedMs: Long = 0L,
        var lastTickAtMs: Long = 0L,
        var started: Boolean = false,
        val loadingStartedAtMs: Long = SystemClock.elapsedRealtime(),
    )
    private var manualSwitch: ManualSwitch? = null

    /** Mezcla guardada/armada: se dispara al llegar al punto seleccionado mientras A está sonando. */
    private data class ArmedMix(
        val outgoing: MediaItem,
        val incoming: MediaItem,
        val outgoingStartMs: Long,
        val incomingStartMs: Long,
        val outgoingDurationMs: Long,
        val incomingDurationMs: Long,
        val durationMs: Long,
        val style: AutoDjTransitionStyle,
    )
    private var armedMix: ArmedMix? = null
    private var manualHandoffRunnable: Runnable? = null

    private val tick = object : Runnable {
        override fun run() {
            running = false
            step()
            schedule()
        }
    }

    private fun prefs() = context.getSharedPreferences("onda", Context.MODE_PRIVATE)
    private fun nowMs(): Long = SystemClock.elapsedRealtime()

    private fun configuredFadeSeconds(): Int {
        val p = prefs()
        val autoDjActive = p.getBoolean("autodj_session_active", false)
        return if (autoDjActive) p.getInt("autodj_crossfade_sec", 5).coerceIn(0, 10) else AppSettings.crossfadeSec
    }

    private fun needed(): Boolean = !bitPerfectBlocked && (manualMix != null || manualSwitch != null || manualHandoffRunnable != null || fading || handingOff ||
        (armedMix?.let { main.isPlaying && main.currentMediaItem?.mediaId == it.outgoing.mediaId } == true) ||
        (configuredFadeSeconds() > 0 && main.isPlaying))

    /** El crossfade modifica amplitud y mezcla dos pistas; queda bloqueado en bit-perfect. */
    fun setBitPerfectBlocked(blocked: Boolean) {
        handler.post {
            bitPerfectBlocked = blocked
            if (blocked) abort() else schedule()
        }
    }

    private fun schedule() {
        if (running || released || !needed()) return
        running = true
        handler.postDelayed(tick, 40)
    }

    fun wake() { handler.post { schedule() } }

    private fun matchMixEnabled(): Boolean = prefs().getBoolean("matchmix_enabled", true)

    /** Desactiva MatchMix sin detener la canción que está sonando en el deck principal. */
    fun setMatchMixEnabled(enabled: Boolean) {
        handler.post {
            prefs().edit().putBoolean("matchmix_enabled", enabled).apply()
            if (enabled) {
                schedule()
                return@post
            }

            val wasAudible = main.isPlaying || helperPlayer?.isPlaying == true
            val hasMatchMixState = armedMix != null || manualMix != null || manualHandoffRunnable != null ||
                (handingOff && !autoDjTransition)
            armedMix = null
            prefs().edit().putBoolean("matchmix_armed", false).apply()
            clearArmedMixPrefs()
            if (hasMatchMixState) abort()
            if (wasAudible && main.mediaItemCount > 0) {
                if (main.playbackState == Player.STATE_IDLE) main.prepare()
                main.playWhenReady = true
            }
            schedule()
        }
    }

    fun isTransitioning(): Boolean = fading || handingOff

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { schedule() }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { schedule() }
    }

    fun start() {
        // Descarta un indicador huérfano si Android cerró el proceso durante una mezcla anterior.
        publishMixVisual(false)
        publishManualMixVisual(false)
        restoreArmedMix()
        main.addListener(listener)
        schedule()
    }

    fun release() {
        released = true
        main.removeListener(listener)
        handler.removeCallbacksAndMessages(null)
        running = false
        abort()
        helperPlayer?.release()
        helperPlayer = null
    }

    private fun step() {
        if (manualSwitch != null) { followManualSwitch(); return }
        if (manualMix != null) { followManualMix(); return }
        if (tryStartArmedMix()) return
        // Mientras la pareja MatchMix está armada para la pista actual, no dejes que el
        // crossfade global dispare otra transición distinta antes del punto elegido.
        if (armedMix?.let { main.currentMediaItem?.mediaId == it.outgoing.mediaId } == true) return
        if (handingOff || manualHandoffRunnable != null) return
        if (fading) { follow(); return }
        val fadeMs = configuredFadeSeconds() * 1000L
        if (fadeMs <= 0L || !main.isPlaying || main.repeatMode == Player.REPEAT_MODE_ONE || !main.hasNextMediaItem()) return
        val duration = main.duration
        if (duration == C.TIME_UNSET || duration < fadeMs * 2 + 2000L) return
        val remaining = duration - main.currentPosition
        val autoDjActive = prefs().getBoolean("autodj_session_active", false)
        // Precarga la pista entrante antes del punto de mezcla para reducir el retardo de prepare().
        if (autoDjActive && remaining in 301L..(fadeMs + 1500L)) preloadNextTrack()

        if (autoDjActive) {
            when (tryBeatSyncedStart(remaining, fadeMs)) {
                BeatStart.STARTED, BeatStart.WAITING -> return
                BeatStart.NOT_AVAILABLE -> Unit
            }
        }
        if (remaining in 300L..fadeMs) begin(remaining)
    }

    private fun preloadNextTrack() {
        val nextIndex = main.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val next = main.getMediaItemAt(nextIndex)
        if (preloadedMediaId == next.mediaId) return
        val h = helperPlayer ?: makeHelper().also { helperPlayer = it }
        setDeckFilter(h, 0f, 0f)
        h.playWhenReady = false
        h.volume = 0f
        h.setMediaItem(next)
        h.prepare()
        preloadedMediaId = next.mediaId
    }

    /** Guarda y arma una mezcla. No inicia audio al tocar un botón: espera al punto configurado de A. */
    fun armMatchMix(
        outgoing: MediaItem,
        incoming: MediaItem,
        outgoingStartMs: Long,
        incomingStartMs: Long,
        outgoingDurationMs: Long,
        incomingDurationMs: Long,
        durationMs: Long,
        style: AutoDjTransitionStyle,
    ): Boolean {
        if (bitPerfectBlocked || released || !matchMixEnabled() || outgoing.mediaId == incoming.mediaId || durationMs < 500L ||
            outgoing.localConfiguration?.uri == null || incoming.localConfiguration?.uri == null) return false
        val safeOut = outgoingStartMs.coerceIn(0L, (outgoingDurationMs - 1L).coerceAtLeast(0L))
        val safeIn = incomingStartMs.coerceIn(0L, (incomingDurationMs - 1L).coerceAtLeast(0L))
        val safeDuration = MatchMixMath.safeDuration(durationMs, outgoingDurationMs - safeOut, incomingDurationMs - safeIn)
            ?: return false
        val armed = ArmedMix(outgoing, incoming, safeOut, safeIn, outgoingDurationMs, incomingDurationMs, safeDuration, style)
        handler.post {
            if (released) return@post
            if (manualMix != null || fading || handingOff) abort()
            val deck = helperPlayer ?: makeHelper().also { helperPlayer = it }
            if (deck.currentMediaItem?.mediaId != incoming.mediaId || deck.playbackState != Player.STATE_READY) {
                deck.stop()
                setDeckFilter(deck, 0f, 0f)
                deck.volume = 0f
                deck.playWhenReady = false
                deck.setMediaItem(incoming, safeIn)
                deck.prepare()
            } else if (kotlin.math.abs(deck.currentPosition - safeIn) > 80L) {
                deck.seekTo(safeIn)
            }
            preloadedMediaId = incoming.mediaId
            armedMix = armed
            persistArmedMix(armed)
            schedule()
        }
        return true
    }

    /** Cambia a la siguiente pista con un crossfade iniciado en el instante del toque. */
    fun transitionToNext(): Boolean {
        if (bitPerfectBlocked) return false
        val index = main.nextMediaItemIndex
        if (index == C.INDEX_UNSET) return false
        return transitionToIndex(index)
    }

    /** Cambia a cualquier posición de la cola actual, también desde la hoja de cola o marcadores. */
    fun transitionToIndex(index: Int): Boolean {
        if (bitPerfectBlocked || index !in 0 until main.mediaItemCount || index == main.currentMediaItemIndex) return false
        return beginManualSwitch(index, null)
    }

    /** Anterior: solo mezcla si el gesto realmente cambia a la pista previa; el reinicio de la actual lo resuelve el VM. */
    fun transitionToPrevious(): Boolean {
        val index = main.previousMediaItemIndex
        if (index == C.INDEX_UNSET) return false
        return transitionToIndex(index)
    }

    /** Reemplaza la cola completa y hace crossfade hacia el índice elegido (p. ej. tocar un álbum en la rueda). */
    fun transitionToSelection(items: List<MediaItem>, index: Int): Boolean {
        if (bitPerfectBlocked || index !in items.indices || items.isEmpty()) return false
        val currentId = main.currentMediaItem?.mediaId
        if (items[index].mediaId == currentId) return false
        return beginManualSwitch(index, items.toList())
    }

    private fun beginManualSwitch(index: Int, replacementQueue: List<MediaItem>?): Boolean {
        if (released || !main.isPlaying || main.currentMediaItem == null) return false
        val source = replacementQueue ?: (0 until main.mediaItemCount).map { main.getMediaItemAt(it) }
        if (index !in source.indices || source[index].mediaId == main.currentMediaItem?.mediaId) return false
        val durationMs = (if (AppSettings.crossfadeSec > 0) AppSettings.crossfadeSec * 1000L else 1_200L).coerceIn(500L, 8_000L)
        val outgoingVolume = main.volume.coerceIn(0f, 1f)
        handler.post {
            if (released || !main.isPlaying) return@post
            // Una nueva orden de cambio sustituye cualquier transición anterior y conserva el nivel de salida actual.
            abort()
            main.volume = outgoingVolume
            val h = helperPlayer ?: makeHelper().also { helperPlayer = it }
            setDeckFilter(main, 0f, 0f)
            setDeckFilter(h, 0f, 0f)
            h.playWhenReady = false
            h.volume = 0f
            h.playbackParameters = main.playbackParameters
            h.setMediaItem(source[index], 0L)
            h.prepare()
            manualSwitch = ManualSwitch(index, replacementQueue, durationMs, outgoingVolume)
            fading = true
            fadeAudioStarted = false
            schedule()
        }
        return true
    }

    private fun followManualSwitch() {
        val change = manualSwitch ?: return
        val h = helperPlayer ?: run { abort(); return }
        val now = nowMs()
        if (!main.playWhenReady || !main.isPlaying) {
            h.playWhenReady = false
            change.lastTickAtMs = 0L
            main.volume = change.outgoingVolume
            return
        }
        if (h.playbackState == Player.STATE_READY && !change.started) {
            h.volume = 0f
            h.playWhenReady = true
            change.started = true
            change.lastTickAtMs = 0L
        } else if (change.started && h.playWhenReady != main.playWhenReady) {
            h.playWhenReady = main.playWhenReady
        }
        if (!change.started || !h.isPlaying) {
            if (now - change.loadingStartedAtMs > 20_000L) abort()
            return
        }
        if (change.lastTickAtMs == 0L) change.lastTickAtMs = now
        else {
            change.playedMs = (change.playedMs + (now - change.lastTickAtMs).coerceAtMost(120L)).coerceAtMost(change.durationMs)
            change.lastTickAtMs = now
        }
        val progress = (change.playedMs.toFloat() / change.durationMs.toFloat()).coerceIn(0f, 1f)
        val gains = ManualCrossfadeCurve.at(progress)
        main.volume = (change.outgoingVolume * gains.outgoing).coerceIn(0f, 1f)
        h.volume = gains.incoming.coerceIn(0f, 1f)
        if (progress >= 1f) {
            h.volume = 1f
            main.volume = 0f
            manualSwitch = null
            if (change.replacementQueue != null) {
                main.setMediaItems(change.replacementQueue, change.targetIndex, h.currentPosition.coerceAtLeast(0L))
                main.prepare()
            } else {
                main.seekTo(change.targetIndex, h.currentPosition.coerceAtLeast(0L))
            }
            main.playWhenReady = true
            autoDjTransition = false
            incomingMatchGain = 1f
            outgoingMatchGain = 1f
            handoff(h)
        }
    }

    /** True while a two-deck handoff is still active; the next AutoMix must wait instead of aborting it. */
    fun isBusyForNextMix(): Boolean = manualMix != null || manualSwitch != null || fading || handingOff || manualHandoffRunnable != null

    fun disarmMatchMix() {
        handler.post {
            armedMix = null
            prefs().edit().putBoolean("matchmix_armed", false).apply()
            clearArmedMixPrefs()
        }
    }

    private fun persistArmedMix(mix: ArmedMix) {
        fun uri(item: MediaItem): String = item.localConfiguration?.uri?.toString().orEmpty()
        val a = mix.outgoing.mediaMetadata
        val b = mix.incoming.mediaMetadata
        prefs().edit()
            .putBoolean("matchmix_armed", true)
            .putString("matchmix_armed_a_id", mix.outgoing.mediaId)
            .putString("matchmix_armed_a_uri", uri(mix.outgoing))
            .putString("matchmix_armed_a_title", a.title?.toString().orEmpty())
            .putString("matchmix_armed_a_artist", a.artist?.toString().orEmpty())
            .putString("matchmix_armed_a_album", a.albumTitle?.toString().orEmpty())
            .putString("matchmix_armed_a_genre", a.genre?.toString().orEmpty())
            .putString("matchmix_armed_b_id", mix.incoming.mediaId)
            .putString("matchmix_armed_b_uri", uri(mix.incoming))
            .putString("matchmix_armed_b_title", b.title?.toString().orEmpty())
            .putString("matchmix_armed_b_artist", b.artist?.toString().orEmpty())
            .putString("matchmix_armed_b_album", b.albumTitle?.toString().orEmpty())
            .putString("matchmix_armed_b_genre", b.genre?.toString().orEmpty())
            .putLong("matchmix_armed_a_duration", mix.outgoingDurationMs)
            .putLong("matchmix_armed_b_duration", mix.incomingDurationMs)
            .putLong("matchmix_armed_a_start", mix.outgoingStartMs)
            .putLong("matchmix_armed_b_start", mix.incomingStartMs)
            .putLong("matchmix_armed_duration", mix.durationMs)
            .putString("matchmix_armed_style", mix.style.name)
            .apply()
    }

    private fun restoreArmedMix() {
        val p = prefs()
        if (!matchMixEnabled()) {
            p.edit().putBoolean("matchmix_armed", false).apply()
            clearArmedMixPrefs()
            return
        }
        if (!p.getBoolean("matchmix_armed", false)) return
        fun readItem(prefix: String): MediaItem? {
            val id = p.getString("matchmix_armed_${prefix}_id", null)?.takeIf { it.isNotBlank() } ?: return null
            val uri = p.getString("matchmix_armed_${prefix}_uri", null)?.takeIf { it.isNotBlank() }?.let(Uri::parse) ?: return null
            val metadata = MediaMetadata.Builder()
                .setTitle(p.getString("matchmix_armed_${prefix}_title", "") ?: "")
                .setArtist(p.getString("matchmix_armed_${prefix}_artist", "") ?: "")
                .setAlbumTitle(p.getString("matchmix_armed_${prefix}_album", "") ?: "")
                .setGenre(p.getString("matchmix_armed_${prefix}_genre", "") ?: "")
                .build()
            return MediaItem.Builder().setMediaId(id).setUri(uri).setMediaMetadata(metadata).build()
        }
        val a = readItem("a") ?: run { p.edit().putBoolean("matchmix_armed", false).apply(); clearArmedMixPrefs(); return }
        val b = readItem("b") ?: run { p.edit().putBoolean("matchmix_armed", false).apply(); clearArmedMixPrefs(); return }
        val aDuration = p.getLong("matchmix_armed_a_duration", 0L)
        val bDuration = p.getLong("matchmix_armed_b_duration", 0L)
        val aStart = p.getLong("matchmix_armed_a_start", 0L)
        val bStart = p.getLong("matchmix_armed_b_start", 0L)
        val duration = p.getLong("matchmix_armed_duration", 6_000L)
        val style = AutoDjTransitionStyle.entries.firstOrNull { it.name == p.getString("matchmix_armed_style", null) }
            ?: AutoDjTransitionStyle.AUTO
        if (aDuration <= aStart || bDuration <= bStart || MatchMixMath.safeDuration(duration, aDuration - aStart, bDuration - bStart) == null) {
            p.edit().putBoolean("matchmix_armed", false).apply()
            clearArmedMixPrefs()
            return
        }
        armedMix = ArmedMix(a, b, aStart, bStart, aDuration, bDuration, duration, style)
    }

    private fun clearArmedMixPrefs() {
        prefs().edit().remove("matchmix_armed_a_id").remove("matchmix_armed_a_uri")
            .remove("matchmix_armed_a_title").remove("matchmix_armed_a_artist").remove("matchmix_armed_a_album").remove("matchmix_armed_a_genre")
            .remove("matchmix_armed_b_id").remove("matchmix_armed_b_uri")
            .remove("matchmix_armed_b_title").remove("matchmix_armed_b_artist").remove("matchmix_armed_b_album").remove("matchmix_armed_b_genre")
            .remove("matchmix_armed_a_duration").remove("matchmix_armed_b_duration")
            .remove("matchmix_armed_a_start").remove("matchmix_armed_b_start")
            .remove("matchmix_armed_duration").remove("matchmix_armed_style").apply()
    }

    private fun tryStartArmedMix(): Boolean {
        if (!matchMixEnabled()) return false
        val mix = armedMix ?: return false
        val position = main.currentPosition
        if (!MatchMixMath.shouldTriggerArmedMix(
                isPlaying = main.isPlaying,
                currentMediaId = main.currentMediaItem?.mediaId,
                outgoingMediaId = mix.outgoing.mediaId,
                positionMs = position,
                triggerAtMs = mix.outgoingStartMs,
            )) return false
        // Usa el punto real actual si el scheduler llega algunos ms tarde; nunca rebobina la canción A.
        val actualStart = position.coerceAtMost(mix.outgoingDurationMs - 500L)
        val duration = MatchMixMath.safeDuration(
            mix.durationMs, mix.outgoingDurationMs - actualStart, mix.incomingDurationMs - mix.incomingStartMs
        ) ?: run {
            armedMix = null
            prefs().edit().putBoolean("matchmix_armed", false).apply()
            clearArmedMixPrefs()
            return false
        }
        armedMix = null
        prefs().edit().putBoolean("matchmix_armed", false).apply()
        clearArmedMixPrefs()
        startManualMix(
            outgoing = main.currentMediaItem ?: mix.outgoing,
            incoming = mix.incoming,
            outgoingStartMs = actualStart,
            incomingStartMs = mix.incomingStartMs,
            outgoingDurationMs = mix.outgoingDurationMs,
            incomingDurationMs = mix.incomingDurationMs,
            durationMs = duration,
            requestedStyle = mix.style,
            preserveOutgoingPlayback = true,
        )
        return true
    }

    /**
     * Inicia una mezcla manual entre dos canciones elegidas en MatchMix Studio.
     * La pista A queda en el motor principal y la B en el segundo deck; al acabar,
     * el motor principal toma el punto exacto del deck B para continuar reproduciendo.
     */
    fun startManualMix(
        outgoing: MediaItem,
        incoming: MediaItem,
        outgoingStartMs: Long,
        incomingStartMs: Long,
        outgoingDurationMs: Long,
        incomingDurationMs: Long,
        durationMs: Long,
        requestedStyle: AutoDjTransitionStyle,
        preserveOutgoingPlayback: Boolean = false,
    ): Boolean {
        if (bitPerfectBlocked || released || !matchMixEnabled() || outgoing.mediaId == incoming.mediaId || durationMs < 500L) return false
        handler.post {
            if (released) return@post
            val helperWasPrepared = preserveOutgoingPlayback && helperPlayer?.let {
                it.currentMediaItem?.mediaId == incoming.mediaId && it.playbackState == Player.STATE_READY &&
                    kotlin.math.abs(it.currentPosition - incomingStartMs) <= 1_500L
            } == true
            abort(preserveHelperMedia = helperWasPrepared)
            // En AutoMix continuo, la cola pertenece al plan actual. No arrastres canciones
            // que venían de una sesión/lista anterior: la siguiente pareja se calculará al cambiar.
            val oldNext = if (prefs().getBoolean("matchmix_auto_continue", false)) emptyList() else
                (main.currentMediaItemIndex + 1 until main.mediaItemCount)
                    .map { main.getMediaItemAt(it) }
                    .filterNot { it.mediaId == outgoing.mediaId || it.mediaId == incoming.mediaId }
            val h = helperPlayer ?: makeHelper().also { helperPlayer = it }
            val outData = readTrackMixData(outgoing)
            val inData = readTrackMixData(incoming)
            val selectedStyle = if (requestedStyle == AutoDjTransitionStyle.AUTO) {
                AutoDjTransitionPlanner.choose(
                    outgoingBpm = outData?.bpm,
                    incomingBpm = inData?.bpm,
                    outgoingEnergyDbfs = outData?.endingEnergyDbfs,
                    incomingEnergyDbfs = inData?.openingEnergyDbfs,
                    outgoingGenre = outgoing.mediaMetadata.genre?.toString(),
                    incomingGenre = incoming.mediaMetadata.genre?.toString(),
                    harmonicCompatibility = HarmonicCompatibility.score(outData?.harmonicKey, inData?.harmonicKey),
                )
            } else requestedStyle

            val maxCorrection = prefs().getInt("matchmix_volume_correction_db", 4).coerceIn(0, 8)
            val gains = AutoDjVolumeMatch.calculate(
                outgoingEndDbfs = outData?.endingEnergyDbfs,
                incomingOpenDbfs = inData?.openingEnergyDbfs,
                maxCorrectionDb = maxCorrection,
            )
            val baseSpeed = main.playbackParameters.speed
            val tolerance = prefs().getInt("autodj_tempo_tolerance", 6).coerceIn(2, 8)
            val tempoMatch = if (outData?.bpm != null && inData?.bpm != null) {
                AutoDjBeatMatch.playbackSpeed(baseSpeed, outData.bpm, inData.bpm, tolerance)
            } else null
            val matchedSpeed = tempoMatch ?: baseSpeed
            var playOutgoingAt = outgoingStartMs.coerceIn(0L, (outgoingDurationMs - 1L).coerceAtLeast(0L))
            var playIncomingAt = incomingStartMs.coerceIn(0L, (incomingDurationMs - 1L).coerceAtLeast(0L))
            var playDurationMs = durationMs
            // Cuando el par permite beatmatching y existen fases estimadas, ambos decks esperan
            // hasta su siguiente compás estimado. Si el desplazamiento no cabe, se conservan
            // exactamente los puntos manuales elegidos por el usuario.
            if (!preserveOutgoingPlayback && tempoMatch != null && outData?.offsetMs != null && inData?.offsetMs != null && outData.bpm != null && inData.bpm != null) {
                val outDelay = AutoDjBeatMatch.delayToGridMs(playOutgoingAt, outData.offsetMs, outData.bpm, 4)
                val inDelay = AutoDjBeatMatch.delayToGridMs(playIncomingAt, inData.offsetMs, inData.bpm, 4)
                if (outDelay != null && inDelay != null && outDelay <= 5_000L && inDelay <= 5_000L) {
                    val candidateOut = playOutgoingAt + outDelay
                    val candidateIn = playIncomingAt + inDelay
                    val candidateDuration = MatchMixMath.safeDuration(
                        durationMs, outgoingDurationMs - candidateOut, incomingDurationMs - candidateIn
                    )
                    if (candidateDuration != null) {
                        playOutgoingAt = candidateOut
                        playIncomingAt = candidateIn
                        playDurationMs = candidateDuration
                    }
                }
            }

            setDeckFilter(main, 0f, 0f)
            setDeckFilter(h, 0f, 0f)
            main.volume = 1f
            h.volume = 0f
            h.playWhenReady = false
            h.volume = 0f
            if (!helperWasPrepared) {
                h.setMediaItem(incoming, playIncomingAt)
                h.prepare()
            } else if (kotlin.math.abs(h.currentPosition - playIncomingAt) > 80L) {
                h.seekTo(playIncomingAt)
            }
            h.playbackParameters = PlaybackParameters(matchedSpeed, main.playbackParameters.pitch)

            // Publica el estado de transición ANTES de cambiar el item principal: ReplayGain
            // y otros listeners deben saber que ambos decks van a mezclarse.
            autoDjTransition = false
            activeTransitionStyle = selectedStyle
            outgoingBaseVolume = 1f
            outgoingMatchGain = gains.outgoing
            incomingMatchGain = gains.incoming
            transitionStartPositionMs = playOutgoingAt
            fromId = outgoing.mediaId
            toId = incoming.mediaId
            manualMix = ManualMix(
                incoming = incoming,
                incomingStartMs = playIncomingAt,
                continuation = oldNext,
                durationMs = playDurationMs.coerceIn(500L, 60_000L),
                style = selectedStyle,
                outgoingGain = gains.outgoing,
                incomingGain = gains.incoming,
            )
            fading = true
            fadeAudioStarted = false
            if (!preserveOutgoingPlayback) {
                main.playWhenReady = false
                main.setMediaItem(outgoing, playOutgoingAt)
                main.prepare()
                main.playbackParameters = PlaybackParameters(baseSpeed, main.playbackParameters.pitch)
            }
            h.playWhenReady = false
            schedule()
        }
        return true
    }

    private fun publishManualMixVisual(active: Boolean) {
        val edit = prefs().edit()
        if (active) {
            edit.putBoolean("matchmix_mix_active", true)
                .putString("matchmix_mix_from_id", fromId)
                .putLong("matchmix_mix_start_ms", transitionStartPositionMs)
                .putString("matchmix_mix_to_id", toId)
        } else {
            edit.putBoolean("matchmix_mix_active", false)
                .remove("matchmix_mix_from_id")
                .remove("matchmix_mix_start_ms")
                .remove("matchmix_mix_to_id")
        }
        edit.apply()
    }

    private fun followManualMix() {
        val mix = manualMix ?: return
        val h = helperPlayer ?: run { abort(); return }
        val now = SystemClock.elapsedRealtime()
        if (!mix.decksStarted) {
            if (main.playbackState == Player.STATE_READY && h.playbackState == Player.STATE_READY) {
                main.playWhenReady = true
                h.playWhenReady = true
                mix.decksStarted = true
            } else if (now - mix.loadingStartedAtMs > 20_000L) {
                abort()
            }
            return
        }
        if (h.playWhenReady != main.playWhenReady) h.playWhenReady = main.playWhenReady
        if (!main.playWhenReady || !main.isPlaying || !h.isPlaying) {
            mix.lastTickAtMs = 0L
            if (main.playWhenReady && now - mix.loadingStartedAtMs > 25_000L) abort()
            return
        }
        if (mix.lastTickAtMs == 0L) {
            mix.lastTickAtMs = now
            transitionStartPositionMs = main.currentPosition
            publishManualMixVisual(true)
            fadeAudioStarted = true
        } else {
            mix.playedMs += (now - mix.lastTickAtMs).coerceAtLeast(0L)
            mix.lastTickAtMs = now
        }
        val progress = (mix.playedMs.toFloat() / mix.durationMs.toFloat()).coerceIn(0f, 1f)
        val (outCurve, inCurve) = AutoDjTransitionCurves.gains(mix.style, progress)
        main.volume = (mix.outgoingGain * outCurve).coerceIn(0f, 1f)
        h.volume = (mix.incomingGain * inCurve).coerceIn(0f, 1f)
        if (mix.style == AutoDjTransitionStyle.BASS_SWAP) {
            val (outLowPass, inHighPass) = AutoDjTransitionCurves.bassSwapCutoffs(progress)
            setDeckFilter(main, outLowPass, 0f)
            setDeckFilter(h, 0f, inHighPass)
        } else {
            setDeckFilter(main, 0f, 0f)
            setDeckFilter(h, 0f, 0f)
        }
        if (progress >= 1f) finishManualMix(mix, h)
    }

    private fun finishManualMix(mix: ManualMix, h: ExoPlayer) {
        if (manualMix !== mix || handingOff) return
        manualMix = null
        handingOff = true
        publishManualMixVisual(false)

        val incomingTargetGain = mix.incomingGain.coerceIn(0f, 1f)
        main.volume = 0f
        main.playWhenReady = false
        main.setMediaItems(listOf(mix.incoming) + mix.continuation, 0, h.currentPosition.coerceAtLeast(mix.incomingStartMs))
        main.playbackParameters = h.playbackParameters
        main.prepare()

        // El deck auxiliar sigue siendo la única salida audible mientras el principal prepara
        // la misma canción. Al estar listo, se alinea con la posición del auxiliar y se hace un
        // cambio exclusivo de salida. No se mezclan dos copias de la misma voz: eso producía
        // eco/chorus y la sensación de que el final se repetía.
        var playRequested = false
        var attempts = 0
        var resyncCount = 0
        var lastResyncAtMs = 0L
        var stableTicks = 0
        var finalSnapAtMs = 0L
        var finalSnapRequested = false
        val handoffStartedAtMs = nowMs()
        val handoff = object : Runnable {
            override fun run() {
                if (released || !handingOff) return
                attempts++

                if (!playRequested && main.playbackState == Player.STATE_READY) {
                    main.seekTo(h.currentPosition.coerceAtLeast(0L))
                    main.playWhenReady = true
                    playRequested = true
                }

                val primaryPlaying = playRequested && main.isPlaying
                val helperPlaying = h.isPlaying
                val manualDrift = kotlin.math.abs(main.currentPosition - h.currentPosition)
                if (primaryPlaying && helperPlaying) {
                    if (manualDrift <= CrossfadeHandoffPolicy.MAX_POSITION_DRIFT_MS) stableTicks++ else stableTicks = 0

                    // CORRECCIÓN IMPORTANTE: el deck principal está silenciado. Corrige su posición
                    // con seekTo() mientras sigue preparado/reproduciendo; no alternes playWhenReady
                    // false/true cada 100 ms, porque reinicia el reloj del decoder y puede prolongar
                    // indefinidamente el traspaso.
                    if (CrossfadeHandoffPolicy.shouldResync(manualDrift, resyncCount, nowMs() - lastResyncAtMs) &&
                        main.playbackState == Player.STATE_READY
                    ) {
                        main.seekTo(h.currentPosition.coerceAtLeast(0L))
                        resyncCount++
                        lastResyncAtMs = nowMs()
                        stableTicks = 0
                    }

                    // Límite de recuperación: después de dos correcciones no mantener el usuario
                    // atrapado en un bucle de sincronización. Se hace un último ajuste y se entrega
                    // el audio tras estabilizar brevemente el decoder principal.
                    if (CrossfadeHandoffPolicy.shouldRequestFinalSnap(nowMs() - handoffStartedAtMs) && !finalSnapRequested) {
                        main.seekTo(h.currentPosition.coerceAtLeast(0L))
                        finalSnapRequested = true
                        finalSnapAtMs = nowMs()
                    }
                }

                val synchronized = stableTicks >= 2
                val fallbackReady = finalSnapRequested && primaryPlaying &&
                    CrossfadeHandoffPolicy.isFinalSnapSettled(nowMs() - finalSnapAtMs)
                if (primaryPlaying && (synchronized || !helperPlaying || fallbackReady)) {
                    h.volume = 0f
                    h.playWhenReady = false
                    main.volume = incomingTargetGain
                    setDeckFilter(main, 0f, 0f)
                    setDeckFilter(h, 0f, 0f)
                    h.stop()
                    h.clearMediaItems()
                    preloadedMediaId = null
                    fading = false
                    fadeAudioStarted = false
                    handingOff = false
                    manualHandoffRunnable = null
                    publishManualMixVisual(false)
                    clearMixState()
                    if (incomingTargetGain < 0.999f) {
                        returnVolumeToUnity(incomingTargetGain)
                    } else {
                        main.volume = 1f
                        if (!released) PlaybackService.refreshReplayGainForCurrentTrack()
                    }
                    schedule()
                    return
                }

                // El deck auxiliar permanece audible todo el tiempo; el principal sigue silenciado.
                handler.postDelayed(this, if (attempts < 480) 20L else 50L)
            }
        }
        manualHandoffRunnable = handoff
        handler.post(handoff)
    }

    private fun readTrackMixData(item: MediaItem?): TrackMixData? {
        val id = item?.mediaId?.toLongOrNull() ?: return null
        val raw = context.getSharedPreferences(AUTODJ_PROFILE_PREFS, Context.MODE_PRIVATE)
            .getString(id.toString(), null) ?: return null
        val parts = raw.split(':')
        if (parts.size < 7) return null
        fun rms(index: Int): Float? = parts.getOrNull(index)?.toFloatOrNull()
            ?.takeIf { it.isFinite() && it in -119f..0f }
        fun trend(index: Int): Float? = parts.getOrNull(index)?.toFloatOrNull()
            ?.takeIf { it.isFinite() && it in -60f..60f }
        val root = parts.getOrNull(7)?.toIntOrNull()?.takeIf { it in 0..11 }
        val major = parts.getOrNull(8)?.toIntOrNull()?.let { it == 1 }
        val confidence = parts.getOrNull(9)?.toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..1f }
        val key = if (root != null && major != null && confidence != null) HarmonicKey(root, major, confidence) else null
        return TrackMixData(
            bpm = parts[1].toIntOrNull()?.takeIf { it in 60..180 },
            offsetMs = parts[2].toLongOrNull()?.takeIf { it >= 0L },
            openingEnergyDbfs = rms(3),
            endingEnergyDbfs = rms(4),
            openingBuildDb = trend(5),
            endingFadeDb = trend(6),
            harmonicKey = key,
        )
    }

    private fun tryBeatSyncedStart(remaining: Long, fadeMs: Long): BeatStart {
        val current = readTrackMixData(main.currentMediaItem) ?: return BeatStart.NOT_AVAILABLE
        val nextIndex = main.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return BeatStart.NOT_AVAILABLE
        val next = readTrackMixData(main.getMediaItemAt(nextIndex)) ?: return BeatStart.NOT_AVAILABLE
        val currentBpm = current.bpm ?: return BeatStart.NOT_AVAILABLE
        val currentOffset = current.offsetMs ?: return BeatStart.NOT_AVAILABLE
        val nextOffset = next.offsetMs ?: return BeatStart.NOT_AVAILABLE
        val nextBpm = next.bpm ?: return BeatStart.NOT_AVAILABLE

        val p = prefs()
        val baseSpeed = p.getFloat("autodj_base_speed", main.playbackParameters.speed)
        val tolerance = p.getInt("autodj_tempo_tolerance", 6).coerceIn(2, 8)
        val desiredSpeed = AutoDjBeatMatch.playbackSpeed(baseSpeed, currentBpm, nextBpm, tolerance)
            ?: return BeatStart.NOT_AVAILABLE
        val gridBeats = p.getInt("autodj_grid_beats", 4).takeIf { it in setOf(1, 4, 16) } ?: 4
        val delayToGrid = AutoDjBeatMatch.delayToGridMs(
            positionMs = main.currentPosition,
            beatOffsetMs = currentOffset,
            bpm = currentBpm,
            gridBeats = gridBeats,
        ) ?: return BeatStart.NOT_AVAILABLE
        if (delayToGrid >= remaining) return BeatStart.NOT_AVAILABLE
        val remainingAtGrid = remaining - delayToGrid
        if (remainingAtGrid > fadeMs) return BeatStart.WAITING
        if (remainingAtGrid < 300L) return BeatStart.NOT_AVAILABLE
        if (delayToGrid > 75L) return BeatStart.WAITING

        begin(
            remaining = remaining,
            incomingStartMs = nextOffset,
            incomingSpeed = desiredSpeed,
            fadeDurationMs = fadeMs,
        )
        return BeatStart.STARTED
    }

    private fun publishMixVisual(active: Boolean) {
        val editor = prefs().edit()
        if (active && autoDjTransition) {
            editor.putBoolean("autodj_mix_active", true)
                .putString("autodj_mix_from_id", fromId)
                .putLong("autodj_mix_start_ms", transitionStartPositionMs)
                .putString("autodj_mix_to_id", toId)
        } else {
            editor.putBoolean("autodj_mix_active", false)
                .remove("autodj_mix_from_id")
                .remove("autodj_mix_start_ms")
                .remove("autodj_mix_to_id")
        }
        editor.apply()
    }

    private fun begin(
        remaining: Long,
        incomingStartMs: Long = 0L,
        incomingSpeed: Float = main.playbackParameters.speed,
        fadeDurationMs: Long = remaining,
    ) {
        val index = main.nextMediaItemIndex
        if (index == C.INDEX_UNSET) return
        // Si había una recuperación suave anterior, se termina antes de iniciar otra mezcla.
        val wasReturningToUnity = volumeReturnRunnable != null
        volumeReturnRunnable?.let(handler::removeCallbacks)
        volumeReturnRunnable = null
        if (wasReturningToUnity) main.volume = 1f

        val next = main.getMediaItemAt(index)
        val outgoingData = readTrackMixData(main.currentMediaItem)
        val incomingData = readTrackMixData(next)
        autoDjTransition = prefs().getBoolean("autodj_session_active", false)
        val requestedStyle = if (autoDjTransition) {
            runCatching {
                AutoDjTransitionStyle.valueOf(prefs().getString("autodj_transition_style", "AUTO") ?: "AUTO")
            }.getOrDefault(AutoDjTransitionStyle.AUTO)
        } else AutoDjTransitionStyle.SMOOTH
        activeTransitionStyle = if (requestedStyle == AutoDjTransitionStyle.AUTO) {
            AutoDjTransitionPlanner.choose(
                outgoingBpm = outgoingData?.bpm,
                incomingBpm = incomingData?.bpm,
                outgoingEnergyDbfs = outgoingData?.endingEnergyDbfs,
                incomingEnergyDbfs = incomingData?.openingEnergyDbfs,
                outgoingGenre = main.currentMediaItem?.mediaMetadata?.genre?.toString(),
                incomingGenre = next.mediaMetadata.genre?.toString(),
                harmonicCompatibility = HarmonicCompatibility.score(outgoingData?.harmonicKey, incomingData?.harmonicKey),
            )
        } else requestedStyle
        // Conserva la atenuación de pista ya aplicada (por ejemplo, ReplayGain fallback).
        outgoingBaseVolume = main.volume.coerceIn(0f, 1f)
        outgoingMatchGain = 1f
        incomingMatchGain = 1f
        if (autoDjTransition && prefs().getBoolean("autodj_volume_match", true)) {
            val baseGainDb = if (outgoingBaseVolume > 0f) 20.0 * log10(outgoingBaseVolume.toDouble()) else -119.0
            val effectiveOutgoingRms = outgoingData?.endingEnergyDbfs?.let {
                (it + baseGainDb.toFloat()).coerceIn(-119f, 0f)
            }
            val gains = AutoDjVolumeMatch.calculate(
                outgoingEndDbfs = effectiveOutgoingRms,
                incomingOpenDbfs = incomingData?.openingEnergyDbfs,
                maxCorrectionDb = prefs().getInt("autodj_volume_max_db", 4).coerceIn(2, 8),
            )
            outgoingMatchGain = gains.outgoing
            incomingMatchGain = gains.incoming
        }
        outgoingEndingFadeDb = outgoingData?.endingFadeDb
        incomingOpeningBuildDb = incomingData?.openingBuildDb
        transitionStartPositionMs = main.currentPosition
        fromId = main.currentMediaItem?.mediaId
        toId = next.mediaId

        val h = helperPlayer ?: makeHelper().also { helperPlayer = it }
        setDeckFilter(main, 0f, 0f)
        setDeckFilter(h, 0f, 0f)
        h.volume = 0f
        if (preloadedMediaId != next.mediaId) {
            h.playWhenReady = false
            h.setMediaItem(next)
            h.prepare()
            preloadedMediaId = next.mediaId
        }
        h.playbackParameters = PlaybackParameters(incomingSpeed, main.playbackParameters.pitch)
        if (incomingStartMs > 0L) h.seekTo(incomingStartMs)
        h.playWhenReady = true
        span = minOf(remaining.coerceAtLeast(1L), fadeDurationMs.coerceAtLeast(1L))
        lastRemaining = remaining
        fadeAudioStarted = false
        fading = true
    }

    private fun follow() {
        val h = helperPlayer ?: run { abort(); return }
        val currentId = main.currentMediaItem?.mediaId
        if (currentId == toId && currentId != fromId) {
            if (fadeAudioStarted && h.isPlaying && lastRemaining <= 1500L) handoff(h) else abort()
            return
        }
        if (currentId != fromId) { abort(); return }
        val duration = main.duration
        if (duration == C.TIME_UNSET) { abort(); return }
        val remaining = duration - main.currentPosition
        if (fadeAudioStarted && remaining > span + 1000L) { abort(); return }
        lastRemaining = remaining
        if (h.playWhenReady != main.playWhenReady) h.playWhenReady = main.playWhenReady
        // No se atenúa la pista saliente hasta que el segundo motor ya esté reproduciendo.
        // Así se evita un hueco si el archivo entrante tarda en prepararse.
        if (!main.isPlaying) return
        if (!h.isPlaying) {
            if (remaining <= 300L) abort()
            return
        }
        if (!fadeAudioStarted) {
            fadeAudioStarted = true
            span = minOf(remaining.coerceAtLeast(1L), span.coerceAtLeast(1L))
            transitionStartPositionMs = main.currentPosition
            publishMixVisual(true)
        }

        val progress = (1f - remaining.toFloat() / span).coerceIn(0f, 1f)
        val outgoingProgress = if (autoDjTransition)
            AutoDjVolumeMatch.outgoingProgress(progress, outgoingEndingFadeDb) else progress
        val incomingProgress = if (autoDjTransition)
            AutoDjVolumeMatch.incomingProgress(progress, incomingOpeningBuildDb) else progress

        val outgoingCurve: Float
        val incomingCurve: Float
        if (autoDjTransition && activeTransitionStyle == AutoDjTransitionStyle.PUNCH) {
            val curves = AutoDjTransitionCurves.gains(activeTransitionStyle, progress)
            outgoingCurve = curves.first
            incomingCurve = curves.second
        } else {
            outgoingCurve = cos(outgoingProgress * PI / 2).toFloat().coerceIn(0f, 1f)
            incomingCurve = sin(incomingProgress * PI / 2).toFloat().coerceIn(0f, 1f)
        }
        main.volume = (outgoingBaseVolume * outgoingMatchGain * outgoingCurve).coerceIn(0f, 1f)
        h.volume = (incomingMatchGain * incomingCurve).coerceIn(0f, 1f)

        if (autoDjTransition && activeTransitionStyle == AutoDjTransitionStyle.BASS_SWAP) {
            val (outgoingLowPass, incomingHighPass) = AutoDjTransitionCurves.bassSwapCutoffs(progress)
            setDeckFilter(main, outgoingLowPass, 0f)
            setDeckFilter(h, 0f, incomingHighPass)
        } else {
            setDeckFilter(main, 0f, 0f)
            setDeckFilter(h, 0f, 0f)
        }
    }

    private fun handoff(h: ExoPlayer) {
        handingOff = true
        val wasAutoDjTransition = autoDjTransition
        val incomingTargetGain = incomingMatchGain.coerceIn(0f, 1f)
        if (prefs().getBoolean("autodj_session_active", false)) {
            main.playbackParameters = h.playbackParameters
        }

        // El main ya cambió al mismo MediaItem que reproduce el deck auxiliar. Se usa el
        // auxiliar como única salida durante la resincronización y después se conmuta al main.
        // Un crossfade entre dos decoders de la misma canción suma fases y duplica las voces.
        main.volume = 0f
        // En el crossfade de cola normal el player principal ya cambió al mismo MediaItem.
        // No lo pauses para resincronizarlo: el deck auxiliar es la salida audible mientras tanto.
        if (!main.playWhenReady) main.playWhenReady = true
        main.seekTo(h.currentPosition.coerceAtLeast(0L))

        var attempts = 0
        var resyncCount = 0
        var lastResyncAtMs = 0L
        var stableTicks = 0
        var finalSnapAtMs = 0L
        var finalSnapRequested = false
        val handoffStartedAtMs = nowMs()
        val relay = object : Runnable {
            override fun run() {
                if (!handingOff || released) return
                attempts++
                if (!main.isPlaying) {
                    handler.postDelayed(this, if (attempts < 480) 20L else 50L)
                    return
                }

                val drift = kotlin.math.abs(main.currentPosition - h.currentPosition)
                if (h.isPlaying && drift <= CrossfadeHandoffPolicy.MAX_POSITION_DRIFT_MS) stableTicks++ else stableTicks = 0

                // Una o dos correcciones de posición en silencio. Nunca se pausa/reanuda el
                // reproductor principal en bucle: eso reiniciaba repetidamente su reloj de audio.
                if (h.isPlaying && CrossfadeHandoffPolicy.shouldResync(drift, resyncCount, nowMs() - lastResyncAtMs) &&
                    main.playbackState == Player.STATE_READY
                ) {
                    main.seekTo(h.currentPosition.coerceAtLeast(0L))
                    resyncCount++
                    lastResyncAtMs = nowMs()
                    stableTicks = 0
                }
                if (CrossfadeHandoffPolicy.shouldRequestFinalSnap(nowMs() - handoffStartedAtMs) && !finalSnapRequested && h.isPlaying) {
                    main.seekTo(h.currentPosition.coerceAtLeast(0L))
                    finalSnapRequested = true
                    finalSnapAtMs = nowMs()
                }

                val synchronized = stableTicks >= 2
                val fallbackReady = finalSnapRequested && CrossfadeHandoffPolicy.isFinalSnapSettled(nowMs() - finalSnapAtMs)
                if (!CrossfadeHandoffPolicy.canSwitchToPrimary(main.isPlaying, h.isPlaying, drift) &&
                    !synchronized && !fallbackReady
                ) {
                    handler.postDelayed(this, 20L)
                    return
                }
                h.volume = 0f
                h.playWhenReady = false
                main.volume = incomingTargetGain
                setDeckFilter(main, 0f, 0f)
                setDeckFilter(h, 0f, 0f)
                h.stop()
                h.clearMediaItems()
                preloadedMediaId = null
                fading = false
                fadeAudioStarted = false
                handingOff = false
                publishMixVisual(false)
                clearMixState()
                if (wasAutoDjTransition && incomingTargetGain < 0.999f) {
                    returnVolumeToUnity(incomingTargetGain)
                } else {
                    main.volume = 1f
                    if (!released) PlaybackService.refreshReplayGainForCurrentTrack()
                }
                schedule()
            }
        }
        handler.post(relay)
    }

    /** Devuelve el volumen suavemente a la ganancia normal tras compensar la entrada más fuerte. */
    private fun returnVolumeToUnity(startGain: Float) {
        val startedAt = SystemClock.elapsedRealtime()
        val durationMs = 900L
        val start = startGain.coerceIn(0f, 1f)
        val ramp = object : Runnable {
            override fun run() {
                if (released) return
                val linear = ((SystemClock.elapsedRealtime() - startedAt).toFloat() / durationMs).coerceIn(0f, 1f)
                val smooth = linear * linear * (3f - 2f * linear)
                main.volume = (start + (1f - start) * smooth).coerceIn(0f, 1f)
                if (linear < 1f) {
                    handler.postDelayed(this, 25L)
                } else {
                    main.volume = 1f
                    volumeReturnRunnable = null
                    PlaybackService.refreshReplayGainForCurrentTrack()
                }
            }
        }
        volumeReturnRunnable = ramp
        handler.post(ramp)
    }

    private fun clearMixState() {
        autoDjTransition = false
        activeTransitionStyle = AutoDjTransitionStyle.SMOOTH
        outgoingBaseVolume = 1f
        outgoingMatchGain = 1f
        incomingMatchGain = 1f
        outgoingEndingFadeDb = null
        incomingOpeningBuildDb = null
        transitionStartPositionMs = 0L
        fromId = null
        toId = null
    }

    private fun abort(preserveHelperMedia: Boolean = false) {
        val wasTransitioning = fading || handingOff || manualMix != null || manualSwitch != null || manualHandoffRunnable != null
        manualHandoffRunnable?.let(handler::removeCallbacks)
        manualHandoffRunnable = null
        manualMix = null
        manualSwitch = null
        volumeReturnRunnable?.let(handler::removeCallbacks)
        volumeReturnRunnable = null
        helperPlayer?.let {
            setDeckFilter(it, 0f, 0f)
            it.volume = 0f
            if (!preserveHelperMedia) {
                it.stop()
                it.clearMediaItems()
            }
        }
        setDeckFilter(main, 0f, 0f)
        preloadedMediaId = null
        main.volume = 1f
        fading = false
        fadeAudioStarted = false
        handingOff = false
        publishMixVisual(false)
        publishManualMixVisual(false)
        clearMixState()
        if (wasTransitioning && !released) PlaybackService.refreshReplayGainForCurrentTrack()
    }
}
