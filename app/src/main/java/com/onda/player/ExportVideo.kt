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
import android.graphics.BlurMaskFilter
import android.graphics.Path
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * «Exportar vídeo»: saca un MP4 de la canción con la portada, la letra palabra por palabra,
 * la barra de progreso y la calidad del archivo. No toca el reproductor: lee el archivo por su
 * cuenta, dibuja cada fotograma en un lienzo y lo entrega al codificador H.264 de la GPU.
 */

/** Lo que se puede elegir antes de exportar. */
data class AjustesVideo(
    val ancho: Int,
    val alto: Int,
    val fps: Int,
    val desdeMs: Long,
    val hastaMs: Long,
) {
    val duracionMs: Long get() = (hastaMs - desdeMs).coerceAtLeast(500L)
    val etiqueta: String get() = "${alto}P · ${fps} FPS"
}

enum class DuracionExport(val texto: String) {
    COMPLETA("Canción completa"),
    TREINTA("30 segundos"),
    SESENTA("60 segundos"),
    PERSONALIZADA("Personalizada"),
}

// ------------------------------------------------------------------ piezas puras (con pruebas)

/** Bitrate de vídeo razonable para el tamaño y los fotogramas pedidos. */
fun bitrateVideo(ancho: Int, alto: Int, fps: Int): Int {
    val base = if (alto >= 1080) 9_000_000 else 5_000_000
    return if (fps >= 60) base * 3 / 2 else base
}

/** Tramo que se va a exportar, sin salirse de la canción. */
fun tramoExport(duracionMs: Long, modo: DuracionExport, desdeMs: Long = 0L, hastaMs: Long = -1L): Pair<Long, Long> {
    val total = duracionMs.coerceAtLeast(1_000L)
    return when (modo) {
        DuracionExport.COMPLETA -> 0L to total
        DuracionExport.TREINTA -> 0L to min(30_000L, total)
        DuracionExport.SESENTA -> 0L to min(60_000L, total)
        DuracionExport.PERSONALIZADA -> {
            val desde = desdeMs.coerceIn(0L, (total - 1_000L).coerceAtLeast(0L))
            val hasta = if (hastaMs <= desde) min(total, desde + 30_000L) else hastaMs.coerceAtMost(total)
            desde to hasta.coerceAtLeast(desde + 1_000L)
        }
    }
}

/** Índice de la palabra que está sonando en ese instante, o -1 si el verso aún no empieza. */
fun palabraActiva(palabras: List<LrcWord>, ms: Long): Int {
    var idx = -1
    for (i in palabras.indices) if (ms >= palabras[i].startMs) idx = i
    return idx
}

/** Índice del verso que toca mostrar, o -1 si todavía no hay letra. */
fun lineaActiva(lineas: List<LrcLine>, ms: Long): Int {
    var idx = -1
    for (i in lineas.indices) if (ms >= lineas[i].ms) idx = i else break
    return idx
}

/** 2:18 */
fun reloj(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) / 1000L)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/**
 * Animación del logo: aparece en el centro, se queda un momento y se va a la esquina.
 * Devuelve el avance (0 = centro, 1 = esquina) y la escala, con una curva suave.
 */
fun logoEn(tMs: Long): Pair<Float, Float> {
    val quieto = 700L
    val viaje = 900L
    val t = (tMs - quieto).coerceIn(0L, viaje)
    val lineal = t.toFloat() / viaje
    val suave = lineal * lineal * (3f - 2f * lineal)          // suavizado de entrada y salida
    val escala = 1f + 0.15f * (1f - suave) - 0.45f * suave     // arranca grande y termina pequeño
    return suave to escala
}

/**
 * Punto de la lista donde está «la lectura»: un número de verso con decimales. Dentro de un verso se queda casi quieto y,
 * en los últimos [ventanaMs] antes del siguiente, se desliza suave hasta el siguiente. Es continua: nunca salta.
 */
fun posicionDeLectura(lineas: List<LrcLine>, tMs: Long, ventanaMs: Long): Float {
    if (lineas.isEmpty()) return 0f
    val activa = lineaActiva(lineas, tMs)
    if (activa < 0) return 0f
    if (activa >= lineas.lastIndex) return activa.toFloat()
    val siguiente = lineas[activa + 1].ms
    val inicioDesliz = siguiente - ventanaMs
    if (tMs <= inicioDesliz) return activa.toFloat()
    val x = ((tMs - inicioDesliz).toFloat() / ventanaMs).coerceIn(0f, 1f)
    return activa + x * x * (3f - 2f * x)
}

/**
 * Portada para el vídeo: la mayor que haya, hasta 1600 px. La de la notificación sale a 700 px y al estirarla a pantalla
 * completa se ve borrosa; el exportador la pide aparte para que el fondo salga nítido. No toca [Covers].
 */
