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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Exporta el video de una cancion en segundo plano, con una notificacion de progreso.
 *
 * El trabajo vive aqui y no en la pantalla: se puede cerrar la hoja, cambiar de cancion o apagar la pantalla y el
 * video sigue armandose. La pantalla solo mira [ExportState].
 *
 * No se graba nada en tiempo real: los fotogramas se dibujan y se codifican tan rapido como aguante el telefono, asi
 * que una cancion de cuatro minutos tarda mucho menos que cuatro minutos.
 */
class ExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null
    private var pantalla: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ExportState.cancelado = true
            work?.cancel()
            ExportState.marcarCancelado()
            parar()
            return START_NOT_STICKY
        }
        val pedido = intent?.let { ExportRequest.from(it) }
        if (pedido == null) { stopSelf(); return START_NOT_STICKY }

        // Android exige startForeground enseguida, antes de cualquier trabajo pesado.
        startInForeground(buildNotification(pedido.titulo, pedido.artista, 0f, "Preparando…", true))
        if (work?.isActive == true) return START_NOT_STICKY          // ya hay una exportacion en marcha

        ExportState.reiniciar()
        ExportState.activo = true
        ExportState.titulo = pedido.titulo
        ExportState.etapa = "Preparando…"
        ExportState.cancelado = false
        tomarPantalla()

        work = scope.launch {
            try {
                val track = pedido.toTrack()
                val letras = withContext(Dispatchers.IO) {
                    runCatching { Lyrics.resolve(applicationContext, track, AppSettings.lyricsOnline, AppSettings.lyricsProviders())?.lines }
                        .getOrNull().orEmpty()
                }
                val spec = withContext(Dispatchers.IO) { runCatching { readTrackAudioSpec(applicationContext, track) }.getOrNull() }
                val temporal = File(cacheDir, "export_${System.currentTimeMillis()}.mp4")
                val ajustes = pedido.ajustes().let { a ->
                    if (a.duracionMs > 0L) a
                    else {
                        val real = withContext(Dispatchers.IO) { duracionReal(applicationContext, track) }
                        a.copy(desdeMs = 0L, hastaMs = real)
                    }
                }
                if (ajustes.duracionMs <= 0L) error("No se pudo leer la duración de la canción")
                val ex = ExportadorVideo(applicationContext)
                ExportState.etapa = "Armando el video…"
                withContext(Dispatchers.IO) {
                    ex.exportar(track, letras, spec, ajustes, temporal, maxOf(pedido.duracionMs, ajustes.hastaMs)) { p ->
                        ExportState.progreso = p
                        ExportState.etapa = "Armando el video… ${(p * 100).toInt()} %"
                        avisar(pedido.titulo, pedido.artista, p, ExportState.etapa, true)
                    }
                }
                if (ExportState.cancelado) { temporal.delete(); return@launch }
                ExportState.etapa = "Guardando en la galería…"
                avisar(pedido.titulo, pedido.artista, 1f, ExportState.etapa, true)
                val uri = withContext(Dispatchers.IO) { guardarEnGaleria(applicationContext, temporal, pedido.nombreArchivo()) }
                temporal.delete()
                if (uri != null) {
                    ExportState.progreso = 1f
                    ExportState.uri = uri
                    ExportState.etapa = "Listo. Está en Galería › Movies › RMusic."
                    terminar(pedido.titulo, pedido.artista, true, ExportState.etapa)
                } else {
                    ExportState.error = "No se pudo guardar el video en la galería"
                    terminar(pedido.titulo, pedido.artista, false, ExportState.error!!)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                ExportState.marcarCancelado()
            } catch (e: Throwable) {
                ExportState.error = e.message ?: "No se pudo exportar el video"
                terminar(pedido.titulo, pedido.artista, false, ExportState.error!!)
            } finally {
                ExportState.activo = false
                soltarPantalla()
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limita el tiempo de los servicios dataSync: hay que parar y avisar, no morir sin explicacion. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ExportState.error = "Android detuvo la exportación por tardar demasiado. Prueba con una parte más corta."
        ExportState.activo = false
        work?.cancel()
        soltarPantalla()
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); soltarPantalla(); super.onDestroy() }

    // ───────── Pantalla encendida mientras se codifica ─────────
    private fun tomarPantalla() {
        if (pantalla?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        pantalla = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RMusic:exportar").apply {
            setReferenceCounted(false)
            runCatching { acquire(3 * 60 * 60 * 1000L) }     // tope de seguridad: 3 h
        }
    }

    private fun soltarPantalla() {
        runCatching { if (pantalla?.isHeld == true) pantalla?.release() }
        pantalla = null
    }

    // ───────── Notificacion ─────────
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Exportar video", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progreso del video que se está exportando"
                setShowBadge(false)
            })
        }
    }

    private fun buildNotification(titulo: String, artista: String, progreso: Float, mensaje: String, corriendo: Boolean): Notification {
        ensureChannel()
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(if (corriendo) "Exportando: $titulo" else if (mensaje.startsWith("Listo")) "Video listo: $titulo" else "No se pudo exportar: $titulo")
            .setContentText(mensaje)
            .setSubText(artista)
            .setContentIntent(abrir)
            .setOnlyAlertOnce(true)
            .setOngoing(corriendo)
            .setAutoCancel(!corriendo)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (corriendo) {
            b.setProgress(100, (progreso.coerceIn(0f, 1f) * 100).toInt(), progreso <= 0f)
            val cancelar = PendingIntent.getService(
                this, 1, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(0, "Cancelar", cancelar)
        }
        return b.build()
    }

    private fun avisar(titulo: String, artista: String, progreso: Float, mensaje: String, corriendo: Boolean) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(ID_PROGRESS, buildNotification(titulo, artista, progreso, mensaje, corriendo))
        }
    }

    private fun terminar(titulo: String, artista: String, bien: Boolean, mensaje: String) {
        avisar(titulo, artista, if (bien) 1f else 0f, mensaje, false)
        parar()
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID_PROGRESS, n)
    }

    private fun parar() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH) else @Suppress("DEPRECATION") stopForeground(false)
        stopSelf()
    }

    companion object {
        const val CHANNEL = "exportar_video"
        const val ID_PROGRESS = 7201
        const val ACTION_CANCEL = "com.onda.player.EXPORT_CANCEL"

        /** Arranca la exportacion en segundo plano. La pantalla puede cerrarse: el trabajo sigue aqui. */
        fun start(context: Context, track: Track, ajustes: AjustesVideo) {
            val intent = ExportRequest.of(track, ajustes).writeTo(Intent(context, ExportService::class.java))
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ExportService::class.java).setAction(ACTION_CANCEL))
        }
    }
}

