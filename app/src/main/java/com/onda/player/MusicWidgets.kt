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

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Widgets nativos de RMusic. Todos leen el estado real del Media3 Player del servicio,
 * y los botones envían comandos al mismo MediaSession que usa la app y Android Auto.
 */
object RMusicWidgets {
    private const val PREFS = "rmusic_widget_state"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_PLAYING = "playing"
    private const val KEY_SHUFFLE = "shuffle"
    private const val KEY_MEDIA_ID = "media_id"
    private const val KEY_ART_FILE = "art_file"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val artRequest = AtomicLong(0L)
    @Volatile private var lastArtKey: String = ""
    @Volatile private var cachedArtPath: String = ""
    @Volatile private var cachedArtModified: Long = -1L
    @Volatile private var cachedArt: Bitmap? = null

    /** Actualiza título, artista, estado y carátula desde el reproductor real. */
    fun refresh(context: Context, player: Player) {
        val app = context.applicationContext
        val item = player.currentMediaItem
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.trim().orEmpty().ifBlank { "RMusic" }
        val artist = metadata.artist?.toString()?.trim().orEmpty().ifBlank {
            if (item == null) "Tu música, a un toque" else "Artista desconocido"
        }
        val mediaId = item?.mediaId.orEmpty()
        val uri = item?.localConfiguration?.uri
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TITLE, title)
            .putString(KEY_ARTIST, artist)
            .putString(KEY_MEDIA_ID, mediaId)
            .putBoolean(KEY_PLAYING, player.isPlaying)
            .putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)
            .apply()

        renderAll(app)

        val artKey = "$mediaId|${uri?.toString().orEmpty()}"
        if (artKey == lastArtKey) return
        lastArtKey = artKey
        val request = artRequest.incrementAndGet()
        scope.launch {
            val bitmap = try {
                uri?.let { Covers.loadForNotification(app, it) }?.let { fitCover(it, 320) }
            } catch (_: Exception) { null }
            if (request != artRequest.get()) return@launch
            val file = File(app.cacheDir, "rmusic_widget_cover.jpg")
            try {
                if (bitmap != null) {
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                } else {
                    file.delete()
                }
            } catch (_: Exception) { }
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ART_FILE, if (bitmap != null && file.exists()) file.absolutePath else "")
                .apply()
            cachedArt = bitmap
            cachedArtPath = if (bitmap != null) file.absolutePath else ""
            cachedArtModified = file.lastModified()
            withContext(Dispatchers.Main) { renderAll(app) }
        }
    }

    private fun fitCover(source: Bitmap, maxSide: Int): Bitmap {
        val scale = minOf(maxSide.toFloat() / source.width, maxSide.toFloat() / source.height, 1f)
        if (scale >= 1f) return source
        return Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun coverFor(context: Context): Bitmap? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val path = prefs.getString(KEY_ART_FILE, "").orEmpty()
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        if (cachedArtPath == path && cachedArtModified == file.lastModified()) return cachedArt
        val options = BitmapFactory.Options().apply { inSampleSize = 2 }
        val loaded = try { BitmapFactory.decodeFile(path, options) } catch (_: Exception) { null }
        cachedArtPath = path
        cachedArtModified = file.lastModified()
        cachedArt = loaded
        return loaded
    }

    fun renderAll(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        updateProvider(app, manager, RMusicMiniWidgetProvider::class.java, R.layout.widget_music_mini, false)
        updateProvider(app, manager, RMusicCoverWidgetProvider::class.java, R.layout.widget_music_cover, false)
        updateProvider(app, manager, RMusicWideWidgetProvider::class.java, R.layout.widget_music_wide, true)
        updateProvider(app, manager, RMusicStudioWidgetProvider::class.java, R.layout.widget_music_studio, true)
    }

    private fun updateProvider(
        context: Context,
        manager: AppWidgetManager,
        provider: Class<out AppWidgetProvider>,
        layout: Int,
        showShuffle: Boolean
    ) {
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val title = prefs.getString(KEY_TITLE, "RMusic") ?: "RMusic"
        val artist = prefs.getString(KEY_ARTIST, "Tu música, a un toque") ?: "Tu música, a un toque"
        val playing = prefs.getBoolean(KEY_PLAYING, false)
        val shuffle = prefs.getBoolean(KEY_SHUFFLE, false)
        val cover = coverFor(context)
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, layout)
            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(R.id.widget_artist, artist)
            views.setTextViewText(R.id.widget_play, if (playing) "Ⅱ" else "▶")
            views.setTextViewText(R.id.widget_shuffle, if (shuffle) "🔀 ON" else "🔀")
            views.setViewVisibility(R.id.widget_shuffle, if (showShuffle) android.view.View.VISIBLE else android.view.View.GONE)
            views.setViewVisibility(R.id.widget_open, if (layout == R.layout.widget_music_studio) android.view.View.VISIBLE else android.view.View.GONE)
            if (cover != null) views.setImageViewBitmap(R.id.widget_cover, cover)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.rmusic_logo)
            views.setContentDescription(R.id.widget_play, if (playing) "Pausar música" else "Reproducir música")
            views.setContentDescription(R.id.widget_prev, "Canción anterior")
            views.setContentDescription(R.id.widget_next, "Canción siguiente")
            views.setContentDescription(R.id.widget_shuffle, if (shuffle) "Desactivar aleatorio" else "Activar aleatorio")
            views.setContentDescription(R.id.widget_open, "Abrir RMusic")
            views.setOnClickPendingIntent(R.id.widget_prev, actionIntent(context, id, WidgetCommand.PREVIOUS))
            views.setOnClickPendingIntent(R.id.widget_play, actionIntent(context, id, WidgetCommand.TOGGLE))
            views.setOnClickPendingIntent(R.id.widget_next, actionIntent(context, id, WidgetCommand.NEXT))
            views.setOnClickPendingIntent(R.id.widget_shuffle, actionIntent(context, id, WidgetCommand.SHUFFLE))
            views.setOnClickPendingIntent(R.id.widget_open, openAppIntent(context, id))
            views.setOnClickPendingIntent(R.id.widget_cover, openAppIntent(context, id))
            manager.updateAppWidget(id, views)
        }
    }

    private fun actionIntent(context: Context, widgetId: Int, command: String): PendingIntent {
        val intent = Intent(context, RMusicWidgetActionReceiver::class.java).apply {
            action = "${context.packageName}.WIDGET_${command}_$widgetId"
            putExtra(RMusicWidgetActionReceiver.EXTRA_COMMAND, command)
        }
        val requestCode = widgetId * 17 + command.hashCode().and(0x7fff)
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openAppIntent(context: Context, widgetId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context, 50000 + widgetId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

abstract class BaseRMusicWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        RMusicWidgets.renderAll(context)
    }
    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        RMusicWidgets.renderAll(context)
    }
}