internal fun portadaAltaResolucion(ctx: Context, t: Track): Bitmap? {
    fun decodificar(b: ByteArray, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var salto = 1
        while (o.outWidth / (salto * 2) >= maxPx && o.outHeight / (salto * 2) >= maxPx) salto *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply {
            inSampleSize = salto; inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    }
    // 1) La incrustada en el archivo, a su tamaño original (hasta 1600 px).
    runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, t.uri)
            r.embeddedPicture?.let { decodificar(it, 1600) }?.let { return it }
        } finally { runCatching { r.release() } }
    }
    // 2) Miniatura del sistema pidiendo el tamaño grande.
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        runCatching { ctx.contentResolver.loadThumbnail(t.uri, android.util.Size(1200, 1200), null) }.getOrNull()?.let { return it }
    }
    // 3) Último recurso: la misma de siempre.
    return Covers.loadForNotification(ctx, t.uri)
}

/** Una palabra ya colocada: su texto, dónde empieza y cuánto ha cantado (0..1) en este instante. */
internal class PalabraColocada(val texto: String, val x: Float, val y: Float, val avance: Float)

/**
 * Palabras de un verso con sus tiempos. Si la fuente trae tiempos por palabra se usan tal cual (sin los adlibs entre
 * paréntesis). Si solo trae el verso, se reparten por la longitud de cada palabra dentro de la ventana del verso:
 * así incluso las fuentes «por línea» se rellenan palabra a palabra y no de golpe.
 */
internal fun palabrasDelVerso(linea: LrcLine, siguienteMs: Long): List<LrcWord> {
    val (principal, _) = splitEcho(linea.text)
    val reales = palabrasSinEcos(linea.words).filter { it.text.isNotBlank() }
    if (reales.isNotEmpty()) return reales
    val ini = linea.ms.coerceAtLeast(0L)
    val fin = when {
        linea.endMs > ini -> linea.endMs
        siguienteMs > ini -> siguienteMs - 120L
        else -> ini + 3_500L
    }
    return tiemposTraducidos(emptyList(), principal.ifBlank { linea.text }, ini, fin)
}

/** Progreso (0..1) de una palabra en el instante [pos]. */
internal fun progresoPalabra(w: LrcWord, pos: Long): Float {
    if (pos <= w.startMs) return 0f
    val dur = (w.endMs - w.startMs).coerceAtLeast(120L)
    return ((pos - w.startMs).toFloat() / dur).coerceIn(0f, 1f)
}

/** Cache de la portada ya ajustada: se calcula una vez por tamaño y no en cada fotograma. */
private var ajustadaClave: Triple<Bitmap, Int, Int>? = null
private var ajustadaBitmap: Bitmap? = null

/**
 * Devuelve la portada a [lado] px de lado haciendo reducciones a la mitad (mucho más nítido que una sola reducción grande)
 * y, si es más pequeña que el destino, una ampliación suave. Se recuerda el último resultado.
 */
internal fun portadaAjustada(origen: Bitmap, lado: Int): Bitmap {
    val clave = Triple(origen, origen.generationId, lado)
    ajustadaClave?.let { if (it == clave) ajustadaBitmap?.let { b -> if (!b.isRecycled) return b } }
    var actual = origen
    // Se recorta al cuadrado central: la mitad izquierda del vídeo se llena sin deformar.
    val cuadrado = min(actual.width, actual.height)
    if (actual.width != actual.height) {
        actual = Bitmap.createBitmap(actual, (actual.width - cuadrado) / 2, (actual.height - cuadrado) / 2, cuadrado, cuadrado)
    }
    while (actual.width / 2 >= lado) {
        val m = Bitmap.createScaledBitmap(actual, actual.width / 2, actual.height / 2, true)
        if (actual !== origen) actual.recycle()
        actual = m
    }
    if (actual.width != lado) {
        val m = Bitmap.createScaledBitmap(actual, lado, lado, true)
        if (actual !== origen) actual.recycle()
        actual = m
    }
    ajustadaClave = clave; ajustadaBitmap = actual
    return actual
}

/** Texto de calidad que se pinta bajo la barra: «Hi-Res · 44.1 kHz · 320 kbps · MP3». */
fun calidadTexto(spec: TrackAudioSpec?): String = spec?.shortLabel ?: "Audio de la biblioteca"

// ------------------------------------------------------------------ exportador

/** Un trozo de audio ya codificado en AAC, listo para el muxer. */
private class MuestraAudio(val ptsUs: Long, val datos: ByteArray, val flags: Int)

