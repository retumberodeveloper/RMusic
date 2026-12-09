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
import android.view.Gravity
import android.view.TextureView
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout

/**
 * Reproductor visual secundario para vídeos musicales asociados a una pista.
 * El vídeo no produce audio: la canción continúa en el reproductor principal y
 * conserva EQ, HRTF, Audio 8D, ReplayGain y MatchMix.
 */
@UnstableApi
internal fun buildSilentMusicVideoPlayer(context: Context): ExoPlayer {
    val selector = DefaultTrackSelector(context).apply {
        setParameters(
            buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
        )
    }
    val renderersFactory = DefaultRenderersFactory(context)
        .setEnableDecoderFallback(true)
    return ExoPlayer.Builder(context, renderersFactory)
        .setTrackSelector(selector)
        .build()
        .apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_OFF
        }
}

/**
 * Superficie de vídeo para Compose.
 *
 * PlayerView usa SurfaceView por defecto. Dentro de AndroidView + AnimatedContent,
 * cambios de orientación y recortes Compose pueden dejar esa Surface negra o detrás
 * de otras capas. Una TextureView pertenece al árbol normal de vistas y funciona
 * mejor con el morph y el cambio entre el panel de portada y pantalla completa.
 *
 * La salida se limpia por instancia: al cambiar de layout, liberar la vista anterior
 * no desconecta accidentalmente la TextureView nueva del mismo ExoPlayer.
 */
@UnstableApi
private object MusicVideoSurfaceBinding {
    private val outputs = WeakHashMap<ExoPlayer, WeakReference<TextureView>>()

    @Synchronized
    fun attach(player: ExoPlayer, view: TextureView) {
        if (outputs[player]?.get() !== view) {
            runCatching { player.setVideoTextureView(view) }
                .onSuccess { outputs[player] = WeakReference(view) }
                .onFailure { AppLog.e("Vídeo musical", "No se pudo conectar la superficie de vídeo", it) }
        }
    }

    @Synchronized
    fun detach(player: ExoPlayer, view: TextureView) {
        // Media3 limpia la salida solo si la TextureView coincide con la conectada.
        // Así liberar la vista antigua no desconecta la nueva durante un morph.
        runCatching { player.clearVideoTextureView(view) }
        if (outputs[player]?.get() === view) outputs.remove(player)
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun MusicVideoSurface(
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    active: Boolean = true,
) {
    val resize = if (fullscreen) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    else AspectRatioFrameLayout.RESIZE_MODE_FIT
    val frameRef = remember(player) { mutableStateOf<AspectRatioFrameLayout?>(null) }

    DisposableEffect(player, frameRef) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                frameRef.value?.let { frame -> applyVideoAspectRatio(frame, videoSize) }
            }
        }
        player.addListener(listener)
        player.videoSize.let { size -> frameRef.value?.let { applyVideoAspectRatio(it, size) } }
        onDispose { player.removeListener(listener) }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val texture = TextureView(context).apply {
                isOpaque = true
            }
            AspectRatioFrameLayout(context).apply {
                setResizeMode(resize)
                clipChildren = true
                clipToPadding = true
                addView(
                    texture,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER
                    )
                )
                frameRef.value = this
                if (active) MusicVideoSurfaceBinding.attach(player, texture)
                applyVideoAspectRatio(this, player.videoSize)
            }
        },
        update = { frame ->
            frame.setResizeMode(resize)
            frameRef.value = frame
            applyVideoAspectRatio(frame, player.videoSize)
            val texture = frame.getChildAt(0) as? TextureView
            // Si la vista previa anterior se desconectó durante una transición, el
            // registro la vuelve a adjuntar sin hacerlo en cada recomposición normal.
            if (texture != null) {
                if (active) MusicVideoSurfaceBinding.attach(player, texture)
                else MusicVideoSurfaceBinding.detach(player, texture)
            }
        },
        onRelease = { frame ->
            val texture = frame.getChildAt(0) as? TextureView
            if (texture != null) MusicVideoSurfaceBinding.detach(player, texture)
            if (frameRef.value === frame) frameRef.value = null
        }
    )
}

@UnstableApi
private fun applyVideoAspectRatio(frame: AspectRatioFrameLayout, size: VideoSize) {
    val ratio = if (size.width > 0 && size.height > 0) {
        size.width.toFloat() * size.pixelWidthHeightRatio / size.height.toFloat()
    } else 0f
    frame.setAspectRatio(ratio)
}
