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

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.SharedTransitionScope.OverlayClip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import android.media.AudioManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val PlayerScheme = darkColorScheme(
    primary = Color.White, onPrimary = PlayerBg, background = PlayerBg,
    surface = Color(0xFF1C1C1E), onSurface = Color.White, onBackground = Color.White
)

// ───────────────────────── Reproductor completo ─────────────────────────

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FullPlayer(
    vm: PlayerVM, t: Track?, onClose: () -> Unit, onNav: (Route) -> Unit,
    selectedTab: Int, onTab: (Int) -> Unit,
    sts: SharedTransitionScope, avs: AnimatedVisibilityScope
) {
    if (t == null) return
    // El reproductor usa superficies neutras y declara su propio color de contenido.
    // Sin ripple rectangular en todo el reproductor (botones, menús, hojas): el feedback es el encogido + pastilla suave de softClick.
    CompositionLocalProvider(LocalDark provides true, LocalContentColor provides Color.White, LocalRippleConfiguration provides null) {
        MaterialTheme(colorScheme = Palettes.darkScheme ?: PlayerScheme) { PlayerBody(vm, t, onClose, onNav, selectedTab, onTab, sts, avs) }
    }
}

/** Geometría de la hoja del reproductor en un instante de la entrada/salida. Pura (sin Compose) para poder medirla fotograma a fotograma. */
internal class SheetGeometry(
    val left: Float, val top: Float, val right: Float, val bottom: Float, val radius: Float,
    val translationY: Float, val scale: Float, val alpha: Float
)

/**
 * [style] 0 expandir desde el mini reproductor, 1 deslizar desde abajo, 2 fundido con zoom. [q] = progreso 0 (cerrado) a 1 (abierto).
 * [density] = px por dp. Los límites del mini son los medidos ([ml],[mt],[mr],[mb]); si aún no se midieron (r<=l) se usa un rectángulo aproximado.
 * Con q = 1 devuelve siempre pantalla completa, opaca, sin desplazamiento ni escala, sea cual sea el estilo.
 */
internal fun sheetGeometry(
    style: Int, q: Float, w: Float, h: Float,
    ml: Float, mt: Float, mr: Float, mb: Float, mradius: Float, density: Float
): SheetGeometry {
    val k = q.coerceIn(0f, 1f)
    return when (style) {
        1 -> SheetGeometry(0f, 0f, w, h, (1f - k) * 36f * density, (1f - k) * h, 1f, 1f)
        2 -> {
            val f = (k / 0.6f).coerceIn(0f, 1f)
            SheetGeometry(0f, 0f, w, h, (1f - k) * 28f * density, 0f, 0.92f + 0.08f * k, f * f * (3f - 2f * f))
        }
        else -> {
            val has = mr > ml && mb > mt
            val l0 = if (has) ml else 14f * density
            val r0 = if (has) mr else w - 14f * density
            val b0 = if (has) mb else h - 76f * density
            val t0 = if (has) mt else b0 - 68f * density
            val rad0 = if (has) mradius else 36f * density
            val fade = (k / 0.24f).coerceIn(0f, 1f)
            SheetGeometry(
                l0 * (1f - k), t0 * (1f - k), r0 + (w - r0) * k, b0 + (h - b0) * k, rad0 * (1f - k),
                0f, 1f, fade * fade * (3f - 2f * fade)
            )
        }
    }
}

/**
 * Decide si el gesto de arrastre cierra el reproductor. [dist] = px arrastrados hacia abajo; [vy] = velocidad vertical en px/s (positiva = hacia abajo).
 * Cierra si pasa la distancia mínima, o si fue un lanzamiento rápido ([minFlingVelocity]) tras un arrastre real (al menos 1/4 de [minDist]).
 * Un lanzamiento hacia arriba nunca cierra.
 */
internal fun shouldCloseSheet(dist: Float, vy: Float, minDist: Float, minFlingVelocity: Float): Boolean {
    if (dist > minDist) return true
    return dist > minDist * 0.25f && vy > minFlingVelocity
}

/** Dibuja este elemento en la capa de la transición compartida, con el orden z indicado (la portada voladora usa 0). */
@OptIn(ExperimentalSharedTransitionApi::class)
private fun overlayZ(sts: SharedTransitionScope, avs: AnimatedVisibilityScope, z: Float): Modifier =
    with(sts) {
        // Mantener la misma capa superpuesta durante ENTRADA y SALIDA evita que la portada o los gradientes
        // salten de capa al cerrar. La transición de SharedElement y la hoja recorren el mismo camino en reversa.
        Modifier.renderInSharedTransitionScopeOverlay(
            zIndexInOverlay = z,
            renderInOverlay = { isTransitionActive }
        )
    }

/**
 * Ventana de la hoja del reproductor: un rectángulo redondeado cuyos bordes van del rectángulo del mini reproductor (cerrado)
 * a la pantalla entera (abierto). Se recorta con esto en vez de escalar la hoja: escalar con ejes distintos aplastaba el
 * contenido y deformaba las esquinas (se veían elípticas).
 */
private class SheetWindow(val l: Float, val t: Float, val r: Float, val b: Float, val rad: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(l, t, r.coerceAtLeast(l), b.coerceAtLeast(t), CornerRadius(rad, rad)))
}

/**
 * El contenido del reproductor acompaña a la hoja como un solo conjunto.
 * Antes cada zona tenía un retraso distinto y se desplazaba 40 dp: la interfaz parecía
 * un rompecabezas que se armaba por piezas. Ahora todas comparten el mismo fundido
 * corto y un desplazamiento mínimo, sincronizados con el morph de la hoja y la portada.
 * [index] se conserva para no modificar todas las llamadas existentes.
 */
private fun Modifier.revealIn(reveal: State<Float>, index: Int): Modifier =
    graphicsLayer {
        val k = playerRevealProgress(reveal.value, if (AppSettings.playerStagger) index else 9)
        alpha = k
        translationY = (1f - k) * (if (AppSettings.playerStagger) 14.dp else 7.dp).toPx()
    }

/**
 * Progreso común, acotado y monotónico para todos los elementos del reproductor.
 * Con [index] > 0 cada elemento arranca un poco más tarde (escalonado). Índice 9 (por defecto) = sin retraso, igual que la curva original; 0 = pie (último en entrar).
 * El retraso máximo es el 24 % del recorrido y todos terminan exactamente en 1: al cerrar (progreso 1 a 0) el orden se invierte solo.
 */