/** Envuelve el codificador H.264: recibe el lienzo y entrega los fotogramas al muxer. */
private class PintorGpu(surface: Surface, ancho: Int, alto: Int) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var contexto: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programa = 0
    private var textura = 0
    private var aPos = 0
    private var aTex = 0
    private var uTex = 0
    private var texturaLista = false

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) error("Sin EGL")
        val atributos = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        EGL14.eglChooseConfig(display, atributos, 0, configs, 0, 1, num, 0)
        val config = configs[0] ?: error("Sin configuración EGL")
        contexto = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
        )
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, contexto)
        GLES20.glViewport(0, 0, ancho, alto)

        val vertex = compilar(GLES20.GL_VERTEX_SHADER,
            "attribute vec4 aPos; attribute vec2 aTex; varying vec2 vTex;" +
                "void main(){ gl_Position = aPos; vTex = aTex; }")
        val fragment = compilar(GLES20.GL_FRAGMENT_SHADER,
            "precision mediump float; varying vec2 vTex; uniform sampler2D uTex;" +
                "void main(){ gl_FragColor = texture2D(uTex, vTex); }")
        programa = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vertex); GLES20.glAttachShader(it, fragment); GLES20.glLinkProgram(it)
        }
        aPos = GLES20.glGetAttribLocation(programa, "aPos")
        aTex = GLES20.glGetAttribLocation(programa, "aTex")
        uTex = GLES20.glGetUniformLocation(programa, "uTex")

        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        textura = tex[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textura)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun compilar(tipo: Int, codigo: String): Int =
        GLES20.glCreateShader(tipo).also { s ->
            GLES20.glShaderSource(s, codigo); GLES20.glCompileShader(s)
        }

    fun dibujar(foto: Bitmap, ptsNs: Long) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textura)
        if (!texturaLista) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, foto, 0)
            texturaLista = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, foto)
        }
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(programa)
        val quad = floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f
        )
        val buf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(quad).position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, buf)
        GLES20.glEnableVertexAttribArray(aTex)
        buf.position(2)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, buf)
        GLES20.glUniform1i(uTex, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ptsNs)
        EGL14.eglSwapBuffers(display, eglSurface)
    }

    fun cerrar() {
        runCatching { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        runCatching { EGL14.eglDestroySurface(display, eglSurface) }
        runCatching { EGL14.eglDestroyContext(display, contexto) }
        runCatching { EGL14.eglTerminate(display) }
    }
}

/** Todo lo que se pinta en el vídeo, resuelto una vez. */
internal class Escena(
    val titulo: String,
    val artista: String,
    val calidad: String,
    val portada: Bitmap?,
    val logo: Bitmap?,
    val lineas: List<LrcLine>,
    val inicioMs: Long,
    val duracionMs: Long,
    val indice: Int,
    val total: Int,
)

class ExportadorVideo(private val ctx: Context) {

    @Volatile var cancelado = false

