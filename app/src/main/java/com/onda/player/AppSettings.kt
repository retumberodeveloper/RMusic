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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Ajustes de la app. Todos se guardan y todos tienen efecto real. */
object AppSettings {
    private var prefs: SharedPreferences? = null

    var theme by mutableIntStateOf(0); private set          // 0 sistema, 1 oscuro, 2 claro
    var sort by mutableIntStateOf(0); private set           // 0 título, 1 artista, 2 añadidas recientemente
    var showCovers by mutableStateOf(true); private set
    var resume by mutableStateOf(true); private set
    var keepScreenOn by mutableStateOf(false); private set
    var animations by mutableStateOf(true); private set
    var density by mutableIntStateOf(1); private set        // 0 compacto, 1 normal, 2 grande
    var playerScaleMode by mutableIntStateOf(0); private set // 0 automático según ventana, 1 manual
    var playerUiScale by mutableFloatStateOf(1.0f); private set // 0.85..1.15
    var libraryLayout by mutableIntStateOf(0); private set  // 0 lista, 1 reloj (burbujas)
    var libraryStyle by mutableIntStateOf(0); private set   // 0 completo, 1 compacto, 2 detallado, 3 solo texto (ver LibraryStyle)
    var playerArtworkLayout by mutableIntStateOf(3); private set // 0 RMusic 2, 1 tocadiscos, 2 simple, 3 RMusic 1
    var playerAtmosphere by mutableIntStateOf(0); private set // 0 neutro, 1 humo, 2 nieve, 3 sakura, 4 aurora, 5 lluvia, 6 neón, 7 estrellas
    var homeLayout by mutableIntStateOf(0); private set // 0 inicio clásico, 1 rueda de accesos tipo smartwatch, 2 cuadrícula de portadas
    var rowGap by mutableIntStateOf(0); private set         // 0 normal, 1 muy compacta (filas más juntas)
    var crossfadeSec by mutableIntStateOf(0); private set   // 0 = desactivado
    var refreshHz by mutableIntStateOf(0); private set      // 0 = Auto (decide Android), -1 = Máximo, si no los Hz elegidos
    var lyricsOnline by mutableStateOf(true); private set   // buscar letras en internet
    var lyricsOrder by mutableStateOf("bini,better,lrclib,netease,kugou,qq"); private set  // orden de proveedores (ids separados por coma)
    var lyricsDisabled by mutableStateOf(""); private set   // ids desactivados
    var hideNoTitle by mutableStateOf(true); private set    // ocultar canciones sin nombre real
    var hideNoArtist by mutableStateOf(true); private set   // ocultar canciones sin artista
    var hideShort by mutableStateOf(true); private set      // ocultar canciones de menos de 1 minuto
    var excludedFolderNames by mutableStateOf(""); private set // rutas o fragmentos de carpetas excluidas
    var replayGainEnabled by mutableStateOf(false); private set // normalización ReplayGain
    var appleMotionArtworkEnabled by mutableStateOf(true); private set // portadas animadas automáticas
    var idioma by mutableStateOf("es"); private set                  // idioma de la interfaz (ver Idioma)
    var transmitirPuerto by mutableIntStateOf(8080); private set     // puerto del modo transmitir audio
    // Apariencia
    var palette by mutableIntStateOf(0); private set         // índice en Palettes.all
    var bgMode by mutableIntStateOf(0); private set          // 0 ninguno, 1 imagen, 2 animado (GIF/WebP), 3 video
    var bgFile by mutableStateOf(""); private set            // nombre del archivo copiado en filesDir
    var bgOpacity by mutableFloatStateOf(0.85f); private set // visibilidad del fondo
    var bgBlur by mutableFloatStateOf(0f); private set       // 0..1 desenfoque (solo imagen/animado; Android 12+)
    var bgDim by mutableFloatStateOf(0.35f); private set     // oscurecimiento para que el texto se lea
    var cardAlpha by mutableFloatStateOf(0.88f); private set // opacidad de las tarjetas
    var bgPlayWhenFull by mutableStateOf(false); private set // animar también con el reproductor completo
    // Movimiento personalizable. Todo el lenguaje de animación (Motion.kt) lee estos valores.
    var motionSpeed by mutableIntStateOf(1); private set      // 0 suave (más lento), 1 normal, 2 ágil (más rápido)
    var motionBounce by mutableIntStateOf(1); private set     // 0 sin rebote, 1 normal, 2 elástico
    var playerEntry by mutableIntStateOf(0); private set      // estilo de entrada/salida: 0 expandir desde el mini, 1 deslizar desde abajo, 2 fundido con zoom
    var playerStagger by mutableStateOf(true); private set    // el contenido del reproductor aparece escalonado
    var playerBlocks by mutableStateOf(PlayerBlockLayout()); private set  // piezas del reproductor: orden y cuales se ven
    var playerHoldPicker by mutableStateOf(true); private set  // mantener presionado el reproductor abre el selector de estilos
    var playerControlsShift by mutableFloatStateOf(0f); private set // posicion del bloque de controles del reproductor: -1 arriba ... 0 como siempre ... 1 abajo
    var systemMotion by mutableStateOf(true)
    /** Lo escribe MainScreen: true mientras el reproductor completo está abierto (para pausar el fondo animado). */
    var playerOpen by mutableStateOf(false)

