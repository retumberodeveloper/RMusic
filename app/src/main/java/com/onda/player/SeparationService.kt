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
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow

/**
 * Separa la cancion en segundo plano, con una notificacion de progreso.
 *
 * Es un servicio en primer plano para que Android no lo mate al salir de la app, y el trabajo vive aqui y no en la
 * pantalla: se puede cerrar la hoja o cambiar de cancion y la separacion sigue. La pantalla solo mira [SeparationState].
 */
class SeparationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) { cancelWork(); return START_NOT_STICKY }
        val data = intent?.let { SeparationRequest.from(it) }
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        // Android exige llamar a startForeground enseguida: se hace antes de cualquier trabajo pesado.
        startInForeground(buildNotification(data.title, data.artist, 0f, "Preparando…", running = true))
        if (work?.isActive == true) return START_NOT_STICKY       // ya hay una: no se lanza otra
        val track = data.toTrack()
        work = scope.launch {
            val salida = runSeparation(data.trackId, data.title, data.artist, RealSeparationSteps(applicationContext, track, data.ultra))
            // Al terminar se apuntan las pistas para que el reproductor pueda usar "Quitar voz" y "Quitar instrumental".
            if (salida == SeparationOutcome.Done) {
                (SeparationState.job?.phase as? SeparationPhase.Done)?.let { d ->
                    Stems.save(applicationContext, data.trackId, d.vocalUri, d.instrumentalUri)
                }
            }
            watcher?.cancel()
            showFinal()
            stopForegroundKeepingNotification()
        }
        watcher = scope.launch { watchProgress(data) }
        return START_NOT_STICKY
    }

    private suspend fun watchProgress(data: SeparationRequest) {
        snapshotFlow { SeparationState.job }.distinctUntilChanged().collectLatest { job ->
            val phase = job?.phase as? SeparationPhase.Running ?: return@collectLatest
            notifyUpdate(buildNotification(data.title, data.artist, phase.progress, phase.message, running = true))
        }
    }

    private fun showFinal() {
        val job = SeparationState.job ?: return
        val n = when (val p = job.phase) {
            is SeparationPhase.Done -> buildNotification(job.title, job.artist, 1f, "Listo. Las dos pistas están en Música/RMusic Stems.", running = false)
            is SeparationPhase.Failed -> buildNotification(job.title, job.artist, 0f, p.message, running = false)
            else -> return
        }
        notifyUpdate(n, ID_RESULT)
    }

    private fun cancelWork() { work?.cancel() }

    /** Android 15 limita el tiempo de los servicios dataSync: hay que parar enseguida o la app se cierra con un error. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        SeparationState.fail("Android detuvo la separación por tardar demasiado. Vuelve a intentarlo.")
        cancelWork()
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    // ───────── Notificacion ─────────
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Separar voz e instrumental", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progreso de la separación de voz e instrumental"
                setShowBadge(false)
            })
        }
    }

    private fun buildNotification(title: String, artist: String, progress: Float, message: String, running: Boolean): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("Separando: $title")
            .setContentText(message)
            .setSubText(artist)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(running)
            .setAutoCancel(!running)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (running) {
            b.setProgress(100, (progress.coerceIn(0f, 1f) * 100).toInt(), progress <= 0f)
            val cancel = PendingIntent.getService(
                this, 1, Intent(this, SeparationService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(0, "Cancelar", cancel)
        } else {
            b.setContentTitle(if (message.startsWith("Listo")) "Separación terminada: $title" else "No se pudo separar: $title")
        }
        return b.build()
    }

    private fun startInForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID_PROGRESS, n)
    }

    private fun notifyUpdate(n: Notification, id: Int = ID_PROGRESS) {
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    private fun stopForegroundKeepingNotification() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    companion object {
        const val CHANNEL = "separacion"
        const val ID_PROGRESS = 7101
        const val ID_RESULT = 7102
        const val ACTION_CANCEL = "com.onda.player.SEPARATION_CANCEL"

        /** Arranca (o continua) la separacion de esta cancion en segundo plano. */
        fun start(context: Context, track: Track, ultra: Boolean = false) {
            val intent = SeparationRequest.of(track, ultra).writeTo(Intent(context, SeparationService::class.java))
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, SeparationService::class.java).setAction(ACTION_CANCEL))
        }
    }
}

/** Lo minimo de una cancion que hace falta para separarla; viaja en el Intent sin depender de que Track sea serializable. */
internal data class SeparationRequest(val trackId: Long, val title: String, val artist: String, val uri: String, val durationMs: Long, val ultra: Boolean = false) {
    fun writeTo(intent: Intent): Intent = intent
        .putExtra(K_ID, trackId).putExtra(K_TITLE, title).putExtra(K_ARTIST, artist)
        .putExtra(K_URI, uri).putExtra(K_DURATION, durationMs).putExtra(K_ULTRA, ultra)

    fun toTrack(): Track = Track(trackId, title, artist, "", 0L, durationMs, Uri.parse(uri), "", 0L, "", 0, 0L)

    companion object {
        private const val K_ID = "track_id"; private const val K_TITLE = "title"; private const val K_ARTIST = "artist"
        private const val K_URI = "uri"; private const val K_DURATION = "duration"; private const val K_ULTRA = "ultra"
        fun of(t: Track, ultra: Boolean = false) = SeparationRequest(t.id, t.title, t.artist, t.uri.toString(), t.durationMs, ultra)
        /** null si al Intent le falta algo imprescindible (por ejemplo, la URI del audio). */
        fun from(intent: Intent): SeparationRequest? {
            val uri = intent.getStringExtra(K_URI)?.takeIf { it.isNotBlank() } ?: return null
            if (!intent.hasExtra(K_ID)) return null
            return SeparationRequest(
                intent.getLongExtra(K_ID, 0L), intent.getStringExtra(K_TITLE).orEmpty(),
                intent.getStringExtra(K_ARTIST).orEmpty(), uri, intent.getLongExtra(K_DURATION, 0L), intent.getBooleanExtra(K_ULTRA, false)
            )
        }
    }
}