    /**
     * Exporta a un MP4 en [destino]. [progreso] recibe 0..1. Devuelve el archivo escrito.
     * Se llama desde un hilo de fondo: nunca desde la interfaz.
     */
    fun exportar(
        track: Track,
        letras: List<LrcLine>,
        spec: TrackAudioSpec?,
        ajustes: AjustesVideo,
        destino: File,
        totalCancionMs: Long,
        progreso: (Float) -> Unit,
    ): File {
        cancelado = false
        val escena = Escena(
            titulo = track.title,
            artista = track.artist,
            calidad = calidadTexto(spec),
            portada = portadaAltaResolucion(ctx, track),
            logo = BitmapFactory.decodeResource(ctx.resources, R.drawable.rmusic_logo),
            lineas = letras,
            inicioMs = ajustes.desdeMs,
            duracionMs = ajustes.duracionMs,
            indice = 0,
            total = 1,
        )

        // 1) El audio primero: se decodifica el archivo y se recodifica en AAC (ligero, cabe en memoria).
        val audio = codificarAudio(track, ajustes)

        // 2) El vídeo: cada fotograma se dibuja y se manda a la GPU.
        val formatoVideo = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ajustes.ancho, ajustes.alto).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateVideo(ajustes.ancho, ajustes.alto, ajustes.fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, ajustes.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codificador = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codificador.configure(formatoVideo, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val superficie = codificador.createInputSurface()
        codificador.start()
        val pintor = PintorGpu(superficie, ajustes.ancho, ajustes.alto)

        val lienzoBitmap = Bitmap.createBitmap(ajustes.ancho, ajustes.alto, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(lienzoBitmap)

        val muxer = MediaMuxer(destino.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var pistaVideo = -1
        var pistaAudio = -1
        var muxerAbierto = false
        var audioEscrito = 0

        val info = MediaCodec.BufferInfo()
        val fps = ajustes.fps.toLong()
        val fotogramas = (ajustes.duracionMs * fps / 1000L).coerceAtLeast(1L)

        try {
            var i = 0L
            while (i < fotogramas) {
                if (cancelado) break
                val ms = ajustes.desdeMs + i * 1000L / fps
                pintar(lienzo, escena, ms - ajustes.desdeMs, ms, totalCancionMs)
                pintor.dibujar(lienzoBitmap, (i * 1_000_000_000L) / fps)

                // Sacar lo que el codificador ya tiene listo.
                while (true) {
                    val salida = codificador.dequeueOutputBuffer(info, 0)
                    if (salida == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (salida == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerAbierto) {
                            pistaVideo = muxer.addTrack(codificador.outputFormat)
                            pistaAudio = muxer.addTrack(audio.formato)
                            muxer.start()
                            muxerAbierto = true
                        }
                        continue
                    }
                    if (salida < 0) continue
                    val buf = codificador.getOutputBuffer(salida) ?: continue
                    if (info.size > 0 && muxerAbierto && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        muxer.writeSampleData(pistaVideo, buf, info)
                        // Intercalar el audio que ya toca, para que el MP4 quede bien ordenado.
                        while (audioEscrito < audio.muestras.size && audio.muestras[audioEscrito].ptsUs <= info.presentationTimeUs) {
                            val m = audio.muestras[audioEscrito]
                            val b = ByteBuffer.wrap(m.datos)
                            val bi = MediaCodec.BufferInfo()
                            bi.set(0, m.datos.size, m.ptsUs, m.flags)
                            muxer.writeSampleData(pistaAudio, b, bi)
                            audioEscrito++
                        }
                    }
                    codificador.releaseOutputBuffer(salida, false)
                }
                i++
                if (i % 5 == 0L) progreso((i.toFloat() / fotogramas) * 0.97f)
            }

            // Cerrar el vídeo.
            codificador.signalEndOfInputStream()
            var fin = false
            var vueltas = 0
            while (!fin && vueltas++ < 20_000) {
                val salida = codificador.dequeueOutputBuffer(info, 10_000)
                if (salida == MediaCodec.INFO_TRY_AGAIN_LATER) continue
                if (salida == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerAbierto) {
                        pistaVideo = muxer.addTrack(codificador.outputFormat)
                        pistaAudio = muxer.addTrack(audio.formato)
                        muxer.start(); muxerAbierto = true
                    }
                    continue
                }
                if (salida < 0) continue
                val buf = codificador.getOutputBuffer(salida)
                if (buf != null && info.size > 0 && muxerAbierto) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    muxer.writeSampleData(pistaVideo, buf, info)
                }
                fin = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                codificador.releaseOutputBuffer(salida, false)
            }

            // Lo que quede de audio.
            while (muxerAbierto && audioEscrito < audio.muestras.size) {
                val m = audio.muestras[audioEscrito]
                val b = ByteBuffer.wrap(m.datos)
                val bi = MediaCodec.BufferInfo()
                bi.set(0, m.datos.size, m.ptsUs, m.flags)
                muxer.writeSampleData(pistaAudio, b, bi)
                audioEscrito++
            }
        } finally {
            runCatching { pintor.cerrar() }
            runCatching { codificador.stop() }
            runCatching { codificador.release() }
            runCatching { superficie.release() }
            runCatching { if (muxerAbierto) muxer.stop() }
            runCatching { muxer.release() }
            lienzoBitmap.recycle()
        }
        if (!muxerAbierto) error("El codificador de vídeo no arrancó en este teléfono")
        if (destino.length() < 10_000L) error("El vídeo salió vacío (${destino.length()} bytes)")
        progreso(1f)
        return destino
    }

    private class AudioListo(val formato: MediaFormat, val muestras: List<MuestraAudio>)

    /** Decodifica el tramo del archivo a PCM y lo recodifica en AAC. */
    private fun codificarAudio(track: Track, ajustes: AjustesVideo): AudioListo {
        val extractor = MediaExtractor()
        extractor.setDataSource(ctx, track.uri, null)
        var pista = -1
        var formato: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { pista = i; formato = f; break }
        }
        require(pista >= 0 && formato != null) { "El archivo no tiene audio" }
        extractor.selectTrack(pista)
        extractor.seekTo(ajustes.desdeMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val mime = formato.getString(MediaFormat.KEY_MIME)!!
        val tasa = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val canalesOrigen = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val canales = min(2, canalesOrigen)

        val decodificador = MediaCodec.createDecoderByType(mime)
        decodificador.configure(formato, null, null, 0)
        decodificador.start()

        val salidaAac = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, tasa, canales).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, if (tasa >= 44_100) 192_000 else 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val codificador = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codificador.configure(salidaAac, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codificador.start()

        val muestras = ArrayList<MuestraAudio>(4096)
        var formatoSalida: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        val limiteUs = (ajustes.desdeMs + ajustes.duracionMs) * 1000L
        var sinEntrada = false
        var terminado = false
        var ultimoPtsUs = 0L
        val reloj = ArrayList<Long>()          // tiempos del decodificador, para reetiquetar el AAC

        try {
            while (!terminado) {
                if (!sinEntrada) {
                    val entrada = decodificador.dequeueInputBuffer(10_000)
                    if (entrada >= 0) {
                        val buf = decodificador.getInputBuffer(entrada)!!
                        val leidos = extractor.readSampleData(buf, 0)
                        val tiempo = extractor.sampleTime
                        if (leidos < 0 || tiempo > limiteUs) {
                            decodificador.queueInputBuffer(entrada, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sinEntrada = true
                        } else {
                            decodificador.queueInputBuffer(entrada, 0, leidos, tiempo, 0)
                            extractor.advance()
                        }
                    }
                }
                var seguir = true
                while (seguir) {
                    val salida = decodificador.dequeueOutputBuffer(info, 0)
                    if (salida == MediaCodec.INFO_TRY_AGAIN_LATER) { seguir = false; continue }
                    if (salida < 0) continue
                    if (info.size > 0) {
                        val pcm = decodificador.getOutputBuffer(salida)!!
                        pcm.position(info.offset); pcm.limit(info.offset + info.size)
                        val desde = info.presentationTimeUs - ajustes.desdeMs * 1000L
                        if (desde >= 0) {
                            alimentar(codificador, pcm, desde, tasa, canalesOrigen, canales, reloj)
                            ultimoPtsUs = desde
                        }
                    }
                    decodificador.releaseOutputBuffer(salida, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { seguir = false; terminado = true }
                }
                // Recoger lo que el codificador AAC ya produjo.
                while (true) {
                    val salida = codificador.dequeueOutputBuffer(info, 0)
                    if (salida == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (salida == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { formatoSalida = codificador.outputFormat; continue }
                    if (salida < 0) continue
                    val buf = codificador.getOutputBuffer(salida)
                    if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val datos = ByteArray(info.size); buf.get(datos)
                        muestras.add(MuestraAudio(info.presentationTimeUs.coerceAtLeast(0L), datos, info.flags))
                    }
                    codificador.releaseOutputBuffer(salida, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { terminado = true; break }
                }
                if (sinEntrada && !terminado) {
                    // Cerrar la entrada del codificador AAC. En modo ByteBuffer no vale signalEndOfInputStream:
                    // eso es solo para los codificadores con superficie y lanzaba IllegalStateException.
                    val fin = codificador.dequeueInputBuffer(50_000)
                    if (fin >= 0) {
                        codificador.queueInputBuffer(fin, 0, 0, ultimoPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        terminado = true
                    }
                }
            }
            // Vaciar el codificador del todo.
            while (true) {
                val salida = codificador.dequeueOutputBuffer(info, 10_000)
                if (salida == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (salida == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { formatoSalida = codificador.outputFormat; continue }
                if (salida < 0) continue
                val buf = codificador.getOutputBuffer(salida)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val datos = ByteArray(info.size); buf.get(datos)
                    muestras.add(MuestraAudio(info.presentationTimeUs.coerceAtLeast(0L), datos, info.flags))
                }
                codificador.releaseOutputBuffer(salida, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        } finally {
            runCatching { decodificador.stop() }; runCatching { decodificador.release() }
            runCatching { codificador.stop() }; runCatching { codificador.release() }
            runCatching { extractor.release() }
        }
        val formatoFinal = formatoSalida ?: salidaAac
        return AudioListo(formatoFinal, muestras)
    }

    /** Mete PCM 16 bits al codificador AAC, con su tiempo. Si el archivo trae más de dos canales, se queda con los dos primeros. */
    private fun alimentar(
        codificador: MediaCodec,
        pcm: ByteBuffer,
        ptsUs: Long,
        tasa: Int,
        canalesOrigen: Int,
        canalesDestino: Int,
        reloj: MutableList<Long>,
    ) {
        var entrada = codificador.dequeueInputBuffer(10_000)
        var intentos = 0
        while (entrada < 0 && intentos++ < 20) {          // no se tira audio: se espera al codificador
            val sobra = codificador.dequeueOutputBuffer(android.media.MediaCodec.BufferInfo(), 5_000)
            if (sobra >= 0) codificador.releaseOutputBuffer(sobra, false)
            entrada = codificador.dequeueInputBuffer(10_000)
        }
        if (entrada < 0) return
        val destino = codificador.getInputBuffer(entrada)!!
        destino.clear()
        val bytes: Int
        if (canalesOrigen == canalesDestino) {
            val recorte = pcm.duplicate()
            val copia = min(destino.remaining(), recorte.remaining())
            recorte.limit(recorte.position() + copia)
            destino.put(recorte)
            bytes = copia
        } else {
            val corto = pcm.duplicate().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val cuadros = corto.remaining() / canalesOrigen
            val plano = ByteBuffer.allocate(cuadros * canalesDestino * 2).order(ByteOrder.LITTLE_ENDIAN)
            val salida = plano.asShortBuffer()
            for (i in 0 until cuadros) {
                for (c in 0 until canalesDestino) salida.put(corto.get(i * canalesOrigen + c))
            }
            destino.put(plano.array(), 0, plano.capacity())
            bytes = plano.capacity()
        }
        val muestrasPcm = bytes / 2 / canalesDestino
        codificador.queueInputBuffer(entrada, 0, bytes, ptsUs, 0)
        reloj.add(ptsUs + muestrasPcm * 1_000_000L / tasa)
    }

    // ---------------------------------------------------------------- dibujo del fotograma

    private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pincelTexto = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val pincelNegrita = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    /**
     * La escena, calcada de la pantalla del reproductor: la portada de fondo, título y artista arriba a la
     * izquierda, la carátula pequeña abajo, la barra de progreso con sus tiempos, la calidad del archivo y la
     * letra a la derecha corriendo suave, con la línea activa rellenándose letra por letra.
     */
    /**
     * Pinta un fotograma.
     * @param tMs    tiempo desde que EMPIEZA el vídeo (para el vuelo del logo).
     * @param posMs  posición en la CANCIÓN en este instante (para la letra, la barra y el tiempo que se ve).
     * @param totalMs duración de la CANCIÓN entera (el extremo derecho de la barra).
     */
    internal fun pintar(c: Canvas, escena: Escena, tMs: Long, posMs: Long, totalMs: Long) {
        val w = c.width.toFloat()
        val h = c.height.toFloat()
        val t = posMs.coerceAtLeast(0L)
        val cancionMs = totalMs

        // Medidas calcadas de la pantalla de referencia (fracciones del ancho y del alto).
        val mitad = w * 0.52f                 // la portada ocupa la mitad izquierda; la derecha es negra
        val margen = w * 0.073f

        // ---- Fondo: portada a todo color y nítida en la mitad izquierda; negro puro a la derecha.
        c.drawColor(Color.BLACK)
        escena.portada?.let { p0 ->
            val relleno = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply { isAntiAlias = true; isFilterBitmap = true }
            val lado = max(mitad, h)
            val origen = RectF(mitad / 2f - lado / 2f, h / 2f - lado / 2f, mitad / 2f + lado / 2f, h / 2f + lado / 2f)
            // La portada se ajusta UNA vez al tamaño exacto en que se va a ver: reducir de golpe una imagen grande con
            // un solo filtro pierde detalle, así que se baja a la mitad cuantas veces haga falta antes del último paso.
            val p = portadaAjustada(p0, lado.toInt())
            c.save(); c.clipRect(0f, 0f, mitad, h)
            c.drawBitmap(p, null, origen, relleno)
            // Oscurecido suave abajo para que el título se lea, como en la referencia.
            relleno.shader = LinearGradient(0f, h * 0.45f, 0f, h, Color.argb(0, 0, 0, 0), Color.argb(190, 0, 0, 0), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, mitad, h, relleno)
            c.restore()
            // Borde derecho de la portada: se funde con el negro en un tramo largo y con curva suave, y llega a negro
            // puro ANTES de donde acaba la imagen, así el negro de la derecha empalma sin ninguna línea de corte
            // (se nota sobre todo con portadas claras).
            val largo = w * 0.20f
            val ini0 = mitad - largo
            val paradas = floatArrayOf(0f, 0.12f, 0.28f, 0.46f, 0.64f, 0.80f, 0.92f, 1f)
            val alfas = intArrayOf(0, 14, 48, 105, 165, 218, 248, 255)     // curva tipo «smoothstep», sin arista al empezar
            val colores = IntArray(alfas.size) { Color.argb(alfas[it], 0, 0, 0) }
            val funde = Paint().apply {
                shader = LinearGradient(ini0, 0f, mitad, 0f, colores, paradas, Shader.TileMode.CLAMP)
            }
            c.drawRect(ini0, 0f, mitad + 1f, h, funde)
            // Y por debajo, el mismo oscurecimiento vertical de la zona del título también se funde con el borde.
        }

        // ---- Bloque inferior izquierdo: carátula pequeña, título, artista, corazón.
        val lado = h * 0.115f
        val carY = h * 0.575f
        val marco = RectF(margen, carY, margen + lado, carY + lado)
        if (escena.portada != null) {
            val clip = Path().apply { addRoundRect(marco, lado * 0.12f, lado * 0.12f, Path.Direction.CW) }
            c.save(); c.clipPath(clip)
            c.drawBitmap(escena.portada, null, marco, Paint(Paint.FILTER_BITMAP_FLAG).apply { isAntiAlias = true })
            c.restore()
        }

        val xTexto = margen + lado + w * 0.040f
        val anchoTexto = mitad - xTexto - w * 0.06f
        val pTitulo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = h * 0.047f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        }
        var titulo = escena.titulo.uppercase()
        while (pTitulo.measureText(titulo) > anchoTexto && pTitulo.textSize > h * 0.028f) pTitulo.textSize *= 0.94f
        if (pTitulo.measureText(titulo) > anchoTexto) {
            while (titulo.length > 3 && pTitulo.measureText("$titulo…") > anchoTexto) titulo = titulo.dropLast(1)
            titulo = "$titulo…"
        }
        c.drawText(titulo, xTexto, carY + lado * 0.40f, pTitulo)

        val pArtista = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 200, 205, 235); textSize = h * 0.034f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        var artista = escena.artista
        while (artista.length > 3 && pArtista.measureText(artista) > anchoTexto) artista = artista.dropLast(1)
        c.drawText(artista, xTexto, carY + lado * 0.90f, pArtista)

        // ---- Tiempos y barra de progreso, anchas, justo debajo del título.
        val pTiempo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = h * 0.030f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val tiempoY = h * 0.755f
        val barraIni = margen
        val barraFin = mitad - margen
        c.drawText(reloj(t), barraIni, tiempoY, pTiempo)
        val total = reloj(cancionMs)
        c.drawText(total, barraFin - pTiempo.measureText(total), tiempoY, pTiempo)

        // Barra de progreso: un rectángulo con esquinas redondeadas (no una línea con puntas que sobresalen). El carril
        // es oscuro y translúcido para que se lea igual sobre una portada clara que sobre una oscura, y el relleno
        // lleva una sombra fina para que el blanco no se pierda sobre blanco.
        val barraY = h * 0.775f
        val grosor = h * 0.0085f
        val radio = grosor / 2f
        val carril = RectF(barraIni, barraY - radio, barraFin, barraY + radio)
        c.drawRoundRect(carril, radio, radio, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 0, 0, 0) })
        c.drawRoundRect(carril, radio, radio, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(70, 255, 255, 255)
        })
        val avance = if (cancionMs > 0L) (t.toFloat() / cancionMs).coerceIn(0f, 1f) else 0f
        val largoLleno = (barraFin - barraIni) * avance
        if (largoLleno >= 1f) {
            val lleno = RectF(barraIni, barraY - radio, barraIni + max(largoLleno, grosor), barraY + radio)
            c.drawRoundRect(lleno, radio, radio, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                setShadowLayer(h * 0.004f, 0f, h * 0.0015f, Color.argb(150, 0, 0, 0))
            })
        }

        // ---- Calidad del audio: en el hueco donde estaban los controles.
        if (escena.calidad.isNotBlank()) {
            val pCal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 255, 255, 255); textSize = h * 0.032f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = 0.04f
            }
            val texto = escena.calidad
            val ancho = pCal.measureText(texto)
            val x0 = (barraIni + barraFin) / 2f - ancho / 2f
            val y0 = h * 0.865f
            val fondo = RectF(x0 - h * 0.026f, y0 - h * 0.048f, x0 + ancho + h * 0.026f, y0 + h * 0.022f)
            c.drawRoundRect(fondo, h * 0.035f, h * 0.035f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) })
            c.drawText(texto, x0, y0, pCal)
        }

