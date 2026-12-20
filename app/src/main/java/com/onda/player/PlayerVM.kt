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

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.UUID

data class Playlist(val id: String, val name: String, val ids: List<Long>, val created: Long = 0L)

/**
 * Única fuente de estado: la interfaz solo LEE lo que informa el motor (MediaController)
 * y ejecuta acciones sobre él. Los datos del usuario se guardan en Room.
 */
class PlayerVM(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("onda", 0)
    private val dao = OndaDb.get(app).dao()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)   // escrituras que no deben cancelarse
    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()
    private var byId: Map<Long, Track> = emptyMap()
    private var restored = false
    private var countedId: Long? = null
    /** Momento del último cambio entre canción original y pista separada (para no confundirlo con un salto de pista). */
    private var stemSwapAt = 0L

    private var allTracks: List<Track> = emptyList()        // todo lo que hay en el teléfono, sin filtrar
    var tracks by mutableStateOf<List<Track>>(emptyList()); private set   // lo que se muestra (ya filtrado)
    /** URI persistente del vídeo musical asociado a cada canción de la biblioteca. */
    var musicVideos by mutableStateOf<Map<Long, String>>(emptyMap()); private set
    var hiddenCount by mutableIntStateOf(0); private set
    /** Agrupaciones de la biblioteca (álbumes, artistas, géneros, carpetas) calculadas EN SEGUNDO PLANO una vez por cambio,
     *  para que abrir esas pestañas sea instantáneo y no agrupe/ordene miles de canciones en el hilo principal al tocar. */
    var albums by mutableStateOf<List<Pair<String, List<Track>>>?>(null); private set
    var artists by mutableStateOf<List<Pair<String, List<Track>>>?>(null); private set
    var genres by mutableStateOf<List<Pair<String, List<Track>>>?>(null); private set
    private var groupJob: kotlinx.coroutines.Job? = null
    /** Ids ocultados a mano por el usuario (persisten). */
    var manualHidden by mutableStateOf<Set<Long>>(emptySet()); private set
    /** Canciones ocultas a mano, ya resueltas a Track (para la pantalla de Ajustes). */
    val hiddenTracks: List<Track> get() = allTracks.filter { it.id in manualHidden }
    /** Grupos de duplicados pendientes de revisar (si hay, se muestra la alerta). */
    var dupGroups by mutableStateOf<List<DupGroup>>(emptyList()); private set
    private var dupSkipped: Set<String> = emptySet()
    private var dupChecked = false
    /** Petición de permiso del sistema para borrar archivos (la Activity la lanza). */
    var deleteRequest by mutableStateOf<android.content.IntentSender?>(null); private set
    private var pendingDelete: List<Track> = emptyList()
    /** Selección múltiple (mantener pulsada una canción). Vacío = modo normal. */
    var selected by mutableStateOf<List<Track>>(emptyList()); private set
    val selecting: Boolean get() = selected.isNotEmpty()
    fun toggleSelect(t: Track) { selected = if (selected.any { it.id == t.id }) selected.filter { it.id != t.id } else selected + t }
    fun startSelect(t: Track) { if (selected.none { it.id == t.id }) selected = selected + t }
    fun clearSelect() { selected = emptyList() }
    fun selectAll(list: List<Track>) { selected = list }
    var loaded by mutableStateOf(false); private set
    var currentId by mutableStateOf<Long?>(null); private set
    var isPlaying by mutableStateOf(false); private set
    var shuffle by mutableStateOf(false); private set
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF); private set
    var loopA by mutableLongStateOf(-1L); private set
    var loopB by mutableLongStateOf(-1L); private set
    var loopEnabled by mutableStateOf(false); private set
    private var lastLoopSeekAt = 0L
    var speed by mutableFloatStateOf(prefs.getFloat("speed", 1f)); private set
    var pitch by mutableFloatStateOf(prefs.getFloat("pitch", 1f)); private set
    var queueIds by mutableStateOf<List<Long>>(emptyList()); private set
    var queueIndex by mutableIntStateOf(0); private set
    var playerRequest by mutableIntStateOf(0); private set
    var message by mutableStateOf<String?>(null); private set

    var autoDjMode by mutableStateOf(
        runCatching { AutoDjMode.valueOf(prefs.getString("autodj_mode", "FLOW") ?: "FLOW") }.getOrDefault(AutoDjMode.FLOW)
    ); private set
    var autoDjCrossfadeSec by mutableIntStateOf(prefs.getInt("autodj_crossfade_sec", 5).coerceIn(0, 10)); private set
    var autoDjGrid by mutableStateOf(
        AutoDjGrid.values().firstOrNull { it.beats == prefs.getInt("autodj_grid_beats", 4) } ?: AutoDjGrid.BAR
    ); private set
    var autoDjTempoTolerance by mutableIntStateOf(prefs.getInt("autodj_tempo_tolerance", 6).coerceIn(2, 8)); private set
    var autoDjTransitionStyle by mutableStateOf(
        runCatching { AutoDjTransitionStyle.valueOf(prefs.getString("autodj_transition_style", "AUTO") ?: "AUTO") }
            .getOrDefault(AutoDjTransitionStyle.AUTO)
    ); private set
    var autoDjEnergyMatchEnabled by mutableStateOf(prefs.getBoolean("autodj_energy_match", true)); private set
    var autoDjVolumeMatchEnabled by mutableStateOf(prefs.getBoolean("autodj_volume_match", true)); private set
    var autoDjVolumeMaxCorrectionDb by mutableIntStateOf(prefs.getInt("autodj_volume_max_db", 4).coerceIn(2, 8)); private set
    var autoDjEnabled by mutableStateOf(false); private set
    var autoDjWorking by mutableStateOf(false); private set
    var autoDjProgress by mutableIntStateOf(0); private set
    var autoDjProgressTotal by mutableIntStateOf(0); private set
    var autoDjProgressTitle by mutableStateOf(""); private set
    var autoDjStatus by mutableStateOf("Auto DJ apagado"); private set
    var autoDjPicks by mutableStateOf<List<AutoDjPick>>(emptyList()); private set
    private var autoDjExtensionRequested = false

    /** Estado global de MatchMix y estado visible del AutoMix continuo del editor. */
    var matchMixEnabled by mutableStateOf(prefs.getBoolean("matchmix_enabled", true)); private set
    var matchMixRevision by mutableIntStateOf(0); private set
    var matchMixAutoStatus by mutableStateOf("AutoMix continuo apagado"); private set
    private var matchMixAutoJob: Job? = null
    private var lastMatchMixAutoPlannedId: Long? = prefs.getLong("matchmix_auto_last_planned_a", Long.MIN_VALUE)
        .takeIf { it != Long.MIN_VALUE }

    var favs by mutableStateOf<Set<Long>>(emptySet()); private set
    var plays by mutableStateOf<Map<Long, Int>>(emptyMap()); private set
    var history by mutableStateOf<List<Pair<Long, Long>>>(emptyList()); private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set

    var extFolders by mutableStateOf<List<FolderEntity>>(emptyList()); private set
    var scanning by mutableStateOf(false); private set
    var scanDone by mutableIntStateOf(0); private set
    var scanTotal by mutableIntStateOf(0); private set

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { scheduleReload() }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(player, events.contains(Player.EVENT_TIMELINE_CHANGED))
            // Cualquier salto de posición (notificación, auriculares, Android Auto, seek propio) o cambio de pista avisa a las
            // vistas que no consultan la posición mientras está en pausa (letras): así no quedan congeladas en la posición vieja.
            if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION)) seekTick++
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) saveSession(player)
            // En una sala compartida, cualquier cambio se avisa en el acto para que el otro no se desalinee.
            if (Juntos.activo && Juntos.anfitrion &&
                events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY)
            ) publicarSala()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Cambiar de canción vuelve al original: las pistas separadas son de una canción concreta.
            val reciente = System.currentTimeMillis() - stemSwapAt < 1500L
            if (!reciente && Stems.mode != Stems.BOTH) Stems.resetMode()
            if (!aplicandoSala) remotoClave = null
            countedId = null
            if (controller?.isPlaying == true) countNow()
            if (autoDjEnabled) requestAutoDjExtension()
            requestMatchMixAutoContinuation(mediaItem)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) countNow() }

        override fun onPlayerError(error: PlaybackException) {
            val title = currentId?.let { byId[it]?.title } ?: "la canción"
            AppLog.e("Reproducción", "Error al reproducir «$title»: ${error.errorCodeName}", error)
            message = "No se pudo reproducir «$title»"
            controller?.let { if (it.hasNextMediaItem()) { it.seekToNext(); it.prepare(); it.play() } }
        }
    }

    init {
        app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        viewModelScope.launch {
            val d = withContext(Dispatchers.IO) {
                migrateFromPrefs()
                val items = dao.items().groupBy { it.playlistId }
                Loaded(
                    favs = dao.favs().toSet(),
                    plays = dao.counts().associate { it.trackId to it.count },
                    history = dao.history().map { it.trackId to it.playedAt },
                    playlists = dao.playlists().map { p -> Playlist(p.id, p.name, items[p.id]?.map { it.trackId } ?: emptyList(), p.created) },
                    folders = dao.folders(),
                    musicVideos = dao.musicVideos().associate { it.trackId to it.uri },
                )
            }
            favs = d.favs; plays = d.plays; history = d.history; playlists = d.playlists; extFolders = d.folders; musicVideos = d.musicVideos
            rescanExternal()     // al abrir, detecta archivos nuevos o borrados en las carpetas añadidas
        }
        connect()
        // Escuchar juntos: lo que llega de la sala se aplica aquí y lo que pide el otro se encola.
        Juntos.nombrePublico = runCatching { android.os.Build.MODEL ?: "Mi teléfono" }.getOrDefault("Mi teléfono")
        // Los mensajes llegan en un hilo de red: se pasan al hilo principal antes de tocar el reproductor.
        Juntos.alRecibir = { e -> viewModelScope.launch { aplicarSala(e) } }
        Juntos.alPedir = { titulo, artista -> viewModelScope.launch { encolarPedido(titulo, artista) } }
        // El que manda repite el estado cada dos segundos y el invitado manda su eco: los dos ven el desfase.
        // Aparte, el invitado se alinea cada medio segundo para no quedarse atrás entre mensaje y mensaje.
        viewModelScope.launch {
            var vuelta = 0
            while (true) {
                kotlinx.coroutines.delay(500)
                if (!Juntos.activo) { vuelta = 0; continue }
                if (Juntos.anfitrion) {
                    vuelta++
                    if (vuelta % 4 == 0) publicarSala()
                } else {
                    alinearConSala()
                    vuelta++
                    if (vuelta % 4 == 0) Juntos.eco(position(), isPlaying)
                }
            }
        }
        // Lo que ve el que manda: el eco del invitado contra su propia posición.
        Juntos.alEco = { posOtro, sonandoOtro, _ ->
            val mio = position()
            Juntos.anotarDesfase(posOtro + Juntos.latenciaMs - mio)
            if (sonandoOtro != isPlaying) withController { p -> if (sonandoOtro) p.play() else p.pause() }
        }
    }

    private class Loaded(
        val favs: Set<Long>, val plays: Map<Long, Int>, val history: List<Pair<Long, Long>>,
        val playlists: List<Playlist>, val folders: List<FolderEntity>, val musicVideos: Map<Long, String>
    )

    /** Importa, una sola vez, lo que las versiones anteriores guardaban en SharedPreferences. */
    private suspend fun migrateFromPrefs() {
        if (prefs.getBoolean("room_migrated", false)) return
        try {
            (prefs.getStringSet("favs", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }
                .takeIf { it.isNotEmpty() }?.let { dao.addFavs(it.map { id -> FavEntity(id) }) }
            for ((k, v) in prefs.all) {
                if (k.startsWith("p_") && v is Int) k.removePrefix("p_").toLongOrNull()?.let { dao.setCount(PlayCountEntity(it, v)) }
            }
            (prefs.getString("hist", "") ?: "").split(",").reversed().forEach {
                val p = it.split(":")
                val a = p.getOrNull(0)?.toLongOrNull(); val b = p.getOrNull(1)?.toLongOrNull()
                if (a != null && b != null) dao.addHistory(HistoryEntity(trackId = a, playedAt = b))
            }
            prefs.getString("pls", null)?.let { s ->
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val ids = o.getJSONArray("ids")
                    dao.savePlaylist(PlaylistEntity(o.getString("id"), o.getString("name"), i.toLong()), (0 until ids.length()).map { ids.getLong(it) })
                }
            }
            val q = prefs.getString("q", null)
            if (!q.isNullOrEmpty()) dao.saveSession(SessionEntity(0, q, prefs.getLong("qcur", -1L), prefs.getLong("qp", 0L)))
        } catch (e: Exception) { AppLog.e("Migración", "Falló la migración de la sesión", e) }
        prefs.edit().putBoolean("room_migrated", true).apply()
    }

    // ───────── Conexión con el motor ─────────
    private fun connect() {
        val ctx = getApplication<Application>()
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(listener)
                c.playbackParameters = if (PlaybackService.isBitPerfectActive()) PlaybackParameters.DEFAULT else PlaybackParameters(speed, pitch)
                sync(c, true)
                pending.forEach { it(c) }
                pending.clear()
                restoreSession()
            } catch (e: Exception) {
                AppLog.e("Reproducción", "No se pudo iniciar el motor de audio")
                message = "No se pudo iniciar el motor de audio"
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else pending.add(block)
    }

    private var queueDirty = true
    private var queueWatchers = 0

    /** La hoja de la cola avisa al abrir/cerrar: solo mientras está abierta se mantiene la lista de ids al día. */
    fun watchQueue(on: Boolean) {
        queueWatchers = (queueWatchers + if (on) 1 else -1).coerceAtLeast(0)
        if (on) withController { refreshQueue(it) }
    }

    private fun refreshQueue(p: Player) {
        queueDirty = false
        queueIds = (0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).mediaId.toLongOrNull() }
    }

    private fun sync(p: Player, timeline: Boolean) {
        snapPosition(p)
        val nextId = p.currentMediaItem?.mediaId?.toLongOrNull()
        if (nextId != currentId) clearLoop()
        currentId = nextId
        isPlaying = p.isPlaying
        shuffle = p.shuffleModeEnabled
        repeat = p.repeatMode
        queueIndex = p.currentMediaItemIndex
        if (timeline) { queueDirty = true; queueDirtyForSave = true }
        if (queueWatchers > 0 && queueDirty) refreshQueue(p)
    }

    fun clearMessage() { message = null }

    fun musicVideoUri(trackId: Long): String? = musicVideos[trackId]

    /** Asocia un vídeo local/SAF a una canción. La Activity conserva el permiso persistente antes de llamar. */
    fun attachMusicVideo(trackId: Long, uri: Uri) {
        if (trackId <= 0L) { message = "No se pudo identificar la canción."; return }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val previousUri = dao.musicVideo(trackId)
                    dao.saveMusicVideo(MusicVideoEntity(trackId, uri.toString(), System.currentTimeMillis()))
                    if (!previousUri.isNullOrBlank() && previousUri != uri.toString() && dao.countMusicVideosUsingUri(previousUri) == 0) {
                        runCatching {
                            getApplication<Application>().contentResolver.releasePersistableUriPermission(
                                Uri.parse(previousUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                    }
                }
                musicVideos = musicVideos + (trackId to uri.toString())
                message = "Vídeo musical guardado para esta canción"
            } catch (e: Exception) {
                AppLog.e("Vídeo musical", "No se pudo guardar la asociación para la pista $trackId", e)
                message = "No se pudo guardar el vídeo musical"
            }
        }
    }

    fun removeMusicVideo(trackId: Long) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val previousUri = dao.musicVideo(trackId)
                    dao.deleteMusicVideo(trackId)
                    if (!previousUri.isNullOrBlank() && dao.countMusicVideosUsingUri(previousUri) == 0) {
                        runCatching {
                            getApplication<Application>().contentResolver.releasePersistableUriPermission(
                                Uri.parse(previousUri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                    }
                }
                musicVideos = musicVideos - trackId
                message = "Vídeo musical quitado de esta canción"
            } catch (e: Exception) {
                AppLog.e("Vídeo musical", "No se pudo quitar el vídeo de la pista $trackId", e)
                message = "No se pudo quitar el vídeo musical"
            }
        }
    }

    fun chooseAutoDjMode(mode: AutoDjMode) {
        autoDjMode = mode
        prefs.edit().putString("autodj_mode", mode.name).apply()
    }

    fun chooseAutoDjCrossfade(seconds: Int) {
        autoDjCrossfadeSec = seconds.coerceIn(0, 10)
        prefs.edit().putInt("autodj_crossfade_sec", autoDjCrossfadeSec).apply()
        PlaybackService.refreshReplayGainForCurrentTrack()
    }

    fun chooseAutoDjGrid(grid: AutoDjGrid) {
        autoDjGrid = grid
        prefs.edit().putInt("autodj_grid_beats", grid.beats).apply()
    }

    fun chooseAutoDjTempoTolerance(percent: Int) {
        autoDjTempoTolerance = percent.coerceIn(2, 8)
        prefs.edit().putInt("autodj_tempo_tolerance", autoDjTempoTolerance).apply()
    }

    fun chooseAutoDjTransitionStyle(style: AutoDjTransitionStyle) {
        autoDjTransitionStyle = style
        prefs.edit().putString("autodj_transition_style", style.name).apply()
    }

    fun setAutoDjEnergyMatch(enabled: Boolean) {
        autoDjEnergyMatchEnabled = enabled
        prefs.edit().putBoolean("autodj_energy_match", enabled).apply()
    }

    fun setAutoDjVolumeMatch(enabled: Boolean) {
        autoDjVolumeMatchEnabled = enabled
        prefs.edit().putBoolean("autodj_volume_match", enabled).apply()
    }

    fun chooseAutoDjVolumeMaxCorrection(db: Int) {
        autoDjVolumeMaxCorrectionDb = db.coerceIn(2, 8)
        prefs.edit().putInt("autodj_volume_max_db", autoDjVolumeMaxCorrectionDb).apply()
    }

    /** Genera una sesión local y sustituye solo las pistas posteriores a la actual. */
    fun startAutoDj(mode: AutoDjMode = autoDjMode) {
        if (PlaybackService.isBitPerfectActive()) {
            autoDjStatus = "Auto DJ requiere mezcla y cambios de tempo; no se ejecuta durante Bit-perfect."
            message = autoDjStatus
            return
        }
        if (autoDjWorking) return
        chooseAutoDjMode(mode)
        // Do not let the service start an Auto DJ transition against the old queue while the new
        // plan is still being analyzed. The Auto DJ flag is enabled only after the queue is replaced.
        prefs.edit().putBoolean("autodj_session_active", false)
            .putInt("autodj_crossfade_sec", autoDjCrossfadeSec)
            .putFloat("autodj_base_speed", speed)
            .apply()
        PlaybackService.refreshReplayGainForCurrentTrack()
        autoDjWorking = true
        autoDjProgress = 0
        autoDjProgressTotal = 0
        autoDjProgressTitle = "Preparando biblioteca…"
        autoDjStatus = "Analizando compatibilidad musical…"
        autoDjEnabled = true
        viewModelScope.launch {
            try {
                val current = currentId?.let(byId::get)
                val queued = emptySet<Long>() // esta sesión sustituye las pistas futuras de la cola actual
                val recent = history.take(24).map { it.first }
                val plan = RMusicAutoDj.createPlan(
                    getApplication(), tracks, current, autoDjMode, plays, favs, recent, queued,
                    energyMatchEnabled = autoDjEnergyMatchEnabled
                ) { done, total, title ->
                    autoDjProgress = done
                    autoDjProgressTotal = total
                    autoDjProgressTitle = title
                }
                if (!autoDjEnabled) {
                    prefs.edit().putBoolean("autodj_session_active", false).apply()
                    PlaybackService.refreshReplayGainForCurrentTrack()
                    autoDjStatus = "Auto DJ detenido antes de terminar el análisis"
                    return@launch
                }
                if (plan.isEmpty()) {
                    autoDjEnabled = false
                    prefs.edit().putBoolean("autodj_session_active", false).apply()
                    PlaybackService.refreshReplayGainForCurrentTrack()
                    withController { if (!PlaybackService.isBitPerfectActive()) it.playbackParameters = PlaybackParameters(speed, pitch) }
                    autoDjStatus = "No hay suficientes canciones disponibles para crear una sesión."
                    return@launch
                }
                autoDjPicks = plan
                withController { c ->
                    // The user may stop Auto DJ while the MediaController is still connecting.
                    if (!autoDjEnabled) return@withController
                    c.shuffleModeEnabled = false
                    if (c.mediaItemCount == 0 || c.currentMediaItem == null) {
                        c.setMediaItems(plan.map { item(it.track) })
                        c.prepare()
                        c.play()
                    } else {
                        val currentIndex = c.currentMediaItemIndex.coerceIn(0, c.mediaItemCount - 1)
                        c.removeMediaItems(currentIndex + 1, c.mediaItemCount)
                        c.addMediaItems(currentIndex + 1, plan.map { item(it.track) })
                        if (!c.isPlaying) c.play()
                    }
                    prefs.edit().putBoolean("autodj_session_active", true).apply()
                    PlaybackService.refreshReplayGainForCurrentTrack()
                    autoDjStatus = "Sesión ${mode.title} activa · ${plan.size} canciones preparadas"
                }
            } catch (e: Exception) {
                autoDjEnabled = false
                prefs.edit().putBoolean("autodj_session_active", false).apply()
                PlaybackService.refreshReplayGainForCurrentTrack()
                withController { if (!PlaybackService.isBitPerfectActive()) it.playbackParameters = PlaybackParameters(speed, pitch) }
                autoDjStatus = "No se pudo crear la sesión: ${e.message ?: "error de análisis"}"
                AppLog.e("Auto DJ", "Falló la generación de la sesión inteligente", e)
            } finally {
                autoDjWorking = false
            }
        }
    }

    /** Detiene la generación automática. La cola ya creada no se borra. */
    fun stopAutoDj() {
        autoDjEnabled = false
        prefs.edit().putBoolean("autodj_session_active", false).apply()
        PlaybackService.refreshReplayGainForCurrentTrack()
        withController { if (!PlaybackService.isBitPerfectActive()) it.playbackParameters = PlaybackParameters(speed, pitch) }
        autoDjStatus = "Auto DJ apagado · la cola actual se conserva"
        autoDjExtensionRequested = false
    }

    private fun requestAutoDjExtension() {
        if (!autoDjEnabled || autoDjWorking || autoDjExtensionRequested) return
        val c = controller ?: return
        val remaining = (c.mediaItemCount - c.currentMediaItemIndex - 1).coerceAtLeast(0)
        if (remaining > 4) return
        autoDjExtensionRequested = true
        autoDjWorking = true
        viewModelScope.launch {
            try {
                val player = controller
                val currentTrack = player?.currentMediaItem?.mediaId?.toLongOrNull()?.let(byId::get)
                val queuedIdsNow = player?.let { p ->
                    (p.currentMediaItemIndex.coerceAtLeast(0) until p.mediaItemCount)
                        .mapNotNull { p.getMediaItemAt(it).mediaId.toLongOrNull() }.toSet()
                }.orEmpty()
                val recent = history.take(24).map { it.first }
                val plan = RMusicAutoDj.createPlan(
                    getApplication(), tracks, currentTrack, autoDjMode, plays, favs, recent, queuedIdsNow,
                    energyMatchEnabled = autoDjEnergyMatchEnabled
                ) { done, total, title ->
                    autoDjProgress = done
                    autoDjProgressTotal = total
                    autoDjProgressTitle = title
                }
                if (plan.isNotEmpty() && autoDjEnabled) {
                    withController { active ->
                        val existing = (active.currentMediaItemIndex.coerceAtLeast(0) until active.mediaItemCount)
                            .mapNotNull { active.getMediaItemAt(it).mediaId.toLongOrNull() }.toSet()
                        val additions = plan.filter { it.track.id !in existing }
                        if (additions.isNotEmpty()) {
                            active.addMediaItems(additions.map { item(it.track) })
                            if (active.playbackState == Player.STATE_ENDED || active.playbackState == Player.STATE_IDLE) {
                                active.prepare()
                                active.play()
                            }
                        }
                    }
                    autoDjPicks = (autoDjPicks + plan).distinctBy { it.track.id }.takeLast(30)
                    autoDjStatus = "Auto DJ activo · cola ampliada automáticamente"
                } else if (autoDjEnabled) {
                    autoDjStatus = "No quedan canciones nuevas; se conservará la cola actual"
                }
            } catch (e: Exception) {
                AppLog.e("Auto DJ", "No se pudo ampliar la cola", e)
                autoDjStatus = "No se pudo ampliar la cola automáticamente"
            } finally {
                autoDjWorking = false
                autoDjExtensionRequested = false
            }
        }
    }

    /** Busca una canción por id entre TODAS (también las ocultas por el filtro): el reproductor las necesita. */
    fun byIdOrNull(id: Long?): Track? = id?.let { byId[it] }
    fun track(id: Long): Track? = byId[id]

    /**
     * Escucha la canción actual sin voz (solo instrumental) o sin instrumental (solo voz), o vuelve al original.
     * Se cambia la fuente en el mismo reproductor y en la misma posición: sigue sonando, no hay que darle play aparte.
     */
    fun setStemMode(mode: Int) {
        val c = controller ?: return
        val id = c.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val t = byId[id] ?: return
        val ctx = getApplication<Application>()
        if (!Stems.has(ctx, id)) return
        val uri = Stems.uriFor(ctx, id, mode)          // null = canción original
        if (mode != Stems.BOTH && uri == null) return
        val pos = c.currentPosition.coerceAtLeast(0L)
        val sonaba = c.isPlaying
        stemSwapAt = System.currentTimeMillis()
        runCatching {
            c.replaceMediaItem(c.currentMediaItemIndex, item(t, uri))
            c.seekTo(pos)
            c.prepare()
            if (sonaba) c.play()
        }.onFailure { message = "No se pudo cambiar a la pista separada" }
        Stems.setMode(ctx, id, mode)
    }

    /** La canción actual tiene pistas separadas (para mostrar los botones). */
    fun hasStems(id: Long?): Boolean = id != null && Stems.has(getApplication(), id)
    /** Guarda un marcador en la posición exacta consultada al motor de reproducción. */
    fun addCurrentBookmark() = withController { player ->
        val trackId = player.currentMediaItem?.mediaId?.toLongOrNull()
        if (trackId == null) {
            message = "No hay una canción activa para marcar."
            return@withController
        }
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val stamp = fmt(positionMs)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    dao.addBookmark(
                        BookmarkEntity(
                            trackId = trackId,
                            positionMs = positionMs,
                            label = "Marcador · $stamp",
                            createdAt = System.currentTimeMillis(),
                        )
                    )
                }
            }.onSuccess { message = "Marcador guardado en $stamp" }
                .onFailure { message = "No se pudo guardar el marcador." }
        }
    }

    /** Reanuda desde un marcador, conservando la cola si el archivo ya está en ella. */
    fun playBookmark(bookmark: BookmarkEntity) {
        val track = byId[bookmark.trackId]
        if (track == null) {
            message = "El archivo de este marcador ya no está disponible en la biblioteca."
            return
        }
        viewModelScope.launch {
            val spec = readTrackAudioSpec(getApplication(), track)
            val targetCanBeBitPerfect = AudioQualityRouting.canRequestBitPerfect(getApplication(), spec)
            withController { player ->
                val wasBitPerfect = PlaybackService.isBitPerfectActive()
                val wasPlaying = player.playWhenReady
                if (wasBitPerfect || targetCanBeBitPerfect) player.pause()
                val targetBitPerfect = PlaybackService.configureAudioQuality(spec)
                val index = (0 until player.mediaItemCount).firstOrNull { i ->
                    player.getMediaItemAt(i).mediaId.toLongOrNull() == bookmark.trackId
                }
                if (index != null) player.seekTo(index, bookmark.positionMs.coerceAtLeast(0L))
                else player.setMediaItem(item(track), bookmark.positionMs.coerceAtLeast(0L))
                player.playbackParameters = if (targetBitPerfect) PlaybackParameters.DEFAULT else PlaybackParameters(speed, pitch)
                PlaybackService.cancelPauseFade()
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
            playerRequest++
        }
    }

    /** Incluye canciones ocultas por filtros: listas y respaldos conservan sus referencias. */
    fun allLibraryTracks(): List<Track> = allTracks

    // ───────── Biblioteca (MediaStore + carpetas adicionales) ─────────
    private fun sorted(list: List<Track>): List<Track> = when (AppSettings.sort) {
        1 -> list.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
        2 -> list.sortedByDescending { it.added }
        else -> list.sortedBy { it.title.lowercase() }
    }

    private var lastLoadAt = 0L

    /** Recarga solo si nunca se cargó o hace más de 5 minutos. Los cambios reales llegan por el ContentObserver. */
    fun reloadIfStale() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!loaded || now - lastLoadAt > 5 * 60_000L) scheduleReload()
    }

    private var reloadJob: kotlinx.coroutines.Job? = null
    private var firstLoad = true

    /** MediaStore avisa muchas veces seguidas (al guardar portadas, borrar, escanear...). Se espera a que se calme y se recarga UNA vez. */
    private fun scheduleReload() {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch { kotlinx.coroutines.delay(1500); loadLibrary() }
    }

    /** Job padre de TODO el trabajo secundario de una generación de biblioteca (Hi-Res, portadas). Se cancela entero al recargar. */
    private var generation: kotlinx.coroutines.Job? = null
    private var loadJob: kotlinx.coroutines.Job? = null

    fun loadLibrary() {
        lastLoadAt = android.os.SystemClock.elapsedRealtime()
        loadJob?.cancel()                      // una recarga nueva anula la anterior (evita cargas duplicadas)
        loadJob = viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                val ms = Library.load(getApplication())
                val ext = dao.extTracks().map { External.toTrack(it) }
                val hidden = dao.hiddenIds().toSet()
                val skipped = dao.skippedDups().toSet()
                manualHidden = hidden
                dupSkipped = skipped
                sorted(ms + ext)
            }
            if (firstLoad) AppLog.i("Biblioteca", "Biblioteca leída: ${list.size} canciones")
            firstLoad = false
            allTracks = list
            publishJob?.cancel()
            publishNow()                // espera: restoreSession y checkDuplicates necesitan tracks y byId ya publicados
            loaded = true
            restoreSession()
            checkDuplicates()
            startBackgroundWork(list)
        }
    }

    /**
     * Análisis Hi-Res y miniaturas: UN Job padre, del que cuelgan todas las subtareas. Al empezar una generación nueva
     * (recarga) o al destruir el ViewModel se cancela el árbol completo; no quedan análisis de generaciones viejas.
     * Orden de prioridad: la canción que suena y las visibles primero, el resto después por lotes.
     */
    private fun startBackgroundWork(list: List<Track>) {
        generation?.cancel()
        val ctx = getApplication<Application>()
        generation = viewModelScope.launch(Perf.bg) {
            // La interfaz primero: se espera a que la app esté tranquila antes de empezar el relleno.
            kotlinx.coroutines.delay(2500)
            // Con la app en segundo plano no se rellena nada: ahí solo debe sonar la música, sin gastar CPU ni datos.
            while (!AppForeground.isForeground) kotlinx.coroutines.delay(4_000)
            Perf.yieldToUi()
            val first = list.sortedBy { if (it.id == currentId) 0 else 1 }      // la pista actual, primero
            HiRes.loadIndex(dao, first)
            if (!AppForeground.isForeground) return@launch
            kotlinx.coroutines.coroutineScope {
                launch { if (AppForeground.isForeground) HiRes.measureMissing(this, ctx, dao, first) }
                launch { Covers.prefetch(this, ctx, first) }
            }
            // Al terminar el relleno: la carpeta de miniaturas vuelve a quedar bajo su cuota.
            Covers.trimDisk(ctx, list.map { it.id }.toHashSet())
        }
    }


    /** Aplica el filtro de música basura y publica la lista visible. */
    private fun sameIds(a: List<Track>, b: List<Track>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) if (a[i].id != b[i].id) return false
        return true
    }

    private var publishJob: kotlinx.coroutines.Job? = null

    /**
     * Calcula la lista visible y el mapa por id FUERA del hilo principal y publica un único resultado consistente en Main.
     * Es suspend: quien lo llama (carga de biblioteca) espera a que tracks y byId estén listos antes de seguir
     * (restaurar sesión, buscar duplicados). Si llega otra petición mientras se calcula, la anterior se cancela.
     */
    private suspend fun publishNow(force: Boolean = false) {
        val all = allTracks
        val hidden = manualHidden
        val (shown, map) = withContext(Perf.bg) {
            val sh = MusicFilter.apply(all).filter { it.id !in hidden }
            // byId incluye todo, para que la cola y el historial sigan resolviendo canciones aunque estén ocultas.
            sh to all.associateBy { it.id }
        }
        hiddenCount = all.size - shown.size
        byId = map
        // force = el orden cambió aunque sean las mismas canciones (resort).
        if (force || !sameIds(shown, tracks)) {
            tracks = shown
            regroup(shown)
        }
    }

    /** Versión para llamadas desde la interfaz (no suspend): cancela la publicación anterior y lanza una nueva. */
    private fun publish(force: Boolean = false) {
        publishJob?.cancel()
        publishJob = viewModelScope.launch { publishNow(force) }
    }

    // ───────── Ocultar / restaurar ─────────
    fun hideTracks(list: List<Track>) {
        if (list.isEmpty()) return
        val ids = list.map { it.id }
        manualHidden = manualHidden + ids
        publish()
        io.launch { dao.hide(ids.map { HiddenEntity(it) }) }
        message = if (ids.size == 1) "Canción oculta. La encuentras en Ajustes." else "${ids.size} canciones ocultas. Las encuentras en Ajustes."
    }

    fun restoreTracks(list: List<Track>) {
        if (list.isEmpty()) return
        val ids = list.map { it.id }
        manualHidden = manualHidden - ids.toSet()
        publish()
        io.launch { dao.unhide(ids) }
        message = if (ids.size == 1) "Canción restaurada" else "${ids.size} canciones restauradas"
    }

    // ───────── Borrar del teléfono (con permiso del sistema) ─────────
    /**
     * Pide permiso y borra los archivos. En Android 11+ el sistema muestra su propio diálogo
     * ("¿Permitir que RMusic borre estas canciones?"); en 10 o menos se borra directo si se tiene acceso.
     */
    fun deleteTracks(list: List<Track>) {
        if (list.isEmpty()) return
        val ctx = getApplication<Application>()
        val media = list.filter { it.id > 0 }          // MediaStore
        val ext = list.filter { it.id < 0 }            // carpetas añadidas con SAF
        // Primero lo que no necesita diálogo del sistema.
        if (ext.isNotEmpty()) viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { ext.filter { deleteExternalFile(it) } }
            if (deleted.isNotEmpty()) afterDelete(deleted)
            if (deleted.size < ext.size) AppLog.w("Borrado", "No se pudieron borrar ${ext.size - deleted.size} archivos de carpetas añadidas")
            if (deleted.size < ext.size) message = "No se pudieron borrar ${ext.size - deleted.size} archivos de carpetas añadidas (la carpeta no dio permiso de escritura). Vuelve a añadirla para dárselo."
        }
        if (media.isEmpty()) return
        pendingDelete = media
        val uris = media.map { ContentUris_withId(it.id) }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // Diálogo oficial del sistema: el usuario aprueba el borrado.
            deleteRequest = MediaStore.createDeleteRequest(ctx.contentResolver, uris).intentSender
        } else {
            viewModelScope.launch {
                val done = withContext(Dispatchers.IO) { media.filter { runCatching { ctx.contentResolver.delete(ContentUris_withId(it.id), null, null) > 0 }.getOrDefault(false) } }
                if (done.isNotEmpty()) afterDelete(done)
                if (done.size < media.size) message = "No se pudieron borrar ${media.size - done.size} canciones."
            }
        }
    }

    private fun ContentUris_withId(id: Long): Uri =
        android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    private fun deleteExternalFile(t: Track): Boolean = try {
        android.provider.DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, t.uri)
    } catch (e: Exception) { false }

    /** La Activity avisa con el resultado del diálogo de permiso. */
    fun onDeleteResult(approved: Boolean) {
        deleteRequest = null
        val list = pendingDelete; pendingDelete = emptyList()
        AppLog.i("Borrado", if (approved) "Borrado aprobado: ${list.size} archivos" else "Borrado cancelado por el usuario")
        if (approved) afterDelete(list) else if (list.isNotEmpty()) message = "No se borró nada."
    }

    private fun afterDelete(done: List<Track>) {
        val ids = done.map { it.id }.toSet()
        // Si alguna estaba sonando, se saca de la cola.
        withController { c ->
            for (i in c.mediaItemCount - 1 downTo 0) if (c.getMediaItemAt(i).mediaId.toLongOrNull() in ids) c.removeMediaItem(i)
        }
        allTracks = allTracks.filter { it.id !in ids }
        manualHidden = manualHidden - ids
        publish()
        io.launch { dao.unhide(ids.toList()); ids.filter { it < 0 }.forEach { id -> done.firstOrNull { it.id == id }?.let { dao.deleteExt(listOf(it.uri.toString())) } } }
        dupGroups = dupGroups.map { g -> DupGroup(g.sig, g.keep, g.extras.filter { it.id !in ids }) }.filter { it.extras.isNotEmpty() && it.keep.id !in ids }
        message = if (ids.size == 1) "Canción borrada del teléfono" else "${ids.size} canciones borradas del teléfono"
    }

    // ───────── Duplicados ─────────
    /** Busca duplicados una vez por sesión, al terminar de leer la biblioteca. */
    private fun checkDuplicates() {
        if (dupChecked) return
        dupChecked = true
        viewModelScope.launch {
            // El índice de calidad guardado se carga ANTES (es una lectura barata) para que el "mejor archivo" se decida por
            // calidad real y no solo por tamaño. Lo aún sin medir cae al bitrate estimado.
            val all = allTracks
            dupGroups = withContext(Perf.bg) {
                HiRes.loadIndex(dao, all)
                Duplicates.find(all, dupSkipped) { HiRes.peek(it.id) }
            }
        }
    }

    /** Omitir: no se vuelve a avisar de estos grupos. */
    fun skipDuplicates() {
        val sigs = dupGroups.map { it.sig }
        dupSkipped = dupSkipped + sigs
        dupGroups = emptyList()
        io.launch { dao.skipDups(sigs.map { DupSkipEntity(it) }) }
    }

    /** Borrar las copias sobrantes (se conserva la mejor de cada grupo). */
    fun deleteDuplicateExtras() {
        val extras = dupGroups.flatMap { it.extras }
        deleteTracks(extras)
    }

    private fun regroup(list: List<Track>) {
        groupJob?.cancel()
        groupJob = viewModelScope.launch(Perf.bg) {
            val al = list.groupBy { it.albumName }.toList().sortedBy { it.first.lowercase() }
            val ar = list.groupBy { it.artist }.toList().sortedBy { it.first.lowercase() }
            val ge = list.filter { it.genre.isNotBlank() }.groupBy { it.genre }.toList().sortedBy { it.first.lowercase() }
            withContext(Dispatchers.Main) { albums = al; artists = ar; genres = ge }
        }
    }

    /** Vuelve a filtrar al instante tras cambiar un interruptor en Ajustes. */
    fun refilter() { publish() }

    fun resort() {
        allTracks = sorted(allTracks)
        publish(force = true)
    }

    /** Actualiza TODO: MediaStore y las carpetas adicionales. */
    /** Una sola carga final: si hay carpetas añadidas se escanean primero y el escaneo recarga al terminar; si no, se carga ya. */
    fun refreshAll() {
        if (extFolders.isNotEmpty() && !scanning) rescanExternal() else if (!scanning) loadLibrary()
    }

    /** Recarga datos de Room después de restaurar un respaldo y vuelve a publicar la biblioteca. */
    fun reloadUserData() {
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) {
                val items = dao.items().groupBy { it.playlistId }
                Loaded(
                    favs = dao.favs().toSet(),
                    plays = dao.counts().associate { it.trackId to it.count },
                    history = dao.history().map { it.trackId to it.playedAt },
                    playlists = dao.playlists().map { p ->
                        Playlist(p.id, p.name, items[p.id]?.sortedBy { it.position }?.map { it.trackId } ?: emptyList(), p.created)
                    },
                    folders = dao.folders(),
                    musicVideos = dao.musicVideos().associate { it.trackId to it.uri },
                )
            }
            favs = data.favs
            plays = data.plays
            history = data.history
            playlists = data.playlists
            extFolders = data.folders
            musicVideos = data.musicVideos
            restored = false
            dupChecked = false
            loadLibrary()
        }
    }

    // ───────── Carpetas adicionales (SAF) ─────────
    fun addExternalFolder(uri: Uri) {
        viewModelScope.launch {
            val f = FolderEntity(uri.toString(), External.treeName(uri))
            withContext(Dispatchers.IO) { dao.addFolder(f) }
            if (extFolders.none { it.uri == f.uri }) extFolders = extFolders + f
            rescanExternal()
        }
    }

    fun removeExternalFolder(f: FolderEntity) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { dao.removeFolder(f.uri); dao.deleteExtTree(f.uri) }
            try {
                getApplication<Application>().contentResolver.releasePersistableUriPermission(Uri.parse(f.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) { }
            extFolders = extFolders.filter { it.uri != f.uri }
            loadLibrary()
        }
    }

    fun rescanExternal() {
        if (scanning || extFolders.isEmpty()) return
        scanning = true; scanDone = 0; scanTotal = 0
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            try {
                withContext(Dispatchers.IO) {
                    for (f in dao.folders()) {
                        val tree = Uri.parse(f.uri)
                        val docs = External.walk(ctx, tree)
                        val known = dao.extUris(f.uri).toSet()
                        val current = docs.map { it.uri.toString() }.toSet()
                        val gone = known.filter { it !in current }
                        gone.chunked(500).forEach { dao.deleteExt(it) }
                        val fresh = docs.filter { it.uri.toString() !in known }
                        scanTotal += fresh.size
                        val batch = ArrayList<ExtTrackEntity>()
                        for (d in fresh) {
                            External.meta(ctx, tree, d)?.let { batch.add(it) }
                            scanDone++
                            if (batch.size >= 40) { dao.insertExt(ArrayList(batch)); batch.clear() }
                        }
                        if (batch.isNotEmpty()) dao.insertExt(batch)
                    }
                }
            } catch (e: Exception) {
                AppLog.w("Biblioteca", "No se pudo leer una carpeta añadida")
                message = "No se pudo leer una de las carpetas"
            }
            scanning = false
            loadLibrary()
        }
    }

    // ───────── Sesión anterior ─────────
    // Cola guardada la última vez. Recorrer miles de elementos del reproductor es muy caro (una llamada entre procesos
    // por canción), así que solo se hace cuando la cola de verdad cambió; en una pausa o un cambio de canción se guarda
    // únicamente la canción actual y la posición (una sola lectura).
    private var savedQueue: String = ""

    private fun saveSession(p: Player) {
        val n = p.mediaItemCount
        if (n == 0) return
        val cur = p.currentMediaItem?.mediaId?.toLongOrNull() ?: -1L
        val pos = p.currentPosition
        val rebuild = queueDirtyForSave || savedQueue.isEmpty()
        if (rebuild) {
            queueDirtyForSave = false
            val ids = (0 until n).mapNotNull { p.getMediaItemAt(it).mediaId.toLongOrNull() }
            if (ids.isEmpty()) return
            savedQueue = ids.take(1500).joinToString(",")
        }
        val s = SessionEntity(0, savedQueue, cur, pos)
        io.launch { dao.saveSession(s) }
    }
    private var queueDirtyForSave = true

    fun saveSession() { controller?.let { saveSession(it) } }

    private fun restoreSession() {
        val c = controller ?: return
        if (restored || tracks.isEmpty() || !AppSettings.resume) return
        restored = true
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) { dao.session() } ?: return@launch
            if (c.mediaItemCount > 0) return@launch
            val list = s.queue.split(",").mapNotNull { it.toLongOrNull() }.mapNotNull { byId[it] }
            if (list.isEmpty()) return@launch
            val idx = list.indexOfFirst { it.id == s.currentId }.coerceAtLeast(0)
            val spec = readTrackAudioSpec(getApplication(), list[idx])
            val targetBitPerfect = PlaybackService.configureAudioQuality(spec)
            c.playbackParameters = if (targetBitPerfect) PlaybackParameters.DEFAULT else PlaybackParameters(speed, pitch)
            c.setMediaItems(list.map { item(it) }, idx, s.position)
            c.prepare()
        }
    }

    // ───────── Reproducción ─────────
    private fun item(t: Track, uri: android.net.Uri? = null) = MediaItem.Builder()
        .also { AudioQualityRouting.registerTrack(t) }
        .setMediaId(t.id.toString())
        .setUri(uri ?: t.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).setGenre(t.genre)
                .setArtworkUri(t.uri)          // la portada real se extrae del propio archivo (ver CoverBitmapLoader)
                .build()
        ).build()

    /** Carga la lista en el motor, prepara el audio, inicia la reproducción y abre el reproductor completo. */
    fun play(list: List<Track>, index: Int, open: Boolean = true) {
        if (index !in list.indices) return
        // En una sala, el invitado no corta la canción del otro: la pide y suena cuando termine.
        if (Juntos.activo && !Juntos.anfitrion && !aplicandoSala) {
            val t = list[index]
            Juntos.pedir(t.title, t.artist)
            message = "Pedida «${t.title}»: suena cuando termine la que está"
            return
        }
        autoDjEnabled = false
        prefs.edit().putBoolean("autodj_session_active", false).apply()
        autoDjExtensionRequested = false
        autoDjStatus = "Auto DJ detenido por reproducción manual"
        val items = list.map { item(it) }
        viewModelScope.launch {
            val selectedSpec = readTrackAudioSpec(getApplication(), list[index])
            val targetCanBeBitPerfect = AudioQualityRouting.canRequestBitPerfect(getApplication(), selectedSpec)
            withController { c ->
                val wasBitPerfect = PlaybackService.isBitPerfectActive()
                val wasPlaying = c.playWhenReady
                // No cambiar el formato del AudioProcessor mientras sigue consumiendo el deck anterior.
                if (wasBitPerfect || targetCanBeBitPerfect) c.pause()
                val targetBitPerfect = PlaybackService.configureAudioQuality(selectedSpec)
                c.playbackParameters = if (targetBitPerfect) PlaybackParameters.DEFAULT else PlaybackParameters(speed, pitch)
                PlaybackService.cancelPauseFade()
                if (!wasBitPerfect && !targetCanBeBitPerfect && !targetBitPerfect && wasPlaying &&
                    PlaybackService.transitionToSelection(items, index)) return@withController
                c.setMediaItems(items, index, 0L)
                c.prepare()
                c.play()
            }
            if (open) playerRequest++
        }
    }

    fun shuffleList(list: List<Track>) {
        if (list.isEmpty()) return
        withController { it.shuffleModeEnabled = true }
        play(list, list.indices.random())
    }

    fun playNext(t: Track) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(t), 0, open = false)
        else c.addMediaItem(c.currentMediaItemIndex + 1, item(t))
    }

    fun addToQueue(t: Track) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(t), 0, open = false)
        else c.addMediaItem(item(t))
    }

    /** Activa/desactiva la planificación continua para que cada transición prepare la siguiente pareja. */
    @JvmName("updateMatchMixEnabled")
    fun setMatchMixEnabled(enabled: Boolean) {
        if (matchMixEnabled == enabled && prefs.getBoolean("matchmix_enabled", true) == enabled) return
        val wasAutoMixSession = prefs.getBoolean("matchmix_auto_continue", false) ||
            prefs.getBoolean("matchmix_automix", false)
        matchMixEnabled = enabled
        prefs.edit().putBoolean("matchmix_enabled", enabled).apply()
        PlaybackService.setMatchMixEnabled(enabled)
        if (!enabled) {
            matchMixAutoJob?.cancel()
            matchMixAutoJob = null
            lastMatchMixAutoPlannedId = null
            setMatchMixAutoContinue(false)
            prefs.edit()
                .putBoolean("matchmix_automix", false)
                .putBoolean("matchmix_auto_continue", false)
                .putBoolean("matchmix_auto_session_initialized", false)
                .putBoolean("matchmix_armed", false)
                .remove("matchmix_auto_last_planned_a")
                .apply()
            if (wasAutoMixSession) {
                // Al apagar AutoMix, elimina solo las canciones futuras que heredó/generó esa sesión.
                withController { c ->
                    val next = (c.currentMediaItemIndex + 1).coerceAtLeast(0)
                    if (next < c.mediaItemCount) c.removeMediaItems(next, c.mediaItemCount)
                }
            }
            matchMixAutoStatus = "MatchMix apagado · la reproducción normal sigue activa"
        } else {
            matchMixAutoStatus = "MatchMix activado"
        }
        matchMixRevision++
    }

    fun setMatchMixAutoContinue(enabled: Boolean) {
        if (enabled && !matchMixEnabled) return
        prefs.edit().putBoolean("matchmix_auto_continue", enabled).apply()
        if (!enabled) {
            matchMixAutoJob?.cancel()
            matchMixAutoJob = null
            lastMatchMixAutoPlannedId = null
            prefs.edit().remove("matchmix_auto_last_planned_a").putBoolean("matchmix_auto_session_initialized", false).apply()
            matchMixAutoStatus = "AutoMix continuo apagado"
        } else {
            val armedOutgoing = prefs.getLong("matchmix_track_a_id", Long.MIN_VALUE)
                .takeIf { it != Long.MIN_VALUE }
            if (armedOutgoing != null) {
                lastMatchMixAutoPlannedId = armedOutgoing
                prefs.edit().putLong("matchmix_auto_last_planned_a", armedOutgoing)
                    .putBoolean("matchmix_auto_session_initialized", true).apply()
            }
            matchMixAutoStatus = "AutoMix continuo activado · la siguiente pareja se actualizará al cambiar de canción"
        }
    }

    private fun requestMatchMixAutoContinuation(mediaItem: MediaItem?) {
        if (!matchMixEnabled || !prefs.getBoolean("matchmix_enabled", true) ||
            !prefs.getBoolean("matchmix_auto_continue", false)) return
        val incomingId = mediaItem?.mediaId?.toLongOrNull() ?: return
        if (lastMatchMixAutoPlannedId == incomingId) return
        matchMixAutoJob?.cancel()
        matchMixAutoJob = viewModelScope.launch {
            // Deja que el servicio termine el handoff y nunca llames armMatchMix mientras los decks
            // siguen cambiando: armMatchMix abortaría una transición aún viva.
            delay(1_200L)
            var busyChecks = 0
            while (PlaybackService.isMatchMixBusy() && busyChecks < 80) {
                delay(250L)
                busyChecks++
            }
            if (PlaybackService.isMatchMixBusy()) {
                matchMixAutoStatus = "AutoMix: esperando a que termine la transición anterior"
                return@launch
            }
            if (!matchMixEnabled || !prefs.getBoolean("matchmix_enabled", true) ||
                !prefs.getBoolean("matchmix_auto_continue", false)) return@launch
            val player = controller ?: return@launch
            if (player.currentMediaItem?.mediaId?.toLongOrNull() != incomingId) return@launch
            val outgoing = byId[incomingId]
            if (outgoing == null) {
                matchMixAutoStatus = "AutoMix: la pista actual ya no está en la biblioteca local"
                return@launch
            }
            val queuedIds = if (player.currentMediaItemIndex in 0 until player.mediaItemCount) {
                (player.currentMediaItemIndex + 1 until player.mediaItemCount)
                    .mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }.toSet()
            } else emptySet()
            val recentIds = history.take(8).map { it.first }.filter { it != incomingId }.toSet()
            var excludedIds = queuedIds + recentIds + incomingId
            var candidates = allTracks.filter { it.id != incomingId && it.id !in excludedIds && it.durationMs >= 45_000L }
            // En bibliotecas pequeñas no bloqueamos el AutoMix solo porque casi todo se reprodujo hace poco.
            if (candidates.isEmpty()) {
                excludedIds = queuedIds + incomingId
                candidates = allTracks.filter { it.id != incomingId && it.id !in queuedIds && it.durationMs >= 45_000L }
            }
            if (candidates.isEmpty()) {
                matchMixAutoStatus = "AutoMix: no hay otra canción local disponible; se conserva la cola"
                lastMatchMixAutoPlannedId = incomingId
                prefs.edit().putLong("matchmix_auto_last_planned_a", incomingId).apply()
                return@launch
            }
            matchMixAutoStatus = "AutoMix · analizando la siguiente transición…"
            val recommendation = runCatching {
                RMusicMatchMixAutoPlanner.choose(
                    getApplication(), outgoing, candidates, excludedIds = excludedIds
                ) { done, total, title ->
                    matchMixAutoStatus = "AutoMix · $done/$total · $title"
                }
            }.onFailure { AppLog.e("AutoMix", "No se pudo preparar la siguiente transición", it) }.getOrNull()
            if (!matchMixEnabled || !prefs.getBoolean("matchmix_enabled", true) ||
                !prefs.getBoolean("matchmix_auto_continue", false)) return@launch
            if (controller?.currentMediaItem?.mediaId?.toLongOrNull() != incomingId) return@launch
            if (recommendation == null) {
                matchMixAutoStatus = "AutoMix: no encontré una combinación con compatibilidad suficiente; se conserva la cola normal"
                lastMatchMixAutoPlannedId = incomingId
                prefs.edit().putLong("matchmix_auto_last_planned_a", incomingId).apply()
                return@launch
            }
            val target = recommendation.track
            val startA = recommendation.outgoingPointMs
            val startB = recommendation.incomingPointMs
            val defaultDuration = prefs.getInt("matchmix_duration_ms", 6_000).coerceIn(500, 20_000).toLong()
            val durationMode = prefs.getString("matchmix_duration_mode", "Segundos") ?: "Segundos"
            val duration = if (durationMode == "Compases") {
                val profilePrefs = getApplication<Application>().getSharedPreferences(AUTODJ_PROFILE_PREFS, 0)
                fun cachedBpm(track: Track): Int? = profilePrefs.getString(track.id.toString(), null)
                    ?.split(':')?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 60..180 }
                MatchMixMath.durationForBars(
                    cachedBpm(outgoing), cachedBpm(target), prefs.getInt("matchmix_bars", 2).coerceIn(1, 8)
                ) ?: defaultDuration
            } else defaultDuration
            prefs.edit()
                .putLong("matchmix_track_a_id", outgoing.id)
                .putLong("matchmix_track_b_id", target.id)
                .putLong("matchmix_start_a_ms", startA)
                .putLong("matchmix_start_b_ms", startB)
                .putBoolean("matchmix_automix", true)
                .putBoolean("matchmix_auto_session_initialized", true)
                .putString("matchmix_style", AutoDjTransitionStyle.AUTO.name)
                .apply()
            lastMatchMixAutoPlannedId = incomingId
            prefs.edit().putLong("matchmix_auto_last_planned_a", incomingId).apply()
            startMatchMix(outgoing, target, startA, startB, duration, AutoDjTransitionStyle.AUTO)
            matchMixAutoStatus = "Siguiente mezcla preparada · ${outgoing.title} → ${target.title} · ${recommendation.scorePercent}% de compatibilidad"
            matchMixRevision++
        }
    }

    /** Guarda y arma una mezcla de MatchMix. Se ejecuta sola al llegar al punto elegido de A. */
    fun startMatchMix(
        outgoing: Track,
        incoming: Track,
        outgoingStartMs: Long,
        incomingStartMs: Long,
        durationMs: Long,
        style: AutoDjTransitionStyle,
    ) {
        if (!matchMixEnabled || !prefs.getBoolean("matchmix_enabled", true)) return
        if (outgoing.id == incoming.id) {
            message = "Selecciona dos canciones diferentes para mezclarlas."
            return
        }
        if (outgoing.durationMs < 1_000L || incoming.durationMs < 1_000L) {
            message = "Una de las canciones no tiene una duración válida."
            return
        }
        autoDjEnabled = false
        autoDjExtensionRequested = false
        prefs.edit().putBoolean("autodj_session_active", false).apply()
        val safeOutgoingStart = outgoingStartMs.coerceIn(0L, (outgoing.durationMs - 1L).coerceAtLeast(0L))
        val safeIncomingStart = incomingStartMs.coerceIn(0L, (incoming.durationMs - 1L).coerceAtLeast(0L))
        val safeDuration = MatchMixMath.safeDuration(
            durationMs,
            outgoing.durationMs - safeOutgoingStart,
            incoming.durationMs - safeIncomingStart,
        )
        if (safeDuration == null) {
            message = "Los puntos elegidos dejan menos de medio segundo para mezclar. Muévelos un poco hacia atrás."
            return
        }
        val outgoingItem = item(outgoing)
        val incomingItem = item(incoming)
        if (prefs.getBoolean("matchmix_auto_continue", false)) {
            lastMatchMixAutoPlannedId = outgoing.id
            prefs.edit().putLong("matchmix_auto_last_planned_a", outgoing.id)
                .putBoolean("matchmix_auto_session_initialized", true).apply()
        }
        val sameArmedPair = prefs.getBoolean("matchmix_armed", false) &&
            prefs.getString("matchmix_armed_a_id", null) == outgoingItem.mediaId &&
            prefs.getString("matchmix_armed_b_id", null) == incomingItem.mediaId &&
            prefs.getLong("matchmix_armed_a_start", -1L) == safeOutgoingStart &&
            prefs.getLong("matchmix_armed_b_start", -1L) == safeIncomingStart &&
            prefs.getLong("matchmix_armed_duration", -1L) == safeDuration &&
            prefs.getString("matchmix_armed_style", null) == style.name
        if (sameArmedPair) {
            if (prefs.getBoolean("matchmix_auto_continue", false)) {
                withController { c ->
                    val next = (c.currentMediaItemIndex + 1).coerceAtLeast(0)
                    if (next < c.mediaItemCount) c.removeMediaItems(next, c.mediaItemCount)
                }
            }
            return
        }
        // Persistimos la pareja antes de intentar hablar con el servicio. Así el motor puede
        // restaurar la mezcla armada incluso si Android recrea el servicio.
        fun saveArmedDeck(prefix: String, mediaItem: MediaItem, track: Track) {
            val metadata = mediaItem.mediaMetadata
            prefs.edit()
                .putString("matchmix_armed_${prefix}_id", mediaItem.mediaId)
                .putString("matchmix_armed_${prefix}_uri", mediaItem.localConfiguration?.uri?.toString().orEmpty())
                .putString("matchmix_armed_${prefix}_title", metadata.title?.toString() ?: track.title)
                .putString("matchmix_armed_${prefix}_artist", metadata.artist?.toString() ?: track.artist)
                .putString("matchmix_armed_${prefix}_album", metadata.albumTitle?.toString() ?: track.album)
                .putString("matchmix_armed_${prefix}_genre", metadata.genre?.toString() ?: track.genre)
                .apply()
        }
        saveArmedDeck("a", outgoingItem, outgoing)
        saveArmedDeck("b", incomingItem, incoming)
        prefs.edit()
            .putBoolean("matchmix_armed", true)
            .putLong("matchmix_armed_a_duration", outgoing.durationMs)
            .putLong("matchmix_armed_b_duration", incoming.durationMs)
            .putLong("matchmix_armed_a_start", safeOutgoingStart)
            .putLong("matchmix_armed_b_start", safeIncomingStart)
            .putLong("matchmix_armed_duration", safeDuration)
            .putString("matchmix_armed_style", style.name)
            .apply()
        // Si A no está en reproducción, la dejamos cargada como canción actual. Así el usuario
        // no tiene que pulsar "Hacer mezcla" ni buscar A manualmente en el reproductor. Si ya había
        // música sonando, respetamos ese estado de reproducción; si estaba pausada, no la arrancamos.
        withController { c ->
            val currentId = c.currentMediaItem?.mediaId
            val continuousAutoMix = prefs.getBoolean("matchmix_auto_continue", false)
            if (currentId != outgoingItem.mediaId) {
                val wasPlaying = c.isPlaying || c.playWhenReady
                val remainder = if (!continuousAutoMix && c.currentMediaItemIndex in 0 until c.mediaItemCount) {
                    (c.currentMediaItemIndex + 1 until c.mediaItemCount)
                        .map { c.getMediaItemAt(it) }
                        .filter { it.mediaId != outgoingItem.mediaId && it.mediaId != incomingItem.mediaId }
                } else emptyList()
                c.setMediaItems(listOf(outgoingItem) + remainder, 0, 0L)
                c.prepare()
                if (wasPlaying) c.play() else c.pause()
            } else if (continuousAutoMix) {
                // Aunque la canción actual ya sea A, retira lo que quedó en cola de sesiones previas.
                val next = (c.currentMediaItemIndex + 1).coerceAtLeast(0)
                if (next < c.mediaItemCount) c.removeMediaItems(next, c.mediaItemCount)
            }
            val started = PlaybackService.armMatchMix(
                outgoing = outgoingItem,
                incoming = incomingItem,
                outgoingStartMs = safeOutgoingStart,
                incomingStartMs = safeIncomingStart,
                outgoingDurationMs = outgoing.durationMs,
                incomingDurationMs = incoming.durationMs,
                durationMs = safeDuration,
                style = style,
            )
            matchMixRevision++
            if (prefs.getBoolean("matchmix_auto_continue", false)) {
                matchMixAutoStatus = "Pareja armada · ${outgoing.title} → ${incoming.title}. La próxima se buscará al terminar el cruce."
            }
            message = if (started) "Mezcla guardada: ${outgoing.title} → ${incoming.title}. RMusic hará el crossfade automáticamente al llegar al punto seleccionado."
                else "Pareja y transición guardadas. Se activarán al conectar el motor de reproducción."
        }
    }

    fun toggle() = withController { c ->
        if (c.isPlaying) {
            if (!PlaybackService.pauseWithFade()) c.pause()
        } else if (c.mediaItemCount > 0) {
            PlaybackService.cancelPauseFade()
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    private fun switchToQueueIndex(player: MediaController, index: Int, allowCrossfade: Boolean = true) {
        if (index !in 0 until player.mediaItemCount || index == player.currentMediaItemIndex) return
        val trackId = player.getMediaItemAt(index).mediaId.toLongOrNull()
        val track = trackId?.let(byId::get)
        if (track == null) {
            PlaybackService.cancelPauseFade()
            if (allowCrossfade && player.isPlaying && !PlaybackService.transitionToIndex(index)) player.seekTo(index, 0L)
            else if (!allowCrossfade || !player.isPlaying) player.seekTo(index, 0L)
            if (player.playWhenReady) player.play()
            return
        }
        viewModelScope.launch {
            val spec = readTrackAudioSpec(getApplication(), track)
            val targetCanBeBitPerfect = AudioQualityRouting.canRequestBitPerfect(getApplication(), spec)
            val wasBitPerfect = PlaybackService.isBitPerfectActive()
            val wasPlaying = player.playWhenReady
            if (wasBitPerfect || targetCanBeBitPerfect) player.pause()
            val targetBitPerfect = PlaybackService.configureAudioQuality(spec)
            PlaybackService.cancelPauseFade()
            if (!wasBitPerfect && !targetCanBeBitPerfect && !targetBitPerfect && wasPlaying && allowCrossfade &&
                PlaybackService.transitionToIndex(index)) return@launch
            player.playbackParameters = if (targetBitPerfect) PlaybackParameters.DEFAULT else PlaybackParameters(speed, pitch)
            player.seekTo(index, 0L)
            if (wasPlaying) player.play()
        }
    }

    fun next() = withController { player ->
        val target = when {
            player.hasNextMediaItem() -> player.nextMediaItemIndex
            player.mediaItemCount > 1 -> 0
            else -> player.currentMediaItemIndex
        }
        if (target == player.currentMediaItemIndex) player.seekTo(0L)
        else switchToQueueIndex(player, target)
    }
    fun previous() = withController { player ->
        if (player.currentPosition > 3_000L) {
            player.seekTo(0L)
        } else {
            val target = player.previousMediaItemIndex
            if (target != C.INDEX_UNSET) switchToQueueIndex(player, target)
            else if (player.mediaItemCount > 1) switchToQueueIndex(player, player.mediaItemCount - 1)
        }
    }
    /** Sube cada vez que el usuario salta a otra posición: las vistas que no consultan en pausa se refrescan con esto. */
    var seekTick by mutableIntStateOf(0); private set
    // ---------------------------------------------------------------- escuchar juntos

    /** Se está aplicando un estado de la sala: el invitado no debe reenviarlo como pedido. */
    private var aplicandoSala = false
    private var ajusteJob: kotlinx.coroutines.Job? = null

    /** Lo que está sonando aquí, para que el otro teléfono se pegue. */
    fun estadoSala(): EstadoSala {
        val t = currentId?.let { byId[it] }
        return EstadoSala(
            clave = t?.let { clavePista(it.artist, it.title) } ?: "",
            titulo = t?.title ?: "",
            artista = t?.artist ?: "",
            ms = position(),
            sonando = isPlaying,
            enviado = System.currentTimeMillis(),
            quien = Juntos.nombrePublico,
            id = currentId ?: 0L,
            srv = if (Transmision.activo) Transmision.direccion else "",
        )
    }

    fun publicarSala() { if (Juntos.activo) Juntos.publicar(estadoSala()) }

    /** Aplica lo que manda el otro teléfono: cambia de canción si hace falta y corrige el desfase. */
    private fun aplicarSala(e: EstadoSala) {
        if (!Juntos.activo || Juntos.anfitrion) return
        val actual = currentId?.let { byId[it] }
        val claveLocal = actual?.let { clavePista(it.artist, it.title) } ?: remotoClave ?: ""
        if (e.clave.isNotBlank() && e.clave != claveLocal) {
            val igual = tracks.firstOrNull { clavePista(it.artist, it.title) == e.clave }
            if (igual != null) {
                aplicandoSala = true
                runCatching { play(tracks, tracks.indexOf(igual), open = false) }
                aplicandoSala = false
                remotoClave = null
                withController { c -> c.seekTo(Juntos.posicionEsperadaAhora() ?: e.ms); if (e.sonando) c.play() else c.pause(); snapPosition(c) }
                Juntos.anotarDesfase(0, Correccion.SALTAR)
                return
            }
            // No tiene el archivo: si el otro tiene encendido el modo transmitir, se oye desde su página.
            if (e.srv.isNotBlank() && e.id > 0) {
                reproducirRemoto("${e.srv.trimEnd('/')}/a/${e.id}", e)
                return
            }
            message = "No tienes «${e.titulo}» en este teléfono, así que suena en el otro"
            Juntos.anotarDesfase(0)
            return
        }
        alinearConSala()
    }

    /** Sin el archivo en este teléfono, se reproduce lo que sirve el otro por su página. */
    private fun reproducirRemoto(url: String, e: EstadoSala) {
        aplicandoSala = true
        withController { c ->
            c.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
            c.prepare()
            c.seekTo(Juntos.posicionEsperadaAhora() ?: e.ms)
            if (e.sonando) c.play() else c.pause()
            snapPosition(c)
        }
        aplicandoSala = false
        remotoClave = e.clave
        message = "«${e.titulo}» llega por el servidor del otro teléfono"
        Juntos.anotarDesfase(0, Correccion.SALTAR)
    }

    /** Cada medio segundo compara con la sala y corrige: así no se queda desalineado esperando mensajes. */
    private fun alinearConSala() {
        if (!Juntos.activo || Juntos.anfitrion) return
        val e = Juntos.estadoRecibido() ?: return
        val claveLocal = currentId?.let { byId[it] }?.let { clavePista(it.artist, it.title) } ?: remotoClave ?: ""
        if (e.clave.isNotBlank() && e.clave != claveLocal) return      // el cambio de canción lo hace aplicarSala
        if (!e.sonando) {
            if (isPlaying) withController { it.pause() }
            Juntos.anotarDesfase(0)
            return
        }
        if (!isPlaying) withController { it.play() }
        val esperado = Juntos.posicionEsperadaAhora() ?: return
        val desfase = position() - esperado
        val c = correccion(desfase)
        Juntos.anotarDesfase(desfase, c)
        when (c) {
            Correccion.SALTAR -> withController { p -> p.seekTo(esperado); snapPosition(p) }
            Correccion.ACELERAR, Correccion.FRENAR ->
                withController { p -> p.setPlaybackParameters(PlaybackParameters(velocidadPara(c, speed), pitch)) }
            Correccion.NADA -> if (velocidadAjustada) {
                velocidadAjustada = false
                withController { p -> p.setPlaybackParameters(PlaybackParameters(speed, pitch)) }
            }
        }
        if (c != Correccion.NADA) velocidadAjustada = true
    }

    /** La velocidad vuelve a la normal en cuanto el desfase entra en tolerancia (lo hace [alinearConSala]). */
    private var velocidadAjustada = false
    /** Cuando el invitado no tiene el archivo, guarda de qué canción viene el audio del otro teléfono. */
    private var remotoClave: String? = null

    /** El invitado pidió una canción: el que manda la deja en la cola para después de la actual. */
    private fun encolarPedido(titulo: String, artista: String) {
        val t = tracks.firstOrNull { it.title.equals(titulo, true) && it.artist.equals(artista, true) }
            ?: tracks.firstOrNull { it.title.equals(titulo, true) }
        if (t == null) {
            Juntos.avisar("«$titulo» no está en la biblioteca de este teléfono")
            return
        }
        addToQueue(t)
        message = "«${t.title}» agregada a la cola"
    }

    fun seek(ms: Long) = withController { it.seekTo(ms); snapPosition(it); if (Juntos.activo && Juntos.anfitrion) publicarSala() }      // seekTick sube con el evento de salto del reproductor
    /** Salta al punto calculado por Best Part y reanuda si la canción estaba pausada. */
    fun seekAndPlay(ms: Long) = withController { player ->
        val safe = ms.coerceAtLeast(0L)
        player.seekTo(safe)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        snapPosition(player)
    }
    // Posición de reproducción: se consulta al servicio pocas veces y entre medias se calcula con el reloj.
    // Antes cada barra, el mini reproductor y la letra preguntaban por su cuenta (hasta ~15 veces por segundo).
    private var posBase = 0L
    private var posAt = 0L
    private var posSpeed = 1f

    private fun snapPosition(p: Player) {
        posBase = p.currentPosition
        posAt = android.os.SystemClock.elapsedRealtime()
        posSpeed = if (p.isPlaying) p.playbackParameters.speed else 0f
    }

    fun markLoopA() {
        loopA = position()
        if (loopB <= loopA) { loopB = -1L; loopEnabled = false }
        lastLoopSeekAt = 0L
        message = "Punto A: ${fmt(loopA)}"
    }
    fun markLoopB() {
        val point = position()
        if (loopA < 0L) { loopA = 0L; loopB = point } else loopB = point
        if (loopB <= loopA) {
            loopB = -1L; loopEnabled = false
            message = "El punto B debe estar después del punto A."
        } else {
            loopEnabled = true
            message = "Repetición A-B activada."
        }
    }
    fun toggleLoop() { if (loopA >= 0L && loopB > loopA) loopEnabled = !loopEnabled }
    fun clearLoop() { loopA = -1L; loopB = -1L; loopEnabled = false; lastLoopSeekAt = 0L }

    fun position(): Long {
        val c = controller ?: return 0L
        val now = android.os.SystemClock.elapsedRealtime()
        // Una consulta real como máximo cada 400 ms; el resto se extrapola (exacta mientras la velocidad no cambia).
        if (now - posAt > 400L) snapPosition(c)
        val current = (posBase + ((now - posAt) * posSpeed).toLong()).coerceAtLeast(0L)
        if (loopEnabled && loopA >= 0L && loopB > loopA && current >= loopB && now - lastLoopSeekAt > 180L) {
            lastLoopSeekAt = now
            c.seekTo(loopA)
            posBase = loopA
            posAt = now
            seekTick++
            return loopA
        }
        return current
    }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun setSpeed(s: Float, p: Float) {
        if (PlaybackService.isBitPerfectActive()) {
            message = "La velocidad y el tono quedan en 1.0 durante Bit-perfect para no alterar las muestras."
            return
        }
        speed = s; pitch = p
        prefs.edit().putFloat("speed", s).putFloat("pitch", p)
            .putFloat("autodj_base_speed", s).apply()
        withController { it.playbackParameters = PlaybackParameters(s, p) }
    }

    // Cola
    fun jumpTo(i: Int) = withController { player ->
        if (i !in 0 until player.mediaItemCount || i == player.currentMediaItemIndex) return@withController
        switchToQueueIndex(player, i)
    }
    fun moveInQueue(from: Int, to: Int) = withController { if (to in 0 until it.mediaItemCount) it.moveMediaItem(from, to) }
    fun removeFromQueue(i: Int) = withController { it.removeMediaItem(i) }

    fun stopAll() {
        autoDjEnabled = false
        prefs.edit().putBoolean("autodj_session_active", false).apply()
        controller?.run {
            if (!PlaybackService.isBitPerfectActive()) playbackParameters = PlaybackParameters(speed, pitch)
            saveSession(this)
            pause()
            clearMediaItems()
        }
        autoDjExtensionRequested = false
    }

    // ───────── Favoritos, historial, estadísticas (Room) ─────────
    fun toggleFav(id: Long) {
        if (id in favs) { favs = favs - id; io.launch { dao.removeFav(id) } }
        else { favs = favs + id; io.launch { dao.addFavs(listOf(FavEntity(id))) } }
    }

    fun addFavs(list: List<Track>) {
        favs = favs + list.map { it.id }
        io.launch { dao.addFavs(list.map { FavEntity(it.id) }) }
    }

    private fun countNow() {
        val id = currentId ?: return
        if (id == countedId) return
        countedId = id
        val n = (plays[id] ?: 0) + 1
        val now = System.currentTimeMillis()
        plays = plays + (id to n)
        history = (listOf(id to now) + history).take(300)
        io.launch { dao.setCount(PlayCountEntity(id, n)); dao.addHistory(HistoryEntity(trackId = id, playedAt = now)); dao.trimHistory() }
    }

    fun clearHistory() { history = emptyList(); io.launch { dao.clearHistory() } }

    // Listas derivadas (todas reales, calculadas con los datos guardados)
    fun recentTracks(): List<Track> = history.map { it.first }.distinct().mapNotNull { byId[it] }
    fun addedTracks(): List<Track> = tracks.sortedByDescending { it.added }.take(100)
    fun topTracks(): List<Track> =
        tracks.filter { (plays[it.id] ?: 0) > 0 }.sortedByDescending { plays[it.id] ?: 0 }.take(50)
    fun neverPlayed(): List<Track> = tracks.filter { (plays[it.id] ?: 0) == 0 }

    /** Sugiere canciones de tu biblioteca: mismo artista, álbum o género que la actual, favoritas y las que más escuchas. */
    fun recommendations(limit: Int = 8): List<Track> {
        val cur = tracks.firstOrNull { it.id == currentId } ?: recentTracks().firstOrNull()
        // Puntuación por canción y selección de las mejores con un montículo de tamaño `limit`: O(n log limit) en vez de
        // ordenar toda la biblioteca (O(n log n)) para quedarse con 30. El resultado es el mismo orden descendente.
        val heap = java.util.PriorityQueue<Pair<Double, Track>>(limit + 1, compareBy { it.first })
        for (t in tracks) {
            if (t.id == cur?.id) continue
            var s = minOf(plays[t.id] ?: 0, 5) * 0.6 + Math.floorMod(t.id * 2654435761L, 100L) / 125.0
            if (cur != null) {
                if (cur.artist != UNKNOWN && t.artist == cur.artist) s += 3.0
                if (cur.album.isNotBlank() && t.album == cur.album) s += 2.0
                if (cur.genre.isNotBlank() && t.genre == cur.genre) s += 1.5
            }
            if (t.id in favs) s += 1.0
            if (heap.size < limit) heap.add(s to t) else if (s > heap.peek()!!.first) { heap.poll(); heap.add(s to t) }
        }
        return heap.sortedByDescending { it.first }.map { it.second }
    }

    // ───────── Listas de reproducción (Room, con orden) ─────────
    private fun persist(p: Playlist) { io.launch { dao.savePlaylist(PlaylistEntity(p.id, p.name, p.created), p.ids) } }

    private fun update(id: String, f: (Playlist) -> Playlist) {
        var changed: Playlist? = null
        playlists = playlists.map { if (it.id == id) f(it).also { n -> changed = n } else it }
        changed?.let { persist(it) }
    }

    fun createPlaylist(name: String, ids: List<Long> = emptyList()): String {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "Mi lista" }, ids.distinct(), System.currentTimeMillis())
        playlists = playlists + p
        persist(p)
        return p.id
    }

    fun renamePlaylist(id: String, name: String) = update(id) { it.copy(name = name.trim().ifBlank { it.name }) }

    fun deletePlaylist(id: String) {
        playlists = playlists.filter { it.id != id }
        io.launch { dao.deletePlaylist(id) }
    }

    fun addToPlaylist(pid: String, trackIds: List<Long>) = update(pid) { p -> p.copy(ids = p.ids + trackIds.filter { it !in p.ids }) }
    fun removeFromPlaylist(pid: String, trackId: Long) = update(pid) { it.copy(ids = it.ids - trackId) }

    fun moveInPlaylist(pid: String, from: Int, to: Int) = update(pid) { p ->
        if (from !in p.ids.indices || to !in p.ids.indices) p
        else p.copy(ids = p.ids.toMutableList().also { val x = it.removeAt(from); it.add(to, x) })
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
        controller?.let { saveSession(it); it.release() }
        super.onCleared()
    }
}
