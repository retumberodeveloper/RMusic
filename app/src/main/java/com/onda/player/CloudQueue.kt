package com.onda.player

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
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
    val items = mutableStateListOf<CloudItem>()
    private val lock = Any()

    fun load(ctx: Context) = synchronized(lock) {
        items.clear()
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("q", null) ?: return@synchronized
        runCatching {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val st = o.optInt("state")
                items.add(CloudItem(
                    o.getLong("id"), o.optString("title"), o.optString("artist"), o.optString("uri"), o.optLong("size"),
                    if (st == CloudItem.UPLOADING) CloudItem.QUEUED else st, 0L, o.optString("error"),
                ))
            }
        }
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.trackId).put("title", it.title).put("artist", it.artist)
                .put("uri", it.uri).put("size", it.size).put("state", it.state).put("error", it.error))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("q", a.toString()).apply()
    }

    /** Añade canciones. Las que ya están hechas o en cola no se duplican. Devuelve cuántas se añadieron. */
    fun enqueue(ctx: Context, tracks: List<Track>): Int = synchronized(lock) {
        var n = 0
        for (t in tracks) {
            val i = items.indexOfFirst { it.trackId == t.id }
            if (i >= 0) {
                val cur = items[i]
                if (cur.state == CloudItem.FAILED) { items[i] = cur.copy(state = CloudItem.QUEUED, sent = 0, error = ""); n++ }
                continue
            }
            items.add(CloudItem(t.id, t.title, t.artist, t.uri.toString(), t.size)); n++
        }
        save(ctx); n
    }

    fun update(ctx: Context, trackId: Long, change: (CloudItem) -> CloudItem) = synchronized(lock) {
        val i = items.indexOfFirst { it.trackId == trackId }
        if (i >= 0) { items[i] = change(items[i]); save(ctx) }
    }

    /** Solo cambia el progreso en memoria (se llama muy a menudo; no se escribe en disco). */
    fun progress(trackId: Long, sent: Long) = synchronized(lock) {
        val i = items.indexOfFirst { it.trackId == trackId }
        if (i >= 0) items[i] = items[i].copy(sent = sent)
    }

    fun next(): CloudItem? = synchronized(lock) { items.firstOrNull { it.state == CloudItem.QUEUED } }

    fun remove(ctx: Context, trackId: Long) = synchronized(lock) { items.removeAll { it.trackId == trackId }; save(ctx) }

    fun clearFinished(ctx: Context) = synchronized(lock) { items.removeAll { it.state == CloudItem.DONE }; save(ctx) }

    fun retryFailed(ctx: Context) = synchronized(lock) {
        for (i in items.indices) if (items[i].state == CloudItem.FAILED) items[i] = items[i].copy(state = CloudItem.QUEUED, sent = 0, error = "")
        save(ctx)
    }

    fun clearAll(ctx: Context) = synchronized(lock) { items.clear(); save(ctx) }

    fun isUploaded(trackId: Long): Boolean = items.any { it.trackId == trackId && it.state == CloudItem.DONE }
    val pending: Int get() = items.count { it.state == CloudItem.QUEUED || it.state == CloudItem.UPLOADING }
}