    val motion: Boolean get() = animations && systemMotion

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("onda_settings", 0)
        prefs = p
        // Retira datos locales de integraciones antiguas (credenciales heredadas).
        val app = ctx.applicationContext
        app.deleteSharedPreferences("rmusic_spotify_canvas_secure")
        app.deleteSharedPreferences("rmusic_spotify_oauth_config")
        runCatching {
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            listOf("rmusic.spotify.oauth.pkce.v1", "rmusic.spotify.canvas.token.v1").forEach { alias ->
                if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
            }
        }
        val oldArtworkCache = app.getSharedPreferences("rmusic_motion_artwork_cache", Context.MODE_PRIVATE)
        val oldSpotifyKeys = oldArtworkCache.all.keys.filter {
            it.startsWith("s_u_") || it.startsWith("s_t_") ||
                it == "spotify_canvas_query_hashes" || it == "spotify_canvas_query_hash_at"
        }
        if (oldSpotifyKeys.isNotEmpty()) oldArtworkCache.edit().also { edit -> oldSpotifyKeys.forEach(edit::remove) }.apply()

        theme = p.getInt("theme", 0); sort = p.getInt("sort", 0)
        showCovers = p.getBoolean("covers", true); resume = p.getBoolean("resume", true)
        keepScreenOn = p.getBoolean("keep_screen_on", false)
        animations = p.getBoolean("anim", true); density = p.getInt("density", 1)
        playerScaleMode = p.getInt("player_scale_mode", 0).coerceIn(0, 1)
        playerUiScale = p.getFloat("player_ui_scale", 1.0f).coerceIn(0.85f, 1.15f)
        libraryLayout = p.getInt("libLayout", 0).coerceIn(0, 1); rowGap = p.getInt("rowGap", 0)
        libraryStyle = p.getInt("library_style", 0).coerceIn(0, LibraryStyle.values().lastIndex)
        // Migración única: el estilo principal (ahora RMusic 1) conserva el valor interno 3; Tocadiscos/Simple se mantienen.
        val savedPlayerLayout = p.getInt("player_artwork_layout", -1)
        val playerLayoutMigrated = p.getBoolean("player_layout_migrated_13246", false)
        playerArtworkLayout = when {
            savedPlayerLayout == -1 -> 3
            !playerLayoutMigrated && savedPlayerLayout == 0 -> 3
            else -> savedPlayerLayout.coerceIn(0, 3)
        }
        if (!playerLayoutMigrated) p.edit().putBoolean("player_layout_migrated_13246", true)
            .putInt("player_artwork_layout", playerArtworkLayout).apply()
        playerAtmosphere = p.getInt("player_atmosphere", 0).coerceIn(0, 7)
        homeLayout = p.getInt("home_layout", 0).coerceIn(0, 2)
        crossfadeSec = p.getInt("xfade", 0)
        refreshHz = p.getInt("hz", 0)
        lyricsOnline = p.getBoolean("lyr_on", true)
        lyricsOrder = p.getString("lyr_order", "bini,better,lrclib,netease,kugou,qq") ?: "bini,better,lrclib,netease,kugou,qq"
        lyricsDisabled = p.getString("lyr_off", "") ?: ""
        // Una sola vez: la app pasa a Material You (después se puede elegir otro color en Apariencia).
        if (android.os.Build.VERSION.SDK_INT >= 31 && !p.getBoolean("material_you_v1", false))
            p.edit().putInt("palette", Palettes.MATERIAL_YOU).putBoolean("material_you_v1", true).apply()
        if (!p.getBoolean("m3_layout_v1", false)) {
            p.edit().putInt("home_layout", 0).putInt("libLayout", 0).putBoolean("m3_layout_v1", true).apply()
            homeLayout = 0; libraryLayout = 0
        }
        palette = p.getInt("palette", 0); bgMode = p.getInt("bg_mode", 0); bgFile = p.getString("bg_file", "") ?: ""
        bgOpacity = p.getFloat("bg_op", 0.85f); bgBlur = p.getFloat("bg_blur", 0f); bgDim = p.getFloat("bg_dim", 0.35f)
        cardAlpha = p.getFloat("card_a", 0.88f); bgPlayWhenFull = p.getBoolean("bg_full", false)
        // Limpia preferencias heredadas de versiones anteriores.
        p.edit().remove("glass").remove("glass_tint").remove("glass_borders")
            .remove("glass_player").remove("glass_library").remove("glass_dark_default_v13223").apply()
        hideNoTitle = p.getBoolean("f_title", true); hideNoArtist = p.getBoolean("f_artist", true); hideShort = p.getBoolean("f_short", true)
        excludedFolderNames = p.getString("excluded_folders", "") ?: ""
        replayGainEnabled = p.getBoolean("replay_gain", false)
        appleMotionArtworkEnabled = p.getBoolean("apple_motion_artwork", true)
        idioma = p.getString("idioma", "es") ?: "es"
        transmitirPuerto = p.getInt("transmitir_puerto", 8080).coerceIn(1024, 65535)
        motionSpeed = p.getInt("motion_speed", 1).coerceIn(0, 2)
        motionBounce = p.getInt("motion_bounce", 1).coerceIn(0, 2)
        playerEntry = p.getInt("player_entry", 0).coerceIn(0, 2)
        playerStagger = p.getBoolean("player_stagger", true)
        playerControlsShift = PlayerLayoutTweaks.clamp(p.getFloat("player_controls_shift", 0f))
        playerHoldPicker = p.getBoolean("player_hold_picker", true)
        // v3: barra, controles, volumen y la botonera inferior.
        playerBlocks = p.getString("player_blocks_v3", null)?.let { PlayerBlockLayout.decode(it) }
            ?: PlayerBlockLayout(
                order = listOf(PlayerBlock.Seek, PlayerBlock.Specs, PlayerBlock.Controls, PlayerBlock.Volume,
                    PlayerBlock.Lyrics, PlayerBlock.Queue, PlayerBlock.Equalizer, PlayerBlock.Transmitir),
                hidden = setOf(PlayerBlock.Specs))
    }

    /** Relee preferencias después de restaurar un respaldo, sin reiniciar la app. */
    fun reload(ctx: Context) {
        prefs = null
        init(ctx.applicationContext)
        PlaybackService.refreshReplayGainForCurrentTrack()
    }

    private fun put(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }
    private fun put(k: String, v: Boolean) { prefs?.edit()?.putBoolean(k, v)?.apply() }

    @JvmName("apply_setPalette")
    fun setPalette(v: Int) { palette = v; put("palette", v) }
    fun setBackground(mode: Int, file: String) { bgMode = mode; bgFile = file; put("bg_mode", mode); prefs?.edit()?.putString("bg_file", file)?.apply() }
    @JvmName("apply_setBgOpacity")
    fun setBgOpacity(v: Float) { bgOpacity = v; prefs?.edit()?.putFloat("bg_op", v)?.apply() }
    @JvmName("apply_setBgBlur")
    fun setBgBlur(v: Float) { bgBlur = v; prefs?.edit()?.putFloat("bg_blur", v)?.apply() }
    @JvmName("apply_setBgDim")
    fun setBgDim(v: Float) { bgDim = v; prefs?.edit()?.putFloat("bg_dim", v)?.apply() }
    @JvmName("apply_setCardAlpha")
    fun setCardAlpha(v: Float) { cardAlpha = v; prefs?.edit()?.putFloat("card_a", v)?.apply() }
    @JvmName("apply_setBgPlayWhenFull")
    fun setBgPlayWhenFull(v: Boolean) { bgPlayWhenFull = v; put("bg_full", v) }
    fun resetAppearance() { setPalette(0); setBackground(0, ""); setBgOpacity(0.85f); setBgBlur(0f); setBgDim(0.35f); setCardAlpha(0.88f); setBgPlayWhenFull(false) }

    @JvmName("applyThemePref")

    fun setTheme(v: Int) { theme = v; put("theme", v) }
    @JvmName("applySortPref")
    fun setSort(v: Int) { sort = v; put("sort", v) }
    @JvmName("applyShowCoversPref")
    fun setShowCovers(v: Boolean) { showCovers = v; put("covers", v) }
    @JvmName("applyResumePref")
    fun setResume(v: Boolean) { resume = v; put("resume", v) }
    @JvmName("applyKeepScreenOnPref")
    fun setKeepScreenOn(v: Boolean) { keepScreenOn = v; put("keep_screen_on", v) }
    @JvmName("apply_setMotionSpeed")
    fun setMotionSpeed(v: Int) { motionSpeed = v.coerceIn(0, 2); put("motion_speed", motionSpeed) }
    @JvmName("apply_setMotionBounce")
    fun setMotionBounce(v: Int) { motionBounce = v.coerceIn(0, 2); put("motion_bounce", motionBounce) }
    @JvmName("apply_setPlayerEntry")
    fun setPlayerEntry(v: Int) { playerEntry = v.coerceIn(0, 2); put("player_entry", playerEntry) }
    @JvmName("apply_setPlayerStagger")
    fun setPlayerStagger(v: Boolean) { playerStagger = v; put("player_stagger", v) }
    @JvmName("applyPlayerHoldPicker")
    fun setPlayerHoldPicker(v: Boolean) { playerHoldPicker = v; put("player_hold_picker", v) }
    @JvmName("apply_setPlayerBlocks")
    fun setPlayerBlocks(v: PlayerBlockLayout) { playerBlocks = v; prefs?.edit()?.putString("player_blocks_v3", v.encode())?.apply() }
    @JvmName("applyPlayerControlsShift")
    fun setPlayerControlsShift(v: Float) { playerControlsShift = PlayerLayoutTweaks.clamp(v); prefs?.edit()?.putFloat("player_controls_shift", playerControlsShift)?.apply() }
    fun resetMotion() { setMotionSpeed(1); setMotionBounce(1); setPlayerEntry(0); setPlayerStagger(true) }
    @JvmName("applyAnimationsPref")
    fun setAnimations(v: Boolean) { animations = v; put("anim", v) }
    @JvmName("applyDensityPref")
    fun setDensity(v: Int) { density = v; put("density", v) }
    @JvmName("applyPlayerScaleModePref")
    fun setPlayerScaleMode(v: Int) { playerScaleMode = v.coerceIn(0, 1); put("player_scale_mode", playerScaleMode) }
    @JvmName("applyPlayerUiScalePref")
    fun setPlayerUiScale(v: Float) { playerUiScale = v.coerceIn(0.85f, 1.15f); prefs?.edit()?.putFloat("player_ui_scale", playerUiScale)?.apply() }
    @JvmName("applyLibraryLayoutPref")
    fun setLibraryLayout(v: Int) { libraryLayout = v.coerceIn(0, 1); put("libLayout", libraryLayout) }
    @JvmName("applyLibraryStylePref")
    fun setLibraryStyle(v: Int) { libraryStyle = v.coerceIn(0, LibraryStyle.values().lastIndex); put("library_style", libraryStyle) }
    @JvmName("apply_setPlayerArtworkLayout")
    fun setPlayerArtworkLayout(v: Int) { playerArtworkLayout = v.coerceIn(0, 3); put("player_artwork_layout", playerArtworkLayout) }
    @JvmName("apply_setPlayerAtmosphere")
    fun setPlayerAtmosphere(v: Int) { playerAtmosphere = v.coerceIn(0, 7); put("player_atmosphere", playerAtmosphere) }
    @JvmName("apply_setHomeLayout")
    fun setHomeLayout(v: Int) { homeLayout = v.coerceIn(0, 2); put("home_layout", homeLayout) }
    @JvmName("applyRowGapPref")
    fun setRowGap(v: Int) { rowGap = v; put("rowGap", v) }
    @JvmName("applyRefreshHzPref")
    fun setRefreshHz(v: Int) { refreshHz = v; put("hz", v) }
    @JvmName("applyLyricsOnlinePref")
    fun setLyricsOnline(v: Boolean) { lyricsOnline = v; put("lyr_on", v) }
    fun setLyricsOrder(ids: List<String>) { lyricsOrder = ids.joinToString(","); prefs?.edit()?.putString("lyr_order", lyricsOrder)?.apply() }
    fun setLyricsEnabled(id: String, on: Boolean) {
        val set = lyricsDisabled.split(",").filter { it.isNotEmpty() }.toMutableSet()
        if (on) set.remove(id) else set.add(id)
        lyricsDisabled = set.joinToString(",")
        prefs?.edit()?.putString("lyr_off", lyricsDisabled)?.apply()
    }
    /** Proveedores activos en el orden elegido. */
    fun lyricsProviders(): List<LyricsProvider> {
        val off = lyricsDisabled.split(",").toSet()
        val byId = LyricsProvider.values().associateBy { it.id }
        val ordered = lyricsOrder.split(",").mapNotNull { byId[it] }
        val all = ordered + LyricsProvider.values().filter { it !in ordered }
        return all.filter { it.id !in off }
    }
    @JvmName("applyHideNoTitlePref")
    fun setHideNoTitle(v: Boolean) { hideNoTitle = v; put("f_title", v) }
    @JvmName("applyHideNoArtistPref")
    fun setHideNoArtist(v: Boolean) { hideNoArtist = v; put("f_artist", v) }
    @JvmName("applyHideShortPref")
    fun setHideShort(v: Boolean) { hideShort = v; put("f_short", v) }
    fun setIdiomaApp(v: String) { idioma = v; prefs?.edit()?.putString("idioma", v)?.apply() }
    fun setPuertoTransmitir(v: Int) { transmitirPuerto = v.coerceIn(1024, 65535); put("transmitir_puerto", transmitirPuerto) }
    @JvmName("applyExcludedFolderNamesSetting")
    fun setExcludedFolderNames(v: String) {
        excludedFolderNames = v.lines().map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n")
        prefs?.edit()?.putString("excluded_folders", excludedFolderNames)?.apply()
    }
    @JvmName("apply_setAppleMotionArtworkEnabled")
    fun setAppleMotionArtworkEnabled(v: Boolean) {
        appleMotionArtworkEnabled = v
        put("apple_motion_artwork", v)
    }
    @JvmName("apply_setReplayGainEnabled")
    fun setReplayGainEnabled(v: Boolean) {
        replayGainEnabled = v
        put("replay_gain", v)
        PlaybackService.refreshReplayGainForCurrentTrack()
    }
    fun setCrossfade(v: Int) {
        crossfadeSec = v.coerceIn(0, 12)
        put("xfade", crossfadeSec)
        onCrossfadeChanged?.invoke()
        PlaybackService.refreshReplayGainForCurrentTrack()
    }
    /** Lo registra el servicio de reproducción: despierta el controlador de crossfade al activarlo. */
    var onCrossfadeChanged: (() -> Unit)? = null
}