internal fun playerRevealProgress(progress: Float, index: Int = 9): Float {
    val delay = ((9 - index.coerceIn(0, 9)) / 9f) * 0.24f
    val start = 0.10f + delay
    val x = ((progress.coerceIn(0f, 1f) - start) / (1f - start)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

@OptIn(ExperimentalSharedTransitionApi::class, UnstableApi::class)
@Composable
private fun PlayerBody(
    vm: PlayerVM, t: Track, onClose: () -> Unit, onNav: (Route) -> Unit,
    selectedTab: Int, onTab: (Int) -> Unit,
    sts: SharedTransitionScope, avs: AnimatedVisibilityScope
) {
    val ctx = LocalContext.current
    val a = LocalActions.current
    val windowConfig = androidx.compose.ui.platform.LocalConfiguration.current
    // El reproductor pasa a dos paneles cuando el espacio visible es apaisado y suficientemente ancho.
    val widePlayer = windowConfig.screenWidthDp >= 600 && windowConfig.screenWidthDp > windowConfig.screenHeightDp
    // Fondo neutral fijo; el color dominante del álbum no modifica las superficies.
    // Estado de portada aislado por huella completa de pista. Al cambiar canción se reemplaza el State,
    // y se limpia antes de cargar: no puede quedarse visible la carátula anterior mientras llega la nueva.
    val coverKey = Covers.cacheKey(t)
    val cover by key(coverKey) {
        produceState<CoverData?>(Covers.peekAny(t)) {
            val track = t
            value = Covers.peekAny(track)
            val loaded = Covers.get(ctx, track)
            if (Covers.cacheKey(track) == coverKey) value = loaded
        }
    }
    // Selector SAF: el URI conserva permiso de lectura tras cerrar la app y reiniciar el teléfono.
    var pendingVideoTrackId by remember { mutableLongStateOf(t.id) }
    val musicVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
            if (mime != null && !mime.startsWith("video/", ignoreCase = true)) {
                Toast.makeText(ctx, "Selecciona un archivo de vídeo", Toast.LENGTH_SHORT).show()
            } else {
                val persisted = try {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    true
                } catch (_: SecurityException) {
                    ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                } catch (_: Exception) { false }
                if (persisted) vm.attachMusicVideo(pendingVideoTrackId, uri)
                else Toast.makeText(ctx, "El proveedor no permitió guardar el acceso permanente al vídeo", Toast.LENGTH_LONG).show()
            }
        }
    }
    val chooseMusicVideo: (Long) -> Unit = { trackId ->
        pendingVideoTrackId = trackId
        musicVideoPicker.launch(arrayOf("video/*"))
    }
    val removeMusicVideo: (Long) -> Unit = { trackId -> vm.removeMusicVideo(trackId) }

    // El audio sigue en MediaController. Este ExoPlayer auxiliar renderiza solamente el vídeo y
    // tiene deshabilitada la pista de audio para no duplicar el sonido ni saltarse los DSP de RMusic.
    val silentVideoPlayer = remember(ctx.applicationContext) { buildSilentMusicVideoPlayer(ctx.applicationContext) }
    DisposableEffect(silentVideoPlayer) {
        onDispose { silentVideoPlayer.release() }
    }
    val attachedMusicVideo = vm.musicVideoUri(t.id)
    var automaticMotionVideo by remember(t.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(t.id, attachedMusicVideo, AppSettings.appleMotionArtworkEnabled) {
        automaticMotionVideo = null
        if (attachedMusicVideo.isNullOrBlank() && AppSettings.appleMotionArtworkEnabled) {
            val result = MotionArtworkResolver.resolve(ctx.applicationContext, t)
            if (vm.currentId == t.id && attachedMusicVideo.isNullOrBlank()) {
                automaticMotionVideo = result?.videoUrl
            }
        }
    }
    val activeMusicVideo = attachedMusicVideo?.takeIf { it.isNotBlank() } ?: automaticMotionVideo
    val isAutomaticMotionVideo = attachedMusicVideo.isNullOrBlank() && !activeMusicVideo.isNullOrBlank()
    var videoReady by remember(t.id, activeMusicVideo) { mutableStateOf(false) }
    var videoEnded by remember(t.id, activeMusicVideo) { mutableStateOf(false) }
    var videoFailed by remember(t.id, activeMusicVideo) { mutableStateOf(false) }
    DisposableEffect(silentVideoPlayer, t.id, activeMusicVideo, isAutomaticMotionVideo) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // STATE_READY solo indica que el timeline está preparado; no garantiza
                // que Android haya entregado un fotograma a la superficie de vídeo.
                if (playbackState == Player.STATE_ENDED) {
                    videoEnded = true
                    videoReady = false
                }
            }
            override fun onRenderedFirstFrame() {
                // Solo mostramos el vídeo cuando ya existe una imagen decodificada.
                videoReady = true
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                videoFailed = true
                videoReady = false
                if (isAutomaticMotionVideo) MotionArtworkResolver.invalidate(ctx.applicationContext, t)
                AppLog.e("Vídeo musical", "No se pudo renderizar el vídeo asociado a ${t.title}: ${error.errorCodeName}", error)
            }
        }
        silentVideoPlayer.addListener(listener)
        onDispose { silentVideoPlayer.removeListener(listener) }
    }
    LaunchedEffect(t.id, activeMusicVideo, isAutomaticMotionVideo) {
        videoReady = false
        videoEnded = false
        videoFailed = false
        if (activeMusicVideo.isNullOrBlank()) {
            silentVideoPlayer.playWhenReady = false
            silentVideoPlayer.repeatMode = Player.REPEAT_MODE_OFF
            silentVideoPlayer.stop()
            silentVideoPlayer.clearMediaItems()
            return@LaunchedEffect
        }
        try {
            silentVideoPlayer.playWhenReady = false
            silentVideoPlayer.volume = 0f
            silentVideoPlayer.repeatMode = if (isAutomaticMotionVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            val videoUri = Uri.parse(activeMusicVideo)
            val mediaItem = MediaItem.Builder().setUri(videoUri).apply {
                if (activeMusicVideo.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
                    setMimeType(MimeTypes.APPLICATION_M3U8)
                }
            }.build()
            silentVideoPlayer.setMediaItem(mediaItem)
            silentVideoPlayer.prepare()
            var waitMs = 0
            while (silentVideoPlayer.playbackState != Player.STATE_READY &&
                silentVideoPlayer.playbackState != Player.STATE_ENDED && !videoFailed && waitMs < 15_000) {
                delay(100)
                waitMs += 100
            }
            if (videoFailed || silentVideoPlayer.playbackState != Player.STATE_READY) {
                if (!videoFailed) {
                    videoFailed = true
                    if (isAutomaticMotionVideo) MotionArtworkResolver.invalidate(ctx.applicationContext, t)
                    AppLog.e("Vídeo musical", "El vídeo no llegó al estado READY para ${t.title}")
                }
                return@LaunchedEffect
            }

            // Se solicita un primer frame antes de revelar la superficie. Evita mostrar
            // el reproductor negro solo porque ExoPlayer ya preparó el timeline.
            // Canvas/Motion Artwork son bucles cortos: empiezan desde cero y se repiten,
            // mientras que un videoclip manual sí sigue la posición de la canción.
            silentVideoPlayer.seekTo(if (isAutomaticMotionVideo) 0L else vm.position())
            silentVideoPlayer.play()
            var firstFrameWaitMs = 0
            while (!videoReady && !videoFailed && !videoEnded && firstFrameWaitMs < 12_000) {
                delay(50)
                firstFrameWaitMs += 50
            }
            if (!videoReady || videoFailed || videoEnded) {
                silentVideoPlayer.pause()
                if (!videoEnded) {
                    videoFailed = true
                    if (isAutomaticMotionVideo) MotionArtworkResolver.invalidate(ctx.applicationContext, t)
                    AppLog.e("Vídeo musical", "No se recibió el primer fotograma de ${t.title} en 12 segundos")
                    if (!isAutomaticMotionVideo) {
                        Toast.makeText(ctx, "No se pudo mostrar este vídeo. Comprueba que el archivo tenga imagen y sea compatible.", Toast.LENGTH_LONG).show()
                    }
                }
                return@LaunchedEffect
            }

            // Re-alinea después del primer frame y respeta el estado de reproducción
            // real de la canción principal, que es la única salida de audio.
            if (!isAutomaticMotionVideo) silentVideoPlayer.seekTo(vm.position())
            if (vm.isPlaying) silentVideoPlayer.play() else silentVideoPlayer.pause()
            // Los vídeos manuales se alinean con la posición de la pista. Motion Artwork
            // es un clip corto en bucle y no debe saltar al minuto 1 de una lista de 8 segundos.
            while ((isAutomaticMotionVideo || silentVideoPlayer.playbackState != Player.STATE_ENDED) &&
                !videoFailed && vm.currentId == t.id) {
                delay(450)
                if (vm.currentId != t.id || (!isAutomaticMotionVideo && silentVideoPlayer.playbackState == Player.STATE_ENDED)) break
                if (!isAutomaticMotionVideo) {
                    val audioPosition = vm.position()
                    if (kotlin.math.abs(silentVideoPlayer.currentPosition - audioPosition) > 450L) {
                        silentVideoPlayer.seekTo(audioPosition)
                    }
                }
                if (vm.isPlaying && !silentVideoPlayer.isPlaying) silentVideoPlayer.play()
                else if (!vm.isPlaying && silentVideoPlayer.isPlaying) silentVideoPlayer.pause()
            }
        } catch (e: Exception) {
            videoFailed = true
            videoReady = false
            silentVideoPlayer.playWhenReady = false
            if (isAutomaticMotionVideo) MotionArtworkResolver.invalidate(ctx.applicationContext, t)
            AppLog.e("Vídeo musical", "Falló la preparación/renderizado del vídeo asociado a ${t.title}", e)
            if (!isAutomaticMotionVideo) Toast.makeText(ctx, "No se pudo abrir el vídeo musical", Toast.LENGTH_LONG).show()
        }
    }
    // hasMusicVideo mantiene la TextureView montada desde que empieza la carga.
    // Manual y automático usan el mismo renderizador de vídeo silencioso.
    val hasMusicVideo = shouldAttachMusicVideoSurface(activeMusicVideo, videoEnded, videoFailed)
    val showMusicVideo = shouldShowMusicVideo(activeMusicVideo, videoReady, videoEnded, videoFailed)

    // Portada estática: movimiento Ken Burns lento mientras suena. Cuando hay vídeo asociado,
    // la imagen deja de animarse y el movimiento real del vídeo toma el relevo.
    val artworkMotion = remember(t.id) { androidx.compose.animation.core.Animatable(0f) }
    val vinylRotation = remember(t.id) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(t.id, vm.isPlaying, AppSettings.motion, AppSettings.playerArtworkLayout, showMusicVideo) {
        if (AppSettings.playerArtworkLayout == 1 && vm.isPlaying && AppSettings.motion && !showMusicVideo) {
            while (true) {
                vinylRotation.animateTo(
                    vinylRotation.value + 360f,
                    tween(8_000, easing = androidx.compose.animation.core.LinearEasing)
                )
            }
        }
    }

    var exitVideoFullscreen by remember(t.id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf(false) }
    // Editor de posicion: mantener el bloque de controles y arrastrar. Con 0 todo queda como siempre.
    val controlsShiftAnim = remember { androidx.compose.animation.core.Animatable(AppSettings.playerControlsShift) }
    var stylePicker by remember { mutableStateOf(false) }
    var blocksEditor by remember { mutableStateOf(false) }
    var separateSheet by remember { mutableStateOf(false) }
    var exportSheet by remember { mutableStateOf(false) }
    val pickerContext = LocalContext.current
    val editingControlsState = remember { mutableStateOf(false) }
    val editingControls by editingControlsState
    // si el ajuste cambia desde fuera (restablecer), la animacion lo sigue
    LaunchedEffect(AppSettings.playerControlsShift) {
        if (!editingControls && controlsShiftAnim.value != AppSettings.playerControlsShift) {
            if (AppSettings.motion) controlsShiftAnim.animateTo(AppSettings.playerControlsShift, Motion.spatial()) else controlsShiftAnim.snapTo(AppSettings.playerControlsShift)
        }
    }
    var matchMix by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    // Letra inmersiva: a los 5 segundos sin tocar se esconden TODOS los botones y queda solo la letra.
    // Cualquier toque la devuelve.
    var lyricsQuiet by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(t.id, showLyrics, lyricsQuiet) {
        if (!showLyrics) lyricsQuiet = false                       // al salir de la letra vuelve todo
        else if (!lyricsQuiet) { delay(5000); lyricsQuiet = true }
    }
    // Un vídeo asociado usa el modo visual inmersivo tanto en vertical como en horizontal.
    // Al girar el dispositivo solo cambia el encuadre; el mismo reproductor de vídeo permanece activo.
    val videoFullscreen = showMusicVideo && !showLyrics && !exitVideoFullscreen
    // Hasta que se alterna la letra por primera vez, nada de lo de la portada tiene transición de entrada (la apertura queda limpia).
    var lyricsToggled by remember { mutableStateOf(false) }
    val toggleLyrics = { lyricsToggled = true; showLyrics = !showLyrics }
    BackHandler(enabled = showLyrics, onBack = toggleLyrics)
    var editor by rememberSaveable { mutableStateOf(false) }
    val st = LyricStyles.current
    // Deslizar la portada a los lados cambia de canción: la portada sigue al dedo, sale volando y la siguiente entra con un resorte.
    val coverDx = remember { androidx.compose.animation.core.Animatable(0f) }
    val coverScope = rememberCoroutineScope()
    // Apertura Y cierre con UN solo progreso: el de AnimatedVisibility (0→1 al abrir, 1→0 al cerrar), con el mismo morph temporal
    // que la portada compartida. La hoja, el contenido y la portada recorren el mismo trayecto en ambos sentidos; la forma nace del mini
    // reproductor redondeado, ocupa la pantalla y vuelve exactamente a su ancla al cerrar.
    val reveal = avs.transition.animateFloat(
        transitionSpec = { if (AppSettings.motion) Motion.playerMorph<Float>() else snap<Float>() },
        label = "hoja"
    ) { st -> if (st == EnterExitState.Visible) 1f else 0f }
    // Cerrar arrastrando: la hoja entera sigue al dedo hacia abajo (se encoge un poco y se redondea). Al soltar pasado el umbral se cierra
    // (la transición de salida continúa desde ahí); si no, vuelve a su sitio con un resorte. Solo cuenta el movimiento hacia abajo.
    val sheetDrag = remember { androidx.compose.animation.core.Animatable(0f) }
    val closeDrag = Modifier.pointerInput(Unit) {
        var total = 0f
        var fingerY = 0f
        val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
        detectVerticalDragGestures(
            onDragStart = { total = 0f; fingerY = 0f; tracker.resetTracking() },
            onDragEnd = {
                // Velocidad de lanzamiento (px/s hacia abajo, estimada por VelocityTracker): un gesto rápido cierra aunque sea corto.
                val vy = tracker.calculateVelocity().y
                if (shouldCloseSheet(total, vy, 110.dp.toPx(), 900.dp.toPx())) onClose()
                coverScope.launch { sheetDrag.animateTo(0f, if (AppSettings.motion) Motion.spatialSlow() else snap()) }
            },
            onDragCancel = { total = 0f; coverScope.launch { sheetDrag.animateTo(0f, Motion.spatial()) } },
            onVerticalDrag = { c, d ->
                // Posición acumulada propia (no c.position): el área táctil se desplaza junto con la hoja y su marco local subestimaría la velocidad.
                fingerY += d
                tracker.addPosition(c.uptimeMillis, androidx.compose.ui.geometry.Offset(0f, fingerY))
                if (d > 0f || sheetDrag.value > 0f) {
                    c.consume(); total += d
                    coverScope.launch(start = CoroutineStart.UNDISPATCHED) { sheetDrag.snapTo((sheetDrag.value + d).coerceAtLeast(0f)) }
                }
            }
        )
    }

    if (queue) QueueSheet(vm) { queue = false }
    if (separateSheet) SeparateCurrentSheet(t, { separateSheet = false }, vm)
    if (exportSheet && t != null) ExportVideoSheet(t, vm) { exportSheet = false }
    if (stylePicker) androidx.compose.ui.window.Dialog(
        onDismissRequest = { stylePicker = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        PlayerStylePicker(
            track = t, currentCode = AppSettings.playerArtworkLayout,
            onPick = { code -> AppSettings.setPlayerArtworkLayout(code); stylePicker = false },
            onDismiss = { stylePicker = false },
            onEditBlocks = { stylePicker = false; blocksEditor = true },
        )
    }
    if (blocksEditor) androidx.compose.ui.window.Dialog(
        onDismissRequest = { blocksEditor = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        PlayerBlocksEditor(
            layout = AppSettings.playerBlocks,
            onChange = { AppSettings.setPlayerBlocks(it) },
            onDone = { blocksEditor = false },
        )
    }
    if (matchMix) MatchMixSheet(vm) { matchMix = false }
    if (speed) SpeedSheet(vm) { speed = false }

    // Letra: local, o en línea si hay internet. Se carga al abrir la canción y se mantiene entre vistas.
    val online = AppSettings.lyricsOnline
    val order = AppSettings.lyricsOrder + "|" + AppSettings.lyricsDisabled
    var reload by remember { mutableIntStateOf(0) }
    val lyr by produceState<LyricsState>(LyricsState.Loading, t.id, online, order, reload) {
        value = LyricsState.Loading
        val r = withContext(Dispatchers.IO) { Lyrics.resolve(ctx, t, online, AppSettings.lyricsProviders()) }
        value = if (r == null) LyricsState.None else LyricsState.Ready(r)
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val d = sheetDrag.value
                if (d > 0f) {
                    translationY = d
                    val k = 1f - (d / size.height).coerceIn(0f, 0.3f) * 0.3f
                    scaleX = k; scaleY = k
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    clip = true
                    shape = SheetWindow(0f, 0f, size.width, size.height, (d * 0.25f).coerceAtMost(36.dp.toPx()))
                }
                val p = reveal.value
                if (p < 1f) {
                    val q = p.coerceIn(0f, 1f)
                    val w = size.width
                    val h = size.height
                    val g = sheetGeometry(
                        AppSettings.playerEntry, q, w, h,
                        MiniAnchor.l, MiniAnchor.t, MiniAnchor.r, MiniAnchor.b, MiniAnchor.radius,
                        density
                    )
                    translationY = g.translationY
                    scaleX = g.scale; scaleY = g.scale
                    alpha = g.alpha
                    clip = true
                    shape = SheetWindow(g.left, g.top, g.right, g.bottom, g.radius)
                }
            }
            .background(Brush.verticalGradient(listOf(you(Color(0xFF55555A)) { primaryContainer }, you(Color(0xFF3D3D42)) { surfaceContainerHigh }, you(Color(0xFF28282C)) { surface })))
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        // Fondo: en la vista de letra manda el estilo elegido; en la de portada, el difuminado de siempre.
        val bmp = cover?.bitmap
        // La capa inferior se genera fuera del hilo UI y se difumina a una resolución útil;
        // ya no se estira un thumbnail de 48 px, que era lo que producía el aspecto pixelado.
        val softBackdropImage by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, coverKey, bmp) {
            value = null
            val source = bmp
            if (source != null) {
                value = withContext(Dispatchers.Default) { softBackdrop(source) }
            }
        }
        // Fondo estático: se evita una animación infinita detrás de los controles.
        // Al abrir/cerrar la letra el fondo se funde (resorte) en vez de cambiar de golpe. En la primera composición no anima.
        Crossfade(showLyrics, Modifier.fillMaxSize(), animationSpec = if (AppSettings.motion) Motion.effects() else snap(), label = "fondoVista") { lyricsOn ->
            if (lyricsOn) {
                PreviewBackground(st, bmp)
            } else if (softBackdropImage != null) {
                Image(
                    softBackdropImage!!, null,
                    Modifier.fillMaxSize().graphicsLayer {
                        // El fondo sigue la portada actual sin dejar bordes al escalarla.
                        scaleX = 1.16f
                        scaleY = 1.16f
                    }.alpha(if (Palettes.darkScheme != null) 0.45f else 0.92f),
                    contentScale = ContentScale.Crop, filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                )
                // Velo oscuro muy gradual para legibilidad; no neutraliza ni cambia el color del álbum.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.04f),
                            0.42f to Color.Black.copy(alpha = 0.08f),
                            0.72f to Color.Black.copy(alpha = 0.28f),
                            1f to Color.Black.copy(alpha = 0.48f),
                        )
                    )
                )
            }
        }

        // Temas ambientales opcionales. Se dibujan detrás de la portada y los controles;
        // el modo Neutro sigue siendo el predeterminado para conservar el aspecto limpio de RMusic.
        if (!showLyrics && AppSettings.playerAtmosphere != 0) {
            PlayerAtmosphere(AppSettings.playerAtmosphere, Modifier.fillMaxSize())
        }

        // Portada a pantalla completa arriba, que se funde hacia el fondo (solo en la vista de portada).
        AnimatedVisibility(
            !widePlayer && !showLyrics,
            // Sin fundido de entrada: la portada llega ya visible (la transición compartida la anima desde el mini
            // reproductor). Un fundido encima era lo que dejaba la portada a medias y sin título al abrir.
            enter = if (AppSettings.motion && lyricsToggled) fadeIn(Motion.effects()) + scaleIn(Motion.spatial(), 0.94f) else EnterTransition.None,
            exit = if (AppSettings.motion) fadeOut(Motion.effects()) + scaleOut(Motion.spatial(), 0.96f) else ExitTransition.None
        ) {
            val b = if (AppSettings.showCovers) bmp else null
            val coverMorphModifier = if (AppSettings.motion && AppSettings.playerEntry == 0) with(sts) {
                Modifier.sharedElement(
                    rememberSharedContentState("cover"), avs,
                    boundsTransform = { _, _ -> Motion.playerMorph() },
                    clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(16.dp))
                )
            } else Modifier
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(PlayerLayoutTweaks.coverFraction(if (AppSettings.playerArtworkLayout == 3) 0.46f else 0.56f, controlsShiftAnim.value, windowConfig.screenHeightDp.toFloat())).graphicsLayer {
                    val dx = coverDx.value
                    translationX = dx * 0.9f
                    rotationZ = dx / 120f
                    alpha = 1f - (kotlin.math.abs(dx) / 1600f).coerceIn(0f, 0.6f)
                }
            ) {
                // El contenedor compartido siempre existe: la TextureView se conecta
                // inmediatamente y la portada la cubre hasta que llegue el primer frame real.
                Box(
                    coverMorphModifier.fillMaxSize().clip(RoundedCornerShape(0.dp)).then(
                        Modifier
                    )
                ) {
                    if (hasMusicVideo) {
                        MusicVideoSurface(
                            silentVideoPlayer,
                            Modifier.fillMaxSize(),
                            fullscreen = false, active = !videoFullscreen
                        )
                    }
                    val coverAlpha by animateFloatAsState(
                        targetValue = if (showMusicVideo) 0f else 1f,
                        animationSpec = if (AppSettings.motion) tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
                        label = "cubiertaMientrasCargaVideo"
                    )
                    if (coverAlpha > 0.005f) {
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = coverAlpha }) {
                            when (AppSettings.playerArtworkLayout) {
                                1 -> {
                                    // Tocadiscos: vinilo circular con surcos y etiqueta de álbum; gira lentamente mientras suena.
                                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        val discSize = minOf(maxWidth, maxHeight) * 0.90f
                                        Box(Modifier.size(discSize).graphicsLayer { rotationZ = vinylRotation.value }) {
                                            Canvas(Modifier.fillMaxSize()) {
                                                val radius = size.minDimension * 0.5f
                                                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                                                drawCircle(
                                                    brush = Brush.radialGradient(
                                                        listOf(Color(0xFF45464A), Color(0xFF18191C), Color(0xFF050506)),
                                                        center = center, radius = radius
                                                    ),
                                                    radius = radius, center = center
                                                )
                                                for (groove in 1..18) {
                                                    val r = radius * (0.54f + groove * 0.024f)
                                                    drawCircle(
                                                        color = Color.White.copy(alpha = if (groove % 3 == 0) 0.13f else 0.065f),
                                                        radius = r, center = center,
                                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8.dp.toPx())
                                                    )
                                                }
                                                drawCircle(Color.Black.copy(alpha = 0.55f), radius = radius * 0.52f, center = center)
                                            }
                                            if (b != null) {
                                                Image(
                                                    b, null,
                                                    Modifier.align(Alignment.Center).fillMaxSize(0.47f).clip(CircleShape),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Box(Modifier.align(Alignment.Center).fillMaxSize(0.47f).clip(CircleShape).background(you(Color(0xFF4B4B50)) { surfaceContainerHighest }), Alignment.Center) {
                                                    Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(0.42f), tint = Color.White.copy(0.82f))
                                                }
                                            }
                                            Box(Modifier.align(Alignment.Center).size(7.dp).clip(CircleShape).background(Color(0xFFD9D9D9)))
                                        }
                                    }
                                }
                                2 -> {
                                    // Vista simple: portada compacta centrada, sin Ken Burns ni marco grande.
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        if (b != null) {
                                            Image(
                                                b, null,
                                                Modifier.fillMaxWidth(0.72f).aspectRatio(1f).heightIn(max = 260.dp)
                                                    .shadow(14.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Box(Modifier.fillMaxWidth(0.72f).aspectRatio(1f).clip(RoundedCornerShape(24.dp)).background(you(Color(0xFF4B4B50)) { surfaceContainerHighest }), Alignment.Center) {
                                                Icon(Icons.Rounded.MusicNote, null, Modifier.size(88.dp), tint = Color.White.copy(0.35f))
                                            }
                                        }
                                    }
                                }
                                3 -> {
                                    // Portada principal estilo RMusic 1: sleeve cuadrada, centrada y limitada en tamaño.
                                    // Se contrae sutilmente al pausar y vuelve a escala completa al reproducir.
                                    val artScale by animateFloatAsState(
                                        if (vm.isPlaying) 1f else 0.88f,
                                        animationSpec = if (AppSettings.motion) tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
                                        label = "rmusicOneArtworkPauseScale"
                                    )
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        if (b != null) {
                                            Image(
                                                b, null,
                                                Modifier.statusBarsPadding().padding(start = 26.dp, end = 26.dp, top = 66.dp, bottom = 4.dp)
                                                    .aspectRatio(1f)
                                                    .graphicsLayer { scaleX = artScale; scaleY = artScale }
                                                    .clip(RoundedCornerShape(28.dp)),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Box(
                                                Modifier.fillMaxSize()
                                                    .graphicsLayer { scaleX = artScale; scaleY = artScale }
                                                    .background(you(Color(0xFF343438)) { surfaceContainerHigh }),
                                                Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.MusicNote, null, Modifier.size(88.dp), tint = Color.White.copy(0.38f))
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    if (b != null) {
                                        Image(
                                            b, null, Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                            alignment = Alignment.TopCenter
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize().background(you(Color(0xFF4B4B50)) { surfaceContainerHighest }), Alignment.Center) {
                                            Icon(Icons.Rounded.MusicNote, null, Modifier.size(120.dp), tint = Color.White.copy(0.35f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Sombra superior para que se lea la barra de estado.
                Box(
                    Modifier.then(overlayZ(sts, avs, 0.5f)).revealIn(reveal, 9).fillMaxWidth().height(110.dp).align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(0.45f), Color.Transparent)))
                )
            }
        }


        // Mientras la portada vuela (transición compartida) Compose la dibuja en una capa superpuesta ENCIMA de toda la hoja
        // y tapaba el asa, el título y los botones hasta que acababa la animación. Con zIndexInOverlay = 1 el contenido
        // se dibuja por encima de la portada desde el primer fotograma (el diseño y los toques no cambian).
        AnimatedContent(
            targetState = videoFullscreen,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (AppSettings.motion) {
                    (fadeIn(tween(420)) + scaleIn(tween(420), initialScale = 0.985f)) togetherWith
                        (fadeOut(tween(300)) + scaleOut(tween(300), targetScale = 1.01f))
                } else EnterTransition.None togetherWith ExitTransition.None
            },
            label = "modoVideoPantallaCompleta"
        ) { fullscreenVideo ->
          if (fullscreenVideo) {
            MusicVideoFullscreen(
                player = silentVideoPlayer,
                vm = vm,
                track = t,
                onExitFullscreen = { exitVideoFullscreen = true },
                active = videoFullscreen,
                menu = menu,
                onMenu = { menu = it },
                onNav = onNav,
                onClose = onClose,
                onSpeed = { speed = true },
                onPickVideo = chooseMusicVideo,
                videoAttached = !attachedMusicVideo.isNullOrBlank(),
                onRemoveVideo = removeMusicVideo,
                onToggleLyrics = { toggleLyrics() },
                onMatchMix = { matchMix = true }, onSeparate = { separateSheet = true }, onExportar = { exportSheet = true },
                onOpenQueue = { queue = true },
            )
          } else if (widePlayer) {
            // Layout adaptativo medido con el espacio REAL de la ventana. La navegación queda fuera del reproductor abierto:
            // portada a la izquierda, letras al centro y controles a la derecha.
            BoxWithConstraints(
                Modifier.then(overlayZ(sts, avs, 1f)).fillMaxSize().systemBarsPadding()
            ) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val threePanels = availableWidth >= 900.dp
                val shortLandscape = availableHeight < 360.dp
                val panelGap = if (threePanels && !shortLandscape) 14.dp else 8.dp
                val automaticScale = when {
                    shortLandscape -> 0.90f
                    availableWidth < 680.dp -> 0.94f
                    availableWidth < 900.dp -> 0.97f
                    else -> 1.0f
                }
                val uiScale = if (AppSettings.playerScaleMode == 1) AppSettings.playerUiScale else automaticScale
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density * uiScale,
                        fontScale = baseDensity.fontScale * uiScale
                    )
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = if (shortLandscape) 4.dp else 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(panelGap),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // En pantallas grandes: tres paneles con proporciones equilibradas.
                        // En teléfonos apaisados se da más ancho al panel de controles para conservar botones cómodos.
                        val coverWeight = if (threePanels) 0.92f else 0.72f
                        val lyricsWeight = if (threePanels) 1.08f else 0.86f
                        val controlsWeight = if (threePanels) 1.20f else 1.65f

                        WidePlayerCoverPanel(
                            t = t,
                            sts = sts,
                            avs = avs,
                            videoPlayer = silentVideoPlayer,
                            hasVideo = hasMusicVideo,
                            showVideo = showMusicVideo,
                            videoSurfaceActive = !videoFullscreen,
                            isPlaying = vm.isPlaying,
                            artworkMotion = artworkMotion,
                            vinylRotation = vinylRotation,
                            modifier = Modifier.weight(coverWeight).fillMaxHeight(),
                            closeDrag = closeDrag
                        )
                        WidePlayerLyricsPanel(
                            vm = vm,
                            t = t,
                            state = lyr,
                            showLyrics = showLyrics,
                            onToggleLyrics = toggleLyrics,
                            onPersonalize = { editor = true },
                            onRetry = { reload++ },
                            modifier = Modifier.weight(lyricsWeight).fillMaxHeight()
                        )
                        WidePlayerControlsPanel(
                            vm = vm,
                            t = t,
                            menu = menu,
                            onMenu = { menu = it },
                            onNav = onNav,
                            onClose = onClose,
                            onSpeed = { speed = true },
                            showLyrics = showLyrics,
                            onToggleLyrics = toggleLyrics,
                            onMatchMix = { matchMix = true }, onSeparate = { separateSheet = true }, onExportar = { exportSheet = true },
                            onQueue = { queue = true },
                            videoAttached = !attachedMusicVideo.isNullOrBlank(),
                            onPickVideo = chooseMusicVideo,
                            onRemoveVideo = removeMusicVideo,
                            modifier = Modifier.weight(controlsWeight).fillMaxHeight()
                        )
                    }
                }
            }
        } else {
            Column(Modifier.then(overlayZ(sts, avs, 1f)).fillMaxSize().systemBarsPadding()) {
                // ── Barra superior: cerrar, de dónde suena y cola ──
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 14.dp).revealIn(reveal, 9).then(closeDrag),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(40.dp).softClick(CircleShape) { onClose() }.background(Color.White.copy(0.12f), CircleShape), Alignment.Center) {
                        Icon(Icons.Rounded.KeyboardArrowDown, "Cerrar reproductor", Modifier.size(26.dp), tint = Color.White)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("REPRODUCIENDO DE", fontSize = 10.sp, letterSpacing = 1.4.sp, color = Color.White.copy(0.65f))
                        Text(t.album, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.size(40.dp).softClick(CircleShape) { queue = true }.background(Color.White.copy(0.12f), CircleShape), Alignment.Center) {
                        Icon(Icons.Rounded.QueueMusic, "Ver la cola", Modifier.size(22.dp), tint = Color.White)
                    }
                }
                AnimatedVisibility(
                    !showLyrics,
                    enter = if (AppSettings.motion && lyricsToggled) fadeIn(Motion.effects()) + expandVertically(sizeSpec()) else EnterTransition.None,
                    exit = if (AppSettings.motion) fadeOut(Motion.effects()) + shrinkVertically(sizeSpec()) else ExitTransition.None
                ) {
                    Text(
                        "Reproduciendo desde ${t.albumName}", Modifier.fillMaxWidth().revealIn(reveal, 8), textAlign = TextAlign.Center,
                        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(0.9f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }

                // ── Zona central: hueco de portada o letra ──
                Box(
                    Modifier.weight(1f).fillMaxWidth().revealIn(reveal, 7).then(
                        if (showLyrics) Modifier else Modifier.holdToOpenPicker(
                            enabled = AppSettings.playerHoldPicker && !widePlayer && !videoFullscreen && !queue && !matchMix && !speed && !stylePicker && !editingControls
                        ) {
                            if (AppSettings.motion) pickerContext.playHoldRamp()
                            stylePicker = true
                        }.then(closeDrag).pointerInput(Unit) {
                            val skip = 90.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    val o = coverDx.value
                                    val w = size.width.toFloat()
                                    coverScope.launch {
                                        if (o > skip || o < -skip) {
                                            val dir = if (o > 0) 1f else -1f
                                            // Sale volando hacia su lado, cambia la canción y la nueva entra desde el lado contrario.
                                            coverDx.animateTo(dir * w, tween(110, easing = androidx.compose.animation.core.FastOutLinearInEasing))
                                            if (dir > 0) vm.previous() else vm.next()
                                            coverDx.snapTo(-dir * w * 0.55f)
                                            coverDx.animateTo(0f, Motion.spatial())
                                        } else coverDx.animateTo(0f, Motion.press())
                                    }
                                },
                                onDragCancel = { coverScope.launch { coverDx.animateTo(0f, Motion.spatial()) } },
                                onHorizontalDrag = { c, d -> c.consume(); coverScope.launch(start = CoroutineStart.UNDISPATCHED) { coverDx.snapTo((coverDx.value + d).coerceIn(-size.width * 0.8f, size.width * 0.8f)) } }
                            )
                        }
                    )
                ) {
                  AnimatedContent(
                    showLyrics, Modifier.fillMaxSize(),
                    transitionSpec = {
                        if (AppSettings.motion) (fadeIn(Motion.effects()) + slideInVertically(Motion.spatial()) { it / 14 } + scaleIn(Motion.spatial(), 0.97f)) togetherWith (fadeOut(Motion.effects()) + scaleOut(Motion.effects(), 0.98f))
                        else EnterTransition.None togetherWith ExitTransition.None
                    },
                    label = "vistaLetra"
                  ) { lyricsView ->
                    if (lyricsView && !widePlayer) {
                        // A los 5 segundos sin tocar, la letra se queda con la pantalla: la barra de fuente y acciones
                        // se esconde y el texto gana ese espacio. Cualquier toque la devuelve.
                        var traducir by remember(t.id) { mutableStateOf(false) }
                        Column(
                            Modifier.fillMaxSize().pointerInput(t.id) {
                                awaitPointerEventScope {
                                    while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); lyricsQuiet = false }
                                }
                            }
                        ) {
                            // Cabecera compacta con miniatura + título + acciones (se va a los 5 s).
                            androidx.compose.animation.AnimatedVisibility(
                                !lyricsQuiet,
                                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)),
                                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220))
                            ) {
                            TrackHeader(vm, t, compact = true, menu = menu, onMenu = { menu = it }, onNav = onNav, onClose = onClose, onSpeed = { speed = true }, onPickVideo = chooseMusicVideo, videoAttached = !attachedMusicVideo.isNullOrBlank(), onRemoveVideo = removeMusicVideo, onMatchMix = { matchMix = true }, onSeparate = { separateSheet = true }, onExportar = { exportSheet = true }, onLyrics = toggleLyrics, onQueue = { queue = true })
                            }
                            // Barra de la letra: fuente a la izquierda y "Personalizar" a la derecha.
                            androidx.compose.animation.AnimatedVisibility(
                                !lyricsQuiet,
                                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)),
                                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220))
                            ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    (lyr as? LyricsState.Ready)?.r?.source?.let { if (it == "Archivo local") "Archivo local" else it } ?: "Letra",
                                    fontSize = 13.sp, color = Color.White.copy(0.6f), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                IconButton({ traducir = true }, Modifier.size(40.dp)) {
                                    Icon(
                                        Icons.Rounded.Translate, "Traducir la letra", Modifier.size(21.dp),
                                        tint = if (LyricsTranslate.showingFor == t.id) Color.White else Color.White.copy(0.78f)
                                    )
                                }
                                Spacer(Modifier.width(4.dp))
                                Row(
                                    Modifier.clip(RoundedCornerShape(28.dp)).background(Color.White.copy(0.2f)).softClick(RoundedCornerShape(28.dp), haptic = true) { editor = true }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Palette, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Personalizar", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            }
                            val trad = if (LyricsTranslate.showingFor == t.id) LyricsTranslate.cached(t.id) else null
                            androidx.compose.runtime.CompositionLocalProvider(LocalLyricsTranslation provides trad) {
                                LyricsView(vm, t, lyr, Modifier.weight(1f).fillMaxWidth().heightIn(min = 70.dp), onRetry = { reload++ })
                            }
                            if (traducir) LyricsTranslateSheet(t.id, (lyr as? LyricsState.Ready)?.r?.lines ?: emptyList()) { traducir = false }
                        }
                    } else {
                        Spacer(Modifier.fillMaxSize())
                    }
                  }
                }

                // ── Título, artista, favorito y menú (vista de portada): se pliega y despliega con resorte ──
                AnimatedVisibility(
                    !showLyrics,
                    Modifier.revealIn(reveal, 6),
                    enter = if (AppSettings.motion && lyricsToggled) fadeIn(Motion.effects()) + expandVertically(sizeSpec()) else EnterTransition.None,
                    exit = if (AppSettings.motion) fadeOut(Motion.effects()) + shrinkVertically(sizeSpec()) else ExitTransition.None
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        TrackHeader(vm, t, compact = false, menu = menu, onMenu = { menu = it }, onNav = onNav, onClose = onClose, onSpeed = { speed = true }, onPickVideo = chooseMusicVideo, videoAttached = !attachedMusicVideo.isNullOrBlank(), onRemoveVideo = removeMusicVideo, onMatchMix = { matchMix = true }, onSeparate = { separateSheet = true }, onExportar = { exportSheet = true }, onLyrics = toggleLyrics, onQueue = { queue = true })
                    }
                }

                // Con la letra inmersiva todo el mando se va y queda solo la letra.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !(showLyrics && lyricsQuiet),
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220))
                ) {
                // Bloque de controles movible: mantener presionado, vibra y se arrastra arriba o abajo. Con shift 0 no cambia nada.
                // ── Fila de botones: letra, ecualizador, cola y quitar voz ──
                // Va pegada a play/pausa (dentro del bloque de mandos), que es donde se busca con el pulgar.
                // Antes caía al final de la pantalla: en pantallas cortas se salía de abajo y quedaba fuera de sitio.
                val filaBotones: @Composable () -> Unit = {
                    PlayerToolbar(
                        AppSettings.playerBlocks.visibleButtons, showLyrics, Modifier.revealIn(reveal, 1),
                        onLyrics = toggleLyrics, onQueue = { queue = true }, onNav = onNav
                    )
                }
                Column(
                    Modifier.movableControls(controlsShiftAnim, editingControlsState) { AppSettings.setPlayerControlsShift(it) }
                ) {
                    AppSettings.playerBlocks.visibleBlocks.forEach { block ->
                        key(block) {
                            when (block) {
                                PlayerBlock.Seek -> Box(Modifier.revealIn(reveal, 4)) { Seek(vm, t) }
                                PlayerBlock.Specs -> Box(Modifier.revealIn(reveal, 3)) { AudioSpecsRow(vm, t) }
                                PlayerBlock.Controls -> Box(Modifier.revealIn(reveal, 3)) { Controls(vm) }
                                PlayerBlock.Volume -> Box(Modifier.revealIn(reveal, 2)) { VolumeRow() }
                                else -> Unit
                            }
                        }
                    }
                    filaBotones()
                }

                }
            }
          }
        }
        AnimatedVisibility(editor, enter = if (AppSettings.motion) fadeIn(Motion.effects()) + slideInVertically(Motion.spatial()) { it / 8 } else EnterTransition.None, exit = if (AppSettings.motion) fadeOut(Motion.effects()) else ExitTransition.None) {
            LyricsEditor(vm, t, (lyr as? LyricsState.Ready)?.r?.lines, bmp, onClose = { editor = false })
        }
    }
}

