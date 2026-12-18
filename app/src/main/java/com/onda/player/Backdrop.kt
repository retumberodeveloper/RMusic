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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Gestión de los archivos de fondo: se copian a la carpeta privada de la app al elegirlos. */
object BackdropStore {
    const val NONE = 0; const val IMAGE = 1; const val ANIMATED = 2; const val VIDEO = 3
    private const val MAX_BYTES = 80L * 1024 * 1024   // tope de seguridad: 80 MB

    fun file(ctx: Context, name: String) = File(ctx.filesDir, "bg/$name")

    /** Copia el archivo elegido y devuelve (modo, nombre) o un mensaje de error. */
    fun import(ctx: Context, uri: Uri): Result<Pair<Int, String>> = runCatching {
        val type = ctx.contentResolver.getType(uri).orEmpty().lowercase()
        val mode = when {
            type.startsWith("video/") -> VIDEO
            type == "image/gif" || type == "image/webp" || type == "image/avif" -> ANIMATED  // se comprueba abajo si de verdad anima
            type.startsWith("image/") -> IMAGE
            else -> error("Ese archivo no es una imagen ni un video")
        }
        val ext = when (mode) { VIDEO -> "mp4"; ANIMATED -> if (type == "image/gif") "gif" else "webp"; else -> "img" }
        val dir = File(ctx.filesDir, "bg").apply { mkdirs() }
        val dest = File(dir, "fondo_${System.currentTimeMillis()}.$ext")
        ctx.contentResolver.openInputStream(uri)?.use { i ->
            dest.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var total = 0L
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) { dest.delete(); error("El archivo pesa más de 80 MB. Usa uno más corto o comprimido.") }
                    o.write(buf, 0, n)
                }
            }
        } ?: error("No se pudo leer el archivo")
        // Un WebP/GIF estático se trata como imagen normal.
        var finalMode = mode
        if (mode == ANIMATED) finalMode = if (isAnimated(dest)) ANIMATED else IMAGE
        cleanOld(ctx, keep = dest.name)
        finalMode to dest.name
    }

    private fun isAnimated(f: File): Boolean = try {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) is AnimatedImageDrawable else false
    } catch (e: Exception) { false }

    /** Solo se guarda un fondo a la vez: se borran los anteriores. */
    fun cleanOld(ctx: Context, keep: String) {
        File(ctx.filesDir, "bg").listFiles()?.forEach { if (it.name != keep) it.delete() }
    }
    fun clear(ctx: Context) { File(ctx.filesDir, "bg").listFiles()?.forEach { it.delete() } }
}

/** Capa de fondo completa: imagen/animación/video + oscurecimiento. Se dibuja debajo de toda la interfaz. */
@Composable
fun Backdrop(dark: Boolean, playerOpen: Boolean = false) {
    val ctx = LocalContext.current.applicationContext
    // Interfaz aligerada: el fondo animado y el de video son lo mas caro de dibujar, asi que se omiten (una imagen fija se conserva).
    val mode = AppSettings.bgMode
    if (PerformanceMode.lightUi && (mode == BackdropStore.ANIMATED || mode == BackdropStore.VIDEO)) return
    val f = remember(AppSettings.bgFile) { BackdropStore.file(ctx, AppSettings.bgFile) }
    if (!f.exists()) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Solo se anima con la app visible: en segundo plano se pausa (ahorra batería).
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumed = true else if (e == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycle.addObserver(o); onDispose { lifecycle.removeObserver(o) }
    }
    val animate = resumed && (!playerOpen || AppSettings.bgPlayWhenFull)
    val blurDp = if (PerformanceMode.lightUi) 0.dp else (AppSettings.bgBlur * 28f).dp
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = AppSettings.bgOpacity }.then(if (blurDp > 0.dp && Build.VERSION.SDK_INT >= 31) Modifier.blur(blurDp) else Modifier)) {
            when (mode) {
                BackdropStore.IMAGE -> StillImage(f)
                BackdropStore.ANIMATED -> AnimatedImage(f, animate)
                BackdropStore.VIDEO -> LoopVideo(f, animate)
            }
        }
        // Oscurecer (o aclarar en modo claro) para que el texto siempre se lea bien.
        Box(Modifier.fillMaxSize().background((if (dark) Color.Black else Color.White).copy(alpha = AppSettings.bgDim)))
    }
}

