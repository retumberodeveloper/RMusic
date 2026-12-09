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
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.LibraryResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import com.google.common.collect.ImmutableList
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.WeakHashMap
import java.util.Collections
import kotlin.math.pow

/** Entrega a la notificación y a la pantalla de bloqueo la portada REAL del archivo (no la caché obsoleta de Android). */
@UnstableApi
class CoverBitmapLoader(private val ctx: Context) : BitmapLoader {
    private val exec = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun supportsMimeType(mimeType: String): Boolean = true

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        exec.submit(Callable<Bitmap> { BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw IllegalStateException("imagen inválida") })

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        exec.submit(Callable<Bitmap> {
            // La ausencia de carátula no debe convertir la selección de una canción en un error
            // de carga en Android Auto. Primero se intenta extraer el arte del archivo y, si no
            // existe, se entrega el logotipo de RMusic como imagen de reserva.
            Covers.loadForNotification(ctx, uri)
                ?: BitmapFactory.decodeResource(ctx.resources, R.drawable.rmusic_logo)
                ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        })
}

/**
 * Motor de audio. Vive en un servicio: sigue sonando con la app cerrada, con notificación,
 * pantalla de bloqueo, auriculares Bluetooth y botones multimedia (todo vía MediaSession).
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {
    companion object {
        @Volatile private var activeService: PlaybackService? = null
        fun setHrtfContentSpatialized(enabled: Boolean) {
            activeService?.applyHrtfContentSpatialized(enabled)
        }
        fun refreshReplayGainForCurrentTrack() {
            activeService?.let { service ->
                val uri = service.mainPlayer?.currentMediaItem?.localConfiguration?.uri
                service.applyReplayGain(uri)
                service.crossfade?.wake()
            }
        }
        fun armMatchMix(
            outgoing: MediaItem,
            incoming: MediaItem,
            outgoingStartMs: Long,
            incomingStartMs: Long,
            outgoingDurationMs: Long,
            incomingDurationMs: Long,
            durationMs: Long,
            style: AutoDjTransitionStyle,
        ): Boolean = activeService?.let { service ->
            !service.bitPerfectActive && service.crossfade?.armMatchMix(
                outgoing, incoming, outgoingStartMs, incomingStartMs, outgoingDurationMs, incomingDurationMs, durationMs, style
            ) == true
        } == true

        fun disarmMatchMix() { activeService?.crossfade?.disarmMatchMix() }
        fun setMatchMixEnabled(enabled: Boolean) { activeService?.crossfade?.setMatchMixEnabled(enabled) }
        fun isMatchMixBusy(): Boolean = activeService?.crossfade?.isBusyForNextMix() == true

        fun transitionToNext(): Boolean = activeService?.let { !it.bitPerfectActive && it.crossfade?.transitionToNext() == true } == true
        fun transitionToPrevious(): Boolean = activeService?.let { !it.bitPerfectActive && it.crossfade?.transitionToPrevious() == true } == true
        fun transitionToIndex(index: Int): Boolean = activeService?.let { !it.bitPerfectActive && it.crossfade?.transitionToIndex(index) == true } == true
        fun transitionToSelection(items: List<MediaItem>, index: Int): Boolean =
            activeService?.let { !it.bitPerfectActive && it.crossfade?.transitionToSelection(items, index) == true } == true
        fun configureAudioQuality(spec: TrackAudioSpec): Boolean = activeService?.applyAudioQuality(spec) == true
        fun isBitPerfectActive(): Boolean = activeService?.bitPerfectActive == true
        fun pauseWithFade(durationMs: Long = 420L): Boolean = activeService?.fadePause(durationMs) == true
        fun cancelPauseFade() { activeService?.cancelPauseFade() }

        fun startMatchMix(
            outgoing: MediaItem,
            incoming: MediaItem,
            outgoingStartMs: Long,
            incomingStartMs: Long,
            outgoingDurationMs: Long,
            incomingDurationMs: Long,
            durationMs: Long,
            style: AutoDjTransitionStyle,
        ): Boolean = activeService?.let { service ->
            !service.bitPerfectActive && service.crossfade?.startManualMix(
                outgoing, incoming, outgoingStartMs, incomingStartMs, outgoingDurationMs, incomingDurationMs, durationMs, style
            ) == true
        } == true
    }

    private var session: MediaLibraryService.MediaLibrarySession? = null
    private val browserExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var browserTracks: List<Track> = emptyList()
    @Volatile private var browserAllTracks: List<Track> = emptyList()
    @Volatile private var browserLoadedAt = 0L
    private var crossfade: CrossfadeController? = null
    private var mainPlayer: ExoPlayer? = null
    // Cada deck tiene su propio OndaAudioProcessor para que Auto DJ pueda filtrar entrada/salida
    // sin modificar el ecualizador global ni afectar ambos reproductores a la vez.
    private val mixProcessors = Collections.synchronizedMap(WeakHashMap<ExoPlayer, OndaAudioProcessor>())
    private val replayGainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioQualityScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var replayGainRequest = 0
    @Volatile private var audioQualityRequest = 0
    @Volatile private var configuredQualityTrackId = -1L
    @Volatile private var bitPerfectActive = false
    @Volatile private var mainAudioProcessor: OndaAudioProcessor? = null
    private val pauseFadeHandler = Handler(Looper.getMainLooper())
    private var pauseFadeRunnable: Runnable? = null

    private fun cancelPauseFade() {
        pauseFadeRunnable?.let(pauseFadeHandler::removeCallbacks)
        pauseFadeRunnable = null
        PlaybackAudioFade.gain = 1f
    }

    private fun fadePause(durationMs: Long): Boolean {
        val player = mainPlayer ?: return false
        if (bitPerfectActive) { cancelPauseFade(); player.pause(); return true }
        if (!player.isPlaying) { player.pause(); return true }
        cancelPauseFade()
        val start = SystemClock.elapsedRealtime()
        val duration = durationMs.coerceIn(150L, 1_500L)
        val startGain = PlaybackAudioFade.gain.coerceIn(0f, 1f)
        val fade = object : Runnable {
            override fun run() {
                if (mainPlayer !== player) { cancelPauseFade(); return }
                val linear = ((SystemClock.elapsedRealtime() - start).toFloat() / duration).coerceIn(0f, 1f)
                val eased = linear * linear * (3f - 2f * linear)
                PlaybackAudioFade.gain = startGain * (1f - eased)
                if (linear >= 1f) {
                    player.pause()
                    PlaybackAudioFade.gain = 1f
                    pauseFadeRunnable = null
                } else pauseFadeHandler.postDelayed(this, 16L)
            }
        }
        pauseFadeRunnable = fade
        pauseFadeHandler.post(fade)
        return true
    }

    /** Crea un ExoPlayer con la cadena de audio de Onda (balance + espectro). */
    private fun buildPlayer(mainPlayer: Boolean, sharedSession: Int = 0): ExoPlayer {
        val tap = OndaAudioProcessor()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
            ): AudioSink? = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(false) // Permite conservar PCM entero 16/24/32-bit; la ruta DSP Hi-Res convierte a Float32 desde OndaAudioProcessor.
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf<AudioProcessor>(tap))
                .build()
        }
        val p = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .setSpatializationBehavior(if (Fx.hrtfActive) C.SPATIALIZATION_BEHAVIOR_NEVER else C.SPATIALIZATION_BEHAVIOR_AUTO)
                    .build(),
                mainPlayer                       // solo el motor principal gestiona el foco de audio
            )
            .setHandleAudioBecomingNoisy(mainPlayer)   // pausa al desconectar auriculares / Bluetooth
            .build()
        mixProcessors[p] = tap
        if (mainPlayer) mainAudioProcessor = tap
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                if (mainPlayer) AudioRuntimeInfo.decoderName = decoderName
            }
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                if (!mainPlayer) return
                val sampleBytes = when (audioTrackConfig.encoding) {
                    C.ENCODING_PCM_8BIT -> 1
                    C.ENCODING_PCM_16BIT -> 2
                    C.ENCODING_PCM_24BIT -> 3
                    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
                    else -> 0
                }
                val channels = Integer.bitCount(audioTrackConfig.channelConfig)
                val encoding = when (audioTrackConfig.encoding) {
                    C.ENCODING_PCM_8BIT -> "PCM 8-bit"
                    C.ENCODING_PCM_16BIT -> "PCM 16-bit"
                    C.ENCODING_PCM_24BIT -> "PCM 24-bit packed"
                    C.ENCODING_PCM_32BIT -> "PCM 32-bit"
                    C.ENCODING_PCM_FLOAT -> "PCM Float32"
                    else -> "Encoding ${audioTrackConfig.encoding}"
                }
                AudioRuntimeInfo.updateOutput(
                    audioTrackConfig.sampleRate,
                    channels,
                    encoding,
                    audioTrackConfig.bufferSize,
                    sampleBytes,
                    audioTrackConfig.offload,
                )
                if (bitPerfectActive) {
                    val exact = mainAudioProcessor?.bitPerfectInputMatches == true &&
                        audioTrackConfig.sampleRate == AudioRuntimeInfo.bitPerfectExpectedSampleRate &&
                        channels == AudioRuntimeInfo.bitPerfectExpectedChannels &&
                        audioTrackConfig.encoding == AudioRuntimeInfo.bitPerfectExpectedEncoding &&
                        !audioTrackConfig.offload
                    if (!exact) {
                        // El AudioTrack real no abrió exactamente el PCM/frecuencia solicitados.
                        // Se retira Bit-perfect en vez de mostrar una etiqueta falsa.
                        val decoderMatches = mainAudioProcessor?.bitPerfectInputMatches == true
                        val reason = if (!decoderMatches) {
                            "El decoder entregó ${mainAudioProcessor?.bitPerfectInputDescription ?: "un PCM diferente"}; continúa en Hi-Res PCM normal"
                        } else {
                            "AudioTrack negoció ${audioTrackConfig.sampleRate} Hz / $encoding; continúa en Hi-Res PCM normal"
                        }
                        disableBitPerfectAfterNegotiation(reason)
                    } else {
                        AudioRuntimeInfo.bitPerfectVerified = true
                        AudioRuntimeInfo.qualityRoute = AudioRuntimeInfo.qualityRoute.replace("verificando AudioTrack", "AudioTrack confirmado")
                    }
                }
            }
        })
        if (sharedSession != 0) p.audioSessionId = sharedSession    // los efectos del sistema siguen compartidos; filtros PCM son por deck
        return p
    }

    /** Desactiva el spatializer automático del sistema mientras el PCM ya lleva nuestro HRTF binaural. */
    private fun applyHrtfContentSpatialized(enabled: Boolean) {
        val attrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .setSpatializationBehavior(if (enabled || bitPerfectActive) C.SPATIALIZATION_BEHAVIOR_NEVER else C.SPATIALIZATION_BEHAVIOR_AUTO)
            .build()
        try { mainPlayer?.setAudioAttributes(attrs, true) } catch (_: Exception) { }
        val decks = synchronized(mixProcessors) { mixProcessors.keys.toList() }
        decks.filter { it !== mainPlayer }.forEach { deck ->
            try { deck.setAudioAttributes(attrs, false) } catch (_: Exception) { }
        }
    }

    private fun applyAudioQuality(spec: TrackAudioSpec): Boolean {
        val wasBitPerfect = bitPerfectActive
        val decision = AudioQualityRouting.configure(applicationContext, spec)
        configuredQualityTrackId = spec.trackId
        bitPerfectActive = decision.bitPerfect
        mainAudioProcessor?.bitPerfectPassThrough = decision.bitPerfect
        runCatching { mainPlayer?.setPreferredAudioDevice(decision.preferredDevice) }
        Fx.setBitPerfectMode(decision.bitPerfect)
        crossfade?.setBitPerfectBlocked(decision.bitPerfect)
        AudioRuntimeInfo.qualityRoute = decision.label
        AudioRuntimeInfo.bitPerfectActive = decision.bitPerfect
        AudioRuntimeInfo.bitPerfectExpectedSampleRate = decision.expectedSampleRate
        AudioRuntimeInfo.bitPerfectExpectedChannels = decision.expectedChannels
        AudioRuntimeInfo.bitPerfectExpectedEncoding = decision.expectedEncoding
        AudioRuntimeInfo.bitPerfectVerified = false
        AudioRuntimeInfo.bitPerfectInputMismatch = ""
        mainAudioProcessor?.resetBitPerfectInputCheck()
        if (decision.bitPerfect) {
            cancelPauseFade()
            PlaybackAudioFade.gain = 1f
            mainPlayer?.volume = 1f
            mainPlayer?.playbackParameters = PlaybackParameters.DEFAULT
            Fx.setReplayGainDb(0f)
        } else if (wasBitPerfect) {
            // Se restaura la velocidad guardada al volver a una pista normal/Hi-Res procesada.
            val prefs = getSharedPreferences("onda", MODE_PRIVATE)
            val speed = prefs.getFloat("speed", 1f).coerceIn(0.5f, 2f)
            val pitch = prefs.getFloat("pitch", 1f).coerceIn(0.5f, 2f)
            mainPlayer?.playbackParameters = PlaybackParameters(speed, pitch)
        }
        applyHrtfContentSpatialized(Fx.hrtfActive)
        return decision.bitPerfect
    }

    private fun disableBitPerfectAfterNegotiation(reason: String) {
        bitPerfectActive = false
        mainAudioProcessor?.bitPerfectPassThrough = false
        Fx.setBitPerfectMode(false)
        crossfade?.setBitPerfectBlocked(false)
        AudioRuntimeInfo.bitPerfectActive = false
        AudioRuntimeInfo.qualityRoute = reason
        AudioRuntimeInfo.bitPerfectExpectedSampleRate = 0
        AudioRuntimeInfo.bitPerfectExpectedChannels = 0
        AudioRuntimeInfo.bitPerfectExpectedEncoding = 0
        AudioRuntimeInfo.bitPerfectVerified = false
        AudioRuntimeInfo.bitPerfectInputMismatch = ""
        mainAudioProcessor?.resetBitPerfectInputCheck()
        runCatching { mainPlayer?.setPreferredAudioDevice(null) }
        runCatching { AudioQualityRouting.configure(applicationContext, TrackAudioSpec("PCM", "", 0, 0, 0, false, null)) }
        val prefs = getSharedPreferences("onda", MODE_PRIVATE)
        mainPlayer?.playbackParameters = PlaybackParameters(
            prefs.getFloat("speed", 1f).coerceIn(0.5f, 2f),
            prefs.getFloat("pitch", 1f).coerceIn(0.5f, 2f),
        )
        applyHrtfContentSpatialized(Fx.hrtfActive)
    }

    private fun prepareAudioQualityFor(mediaItem: MediaItem?) {
        val mediaId = mediaItem?.mediaId ?: return
        val id = mediaId.toLongOrNull() ?: return
        if (configuredQualityTrackId == id) return
        val track = AudioQualityRouting.trackFor(id) ?: return
        val request = ++audioQualityRequest
        audioQualityScope.launch {
            val spec = readTrackAudioSpec(applicationContext, track)
            val canRequestBitPerfect = AudioQualityRouting.canRequestBitPerfect(applicationContext, spec)
            withContext(Dispatchers.Main.immediate) {
                val player = mainPlayer ?: return@withContext
                if (request != audioQualityRequest || player.currentMediaItem?.mediaId != mediaId) return@withContext
                val wasBitPerfect = bitPerfectActive
                val routeMustReopen = wasBitPerfect || canRequestBitPerfect
                val shouldResume = player.playWhenReady
                val currentIndex = player.currentMediaItemIndex
                val currentPosition = player.currentPosition.coerceAtLeast(0L)
                if (routeMustReopen) player.pause()
                applyAudioQuality(spec)
                if (routeMustReopen) {
                    // Un cambio de mixer/formato puede ocurrir después del evento de transición.
                    // Reabrimos AudioTrack con el nuevo formato antes de continuar el nuevo tema.
                    player.stop()
                    player.seekTo(currentIndex, currentPosition)
                    player.prepare()
                    if (shouldResume) player.play()
                } else if (bitPerfectActive) {
                    player.playbackParameters = PlaybackParameters.DEFAULT
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeService = this
        AppSettings.init(this)
        Fx.init(this)
        val player = buildPlayer(true)
        mainPlayer = player
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = Fx.attach(audioSessionId)
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                prepareAudioQualityFor(mediaItem)
                applyReplayGain(mediaItem?.localConfiguration?.uri)
                RMusicWidgets.refresh(this@PlaybackService, player)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                RMusicWidgets.refresh(this@PlaybackService, player)
            }
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                RMusicWidgets.refresh(this@PlaybackService, player)
            }
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                RMusicWidgets.refresh(this@PlaybackService, player)
            }
        })
        Fx.attach(player.audioSessionId)
        applyReplayGain(player.currentMediaItem?.localConfiguration?.uri)
        SleepTimer.player = player
        crossfade = CrossfadeController(
            this,
            player,
            { buildPlayer(false, player.audioSessionId) },
            { deck, lowPassHz, highPassHz -> mixProcessors[deck]?.setMixFilter(lowPassHz, highPassHz) }
        ).also { it.start() }
        AppSettings.onCrossfadeChanged = { crossfade?.wake() }
        session = MediaLibraryService.MediaLibrarySession.Builder(this, player, BrowserCallback())
            .setBitmapLoader(CoverBitmapLoader(this)).build()
        RMusicWidgets.refresh(this, player)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? = session

    private inner class BrowserCallback : MediaLibraryService.MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = browseFolder("root", "RMusic", "Biblioteca local")
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        /**
         * Android Auto puede solicitar la reproducción mediante el API heredado usando solo
         * mediaId (sin LocalConfiguration/URI). Resolvemos esos IDs contra la biblioteca local
         * y devolvemos un MediaItem realmente reproducible, con URI y metadatos de portada.
         */
        override fun onAddMediaItems(
            session: MediaSession,
            browser: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> = submitBrowser {
            loadBrowserTracks()
            val tracksById = browserAllTracks.associateBy { it.id.toString() }
            mediaItems.map { requested ->
                val requestUri = requested.requestMetadata.mediaUri
                val track = tracksById[requested.mediaId]
                    ?: AndroidAutoMediaResolver.findTrack(requested.mediaId, requestUri, browserAllTracks)
                when {
                    track != null -> playableItem(track)
                    requested.localConfiguration?.uri != null -> requested
                    requestUri != null -> requested.buildUpon().setUri(requestUri).build()
                    else -> {
                        val error = IllegalArgumentException(
                            "RMusic no pudo resolver la canción solicitada (mediaId=${requested.mediaId})."
                        )
                        AppLog.e("Android Auto", "Selección no encontrada; mediaId=${requested.mediaId}, uri=$requestUri", error)
                        throw error
                    }
                }
            }
        }

        override fun onGetChildren(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: MediaLibraryService.LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = submitBrowser {
            val tracks = loadBrowserTracks()
            val dao = OndaDb.get(applicationContext).dao()
            val children: List<MediaItem> = when (parentId) {
                // Android Auto suele mostrar como pestañas hasta cuatro categorías raíz.
                // Favoritos y listas se agrupan para mantener una navegación compacta.
                "root" -> {
                    val rootArtwork = tracks.firstOrNull()?.uri
                    listOf(
                        browseFolder("songs", "Canciones", "Toda tu música local", rootArtwork),
                        browseFolder("albums", "Álbumes", "Colecciones por álbum", rootArtwork),
                        browseFolder("artists", "Artistas", "Música por artista", rootArtwork),
                        browseFolder("collections", "Colecciones", "Favoritos y listas de reproducción", rootArtwork),
                    )
                }
                "collections" -> listOf(
                    browseFolder("favorites", "Favoritos", "Tus canciones favoritas"),
                    browseFolder("playlists", "Listas", "Tus listas de reproducción"),
                )
                "songs" -> tracks.sortedBy { it.title.lowercase() }.map(::playableItem)
                "albums" -> tracks.groupBy { it.albumName }.entries.sortedBy { it.key.lowercase() }
                    .map { (name, songs) -> browseFolder("album:${encodeBrowseId(name)}", name, "${songs.size} canciones", songs.firstOrNull()?.uri) }
                "artists" -> tracks.groupBy { it.artist.ifBlank { UNKNOWN } }.entries.sortedBy { it.key.lowercase() }
                    .map { (name, songs) -> browseFolder("artist:${encodeBrowseId(name)}", name, "${songs.size} canciones", songs.firstOrNull()?.uri) }
                "favorites" -> {
                    val ids = runBlocking(Dispatchers.IO) { dao.favs().toSet() }
                    tracks.filter { it.id in ids }.sortedBy { it.title.lowercase() }.map(::playableItem)
                }
                "playlists" -> {
                    val playlists = runBlocking(Dispatchers.IO) { dao.playlists() }
                    val items = runBlocking(Dispatchers.IO) { dao.items().groupBy { it.playlistId } }
                    val byId = browserAllTracks.associateBy { it.id }
                    playlists.map { playlist ->
                        val playlistItems = items[playlist.id].orEmpty().sortedBy { it.position }
                        val firstArtwork = playlistItems.firstNotNullOfOrNull { byId[it.trackId]?.uri }
                        browseFolder("playlist:${playlist.id}", playlist.name, "${playlistItems.size} canciones", firstArtwork)
                    }
                }
                else -> when {
                    parentId.startsWith("album:") -> {
                        val name = decodeBrowseId(parentId.substringAfter(':'))
                        tracks.filter { it.albumName.equals(name, ignoreCase = true) }
                            .sortedBy { it.title.lowercase() }.map(::playableItem)
                    }
                    parentId.startsWith("artist:") -> {
                        val name = decodeBrowseId(parentId.substringAfter(':'))
                        tracks.filter { it.artist.ifBlank { UNKNOWN }.equals(name, ignoreCase = true) }
                            .sortedBy { it.title.lowercase() }.map(::playableItem)
                    }
                    parentId.startsWith("playlist:") -> {
                        val playlistId = parentId.removePrefix("playlist:")
                        val ids = runBlocking(Dispatchers.IO) {
                            dao.items().filter { it.playlistId == playlistId }.sortedBy { it.position }.map { it.trackId }
                        }
                        val byId = browserAllTracks.associateBy { it.id }
                        ids.mapNotNull(byId::get).map(::playableItem)
                    }
                    else -> emptyList()
                }
            }
            val safePage = page.coerceAtLeast(0)
            val safePageSize = pageSize.takeIf { it > 0 } ?: children.size.coerceAtLeast(1)
            val start = (safePage.toLong() * safePageSize.toLong()).coerceAtMost(children.size.toLong()).toInt()
            val end = (start.toLong() + safePageSize.toLong()).coerceAtMost(children.size.toLong()).toInt()
            LibraryResult.ofItemList(ImmutableList.copyOf(children.subList(start, end)), params)
        }

        override fun onGetItem(
            session: MediaLibraryService.MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = submitBrowser {
            val tracks = loadBrowserTracks()
            val dao = OndaDb.get(applicationContext).dao()
            val rootArtwork = tracks.firstOrNull()?.uri
            val item: MediaItem? = when (mediaId) {
                "root" -> browseFolder("root", "RMusic", "Biblioteca local", rootArtwork)
                "songs" -> browseFolder("songs", "Canciones", "Toda tu música local", rootArtwork)
                "albums" -> browseFolder("albums", "Álbumes", "Colecciones por álbum", rootArtwork)
                "artists" -> browseFolder("artists", "Artistas", "Música por artista", rootArtwork)
                "collections" -> browseFolder("collections", "Colecciones", "Favoritos y listas de reproducción", rootArtwork)
                "favorites" -> {
                    val favIds = runBlocking(Dispatchers.IO) { dao.favs().toSet() }
                    val favArtwork = tracks.firstOrNull { it.id in favIds }?.uri
                    browseFolder("favorites", "Favoritos", "Tus canciones favoritas", favArtwork)
                }
                "playlists" -> {
                    val firstPlaylistTrack = runBlocking(Dispatchers.IO) { dao.items().sortedBy { it.position }.firstOrNull() }
                    val art = firstPlaylistTrack?.let { row -> browserAllTracks.firstOrNull { it.id == row.trackId }?.uri }
                    browseFolder("playlists", "Listas", "Tus listas de reproducción", art)
                }
                else -> when {
                    mediaId.startsWith("album:") -> {
                        val name = decodeBrowseId(mediaId.substringAfter(':'))
                        val songs = tracks.filter { it.albumName.equals(name, ignoreCase = true) }
                        browseFolder(mediaId, name, "${songs.size} canciones", songs.firstOrNull()?.uri)
                    }
                    mediaId.startsWith("artist:") -> {
                        val name = decodeBrowseId(mediaId.substringAfter(':'))
                        val songs = tracks.filter { it.artist.ifBlank { UNKNOWN }.equals(name, ignoreCase = true) }
                        browseFolder(mediaId, name, "${songs.size} canciones", songs.firstOrNull()?.uri)
                    }
                    mediaId.startsWith("playlist:") -> {
                        val id = mediaId.removePrefix("playlist:")
                        val playlist = runBlocking(Dispatchers.IO) { dao.playlists().firstOrNull { it.id == id } }
                        playlist?.let {
                            val rows = runBlocking(Dispatchers.IO) { dao.items().filter { row -> row.playlistId == id }.sortedBy { row -> row.position } }
                            val art = rows.firstNotNullOfOrNull { row -> browserAllTracks.firstOrNull { it.id == row.trackId }?.uri }
                            browseFolder(mediaId, it.name, "${rows.size} canciones", art)
                        }
                    }
                    else -> mediaId.toLongOrNull()?.let { id -> browserAllTracks.firstOrNull { it.id == id }?.let(::playableItem) }
                }
            }
            if (item != null) LibraryResult.ofItem(item, null)
            else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }
    }

    private fun <T> submitBrowser(block: () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        try {
            browserExecutor.execute {
                try { future.set(block()) } catch (error: Throwable) { future.setException(error) }
            }
        } catch (error: Exception) { future.setException(error) }
        return future
    }

    private fun loadBrowserTracks(): List<Track> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (browserLoadedAt == 0L || now - browserLoadedAt > 30_000L) {
            val dao = OndaDb.get(applicationContext).dao()
            val (external, manuallyHidden) = runBlocking(Dispatchers.IO) {
                dao.extTracks().map { External.toTrack(it) } to dao.hiddenIds().toSet()
            }
            browserAllTracks = Library.load(applicationContext) + external
            browserTracks = MusicFilter.apply(browserAllTracks).filterNot { it.id in manuallyHidden }
            browserLoadedAt = now
        }
        return browserTracks
    }

    private fun browseFolder(id: String, title: String, subtitle: String, artworkUri: Uri? = null): MediaItem {
        val metadata = MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle)
            .setIsBrowsable(true).setIsPlayable(false)
        if (artworkUri != null) metadata.setArtworkUri(artworkUri)
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata.build()).build()
    }

    private fun playableItem(track: Track): MediaItem = MediaItem.Builder()
        .also { AudioQualityRouting.registerTrack(track) }
        .setMediaId(track.id.toString())
        .setUri(track.uri)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
                .setAlbumTitle(track.album).setGenre(track.genre)
                // El BitmapLoader personalizado recibe esta URI de audio y extrae su portada embebida.
                .setArtworkUri(track.uri)
                .setIsBrowsable(false).setIsPlayable(true).build()
        ).build()

    private fun encodeBrowseId(value: String): String = android.util.Base64.encodeToString(
        value.toByteArray(Charsets.UTF_8), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
    )

    private fun decodeBrowseId(value: String): String = try {
        String(android.util.Base64.decode(value, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP), Charsets.UTF_8)
    } catch (_: Exception) { "" }

    private fun applyReplayGain(uri: Uri?) {
        val request = ++replayGainRequest
        val player = mainPlayer ?: return
        if (bitPerfectActive) {
            Fx.setReplayGainDb(0f)
            player.volume = 1f
            return
        }
        val prefs = getSharedPreferences("onda", Context.MODE_PRIVATE)
        val autoDjActive = prefs.getBoolean("autodj_session_active", false)
        val crossfadeConfigured = if (autoDjActive) prefs.getInt("autodj_crossfade_sec", 5) > 0 else AppSettings.crossfadeSec > 0
        val crossfadeActive = crossfadeConfigured || crossfade?.isTransitioning() == true
        // El efecto de audio está ligado a la sesión compartida por ambos reproductores del crossfade.
        // Aplicar la ganancia de la pista nueva también modificaría la pista que está saliendo.
        // Por eso ReplayGain se omite durante cualquier transición doble y se reactiva al desactivarla.
        if (!AppSettings.replayGainEnabled || uri == null || crossfadeActive) {
            Fx.setReplayGainDb(0f)
            // El volumen del reproductor también lo usa el crossfade; no lo tocamos durante una transición.
            if (!crossfadeActive) player.volume = 1f
            return
        }
        replayGainScope.launch {
            val value = withContext(Dispatchers.IO) { ReplayGainReader.read(this@PlaybackService, uri) }
            if (request != replayGainRequest) return@launch
            if (bitPerfectActive) {
                Fx.setReplayGainDb(0f)
                player.volume = 1f
                return@launch
            }
            // La ganancia se combina con LoudnessEnhancer (si el dispositivo lo soporta). No se altera el volumen global.
            Fx.setReplayGainDb(value?.gainDb ?: 0f)
            // El volumen por pista solo se usa como respaldo cuando no hay crossfade activo,
            // porque CrossfadeController utiliza ExoPlayer.volume para su curva de mezcla.
            if (!crossfadeActive) {
                player.volume = if (!Fx.loudAvail && value != null && value.gainDb < 0f)
                    10.0.pow(value.gainDb / 20.0).toFloat().coerceIn(0.05f, 1f)
                else 1f
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        cancelPauseFade()
        AppSettings.onCrossfadeChanged = null
        crossfade?.release()
        crossfade = null
        replayGainRequest++
        replayGainScope.cancel()
        audioQualityRequest++
        audioQualityScope.cancel()
        runCatching { mainAudioProcessor?.bitPerfectPassThrough = false }
        runCatching { mainPlayer?.setPreferredAudioDevice(null) }
        runCatching { AudioQualityRouting.clear(applicationContext) }
        Fx.setBitPerfectMode(false)
        bitPerfectActive = false
        if (activeService === this) activeService = null
        SleepTimer.cancel()
        SleepTimer.player = null
        Fx.release()
        session?.run {
            player.release()
            release()
        }
        session = null
        mainPlayer = null
        mixProcessors.clear()
        browserExecutor.shutdownNow()
        super.onDestroy()
    }
}