        // ---- Letra: columna derecha, gruesa, la activa en blanco y el resto muy difuminado.
        val xLetra = w * 0.600f
        val anchoLetra = w * 0.335f
        val centroY = h * 0.600f
        val lineas = escena.lineas
        val activa = lineaActiva(lineas, t)

        if (lineas.isNotEmpty()) {
            val desde = if (activa >= 0) lineas[activa].ms else 0L
            val hasta = if (activa >= 0 && activa < lineas.lastIndex) lineas[activa + 1].ms else desde + 4_000L
            val dentro = if (hasta > desde) ((t - desde).toFloat() / (hasta - desde)).coerceIn(0f, 1f) else 1f

            // Todo es continuo: la posición avanza con el tiempo, y el tamaño, el brillo y el desenfoque dependen
            // solo de la distancia al punto de lectura. Así, al cambiar de verso no hay ningún salto.
            val ventana = 650L                                    // el deslizamiento entre versos dura 0,65 s
            val posicion = posicionDeLectura(lineas, t, ventana)
            val alturaVerso = h * 0.150f

            for (i in lineas.indices) {
                val d = i - posicion
                val cerca = abs(d)
                if (cerca > 3.4f) continue
                val foco = (1f - cerca).coerceIn(0f, 1f)          // 1 = en el punto de lectura, 0 = a un verso o más
                val foco2 = foco * foco * (3f - 2f * foco)
                val tam = h * (0.055f + 0.003f * foco2)
                val alfa = (70f + (255f - 70f) * foco2 + (150f - 70f) * (1f - foco2) * (1f - (cerca - 1f).coerceIn(0f, 1f))).toInt().coerceIn(40, 255)
                val desenfoque = tam * 0.16f * (1f - foco2) * (cerca.coerceAtMost(2.6f) / 2.6f + 0.35f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = tam
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    letterSpacing = -0.03f
                    color = Color.argb(alfa, 255, 255, 255)
                    if (desenfoque > 0.6f) maskFilter = BlurMaskFilter(desenfoque, BlurMaskFilter.Blur.NORMAL)
                }
                val y = centroY + d * alturaVerso

                if (foco2 > 0.02f) {
                    val siguienteMs = if (i < lineas.lastIndex) lineas[i + 1].ms else -1L
                    val palabras = palabrasDelVerso(lineas[i], siguienteMs)
                    val apagado = Paint(p).apply { color = Color.argb((120 * foco2 + alfa * (1f - foco2)).toInt().coerceIn(0, 255), 255, 255, 255); maskFilter = null }
                    val encendido = Paint(p).apply { color = Color.argb((255 * foco2 + alfa * (1f - foco2)).toInt().coerceIn(0, 255), 255, 255, 255); maskFilter = null }
                    val versoPasado = i < activa
                    val versoFuturo = i > activa
                    pintarVersoPorPalabras(c, palabras, t, xLetra, y, anchoLetra, apagado, encendido, versoPasado, versoFuturo)
                } else {
                    dibujarRecortado(c, lineas[i].text, xLetra, y, anchoLetra, p, 2)
                }
            }
        }