@Composable
private fun StillImage(f: File) {
    val bmp by produceState<Bitmap?>(null, f.name) {
        value = withContext(Dispatchers.IO) {
            // Se reduce al tamaño de pantalla: no hace falta cargar una foto de 12 MP completa.
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / (s * 2) >= 1600 && o.outHeight / (s * 2) >= 1600) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    }
    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
}

/** GIF / WebP animado con el decodificador nativo de Android (9+): sin librerías extra. */
@Composable
private fun AnimatedImage(f: File, playing: Boolean) {
    if (Build.VERSION.SDK_INT < 28) { StillImage(f); return }
    val drawable by produceState<android.graphics.drawable.Drawable?>(null, f.name) {
        value = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { dec, info, _ ->
                    // Reducir al decodificar: un GIF grande ocuparía muchísima memoria fotograma a fotograma.
                    val maxSide = 720
                    val w = info.size.width; val h = info.size.height
                    if (w > maxSide || h > maxSide) { val k = maxSide.toFloat() / maxOf(w, h); dec.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1)) }
                }
            } catch (e: Exception) { null }
        }
    }
    val d = drawable ?: return
    AndroidView(
        factory = { c ->
            android.widget.ImageView(c).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                setImageDrawable(d)
                (d as? AnimatedImageDrawable)?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE }
            }
        },
        update = { v ->
            val a = d as? AnimatedImageDrawable
            if (v.drawable !== d) v.setImageDrawable(d)
            if (playing && AppSettings.motion) a?.start() else a?.stop()
        },
        onRelease = { (it.drawable as? AnimatedImageDrawable)?.stop(); it.setImageDrawable(null) },
        modifier = Modifier.fillMaxSize()
    )
}

/** Video corto en bucle, sin sonido y sin tomar el foco de audio (no interrumpe la música). */
@Composable
private fun LoopVideo(f: File, playing: Boolean) {
    val holder = remember(f.name) { VideoHolder(f) }
    DisposableEffect(holder) { onDispose { holder.release() } }
    AndroidView(
        factory = { c ->
            TextureView(c).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { holder.attach(this@apply, Surface(st)) }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { holder.fit(this@apply) }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { holder.detach(); return true }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        update = { holder.setPlaying(playing && AppSettings.motion) },
        modifier = Modifier.fillMaxSize()
    )
}

private class VideoHolder(private val f: File) {
    private var mp: MediaPlayer? = null
    private var ready = false
    private var want = true

    fun attach(view: TextureView, surface: Surface) {
        release()
        try {
            mp = MediaPlayer().apply {
                setDataSource(f.path)
                setSurface(surface)
                isLooping = true
                setVolume(0f, 0f)                       // sin sonido
                setOnPreparedListener { ready = true; fit(view); if (want) start() }
                setOnErrorListener { _, _, _ -> ready = false; true }
                prepareAsync()
            }
        } catch (e: Exception) { mp = null }
    }

    /** Recorta el video para llenar la pantalla (como "centerCrop"). */
    fun fit(view: TextureView) {
        val p = mp ?: return
        val vw = p.videoWidth.toFloat(); val vh = p.videoHeight.toFloat()
        val w = view.width.toFloat(); val h = view.height.toFloat()
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return
        val s = maxOf(w / vw, h / vh)
        val m = android.graphics.Matrix()
        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f)
        view.setTransform(m)
    }

    fun setPlaying(on: Boolean) {
        want = on
        val p = mp ?: return
        try { if (ready) { if (on && !p.isPlaying) p.start() else if (!on && p.isPlaying) p.pause() } } catch (e: Exception) { }
    }

    fun detach() { try { mp?.setSurface(null) } catch (e: Exception) { } }
    fun release() { ready = false; try { mp?.release() } catch (e: Exception) { }; mp = null }
}