class RMusicMiniWidgetProvider : BaseRMusicWidgetProvider()
class RMusicCoverWidgetProvider : BaseRMusicWidgetProvider()
class RMusicWideWidgetProvider : BaseRMusicWidgetProvider()
class RMusicStudioWidgetProvider : BaseRMusicWidgetProvider()

/** Reenvía los controles al MediaSession de Media3; no crea otro reproductor ni otra cola. */
class RMusicWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra(EXTRA_COMMAND) ?: return
        val app = context.applicationContext
        val pendingResult = goAsync()
        try {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val future = MediaController.Builder(app, token).buildAsync()
            future.addListener({
                var controller: MediaController? = null
                try {
                    controller = future.get()
                    when (command) {
                        WidgetCommand.PREVIOUS -> controller.seekToPrevious()
                        WidgetCommand.TOGGLE -> {
                            if (controller.isPlaying || controller.playWhenReady) controller.pause()
                            else if (controller.mediaItemCount > 0) controller.play()
                        }
                        WidgetCommand.NEXT -> controller.seekToNext()
                        WidgetCommand.SHUFFLE -> controller.shuffleModeEnabled = !controller.shuffleModeEnabled
                    }
                } catch (_: Exception) {
                    // Si el servicio todavía no está disponible, el siguiente toque puede volver a intentarlo.
                } finally {
                    controller?.release()
                    pendingResult.finish()
                }
            }, ContextCompat.getMainExecutor(app))
        } catch (_: Exception) {
            pendingResult.finish()
        }
    }

    companion object { const val EXTRA_COMMAND = "rmusic_widget_command" }
}

private object WidgetCommand {
    const val PREVIOUS = "previous"
    const val TOGGLE = "toggle"
    const val NEXT = "next"
    const val SHUFFLE = "shuffle"
}