/** Recupera la Activity aunque el contexto de Compose esté envuelto por Material/ContextThemeWrapper. */
private fun Context.findActivityWindow(): Window? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current.window
        val next = current.baseContext
        if (next === current) break
        current = next
    }
    return (current as? Activity)?.window
}

/** Vídeo musical inmersivo. Los controles aparecen al tocar y se ocultan tras 5 s de inactividad. */
@Composable
private fun MusicVideoFullscreen(
    player: ExoPlayer,
    vm: PlayerVM,
    track: Track,
    onExitFullscreen: () -> Unit,
    active: Boolean,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    onNav: (Route) -> Unit,
    onClose: () -> Unit,
    onSpeed: () -> Unit,
    onPickVideo: (Long) -> Unit,
    videoAttached: Boolean,
    onRemoveVideo: (Long) -> Unit,
    onToggleLyrics: () -> Unit,
    onMatchMix: () -> Unit,
    onSeparate: () -> Unit,
    onExportar: () -> Unit = {},
    onOpenQueue: () -> Unit,
) {
    val view = LocalView.current
    val window = remember(view) { view.context.findActivityWindow() }
    DisposableEffect(window, view) {
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            val oldBehavior = controller.systemBarsBehavior
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            // Se conserva la barra de estado (hora y batería) como en el reproductor visual de referencia.
            controller.hide(WindowInsetsCompat.Type.navigationBars())
            onDispose {
                controller.show(WindowInsetsCompat.Type.navigationBars())
                controller.systemBarsBehavior = oldBehavior
            }
        } else {
            onDispose { }
        }
    }
    BackHandler(enabled = true, onBack = onExitFullscreen)

    var controlsVisible by remember(track.id) { mutableStateOf(true) }
    var interactionTick by remember(track.id) { mutableIntStateOf(0) }
    LaunchedEffect(track.id, interactionTick, controlsVisible) {
        if (controlsVisible) {
            delay(5_000)
            controlsVisible = false
        }
    }

    val controlEnter = if (AppSettings.motion) {
        fadeIn(tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
            slideInVertically(tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 14 }
    } else EnterTransition.None
    val controlExit = if (AppSettings.motion) {
        fadeOut(tween(240, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
            slideOutVertically(tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 18 }
    } else ExitTransition.None

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        MusicVideoSurface(
            player,
            Modifier.fillMaxSize().pointerInput(track.id) {
                detectTapGestures {
                    controlsVisible = true
                    interactionTick++
                }
            },
            fullscreen = true,
            active = active
        )
        // Dos gradientes suaves en vez de una capa gris sólida: el vídeo se mantiene visible y el texto legible.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(0.24f),
                    0.24f to Color.Transparent,
                    0.62f to Color.Transparent,
                    1f to Color.Black.copy(0.58f)
                )
            )
        )

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = controlEnter,
            exit = controlExit
        ) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(0.42f), Color.Transparent)))) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(start = 6.dp, end = 8.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onExitFullscreen) {
                        Icon(Icons.Rounded.KeyboardArrowDown, "Volver al reproductor", tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TrackHeader(
                            vm, track, compact = false, wide = true,
                            menu = menu, onMenu = onMenu, onNav = onNav, onClose = onClose, onSpeed = onSpeed,
                            onPickVideo = onPickVideo, videoAttached = videoAttached, onRemoveVideo = onRemoveVideo,
                            onMatchMix = onMatchMix, onSeparate = onSeparate, onExportar = onExportar, onLyrics = onToggleLyrics, onQueue = onOpenQueue
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(),
            enter = controlEnter,
            exit = controlExit
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.54f), Color.Black.copy(0.74f))))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Seek(vm, track, compact = true)
                Controls(vm, compact = true)
                VolumeRow(compact = true)
                PlayerToolbar(AppSettings.playerBlocks.visibleButtons, false, onLyrics = onToggleLyrics, onQueue = onOpenQueue, onNav = onNav)
            }
        }

        AnimatedVisibility(
            visible = !controlsVisible,
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding(),
            enter = fadeIn(tween(360, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                slideInVertically(tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 8 },
            exit = fadeOut(tween(180)),
        ) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.36f), Color.Black.copy(0.62f))))
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = Color.White.copy(0.76f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val favorite = track.id in vm.favs
                IconButton(onClick = { vm.toggleFav(track.id); interactionTick++ }) {
                    Icon(if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorito", tint = Color.White, modifier = Modifier.size(25.dp))
                }
            }
        }
    }
}