        // ---- Puntos de página a la derecha (el de arriba, activo).
        run {
            val xp = w * 0.985f
            val pp = Paint(Paint.ANTI_ALIAS_FLAG)
            for (k in 0 until 5) {
                val yk = h * 0.428f + k * h * 0.037f
                pp.color = if (k == 0) Color.WHITE else Color.argb(95, 255, 255, 255)
                c.drawCircle(xp, yk, if (k == 0) h * 0.0058f else h * 0.0045f, pp)
            }
        }

        // ---- Logo de RMusic: sale grande al centro y vuela a la esquina superior izquierda, libre de todo.
        val avanceLogo = logoEn(tMs.coerceAtLeast(0L)).first
        escena.logo?.let { logo ->
            val ladoGrande = h * 0.34f
            val ladoFinal = h * 0.105f
            val lado = ladoGrande + (ladoFinal - ladoGrande) * avanceLogo
            val cxIni = w / 2f
            val cyIni = h / 2f
            val cxFin = margen + ladoFinal / 2f
            val cyFin = h * 0.075f + ladoFinal / 2f
            val cx = cxIni + (cxFin - cxIni) * avanceLogo
            val cy = cyIni + (cyFin - cyIni) * avanceLogo
            val pl = Paint(Paint.FILTER_BITMAP_FLAG).apply { isAntiAlias = true; alpha = 255 }
            c.drawBitmap(logo, null, RectF(cx - lado / 2f, cy - lado / 2f, cx + lado / 2f, cy + lado / 2f), pl)
        }
    }

    /** Parte un verso largo en dos filas sin salirse de la columna. */
    /**
     * Pinta un verso palabra por palabra. Cada palabra tiene su tiempo; la ya cantada va en blanco pleno, las que faltan
     * apagadas y la que suena se rellena LETRA A LETRA (las letras cantadas en blanco, la actual con degradado, el resto
     * apagado), igual que el modo de letras de RMusic. Si el verso no cabe en una fila, baja de línea.
     */
    private fun pintarVersoPorPalabras(
        c: Canvas, palabras: List<LrcWord>, pos: Long, x: Float, y: Float, ancho: Float,
        apagado: Paint, encendido: Paint, yaPaso: Boolean, faltaPorCantar: Boolean,
    ) {
        if (palabras.isEmpty()) return
        val alto = apagado.textSize * 1.15f
        val espacio = apagado.measureText(" ")
        var cx = x
        var fila = 0
        for ((n, w) in palabras.withIndex()) {
            val ancho1 = apagado.measureText(w.text)
            if (cx + ancho1 > x + ancho && cx > x) { cx = x; fila++; if (fila >= 2) return }
            val py = y + fila * alto
            val prog = when {
                yaPaso -> 1f
                faltaPorCantar -> 0f
                else -> progresoPalabra(w, pos)
            }
            when {
                prog >= 1f -> c.drawText(w.text, cx, py, encendido)
                prog <= 0f -> c.drawText(w.text, cx, py, apagado)
                else -> {
                    // Letra a letra: las primeras en blanco, la actual con degradado, las demás apagadas.
                    val exacto = prog * w.text.length
                    val enteras = exacto.toInt().coerceIn(0, w.text.length)
                    val fraccion = exacto - enteras
                    val cantado = w.text.substring(0, enteras)
                    var px = cx
                    if (cantado.isNotEmpty()) { c.drawText(cantado, px, py, encendido); px += encendido.measureText(cantado) }
                    if (enteras < w.text.length) {
                        val actual = w.text[enteras].toString()
                        val mezcla = Paint(encendido).apply {
                            val a0 = apagado.alpha; val a1 = encendido.alpha
                            alpha = (a0 + (a1 - a0) * fraccion.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
                        }
                        c.drawText(actual, px, py, mezcla); px += apagado.measureText(actual)
                        val resto = w.text.substring(enteras + 1)
                        if (resto.isNotEmpty()) c.drawText(resto, px, py, apagado)
                    }
                }
            }
            cx += ancho1 + espacio
        }
    }

    private fun dibujarRecortado(c: Canvas, texto: String, x: Float, y: Float, ancho: Float, p: Paint, maxLineas: Int) {
        val palabras = texto.split(' ')
        var linea = StringBuilder()
        var fila = 0
        val alto = p.textSize * 1.12f
        for (w in palabras) {
            val prueba = if (linea.isEmpty()) w else "$linea $w"
            if (p.measureText(prueba) > ancho && linea.isNotEmpty()) {
                c.drawText(linea.toString(), x, y + fila * alto, p)
                fila++
                if (fila >= maxLineas) return
                linea = StringBuilder(w)
            } else {
                linea = StringBuilder(prueba)
            }
        }
        if (linea.isNotEmpty()) c.drawText(linea.toString(), x, y + fila * alto, p)
    }

}