/** Lo minimo para exportar: viaja en el Intent sin depender de que Track sea serializable. */
internal data class ExportRequest(
    val uri: String,
    val titulo: String,
    val artista: String,
    val duracionMs: Long,
    val pistaId: Long = -1L,
    val ruta: String = "",
    val album: String = "",
    val albumId: Long = 0L,
    val ancho: Int,
    val alto: Int,
    val fps: Int,
    val desdeMs: Long,
    val duracionTramoMs: Long,
) {
    fun ajustes() = AjustesVideo(ancho, alto, fps, desdeMs, desdeMs + duracionTramoMs)

    /**
     * La pista con su identidad REAL. La letra se busca y se guarda en caché por el id de la pista, y el .lrc de al lado
     * por su ruta: con id -1 todas las canciones compartían la misma letra en caché y salía la de otra.
     */
    fun toTrack(): Track = Track(pistaId, titulo, artista, album, albumId, duracionMs, Uri.parse(uri), ruta, 0L, "", 0, 0L)

    fun nombreArchivo(): String {
        val limpio = (titulo + " - " + artista).replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifBlank { "RMusic" }
        return limpio.take(85).trimEnd('.', ' ') + ".mp4"   // se recorta el nombre, nunca la extension
    }

    fun writeTo(intent: Intent): Intent = intent
        .putExtra(K_URI, uri).putExtra(K_TITULO, titulo).putExtra(K_ARTISTA, artista)
        .putExtra(K_ID, pistaId).putExtra(K_RUTA, ruta).putExtra(K_ALBUM, album).putExtra(K_ALBUM_ID, albumId)
        .putExtra(K_DURACION, duracionMs).putExtra(K_ANCHO, ancho).putExtra(K_ALTO, alto)
        .putExtra(K_FPS, fps).putExtra(K_DESDE, desdeMs).putExtra(K_TRAMO, duracionTramoMs)

    companion object {
        private const val K_ID = "x_id"
        private const val K_RUTA = "x_ruta"
        private const val K_ALBUM = "x_album"
        private const val K_ALBUM_ID = "x_album_id"
        private const val K_URI = "x_uri"
        private const val K_TITULO = "x_titulo"
        private const val K_ARTISTA = "x_artista"
        private const val K_DURACION = "x_duracion"
        private const val K_ANCHO = "x_ancho"
        private const val K_ALTO = "x_alto"
        private const val K_FPS = "x_fps"
        private const val K_DESDE = "x_desde"
        private const val K_TRAMO = "x_tramo"

        fun of(t: Track, a: AjustesVideo) = ExportRequest(
            uri = t.uri.toString(), titulo = t.title, artista = t.artist, duracionMs = t.durationMs,
            pistaId = t.id, ruta = t.path, album = t.album, albumId = t.albumId,
            ancho = a.ancho, alto = a.alto, fps = a.fps, desdeMs = a.desdeMs, duracionTramoMs = a.duracionMs,
        )

        /** null si al Intent le falta algo imprescindible. */
        fun from(intent: Intent): ExportRequest? {
            val uri = intent.getStringExtra(K_URI)?.takeIf { it.isNotBlank() } ?: return null
            val ancho = intent.getIntExtra(K_ANCHO, 0)
            val alto = intent.getIntExtra(K_ALTO, 0)
            val fps = intent.getIntExtra(K_FPS, 0)
            if (ancho <= 0 || alto <= 0 || fps <= 0) return null
            val tramo = intent.getLongExtra(K_TRAMO, 0L)
            // tramo 0 es valido: la cancion puede no traer duracion y entonces se usa el archivo entero.
            return ExportRequest(
                uri = uri,
                titulo = intent.getStringExtra(K_TITULO).orEmpty().ifBlank { "RMusic" },
                artista = intent.getStringExtra(K_ARTISTA).orEmpty(),
                duracionMs = intent.getLongExtra(K_DURACION, tramo),
                pistaId = intent.getLongExtra(K_ID, -1L),
                ruta = intent.getStringExtra(K_RUTA).orEmpty(),
                album = intent.getStringExtra(K_ALBUM).orEmpty(),
                albumId = intent.getLongExtra(K_ALBUM_ID, 0L),
                ancho = ancho, alto = alto, fps = fps,
                desdeMs = intent.getLongExtra(K_DESDE, 0L).coerceAtLeast(0L),
                duracionTramoMs = tramo,
            )
        }
    }
}

/**
 * Lo que la pantalla necesita saber de la exportacion. Vive fuera del servicio para que la hoja pueda cerrarse y
 * volver a abrirse sin perder el avance.
 */
object ExportState {
    var activo by mutableStateOf(false)
    var progreso by mutableStateOf(0f)
    var etapa by mutableStateOf("")
    var titulo by mutableStateOf("")
    var uri by mutableStateOf<Uri?>(null)
    var error by mutableStateOf<String?>(null)
    @Volatile var cancelado: Boolean = false

    fun reiniciar() {
        progreso = 0f; etapa = ""; uri = null; error = null; cancelado = false
    }

    fun marcarCancelado() {
        activo = false
        etapa = "Exportación cancelada"
        cancelado = true
    }
}

/** Duración real del archivo, para cuando la pista llega sin ella. */
internal fun duracionReal(ctx: Context, t: Track): Long = runCatching {
    val r = android.media.MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, t.uri)
        r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } finally { runCatching { r.release() } }
}.getOrDefault(0L)