// Panel visual izquierdo: la portada ocupa el lugar que antes desperdiciaba la navegación lateral.
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun WidePlayerCoverPanel(
    t: Track, sts: SharedTransitionScope, avs: AnimatedVisibilityScope,
    videoPlayer: ExoPlayer, hasVideo: Boolean, showVideo: Boolean, videoSurfaceActive: Boolean, isPlaying: Boolean,
    artworkMotion: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    vinylRotation: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    modifier: Modifier = Modifier, closeDrag: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)
    val coverMorphModifier = if (AppSettings.motion && AppSettings.playerEntry == 0) with(sts) {
        Modifier.sharedElement(
            rememberSharedContentState("cover"), avs,
            boundsTransform = { _, _ -> Motion.playerMorph() },
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(16.dp))
        )
    } else Modifier
    Box(modifier.clip(shape).background(Color.Black.copy(0.16f)).premiumOutline(shape, emphasized = true)) {
        if (hasVideo) {
            // Mantiene la salida de vídeo conectada mientras ExoPlayer prepara y decodifica.
            MusicVideoSurface(
                videoPlayer,
                if (AppSettings.playerArtworkLayout == 3) Modifier.align(Alignment.Center).fillMaxWidth(0.88f).aspectRatio(1f)
                else Modifier.fillMaxSize(),
                fullscreen = false, active = videoSurfaceActive
            )
        }
        val coverAlpha by animateFloatAsState(
            targetValue = if (showVideo) 0f else 1f,
            animationSpec = if (AppSettings.motion) tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
            label = "wideCoverUntilFirstFrame"
        )
        if (coverAlpha > 0.005f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = coverAlpha }) {
                when (AppSettings.playerArtworkLayout) {
                    1 -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val discSize = minOf(maxWidth, maxHeight) * 0.90f
                        Box(Modifier.size(discSize).graphicsLayer { rotationZ = vinylRotation.value }) {
                            Canvas(Modifier.fillMaxSize()) {
                                val radius = size.minDimension * 0.5f
                                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                                drawCircle(
                                    Brush.radialGradient(listOf(Color(0xFF45464A), Color(0xFF18191C), Color(0xFF050506)), center, radius),
                                    radius, center
                                )
                                for (groove in 1..18) {
                                    drawCircle(
                                        Color.White.copy(alpha = if (groove % 3 == 0) 0.13f else 0.065f),
                                        radius * (0.54f + groove * 0.024f), center,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.8.dp.toPx())
                                    )
                                }
                            }
                            Cover(
                                t, coverMorphModifier.align(Alignment.Center).fillMaxSize(0.47f).clip(CircleShape),
                                CircleShape, large = true
                            )
                            Box(Modifier.align(Alignment.Center).size(7.dp).clip(CircleShape).background(Color(0xFFD9D9D9)))
                        }
                    }
                    2 -> Cover(
                        t,
                        coverMorphModifier.align(Alignment.Center).fillMaxWidth(0.72f).aspectRatio(1f)
                            .heightIn(max = 260.dp).clip(RoundedCornerShape(24.dp)),
                        RoundedCornerShape(24.dp), large = true
                    )
                    3 -> {
                        val artScale by animateFloatAsState(
                            if (isPlaying) 1f else 0.88f,
                            animationSpec = if (AppSettings.motion) tween(420, easing = androidx.compose.animation.core.FastOutSlowInEasing) else snap(),
                            label = "rmusicOneWideArtworkPauseScale"
                        )
                        Cover(
                            t,
                            coverMorphModifier.align(Alignment.Center).fillMaxWidth(0.88f).widthIn(max = 520.dp).aspectRatio(1f)
                                .graphicsLayer { scaleX = artScale; scaleY = artScale }.clip(RoundedCornerShape(14.dp)),
                            RoundedCornerShape(14.dp), large = true
                        )
                    }
                    else -> Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val p = artworkMotion.value
                            val wave = kotlin.math.sin(p * kotlin.math.PI.toFloat() * 2f)
                            scaleX = 1.025f + 0.035f * p
                            scaleY = 1.025f + 0.035f * p
                            translationX = wave * size.width * 0.009f
                            translationY = (p - 0.5f) * size.height * 0.008f
                        }
                    ) {
                        Cover(t, coverMorphModifier.fillMaxSize(), shape, large = true)
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(104.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(0.58f), Color.Transparent)))
        )
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().height(54.dp).then(closeDrag)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(width = 34.dp, height = 4.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(0.78f)))
            Spacer(Modifier.width(12.dp))
            Text("EN REPRODUCCIÓN", fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp, color = Color.White.copy(0.86f), maxLines = 1)
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.78f))))
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Text(t.albumName.ifBlank { "Biblioteca local" }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("RMUSIC", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, color = Color.White.copy(0.65f))
        }
    }
}

