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
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Una canción en la cola de subida a la nube. */
data class CloudItem(
    val trackId: Long,
    val title: String,
    val artist: String,
    val uri: String,
    val size: Long,
    val state: Int = QUEUED,
    val sent: Long = 0L,
    val error: String = "",
) {
    companion object { const val QUEUED = 0; const val UPLOADING = 1; const val DONE = 2; const val FAILED = 3 }
    val progress: Float get() = if (size <= 0) 0f else (sent.toFloat() / size).coerceIn(0f, 1f)
}

/**
 * Cola de subidas visible en la pantalla "Cuenta y nube". Se guarda en disco (JSON) para que sobreviva
 * si Android cierra la app; las que estaban "subiendo" vuelven a "en cola" al reabrir.
 */
object CloudQueue {
    private const val PREFS = "rmusic_cloud_queue"
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    /** Modelo real. Solo se toca con [lock]; Compose NUNCA lo lee directamente. */
    private val model = ArrayList<CloudItem>()

    /**
     * Lo que ve la pantalla: una copia inmutable. Compose exige que su estado se escriba desde el hilo principal;
     * el subidor trabaja en otro hilo, por eso aquí solo se publica desde el principal (si ya estamos en él, al instante).
     */
    var items: List<CloudItem> by mutableStateOf(emptyList())
        private set

    private var lastProgressAt = 0L

    private fun publish() {
        val snap = synchronized(lock) { ArrayList(model) }
        if (Looper.myLooper() === Looper.getMainLooper()) items = snap else main.post { items = snap }
    }

    fun load(ctx: Context) {
        synchronized(lock) {
            model.clear()
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("q", null)
            if (raw != null) runCatching {
                val a = JSONArray(raw)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val st = o.optInt("state")
                    model.add(CloudItem(
                        o.getLong("id"), o.optString("title"), o.optString("artist"), o.optString("uri"), o.optLong("size"),
                        if (st == CloudItem.UPLOADING) CloudItem.QUEUED else st, 0L, o.optString("error"),
                    ))
                }
            }
        }
        publish()
    }

    /** Vacía la cola en memoria (la usan las pruebas y cerrar sesión). */
    fun reset() { synchronized(lock) { model.clear() }; publish() }

    private fun save(ctx: Context) {
        val a = JSONArray()
        model.forEach {
            a.put(JSONObject().put("id", it.trackId).put("title", it.title).put("artist", it.artist)
                .put("uri", it.uri).put("size", it.size).put("state", it.state).put("error", it.error))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("q", a.toString()).apply()
    }

    /** Añade canciones. Las que ya están hechas o en cola no se duplican. Devuelve cuántas se añadieron. */
    fun enqueue(ctx: Context, tracks: List<Track>): Int {
        var n = 0
        synchronized(lock) {
            for (t in tracks) {
                val i = model.indexOfFirst { it.trackId == t.id }
                if (i >= 0) {
                    val cur = model[i]
                    if (cur.state == CloudItem.FAILED) { model[i] = cur.copy(state = CloudItem.QUEUED, sent = 0, error = ""); n++ }
                    continue
                }
                model.add(CloudItem(t.id, t.title, t.artist, t.uri.toString(), t.size)); n++
            }
            save(ctx)
        }
        publish(); return n
    }

    fun update(ctx: Context, trackId: Long, change: (CloudItem) -> CloudItem) {
        synchronized(lock) {
            val i = model.indexOfFirst { it.trackId == trackId }
            if (i >= 0) { model[i] = change(model[i]); save(ctx) }
        }
        publish()
    }

    /** Solo cambia el progreso en memoria. Se llama por cada trozo subido, así que se limita a ~5 veces por segundo. */
    fun progress(trackId: Long, sent: Long) {
        val now = System.nanoTime()
        val show: Boolean
        synchronized(lock) {
            val i = model.indexOfFirst { it.trackId == trackId }
            if (i >= 0) model[i] = model[i].copy(sent = sent)
            show = now - lastProgressAt >= 200_000_000L
            if (show) lastProgressAt = now
        }
        if (show) publish()
    }

    fun next(): CloudItem? = synchronized(lock) { model.firstOrNull { it.state == CloudItem.QUEUED } }

    fun remove(ctx: Context, trackId: Long) { synchronized(lock) { model.removeAll { it.trackId == trackId }; save(ctx) }; publish() }

    fun clearFinished(ctx: Context) { synchronized(lock) { model.removeAll { it.state == CloudItem.DONE }; save(ctx) }; publish() }

    fun retryFailed(ctx: Context) {
        synchronized(lock) {
            for (i in model.indices) if (model[i].state == CloudItem.FAILED) model[i] = model[i].copy(state = CloudItem.QUEUED, sent = 0, error = "")
            save(ctx)
        }
        publish()
    }

    fun clearAll(ctx: Context) { synchronized(lock) { model.clear(); save(ctx) }; publish() }

    fun isUploaded(trackId: Long): Boolean = synchronized(lock) { model.any { it.trackId == trackId && it.state == CloudItem.DONE } }
    val pending: Int get() = synchronized(lock) { model.count { it.state == CloudItem.QUEUED || it.state == CloudItem.UPLOADING } }
}
