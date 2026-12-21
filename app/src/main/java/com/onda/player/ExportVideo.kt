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
        progreso: (Float) -> Unit,
    ): File {
        cancelado = false
        val escena = Escena(
            titulo = track.title,
            artista = track.artist,
            calidad = calidadTexto(spec),
            portada = Covers.loadForNotification(ctx, track.uri),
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
                pintar(lienzo, escena, ms - ajustes.desdeMs, ms)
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

    internal fun pintar(c: Canvas, escena: Escena, tMs: Long, cancionMs: Long) {
        val w = c.width.toFloat()
        val h = c.height.toFloat()

        // Fondo: negro con la portada muy difuminada detrás.
        c.drawColor(Color.BLACK)
        escena.portada?.let { p ->
            pincel.reset(); pincel.isAntiAlias = true; pincel.alpha = 46
            pincel.shader = null
            val lado = max(w, h)
            val r = RectF((w - lado) / 2f, (h - lado) / 2f, (w + lado) / 2f, (h + lado) / 2f)
            c.drawBitmap(p, null, r, pincel)
        }
        pincel.reset(); pincel.isAntiAlias = true
        pincel.shader = LinearGradient(0f, 0f, 0f, h, Color.parseColor("#F20A0A0F"), Color.parseColor("#FA05050A"), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, pincel)
        pincel.shader = null

        val (avance, escala) = logoEn(tMs)
        val alfa = min(1f, tMs / 350f)

        // Portada y textos: entran cuando el logo ya va de camino.
        val entrada = ((tMs - 900f) / 600f).coerceIn(0f, 1f)
        if (entrada > 0f) {
            val ladoArte = h * 0.52f
            val arte = RectF(w * 0.06f, h * 0.20f, w * 0.06f + ladoArte, h * 0.20f + ladoArte)
            pincel.alpha = (255 * entrada).toInt()
            pincel.color = Color.parseColor("#22FFFFFF")
            c.drawRoundRect(arte, ladoArte * 0.06f, ladoArte * 0.06f, pincel)
            val p = escena.portada
            if (p != null) {
                c.save(); c.clipRect(arte)
                val r = RectF(arte)
                val lado = min(r.width(), r.height())
                val cuadrada = RectF(r.centerX() - lado / 2f, r.centerY() - lado / 2f, r.centerX() + lado / 2f, r.centerY() + lado / 2f)
                c.drawBitmap(p, null, cuadrada, pincel)
                c.restore()
            }

            val xTexto = arte.right + w * 0.035f
            val anchoTexto = w * 0.40f
            pincelNegrita.color = Color.WHITE
            pincelNegrita.textSize = h * 0.052f
            pincelNegrita.alpha = (255 * entrada).toInt()
            dibujarRecortado(c, escena.titulo, xTexto, arte.top + h * 0.06f, anchoTexto, pincelNegrita, 2)

            pincelTexto.color = Color.parseColor("#B3FFFFFF")
            pincelTexto.textSize = h * 0.032f
            pincelTexto.alpha = (255 * entrada).toInt()
            dibujarRecortado(c, escena.artista, xTexto, arte.top + h * 0.115f, anchoTexto, pincelTexto, 1)

            // Barra de progreso con los tiempos.
            val barraY = arte.top + h * 0.185f
            val barra = RectF(xTexto, barraY, xTexto + anchoTexto, barraY + h * 0.008f)
            pincel.color = Color.parseColor("#3DFFFFFF")
            c.drawRoundRect(barra, barra.height() / 2f, barra.height() / 2f, pincel)
            val total = escena.duracionMs.coerceAtLeast(1L)
            val avanceCancion = (cancionMs - escena.inicioMs).toFloat() / total
            val lleno = barra.width() * avanceCancion.coerceIn(0f, 1f)
            pincel.color = Color.WHITE
            c.drawRoundRect(RectF(barra.left, barra.top, barra.left + lleno, barra.bottom), barra.height() / 2f, barra.height() / 2f, pincel)

            pincelTexto.color = Color.parseColor("#8AFFFFFF")
            pincelTexto.textSize = h * 0.026f
            c.drawText(reloj((cancionMs - escena.inicioMs).coerceAtLeast(0L)), xTexto, barraY + h * 0.045f, pincelTexto)
            val fin = reloj(total)
            c.drawText(fin, xTexto + anchoTexto - pincelTexto.measureText(fin), barraY + h * 0.045f, pincelTexto)

            // Calidad del archivo, como se pidió.
            pincelTexto.color = Color.parseColor("#99FFFFFF")
            pincelTexto.textSize = h * 0.024f
            c.drawText(escena.calidad, xTexto, barraY + h * 0.085f, pincelTexto)
        }

        // Letra a la derecha, palabra por palabra.
        if (entrada > 0f && escena.lineas.isNotEmpty()) {
            val colX = w * 0.55f
            val colAncho = w * 0.36f
            val idx = lineaActiva(escena.lineas, cancionMs)
            val centroY = h * 0.52f
            val alto = h * 0.062f
            val visibles = 4
            pincelTexto.alpha = (255 * entrada).toInt()
            for (k in -visibles..visibles) {
                val i = idx + k
                if (i < 0 || i >= escena.lineas.size) continue
                val linea = escena.lineas[i]
                val activa = i == idx
                val y = centroY + k * alto
                val desvanecer = (1f - abs(k) / (visibles + 1f)).coerceIn(0.15f, 1f)
                if (activa) {
                    pintarLineaKaraoke(c, linea, cancionMs, colX, y, colAncho, h, desvanecer)
                } else {
                    pincelTexto.color = Color.argb((255 * 0.42f * desvanecer * entrada).toInt(), 255, 255, 255)
                    pincelTexto.textSize = h * 0.032f
                    dibujarRecortado(c, linea.text, colX, y, colAncho, pincelTexto, 2)
                }
            }
        }

        // Puntos de página a la derecha.
        if (entrada > 0f) {
            val x = w * 0.955f
            val separacion = h * 0.035f
            val cy = h * 0.5f
            for (i in 0 until 5) {
                pincel.color = Color.argb(if (i == 2) (220 * entrada).toInt() else (70 * entrada).toInt(), 255, 255, 255)
                c.drawCircle(x, cy + (i - 2) * separacion, if (i == 2) h * 0.006f else h * 0.004f, pincel)
            }
        }

        // Logo: del centro a la esquina.
        escena.logo?.let { logo ->
            val ladoGrande = h * 0.30f
            val lado = ladoGrande * escala
            val centroX = w / 2f
            val centroY = h / 2f
            val esquinaX = w * 0.06f + lado * 0.5f
            val esquinaY = h * 0.09f
            val cx = centroX + (esquinaX - centroX) * avance
            val cy = centroY + (esquinaY - centroY) * avance
            pincel.alpha = (255 * alfa).toInt()
            pincel.isFilterBitmap = true
            val r = RectF(cx - lado / 2f, cy - lado / 2f, cx + lado / 2f, cy + lado / 2f)
            c.drawBitmap(logo, null, r, pincel)
            pincel.isFilterBitmap = false
        }
    }

    /** Pinta el verso activo: lo ya cantado en color y lo que falta en blanco. */
    private fun pintarLineaKaraoke(
        c: Canvas,
        linea: LrcLine,
        ms: Long,
        x: Float,
        y: Float,
        ancho: Float,
        h: Float,
        alfa: Float,
    ) {
        val palabras = linea.words
        if (palabras.isEmpty()) {
            pincelNegrita.color = Color.argb((255 * alfa).toInt(), 255, 255, 255)
            pincelNegrita.textSize = h * 0.038f
            dibujarRecortado(c, linea.text, x, y, ancho, pincelNegrita, 2)
            return
        }
        val activa = palabraActiva(palabras, ms)
        pincelNegrita.textSize = h * 0.038f
        var cursor = x
        val altoLinea = h * 0.048f
        for (i in palabras.indices) {
            val w = palabras[i]
            val texto = w.text + if (i < palabras.lastIndex) " " else ""
            val cantada = i <= activa
            pincelNegrita.color = if (cantada) Color.argb((255 * alfa).toInt(), 255, 255, 255)
            else Color.argb((120 * alfa).toInt(), 255, 255, 255)
            if (cursor + pincelNegrita.measureText(texto) > x + ancho) {
                cursor = x; /* verso largo: se corta en una línea nueva */
                c.drawText(texto, cursor, y + altoLinea, pincelNegrita)
                cursor += pincelNegrita.measureText(texto)
                continue
            }
            c.drawText(texto, cursor, y, pincelNegrita)
            cursor += pincelNegrita.measureText(texto)
        }
    }

    private fun dibujarRecortado(c: Canvas, texto: String, x: Float, y: Float, ancho: Float, p: Paint, maxLineas: Int) {
        val palabras = texto.split(' ')
        var linea = StringBuilder()
        var fila = 0
        val alto = p.textSize * 1.15f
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