// Panel central. La letra permanece oculta hasta que el usuario pulsa "Mostrar".
@Composable
private fun WidePlayerLyricsPanel(
    vm: PlayerVM, t: Track, state: LyricsState, showLyrics: Boolean,
    onToggleLyrics: () -> Unit, onPersonalize: () -> Unit, onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)
    var traducir by remember(t.id) { mutableStateOf(false) }
    Column(
        modifier.clip(shape).background(Color.Black.copy(alpha = 0.19f)).premiumOutline(shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("LETRAS", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = Color.White.copy(0.88f), maxLines = 1)
                Text(
                    (state as? LyricsState.Ready)?.r?.source?.let { if (it == "Archivo local") "Archivo local" else it } ?: "Letras sincronizadas",
                    fontSize = 11.sp, color = Color.White.copy(0.58f), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (showLyrics) {
                IconButton({ traducir = true }, modifier = Modifier.size(42.dp)) {
                    Icon(
                        Icons.Rounded.Translate, "Traducir la letra", tint = Color.White.copy(0.9f),
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = onPersonalize, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Rounded.Palette, "Personalizar letras", tint = Color.White.copy(0.9f))
                }
            } else {
                TextButton(onClick = onToggleLyrics, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("Mostrar", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (showLyrics) {
            val trad = if (LyricsTranslate.showingFor == t.id) LyricsTranslate.cached(t.id) else null
            androidx.compose.runtime.CompositionLocalProvider(LocalLyricsTranslation provides trad) {
                LyricsView(vm, t, state, Modifier.weight(1f).fillMaxWidth().heightIn(min = 80.dp), onRetry = onRetry, wide = true)
            }
            if (traducir) LyricsTranslateSheet(t.id, (state as? LyricsState.Ready)?.r?.lines ?: emptyList()) { traducir = false }
        } else {
            // En estado cerrado no se muestra ninguna línea sincronizada ni fragmento de letra.
            // El contenido solo aparece después de tocar el botón "Mostrar" de la cabecera.
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Visibility, contentDescription = null, tint = Color.White.copy(alpha = 0.42f), modifier = Modifier.size(30.dp))
                    Text("Vista de letras oculta", color = Color.White.copy(alpha = 0.66f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("Pulsa Mostrar para ver la letra", color = Color.White.copy(alpha = 0.42f), fontSize = 11.sp)
                }
            }
        }
        if (showLyrics) {
            TextButton(onClick = onToggleLyrics, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text("Ocultar letras", color = Color.White.copy(0.62f), fontSize = 11.sp)
            }
        }
    }
}

// Consola derecha: reutiliza exactamente las acciones del reproductor actual.
@Composable
private fun WidePlayerControlsPanel(
    vm: PlayerVM, t: Track, menu: Boolean, onMenu: (Boolean) -> Unit,
    onNav: (Route) -> Unit, onClose: () -> Unit, onSpeed: () -> Unit,
    showLyrics: Boolean, onToggleLyrics: () -> Unit,
    onMatchMix: () -> Unit, onSeparate: () -> Unit, onExportar: () -> Unit = {}, onQueue: () -> Unit,
    videoAttached: Boolean, onPickVideo: (Long) -> Unit, onRemoveVideo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier.clip(shape).background(Color.Black.copy(alpha = 0.22f)).premiumOutline(shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        TrackHeader(vm, t, compact = false, wide = true, menu = menu, onMenu = onMenu, onNav = onNav, onClose = onClose, onSpeed = onSpeed, onPickVideo = onPickVideo, videoAttached = videoAttached, onRemoveVideo = onRemoveVideo, onMatchMix = onMatchMix, onSeparate = onSeparate, onExportar = onExportar, onLyrics = onToggleLyrics, onQueue = onQueue)
        Spacer(Modifier.height(4.dp))
        Seek(vm, t, compact = true)
        Controls(vm, compact = true)
        VolumeRow(compact = true)
        PlayerToolbar(AppSettings.playerBlocks.visibleButtons, showLyrics, onLyrics = onToggleLyrics, onQueue = onQueue, onNav = onNav)
    }
}

// ───────────────────────── Piezas del reproductor ─────────────────────────

private sealed interface LyricsState {
    data object Loading : LyricsState
    data object None : LyricsState
    data class Ready(val r: LyricsResult) : LyricsState
}

internal class MenuEntry(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** Opciones del menú ⋯ del reproductor. */
internal fun playerMenuEntries(
    vm: PlayerVM, t: Track, a: Actions, close: () -> Unit, onNav: (Route) -> Unit, onClosePlayer: () -> Unit, onSpeed: () -> Unit,
    videoAttached: Boolean, onPickVideo: () -> Unit, onRemoveVideo: () -> Unit,
    onMatchMix: () -> Unit = {},
    onSeparate: () -> Unit = {},
    onExportar: () -> Unit = {},
    onLyrics: () -> Unit = {},
    onQueue: () -> Unit = {},
    onBestPart: () -> Unit = {},
): List<MenuEntry> = buildList {
    add(MenuEntry(Icons.Rounded.FormatQuote, "Letra") { close(); onLyrics() })
    add(MenuEntry(Icons.Rounded.QueueMusic, "Cola de reproducción") { close(); onQueue() })
    add(MenuEntry(Icons.Rounded.Tune, "Ecualizador y efectos") { close(); onNav(Route.Audio) })
    add(MenuEntry(Icons.Rounded.MusicNote, "Ir al coro (Best Part)") { close(); onBestPart() })
    if (vm.hasStems(t.id)) {
        val modo = Stems.mode
        add(MenuEntry(Icons.Rounded.MicOff, if (modo == Stems.NO_VOCALS) "Restaurar voz" else "Quitar voz") {
            close(); vm.setStemMode(if (modo == Stems.NO_VOCALS) Stems.BOTH else Stems.NO_VOCALS)
        })
        add(MenuEntry(Icons.Rounded.MusicOff, if (modo == Stems.NO_INSTRUMENTAL) "Restaurar instrumental" else "Quitar instrumental") {
            close(); vm.setStemMode(if (modo == Stems.NO_INSTRUMENTAL) Stems.BOTH else Stems.NO_INSTRUMENTAL)
        })
    }
    add(MenuEntry(Icons.Rounded.GraphicEq, "MatchMix Studio") { close(); onMatchMix() })
    add(MenuEntry(Icons.Rounded.Shuffle, if (vm.shuffle) "Desactivar aleatorio" else "Activar aleatorio") { close(); vm.toggleShuffle() })
    add(MenuEntry(if (vm.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
        when (vm.repeat) { Player.REPEAT_MODE_OFF -> "Activar repetición"; Player.REPEAT_MODE_ONE -> "Repetir lista"; else -> "Desactivar repetición" }) { close(); vm.cycleRepeat() })
    add(MenuEntry(Icons.Rounded.VideoLibrary, if (videoAttached) "Cambiar vídeo musical" else "Añadir vídeo musical") { close(); onPickVideo() })
    if (videoAttached) add(MenuEntry(Icons.Rounded.VideocamOff, "Quitar vídeo musical") { close(); onRemoveVideo() })
    addAll(listOf(
    MenuEntry(Icons.Rounded.Timer, "Temporizador") { close(); onNav(Route.Timer) },
    MenuEntry(Icons.Rounded.Cast, "Transmitir la música a otros equipos") { close(); onNav(Route.SettingsSection("red")) },
    MenuEntry(Icons.Rounded.BookmarkAdd, "Guardar marcador aquí") { close(); vm.addCurrentBookmark() },
    MenuEntry(Icons.Rounded.Bookmarks, "Ver marcadores de escucha") { close(); onClosePlayer(); onNav(Route.Bookmarks) },
    MenuEntry(Icons.Rounded.Speed, "Velocidad y tono") { close(); onSpeed() },
    MenuEntry(Icons.Rounded.Mic, "Separar voz e instrumental") { close(); onSeparate() },
    MenuEntry(Icons.Rounded.Movie, "Exportar vídeo de la canción") { close(); onExportar() },
    MenuEntry(Icons.Rounded.Add, "Añadir a una lista") { close(); a.addToList(listOf(t)) },
    MenuEntry(Icons.Rounded.Album, "Ir al álbum") { close(); onClosePlayer(); a.push(Route.Detail("album", t.albumName, t.albumName)) },
    MenuEntry(Icons.Rounded.Person, "Ir al artista") { close(); onClosePlayer(); a.push(Route.Detail("artist", t.artist, t.artist)) },
    MenuEntry(Icons.Rounded.Info, "Información del archivo") { close(); a.info(t) },
    ))
}

/** Menú del reproductor: esquinas muy redondeadas, cristal oscuro, filas con pastilla suave al tocar (sin ripple cuadrado). */
@Composable
private fun PlayerMenu(
    expanded: Boolean, onDismiss: () -> Unit, entries: List<MenuEntry>,
    offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset(0.dp, 6.dp)
) {
    DropdownMenu(
        expanded, onDismiss,
        modifier = Modifier,
        offset = offset,
        shape = RoundedCornerShape(32.dp),
        containerColor = you(Color(0xFF26262A)) { surfaceContainerHigh }.copy(alpha = 0.97f),
        tonalElevation = 0.dp, shadowElevation = 14.dp
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            entries.forEach { e ->
                Row(
                    Modifier.widthIn(min = 230.dp).softClick(RoundedCornerShape(26.dp)) { e.onClick() }.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(e.icon, null, Modifier.size(22.dp), tint = Color.White.copy(0.85f))
                    Spacer(Modifier.width(14.dp))
                    Text(e.label, fontSize = 16.sp, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun animatedBtnBg(active: Boolean): Color =
    animateColorAsState(if (active) you(Color.White.copy(0.28f)) { secondaryContainer } else Color.Transparent, if (AppSettings.motion) Motion.effects() else snap(), label = "btnFondo").value

@Composable
private fun BottomBtn(icon: ImageVector, desc: String, active: Boolean, onClick: () -> Unit) {
    val rmusicOneStyle = AppSettings.playerArtworkLayout == 3
    Box(
        Modifier.size(width = if (rmusicOneStyle) 64.dp else 56.dp, height = if (rmusicOneStyle) 54.dp else 46.dp)
            .softClick(RoundedCornerShape(24.dp), scale = 0.90f, onClick = onClick)
            .background(animatedBtnBg(active)),
        Alignment.Center
    ) { Icon(icon, desc, Modifier.size(if (rmusicOneStyle) 28.dp else 22.dp).pop(active, from = 0.6f), tint = if (active) Color.White else Color.White.copy(0.92f)) }
}

/**
 * Salta al coro usando un marcador publicado en línea (solo metadatos, no analiza el audio local).
 * El resultado se guarda para no repetir la consulta.
 */
private fun irAlCoro(context: Context, vm: PlayerVM, track: Track) {
    val prefs = context.getSharedPreferences("onda", Context.MODE_PRIVATE)
    val cacheKey = "best_part_songle_v1_${track.id}_${track.size}_${track.durationMs}"
    val cached = prefs.getLong(cacheKey, -1L)
    if (cached in 0L until track.durationMs) {
        vm.seekAndPlay(cached)
        Toast.makeText(context, "Best Part · ${fmt(cached)}", Toast.LENGTH_SHORT).show()
        return
    }
    Toast.makeText(context, "Buscando el coro…", Toast.LENGTH_SHORT).show()
    vm.viewModelScope.launch {
        try {
            val found = withContext(Dispatchers.IO) { SongleBestPartFinder.find(track) }
            if (vm.currentId != track.id) return@launch
            if (found == null) {
                Toast.makeText(context, "No hay un marcador de coro para esta versión de la canción.", Toast.LENGTH_LONG).show()
            } else {
                prefs.edit().putLong(cacheKey, found.startMs).apply()
                vm.seekAndPlay(found.startMs)
                Toast.makeText(context, "Best Part encontrado · ${fmt(found.startMs)}", Toast.LENGTH_SHORT).show()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.e("Best Part", "Falló la consulta online para ${track.title}", error)
            Toast.makeText(context, "No se pudo consultar el servicio. Comprueba tu conexión.", Toast.LENGTH_LONG).show()
        }
    }
}

/** Título + artista + botones redondos de favorito y menú. En modo compacto añade la miniatura. */
@Composable
private fun TrackHeader(
    vm: PlayerVM, t: Track, compact: Boolean, wide: Boolean = false, menu: Boolean, onMenu: (Boolean) -> Unit,
    onNav: (Route) -> Unit, onClose: () -> Unit, onSpeed: () -> Unit,
    onPickVideo: (Long) -> Unit, videoAttached: Boolean, onRemoveVideo: (Long) -> Unit,
    onMatchMix: () -> Unit = {},
    onSeparate: () -> Unit = {},
    onExportar: () -> Unit = {},
    onLyrics: () -> Unit = {},
    onQueue: () -> Unit = {}
) {
    val a = LocalActions.current
    val menuContext = LocalContext.current
    // El título se ve desde el primer fotograma. Solo se anima el CAMBIO de canción, no la primera aparición.
    // Se recuerda la canción con la que se ABRIÓ el reproductor: mientras sea esa, el contenido se pinta tal cual (sin transición).
    // Antes se usaba un estado que pasaba a true en un LaunchedEffect: esa recomposición tardía podía animar el título "entrando"
    // justo después de abrir, y por eso aparecía con retraso.
    val abiertaCon = remember { t.id }
    AnimatedContent(
        t,
        transitionSpec = {
            if (!AppSettings.motion || (initialState.id == abiertaCon && targetState.id == abiertaCon)) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(Motion.effects()) + slideInVertically(Motion.spatial()) { it / 5 }) togetherWith fadeOut(Motion.effects())
        },
        label = "canción"
    ) { tr ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = if (wide) 8.dp else 22.dp, vertical = if (compact) 8.dp else if (wide) 3.dp else if (AppSettings.playerArtworkLayout == 3) 13.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (compact) {
                Cover(tr, Modifier.size(72.dp).shadow(10.dp, RoundedCornerShape(16.dp)), RoundedCornerShape(16.dp), large = true)
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    tr.title, fontSize = if (compact) 18.sp else if (wide) 22.sp else if (AppSettings.playerArtworkLayout == 3) 22.sp else 22.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    tr.artist, fontSize = if (compact) 16.sp else if (wide) 17.sp else if (AppSettings.playerArtworkLayout == 3) 18.sp else 21.sp, color = Color.White.copy(0.78f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            val fav = tr.id in vm.favs
            // Favorito: círculo redondo, se rellena con el color de acento cuando está activo.
            val rmusicOneStyle = AppSettings.playerArtworkLayout == 3
            val favBg by animateColorAsState(
                if (rmusicOneStyle) Color.White.copy(if (fav) 0.92f else 0.16f)
                else if (fav) you(Color(0xFFFFE27A)) { primary } else you(Color.White.copy(0.22f)) { secondaryContainer },
                if (AppSettings.motion) Motion.effects() else snap(), label = "favFondo"
            )
            val favHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            val favoriteInteractions = remember(tr.id) { MutableInteractionSource() }
            val favoritePressed by favoriteInteractions.collectIsPressedAsState()
            val favoriteScale by animateFloatAsState(
                targetValue = if (favoritePressed) 0.82f else 1f,
                animationSpec = if (AppSettings.motion) Motion.tune(0.48f, 520f) else snap(),
                label = "favoritePressScale"
            )
            val favoriteRotation by animateFloatAsState(
                targetValue = if (fav) 14f else 0f,
                animationSpec = if (AppSettings.motion) Motion.tune(0.58f, 420f) else snap(),
                label = "favoriteToggleRotation"
            )
            Box(
                Modifier.size(if (rmusicOneStyle) 46.dp else 40.dp)
                    .graphicsLayer { scaleX = favoriteScale; scaleY = favoriteScale }
                    .clip(CircleShape)
                    .background(favBg)
                    .then(if (rmusicOneStyle) Modifier.border(1.dp, Color.White.copy(0.30f), CircleShape) else Modifier)
                    .clickable(interactionSource = favoriteInteractions, indication = null) {
                        favHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        vm.toggleFav(tr.id)
                    },
                Alignment.Center
            ) {
                Icon(
                    if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorito",
                    tint = if (rmusicOneStyle && fav) Color(0xFF454545) else if (fav) you(Color(0xFF3A2E00)) { onPrimary } else you(Color.White) { onSecondaryContainer },
                    modifier = Modifier.size(if (rmusicOneStyle) 24.dp else 22.dp)
                        .graphicsLayer { rotationZ = favoriteRotation }
                        .pop(fav)
                )
            }
            Spacer(Modifier.width(10.dp))
            Box {
                Box(
                    Modifier.size(if (rmusicOneStyle) 46.dp else 40.dp)
                        .softClick(CircleShape, highlight = Color.White.copy(0.18f), scale = 0.88f) { onMenu(true) }
                        .background(if (rmusicOneStyle) Color.White.copy(0.14f) else you(Color.White.copy(0.22f)) { secondaryContainer })
                        .then(if (rmusicOneStyle) Modifier.border(1.dp, Color.White.copy(0.34f), CircleShape) else Modifier),
                    Alignment.Center
                ) {
                    Icon(Icons.Rounded.MoreHoriz, "Más", Modifier.size(if (rmusicOneStyle) 23.dp else 22.dp))
                }
                PlayerMenu(menu, { onMenu(false) }, playerMenuEntries(
                    vm, tr, a, { onMenu(false) }, onNav, onClose, onSpeed,
                    videoAttached = videoAttached,
                    onPickVideo = { onPickVideo(tr.id) },
                    onRemoveVideo = { onRemoveVideo(tr.id) },
                    onMatchMix = onMatchMix, onSeparate = onSeparate, onExportar = onExportar, onLyrics = onLyrics, onQueue = onQueue, onBestPart = { irAlCoro(menuContext, vm, tr) }
                ))
            }
        }
    }
}

/**
 * Línea justo encima de la barra de progreso: muestra la frase que suena ahora (la palabra activa en blanco, el resto atenuado)
 * y, en la introducción o en un pasaje instrumental, unas olas animadas de espera. Al tocarla se abre la letra completa.
 */
@Composable
private fun LyricsStatus(vm: PlayerVM, s: LyricsState, online: Boolean, showLyrics: Boolean, onClick: () -> Unit, compact: Boolean = false) {
    val lines = (s as? LyricsState.Ready)?.r?.lines?.filter { it.ms >= 0 }.orEmpty()
    var pos by remember(lines) { mutableLongStateOf(0L) }
    // Una lectura al entrar y, si suena, una cada 80 ms. En pausa no hay ciclo: solo se relee si el usuario salta a otra
    // posición (seekTick) o cambia la pista.
    LaunchedEffect(lines, vm.isPlaying, vm.seekTick) {
        if (lines.isEmpty()) return@LaunchedEffect
        pos = vm.position()
        while (vm.isPlaying) { delay(80); pos = vm.position() }
    }
    val idx = if (lines.isEmpty()) -1 else lines.indexOfLast { it.ms <= pos }
    val line = lines.getOrNull(idx)
    // Fin real de la frase: el de la línea, o el inicio de la siguiente.
    val end = line?.let { if (it.endMs > it.ms) it.endMs else lines.getOrNull(idx + 1)?.ms ?: (it.ms + 4000L) } ?: 0L
    val gapBefore = idx < 0 && lines.isNotEmpty()                              // introducción
    val instrumental = line != null && (line.text.isBlank() || pos > end + 2500L) // pasaje instrumental
    val waiting = lines.isNotEmpty() && (gapBefore || instrumental) && vm.currentId != null

    Box(
        Modifier.fillMaxWidth().height(if (compact) 32.dp else 42.dp).padding(horizontal = if (compact) 8.dp else 22.dp)
            .softClick(RoundedCornerShape(20.dp), enabled = s is LyricsState.Ready, scale = 0.98f) { onClick() },
        Alignment.CenterStart
    ) {
        val rmusicOneStyle = AppSettings.playerArtworkLayout == 3
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (rmusicOneStyle && !compact) {
                Icon(Icons.Rounded.MusicNote, null, Modifier.size(24.dp), tint = Color.White.copy(0.92f))
                Spacer(Modifier.width(12.dp))
            }
            Box(Modifier.weight(1f)) {
                when {
                    s is LyricsState.Loading && online -> Text("Sincronizando la letra…", fontSize = if (compact) 13.sp else 16.sp, color = Color.White.copy(0.6f))
                    waiting -> WaveDots(vm.isPlaying)
                    line != null -> {
                        val txt = remember(line, pos / 120) {
                            buildAnnotatedString {
                                // Igual que en la pantalla de letra: el adlib no se cuela en el verso.
                                val palabras = palabrasSinEcos(line.words)
                                if (palabras.isNotEmpty()) {
                                    palabras.forEachIndexed { i, w ->
                                        val on = pos >= w.startMs
                                        withStyle(SpanStyle(color = if (on) Color.White else Color.White.copy(0.5f), fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)) { append(w.text) }
                                        if (i < palabras.lastIndex) append(" ")
                                    }
                                } else withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append(splitEcho(line.text).first) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(txt, fontSize = if (compact) 14.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp), tint = Color.White.copy(0.6f))
                        }
                    }
                    s is LyricsState.Ready -> Text("♪", fontSize = 18.sp, color = Color.White.copy(0.6f))
                }
            }
        }
    }
}

/**
 * Espera de intro/instrumental: tres puntos que "respiran" y una ola suave que los recorre,
 * al estilo de las animaciones fluidas de Android 17 (curva senoidal + escala y opacidad ligadas).
 */
@Composable
private fun WaveDots(playing: Boolean) {
    var t by remember { mutableFloatStateOf(0f) }
    // En pausa no hay ciclo: los puntos quedan quietos y se reanuda al volver a sonar.
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        while (true) { withFrameNanos { t = ((it / 1_000_000L) % 2400L) / 2400f } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            // Ola viajera: cada punto va desfasado un tercio de ciclo.
            val w = 0.5f + 0.5f * kotlin.math.sin((t - i / 3f) * 6.2832f)
            val ease = w * w * (3f - 2f * w)                 // suavizado (smoothstep)
            Box(
                Modifier.padding(end = 9.dp).size(15.dp)
                    .graphicsLayer {
                        val sc = 0.62f + 0.5f * ease
                        scaleX = sc; scaleY = sc; translationY = -7.dp.toPx() * ease
                    }
                    .alpha(0.38f + 0.55f * ease).clip(CircleShape).background(Color.White)
            )
        }
    }
}

/** Barra de volumen del sistema con iconos de altavoz a los lados. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VolumeRow(compact: Boolean = false) {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var vol by remember { mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max) }
    val volumeInteractions = remember { MutableInteractionSource() }
    val volumePressed by volumeInteractions.collectIsPressedAsState()
    val volumeDragged by volumeInteractions.collectIsDraggedAsState()
    val volumeEngaged = volumePressed || volumeDragged
    val volumeGrow by animateFloatAsState(
        targetValue = if (volumeEngaged) 1f else 0f,
        animationSpec = if (AppSettings.motion) Motion.tune(0.76f, 430f) else snap(),
        label = "volumenTouch"
    )
    // Seguir los botones físicos de volumen.
    LaunchedEffect(volumeEngaged) {
        // Pausar la sincronización mientras el usuario arrastra; reanudarla al soltar.
        if (volumeEngaged) return@LaunchedEffect
        while (true) {
            vol = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
            delay(400)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 22.dp, vertical = if (compact) 1.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, Modifier.size(if (compact) 18.dp else 22.dp), tint = Color.White.copy(0.7f))
        Slider(
            value = vol,
            onValueChange = { vol = it; am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(it * max), 0) },
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            interactionSource = volumeInteractions,
            colors = SliderDefaults.colors(thumbColor = Color.Transparent, activeTrackColor = you(Color.White) { primary }, inactiveTrackColor = Color.White.copy(0.28f)),
            // Sin bolita: el área táctil del Slider se conserva, pero el thumb es invisible.
            thumb = { Box(Modifier.size(1.dp)) },
            track = { st ->
                val frac = ((st.value - st.valueRange.start) / (st.valueRange.endInclusive - st.valueRange.start)).coerceIn(0f, 1f)
                val h = (5f + 3f * volumeGrow).dp
                Box(Modifier.fillMaxWidth().height(h + 8.dp), Alignment.CenterStart) {
                    Box(
                        Modifier.fillMaxWidth().height(h).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.24f + 0.025f * volumeGrow))
                    ) {
                        Box(
                            Modifier.fillMaxWidth(frac).fillMaxHeight()
                                .shadow(if (volumeGrow > 0.05f) 2.5.dp else 0.dp, CircleShape, clip = false)
                                .clip(CircleShape)
                                .background(you(Color.White.copy(alpha = 0.93f)) { primary })
                        )
                    }
                }
            }
        )
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(if (compact) 18.dp else 22.dp), tint = Color.White.copy(0.7f))
    }
}

// ───────────────────────── Letra con desenfoque y resaltado por palabra ─────────────────────────

@Composable
private fun LyricsView(vm: PlayerVM, t: Track, s: LyricsState, modifier: Modifier, onRetry: () -> Unit, wide: Boolean = false) {
    when (s) {
        LyricsState.Loading -> Box(modifier, Alignment.Center) {
            CircularProgressIndicator(color = Color.White.copy(0.8f), strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
        }
        LyricsState.None -> Column(modifier.padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("No se encontró letra", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                if (AppSettings.lyricsOnline) "Se buscó en todos los servicios de letras activos y en el archivo (.lrc o incrustada)."
                else "La búsqueda en internet está desactivada. Actívala en Configuración > Letras. También se leen archivos .lrc y letra incrustada.",
                color = Color.White.copy(0.65f), textAlign = TextAlign.Center, fontSize = 14.sp
            )
            if (AppSettings.lyricsOnline) TextButton(onRetry) { Text("Reintentar", color = Color.White) }
        }
        is LyricsState.Ready -> SyncedLyrics(vm, t, s.r.lines, modifier, wide)
    }
}

@Composable
private fun SyncedLyrics(vm: PlayerVM, t: Track, lines: List<LrcLine>, modifier: Modifier, wide: Boolean = false) {
    val st = LyricStyles.current
    // Plantilla tipo video: va dentro de un "marco de video" con esquinas redondeadas (así los controles blancos de abajo
    // siguen legibles aunque la plantilla sea blanca). Necesita letra con tiempos; si no, se usa la letra clásica.
    val tpl = KineticTemplates.byId(st.template)
    if (tpl != null && lines.any { it.ms >= 0 }) {
        val card = RoundedCornerShape(32.dp)
        Box(modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 10.dp)) {
            KineticLyrics(
                key = t.id, lines = lines, tpl = tpl, offsetMs = st.offsetMs,
                modifier = Modifier.fillMaxSize().clip(card).border(1.dp, Color.White.copy(0.14f), card),
                posProvider = { vm.position() }, speed = vm.speed, playing = vm.isPlaying, refresh = vm.seekTick,
                title = t.title, artist = t.artist
            )
        }
    } else {
        StyledLyrics(
            key = t.id, lines = lines, st = st, modifier = modifier,
            posProvider = { vm.position() }, speed = vm.speed, playing = vm.isPlaying, onSeek = { vm.seek(it) },
            refresh = vm.seekTick, fontScale = if (wide) 1.10f else 1f,
            horizontalPadding = if (wide) 30 else 22,
            topPadding = if (wide) 14 else 40,
            bottomPadding = if (wide) 72 else 220
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Seek(vm: PlayerVM, t: Track, compact: Boolean = false) {
    val context = LocalContext.current
    var pos by remember(t.id) { mutableLongStateOf(0L) }
    var drag by remember(t.id) { mutableStateOf(false) }
    var mixActive by remember(t.id) { mutableStateOf(false) }
    var mixStartMs by remember(t.id) { mutableLongStateOf(-1L) }
    var blinkAlpha by remember(t.id) { mutableFloatStateOf(1f) }
    // En pausa no hay ciclo: solo se relee al pausar o al saltar a otra posición.
    LaunchedEffect(t.id, vm.isPlaying, vm.seekTick) {
        do {
            if (!drag) pos = vm.position().coerceIn(0L, t.durationMs)
            delay(250)
        } while (vm.isPlaying)
    }
    // El servicio publica el comienzo real del crossfade. La línea solo aparece en la pista saliente.
    // Se escucha el cambio en vez de consultar las preferencias 11 veces por segundo.
    DisposableEffect(t.id, context) {
        val prefs = context.getSharedPreferences("onda", Context.MODE_PRIVATE)
        fun leer() {
            val autoActive = prefs.getBoolean("autodj_mix_active", false)
            val manualActive = prefs.getBoolean("matchmix_mix_active", false)
            val active = autoActive || manualActive
            val fromId = if (manualActive) prefs.getString("matchmix_mix_from_id", null)
                else prefs.getString("autodj_mix_from_id", null)
            val start = if (manualActive) prefs.getLong("matchmix_mix_start_ms", -1L)
                else prefs.getLong("autodj_mix_start_ms", -1L)
            mixActive = active && fromId == t.id.toString()
            mixStartMs = if (mixActive) start.takeIf { it >= 0L } ?: -1L else -1L
        }
        val oyente = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key.startsWith("autodj_mix") || key.startsWith("matchmix_mix")) leer()
        }
        prefs.registerOnSharedPreferenceChangeListener(oyente)
        leer()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(oyente) }
    }
    LaunchedEffect(mixActive) {
        if (!mixActive) {
            blinkAlpha = 1f
        } else {
            while (true) {
                blinkAlpha = 0.38f
                delay(180)
                blinkAlpha = 1f
                delay(180)
            }
        }
    }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val progressInteractions = remember(t.id) { MutableInteractionSource() }
    val progressPressed by progressInteractions.collectIsPressedAsState()
    val progressDragged by progressInteractions.collectIsDraggedAsState()
    val progressEngaged = drag || progressPressed || progressDragged
    // La barra avanza suavemente entre lecturas; al tocarla el indicador responde con una expansión física discreta.
    val shown by animateFloatAsState(
        pos.toFloat(), if (drag || !AppSettings.motion) snap() else tween(280, easing = androidx.compose.animation.core.LinearEasing), label = "progreso"
    )
    val grow by animateFloatAsState(
        targetValue = if (progressEngaged) 1f else 0f,
        animationSpec = if (AppSettings.motion) spring(dampingRatio = Motion.damping(0.76f, AppSettings.motionBounce), stiffness = 430f * Motion.stiffnessScale(AppSettings.motionSpeed)) else snap(),
        label = "barraCrece"
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 22.dp)) {
        Slider(
            value = shown,
            onValueChange = {
                if (!drag) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                drag = true; pos = it.toLong()
            },
            onValueChangeFinished = { vm.seek(pos); drag = false },
            interactionSource = progressInteractions,
            valueRange = 0f..t.durationMs.toFloat().coerceAtLeast(1f),
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent, activeTrackColor = you(Color.White) { primary },
                inactiveTrackColor = Color.White.copy(0.28f)
            ),
            // El área táctil original se conserva; la pista y el indicador crecen al pulsar o arrastrar.
            // El progreso se toca/arrastra sobre toda la pista; no muestra thumb circular.
            thumb = { Box(Modifier.size(1.dp)) },
            track = { st ->
                val frac = ((st.value - st.valueRange.start) / (st.valueRange.endInclusive - st.valueRange.start)).coerceIn(0f, 1f)
                val rmusicOneStyle = AppSettings.playerArtworkLayout == 3
                val h = if (rmusicOneStyle) (9f + 2f * grow).dp else (13f + 2f * grow).dp
                val marker = if (mixStartMs >= 0L && t.durationMs > 0L)
                    (mixStartMs.toFloat() / t.durationMs.toFloat()).coerceIn(0f, 1f) else -1f
                Box(
                    Modifier.fillMaxWidth().height(h + 12.dp)
                        .graphicsLayer { alpha = if (mixActive) blinkAlpha else 1f }
                ) {
                    Box(Modifier.fillMaxWidth().height(h).align(Alignment.CenterStart)) {
                        // Onda de Android: la parte reproducida ondula mientras suena y se aplana en pausa.
                        val wave by animateFloatAsState(if (vm.isPlaying) 1f else 0f, if (AppSettings.motion) tween(300) else snap(), label = "onda")
                        val played = you(Color.White) { primary }
                        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(h + 10.dp).align(Alignment.Center)) {
                            val mid = size.height / 2f
                            val stroke = 6.dp.toPx() + 2.dp.toPx() * grow
                            val x = size.width * frac
                            val gap = 8.dp.toPx()
                            val amp = 4.dp.toPx() * wave
                            val length = 36.dp.toPx()
                            val path = androidx.compose.ui.graphics.Path()
                            path.moveTo(0f, mid)
                            var px = 0f
                            while (px < x - gap) {
                                path.lineTo(px, mid + amp * kotlin.math.sin(px / length * 2f * Math.PI.toFloat()))
                                px += 3f
                            }
                            drawPath(path, played, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                            if (x + gap < size.width) drawLine(Color.White.copy(0.28f), androidx.compose.ui.geometry.Offset(x + gap, mid), androidx.compose.ui.geometry.Offset(size.width, mid), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                            val knob = 5.dp.toPx()
                            drawRoundRect(played, androidx.compose.ui.geometry.Offset((x - knob / 2f).coerceIn(0f, size.width - knob), 0f),
                                androidx.compose.ui.geometry.Size(knob, size.height), androidx.compose.ui.geometry.CornerRadius(knob, knob))
                        }
                    }
                    if (marker >= 0f) {
                        Canvas(Modifier.fillMaxSize()) {
                            val x = size.width * marker
                            val lineWidth = 3.dp.toPx()
                            drawRoundRect(
                                color = Color(0xFF72E7FF),
                                topLeft = Offset((x - lineWidth / 2f).coerceIn(0f, (size.width - lineWidth).coerceAtLeast(0f)), 0f),
                                size = Size(lineWidth, size.height),
                                cornerRadius = CornerRadius(lineWidth, lineWidth),
                            )
                        }
                    }
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val lab = Color.White.copy(0.7f + 0.3f * grow)
            Text(fmt(pos), color = lab, fontSize = if (compact || AppSettings.playerArtworkLayout == 3) 11.sp else 14.sp, modifier = Modifier.graphicsLayer { val k = 1f + 0.08f * grow; scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0.5f) })
            Text("-" + fmt((t.durationMs - pos).coerceAtLeast(0)), color = lab, fontSize = if (compact || AppSettings.playerArtworkLayout == 3) 11.sp else 14.sp, modifier = Modifier.graphicsLayer { val k = 1f + 0.08f * grow; scaleX = k; scaleY = k; transformOrigin = TransformOrigin(1f, 0.5f) })
        }
    }
}

/** Botón de activar/desactivar (aleatorio, repetir): rebote al cambiar, color con resorte y un puntito que aparece debajo. */
@Composable
private fun ToggleIcon(icon: ImageVector, desc: String, on: Boolean, key: Any?, onClick: () -> Unit) {
    val tint by animateColorAsState(if (on) Color.White else Color.White.copy(0.45f), if (AppSettings.motion) Motion.effects() else snap(), label = "toggleTint")
    val dot by animateFloatAsState(if (on) 1f else 0f, if (AppSettings.motion) Motion.tune(0.5f, 500f) else snap(), label = "toggleDot")
    IconButton(onClick, Modifier.pressScale(0.8f)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, Modifier.size(22.dp).pop(key, from = 0.5f), tint = tint)
            Box(
                Modifier.align(Alignment.BottomCenter).offset(y = 9.dp).size(4.dp)
                    .graphicsLayer { scaleX = dot; scaleY = dot; alpha = dot.coerceIn(0f, 1f) }
                    .background(Color.White, CircleShape)
            )
        }
    }
}

/**
 * Reproducir / pausar: el botón cambia de FORMA (círculo en pausa, cuadrado muy redondeado al sonar), el icono entra rebotando,
 * sale una onda suave y hay una vibración corta.
 */
@Composable
private fun PlayPauseButton(playing: Boolean, onClick: () -> Unit, compact: Boolean = false) {
    var tick by remember { mutableIntStateOf(0) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val rmusicOneStyle = AppSettings.playerArtworkLayout == 3
    val corner by animateDpAsState(if (playing) 28.dp else 38.dp, if (AppSettings.motion) spring(dampingRatio = Motion.damping(0.58f, AppSettings.motionBounce), stiffness = 360f * Motion.stiffnessScale(AppSettings.motionSpeed)) else snap(), label = "formaPlay")
    val bg by animateColorAsState(you(Color.White) { primary }, if (AppSettings.motion) Motion.effects() else snap(), label = "fondoPlay")
    Box(
        Modifier.size(if (compact) 60.dp else 76.dp).pulse(tick)
            .pressScale(0.9f)
            .clip(RoundedCornerShape(corner))
            .background(bg)
            .clickable {
                tick++
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onClick()
            },
        Alignment.Center
    ) {
        AnimatedContent(
            playing,
            transitionSpec = {
                if (AppSettings.motion) (scaleIn(Motion.press(), 0.4f) + fadeIn(Motion.effects())) togetherWith (scaleOut(Motion.effects(), 0.4f) + fadeOut(Motion.effects()))
                else EnterTransition.None togetherWith ExitTransition.None
            },
            label = "play"
        ) { p ->
            Icon(
                if (p) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "Reproducir o pausar",
                Modifier.size(if (compact) 36.dp else if (rmusicOneStyle) 54.dp else 46.dp),
                tint = you(Color(0xFF16110D)) { onPrimary }
            )
        }
    }
}

/**
 * Botones de pistas separadas, justo debajo de play/pausa. Solo aparecen si la canción que suena ya se separó:
 * cambian la fuente en la misma posición, así que quitar la voz o el instrumental se escucha al instante.
 */
@Composable
private fun StemToggles(vm: PlayerVM, compact: Boolean = false) {
    // Se lee la revisión para que la fila aparezca en cuanto termina una separación.
    val revision = Stems.revision
    val id = vm.currentId ?: return
    if (!vm.hasStems(id)) return
    val modo = Stems.mode
    Row(
        Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 2.dp, bottom = if (compact) 2.dp else 4.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        StemPill("Quitar voz", Icons.Rounded.MicOff, active = modo == Stems.NO_VOCALS) {
            vm.setStemMode(if (modo == Stems.NO_VOCALS) Stems.BOTH else Stems.NO_VOCALS)
        }
        Spacer(Modifier.width(8.dp))
        StemPill("Quitar instrumental", Icons.Rounded.MusicOff, active = modo == Stems.NO_INSTRUMENTAL) {
            vm.setStemMode(if (modo == Stems.NO_INSTRUMENTAL) Stems.BOTH else Stems.NO_INSTRUMENTAL)
        }
    }
}

@Composable
private fun StemPill(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, onClick: () -> Unit) {
    val fg = if (active) Color(0xFF16110D) else Color.White.copy(0.9f)
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (active) Color.White.copy(0.94f) else Color.White.copy(0.10f))
            .border(1.dp, if (active) Color.White.copy(0.95f) else Color.White.copy(0.22f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = fg)
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

@Composable
private fun Controls(vm: PlayerVM, compact: Boolean = false) {
    // Controles limpios como en la referencia: anterior, pausa/reproducción y siguiente.
    var prevTick by remember { mutableIntStateOf(0) }
    var nextTick by remember { mutableIntStateOf(0) }
    val side = you(Color.White.copy(0.14f)) { secondaryContainer }
    val onSide = you(Color.White) { onSecondaryContainer }
    val activo = you(Color.White) { primary }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = if (compact) 2.dp else 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton({ vm.toggleShuffle() }, Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Shuffle, "Aleatorio", Modifier.size(22.dp), tint = if (vm.shuffle) activo else Color.White.copy(0.55f))
        }
        Box(Modifier.size(56.dp).pulse(prevTick).pressScale(0.88f).clip(CircleShape).background(side).clickable { prevTick++; vm.previous() }, Alignment.Center) {
            Icon(Icons.Rounded.SkipPrevious, "Anterior", Modifier.size(30.dp).nudge(prevTick, (-8).dp), tint = onSide)
        }
        PlayPauseButton(vm.isPlaying, onClick = { vm.toggle() }, compact = compact)
        Box(Modifier.size(56.dp).pulse(nextTick).pressScale(0.88f).clip(CircleShape).background(side).clickable { nextTick++; vm.next() }, Alignment.Center) {
            Icon(Icons.Rounded.SkipNext, "Siguiente", Modifier.size(30.dp).nudge(nextTick, 8.dp), tint = onSide)
        }
        IconButton({ vm.cycleRepeat() }, Modifier.size(44.dp)) {
            Icon(if (vm.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repetir", Modifier.size(22.dp),
                tint = if (vm.repeat != Player.REPEAT_MODE_OFF) activo else Color.White.copy(0.55f))
        }
    }
}

/** Barra inferior flotante con letra, cola, ecualizador y transmitir. */
@Composable
private fun PlayerToolbar(
    buttons: List<PlayerBlock>, lyricsOn: Boolean, modifier: Modifier = Modifier,
    onLyrics: () -> Unit, onQueue: () -> Unit, onNav: (Route) -> Unit
) {
    if (buttons.isEmpty()) return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(24.dp)).background(you(Color.White.copy(0.12f)) { surfaceContainerHighest })
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        buttons.forEach { block ->
            val icon: ImageVector; val label: String; val on: Boolean; val click: () -> Unit
            when (block) {
                PlayerBlock.Lyrics -> { icon = Icons.Rounded.FormatQuote; label = "Letra"; on = lyricsOn; click = onLyrics }
                PlayerBlock.Queue -> { icon = Icons.Rounded.QueueMusic; label = "Cola"; on = false; click = onQueue }
                PlayerBlock.Equalizer -> { icon = Icons.Rounded.Tune; label = "EQ"; on = false; click = { onNav(Route.Audio) } }
                else -> { icon = Icons.Rounded.Cast; label = "Transmitir"; on = Transmision.activo; click = { onNav(Route.SettingsSection("red")) } }
            }
            val fg = if (on) you(Color(0xFF16110D)) { onPrimary } else you(Color.White) { onSurface }
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                    .background(if (on) you(Color.White) { primary } else Color.Transparent)
                    .softClick(RoundedCornerShape(20.dp), scale = 0.9f, onClick = click).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(icon, label, Modifier.size(21.dp), tint = fg)
                Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
            }
        }
    }
}

// ───────────────────────── Cola, velocidad, letra, información ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(vm: PlayerVM, onDismiss: () -> Unit) {
    // Mientras la hoja está abierta, el VM mantiene la cola al día; al cerrarla deja de reconstruirla en cada evento.
    DisposableEffect(Unit) { vm.watchQueue(true); onDispose { vm.watchQueue(false) } }
    val rows = remember(vm.queueIds, vm.tracks) { vm.queueIds.mapIndexedNotNull { i, id -> vm.track(id)?.let { i to it } } }
    val cur = rows.firstOrNull { it.first == vm.queueIndex }
    val next = rows.filter { it.first > vm.queueIndex }
    val done = rows.filter { it.first < vm.queueIndex }
    OBottomSheet(
        onDismiss, containerColor = you(Color(0xFF241A14)) { surfaceContainer }, contentColor = Color.White, forceDark = true,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val landscapeQueue = maxWidth >= 760.dp && maxWidth > maxHeight
            if (landscapeQueue) {
                Row(
                    Modifier.fillMaxWidth().height(maxHeight * 0.94f).padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        Modifier.weight(0.92f).fillMaxHeight()
                            .clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.035f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text("Cola", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 10.dp))
                        if (cur != null) {
                            Text("Reproduciendo", fontSize = 14.sp, color = Color.White.copy(0.58f), modifier = Modifier.padding(start = 10.dp, bottom = 6.dp))
                            QueueRow(cur.second, playing = vm.isPlaying, current = true, onClick = {}, onRemove = { vm.removeFromQueue(cur.first) })
                        } else {
                            Text("No hay una canción activa en la cola.", color = Color.White.copy(0.58f), modifier = Modifier.padding(10.dp))
                        }
                        if (done.isNotEmpty()) {
                            Text("Ya reproducidas", fontSize = 14.sp, color = Color.White.copy(0.58f), modifier = Modifier.padding(start = 10.dp, top = 18.dp, bottom = 4.dp))
                            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
                                itemsIndexed(done, key = { _, r -> "d${r.first}-${r.second.id}" }) { _, (qi, tr) ->
                                    QueueRow(tr, playing = false, current = false, dim = true, onClick = { vm.jumpTo(qi) }, onRemove = { vm.removeFromQueue(qi) }, modifier = Modifier.animateItem())
                                }
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                    Column(
                        Modifier.weight(1.08f).fillMaxHeight()
                            .clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.035f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.AllInclusive, null, Modifier.size(26.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("A continuación", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                                Text("${plural(next.size, "canción", "canciones")} en la cola", fontSize = 13.sp, color = Color.White.copy(0.62f))
                            }
                        }
                        if (next.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("No hay canciones siguientes.", color = Color.White.copy(0.58f))
                            }
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
                                itemsIndexed(next, key = { _, r -> "n${r.first}-${r.second.id}" }) { _, (qi, tr) ->
                                    QueueRow(
                                        tr, playing = false, current = false,
                                        onClick = { vm.jumpTo(qi) }, onRemove = { vm.removeFromQueue(qi) },
                                        onUp = if (qi > vm.queueIndex + 1) ({ vm.moveInQueue(qi, qi - 1) }) else null,
                                        onDown = if (qi < vm.queueIds.lastIndex) ({ vm.moveInQueue(qi, qi + 1) }) else null,
                                        modifier = Modifier.animateItem()
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 28.dp)) {
                    item {
                        Text("Cola", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 14.dp))
                    }
                    if (cur != null) {
                        item {
                            Text("Reproduciendo", fontSize = 19.sp, color = Color.White.copy(0.55f), modifier = Modifier.padding(start = 24.dp, bottom = 10.dp))
                            QueueRow(cur.second, playing = vm.isPlaying, current = true, onClick = {}, onRemove = { vm.removeFromQueue(cur.first) })
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    if (next.isNotEmpty()) {
                        item {
                            Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.AllInclusive, null, Modifier.size(30.dp))
                                Spacer(Modifier.width(14.dp))
                                Column {
                                    Text("A continuación", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${plural(next.size, "canción", "canciones")} en la cola", fontSize = 15.sp, color = Color.White.copy(0.65f))
                                }
                            }
                        }
                        itemsIndexed(next, key = { _, r -> "n${r.first}-${r.second.id}" }) { _, (qi, tr) ->
                            QueueRow(
                                tr, playing = false, current = false, onClick = { vm.jumpTo(qi) }, onRemove = { vm.removeFromQueue(qi) },
                                onUp = if (qi > vm.queueIndex + 1) ({ vm.moveInQueue(qi, qi - 1) }) else null,
                                onDown = if (qi < vm.queueIds.lastIndex) ({ vm.moveInQueue(qi, qi + 1) }) else null,
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                    if (done.isNotEmpty()) {
                        item {
                            Text("Ya reproducidas", fontSize = 17.sp, color = Color.White.copy(0.55f), modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 6.dp))
                        }
                        itemsIndexed(done, key = { _, r -> "d${r.first}-${r.second.id}" }) { _, (qi, tr) ->
                            QueueRow(tr, playing = false, current = false, dim = true, onClick = { vm.jumpTo(qi) }, onRemove = { vm.removeFromQueue(qi) }, modifier = Modifier.animateItem())
                        }
                    }
                    if (rows.isEmpty()) item { Text("La cola está vacía.", color = Color.White.copy(0.6f), modifier = Modifier.padding(24.dp)) }
                }
            }
        }
    }
}

/** Fila de la cola: portada grande con esquinas suaves, título y artista, ícono de sonido y "x" para quitar. */
@Composable
private fun QueueRow(
    t: Track, playing: Boolean, current: Boolean, onClick: () -> Unit, onRemove: () -> Unit,
    modifier: Modifier = Modifier, dim: Boolean = false, onUp: (() -> Unit)? = null, onDown: (() -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().alpha(if (dim) 0.55f else 1f).softClick(RoundedCornerShape(16.dp), onClick = onClick)
            .padding(start = 18.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!current) {
            // Asa de orden: pulsar arriba/abajo mueve la canción en la cola.
            Column(
                Modifier.width(30.dp).softClick(RoundedCornerShape(14.dp), enabled = onUp != null || onDown != null) {
                    if (onUp != null) onUp() else onDown?.invoke()
                }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.size(width = 20.dp, height = 2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.45f)))
                Spacer(Modifier.height(5.dp))
                Box(Modifier.size(width = 20.dp, height = 2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.45f)))
            }
            Spacer(Modifier.width(14.dp))
        }
        Cover(t, Modifier.size(if (current) 60.dp else 58.dp).shadow(6.dp, RoundedCornerShape(16.dp)), RoundedCornerShape(16.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(t.artist, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(0.6f))
        }
        if (current) {
            SoundBars(playing, Modifier.padding(horizontal = 10.dp))
        }
        IconButton(onRemove) { Icon(Icons.Rounded.Close, "Quitar de la cola", Modifier.size(24.dp), tint = Color.White.copy(0.75f)) }
    }
}

/** Ícono de "sonando": cuatro barras que se mueven mientras suena la canción. */
/**
 * Indicador de "está sonando": 4 barras que siguen el espectro REAL del audio (antes eran un seno de adorno).
 * Se redibuja en la fase de dibujo (Canvas + invalidación por fotograma de ~30 fps) sin recomponer nada, y la FFT solo
 * se calcula mientras haya alguna barra visible y sonando.
 */
@Composable
private fun SoundBars(active: Boolean, modifier: Modifier = Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    if (active) {
        DisposableEffect(Unit) { Viz.watch(true); onDispose { Viz.watch(false) } }
        LaunchedEffect(Unit) { while (true) { delay(33); tick++ } }
    }
    Canvas(modifier.size(width = 26.dp, height = 24.dp)) {
        tick.let { }                                             // lee el estado: invalida solo este Canvas
        val n = 4
        val gap = size.width / (n * 2 - 1)
        val bands = Viz.bands
        for (i in 0 until n) {
            // Cada barra toma una zona del espectro (graves a agudos): 0-5, 6-12, 13-21, 22-31.
            val lo = intArrayOf(0, 6, 13, 22)[i]; val hi = intArrayOf(6, 13, 22, Viz.BANDS)[i]
            var m = 0f; for (k in lo until hi) m = maxOf(m, bands[k])
            val f = if (active) (0.18f + 0.82f * m).coerceIn(0.18f, 1f) else 0.4f
            val h = size.height * f
            drawRoundRect(Color.White, Offset(i * gap * 2, (size.height - h) / 2), Size(gap, h), CornerRadius(gap / 2))
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedSheet(vm: PlayerVM, onDismiss: () -> Unit) {
    OBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text("Velocidad y tono", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            Text("Velocidad: %.2f×".format(vm.speed))
            OSlider(
                vm.speed, { vm.setSpeed(Math.round(it * 20) / 20f, vm.pitch) }, valueRange = 0.5f..2f,
                colors = SliderDefaults.colors(thumbColor = AccentBtn, activeTrackColor = AccentBtn, inactiveTrackColor = AccentBtn.copy(0.25f))
            )
            ChipRow(listOf("0.75×", "1×", "1.25×", "1.5×", "2×"), listOf(0.75f, 1f, 1.25f, 1.5f, 2f).indexOf(vm.speed)) {
                vm.setSpeed(listOf(0.75f, 1f, 1.25f, 1.5f, 2f)[it], vm.pitch)
            }
            Spacer(Modifier.height(14.dp))
            Text("Tono: %.2f×".format(vm.pitch))
            OSlider(
                vm.pitch, { vm.setSpeed(vm.speed, Math.round(it * 20) / 20f) }, valueRange = 0.5f..2f,
                colors = SliderDefaults.colors(thumbColor = AccentBtn, activeTrackColor = AccentBtn, inactiveTrackColor = AccentBtn.copy(0.25f))
            )
            TextButton({ vm.setSpeed(1f, 1f) }) { Text("Restablecer") }
        }
    }
}

@Composable
fun InfoDialog(t: Track, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val tech by produceState<List<Pair<String, String>>>(emptyList(), t.id) {
        value = withContext(Dispatchers.IO) {
            val out = ArrayList<Pair<String, String>>()
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, t.uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { out.add("Formato" to it) }
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { out.add("Tasa de bits" to "${it / 1000} kbps") }
                if (Build.VERSION.SDK_INT >= 31) {
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.let { out.add("Frecuencia de muestreo" to "$it Hz") }
                }
            } catch (e: Exception) { } finally { try { r.release() } catch (e: Exception) { } }
            out
        }
    }
    val rows = buildList {
        add("Título" to t.title); add("Artista" to t.artist); add("Álbum" to t.albumName)
        if (t.genre.isNotBlank()) add("Género" to t.genre)
        if (t.year > 0) add("Año" to t.year.toString())
        add("Duración" to fmt(t.durationMs))
        addAll(tech)
        add("Tamaño" to "%.1f MB".format(t.size / 1048576f))
        add("Ruta" to t.path)
    }
    OAlertDialog(
        onDismissRequest = onDismiss, containerColor = PopBg, titleContentColor = Fg, textContentColor = Fg,
        title = { Text("Información del archivo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                rows.forEach { (k, v) ->
                    Text(k, color = Tx2, fontSize = 12.sp)
                    Text(v, modifier = Modifier.padding(bottom = 10.dp))
                }
            }
        },
        confirmButton = { DialogAction(onDismiss) { Text("Cerrar") } }
    )
}


/**
 * Fondo del reproductor: copia reducida de la portada con desenfoque Gaussiano separable.
 * Se calcula fuera del hilo UI y conserva el color original del álbum.
 */
private fun softBackdrop(src: androidx.compose.ui.graphics.ImageBitmap): androidx.compose.ui.graphics.ImageBitmap {
    val original = src.asAndroidBitmap()
    val width = 420
    val ratio = original.height.toFloat() / original.width.coerceAtLeast(1)
    val height = (width * ratio).toInt().coerceIn(420, 1120)
    val scaled = android.graphics.Bitmap.createScaledBitmap(original, width, height, true)
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)

    val kernel = gaussianKernel(sigma = 15f)
    val horizontal = gaussianBlurPass(pixels, width, height, kernel, horizontal = true)
    val blurred = gaussianBlurPass(horizontal, width, height, kernel, horizontal = false)

    val output = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
    output.setPixels(blurred, 0, width, 0, 0, width, height)
    if (scaled !== original) scaled.recycle()
    return output.asImageBitmap()
}

/** Núcleo Gaussiano 1D normalizado; dos pasadas separables producen el blur 2D real. */
private fun gaussianKernel(sigma: Float): FloatArray {
    val safeSigma = sigma.coerceAtLeast(0.5f)
    val radius = kotlin.math.ceil(safeSigma * 3f).toInt().coerceAtLeast(1)
    val kernel = FloatArray(radius * 2 + 1)
    val denominator = 2f * safeSigma * safeSigma
    var total = 0f
    for (offset in -radius..radius) {
        val weight = kotlin.math.exp((-(offset * offset).toFloat() / denominator).toDouble()).toFloat()
        kernel[offset + radius] = weight
        total += weight
    }
    for (i in kernel.indices) kernel[i] /= total
    return kernel
}

/** Convolución Gaussiana en un eje, replicando los bordes para evitar halos oscuros. */
private fun gaussianBlurPass(
    src: IntArray,
    width: Int,
    height: Int,
    kernel: FloatArray,
    horizontal: Boolean,
): IntArray {
    val out = IntArray(src.size)
    val radius = kernel.size / 2
    if (horizontal) {
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in kernel.indices) {
                    val sx = (x + k - radius).coerceIn(0, width - 1)
                    val c = src[row + sx]
                    val w = kernel[k]
                    a += ((c ushr 24) and 0xFF) * w
                    r += ((c ushr 16) and 0xFF) * w
                    g += ((c ushr 8) and 0xFF) * w
                    b += (c and 0xFF) * w
                }
                out[row + x] =
                    (a.toInt().coerceIn(0, 255) shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }
    } else {
        for (y in 0 until height) {
            for (x in 0 until width) {
                var a = 0f; var r = 0f; var g = 0f; var b = 0f
                for (k in kernel.indices) {
                    val sy = (y + k - radius).coerceIn(0, height - 1)
                    val c = src[sy * width + x]
                    val w = kernel[k]
                    a += ((c ushr 24) and 0xFF) * w
                    r += ((c ushr 16) and 0xFF) * w
                    g += ((c ushr 8) and 0xFF) * w
                    b += (c and 0xFF) * w
                }
                out[y * width + x] =
                    (a.toInt().coerceIn(0, 255) shl 24) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    b.toInt().coerceIn(0, 255)
            }
        }
    }
    return out
}

/** Máscara alfa: la portada nítida se disuelve hacia la misma portada desenfocada inferior. */
private fun Modifier.fadeArtworkIntoBackdrop(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.White,
                    0.70f to Color.White,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
