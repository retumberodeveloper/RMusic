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
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Copia local de datos del usuario. No incluye canciones ni permisos SAF del sistema. */
object DataBackup {
    private const val VERSION = 2
    private val preferenceFiles = listOf("onda_settings", "onda_fx", "onda", "onda_lyric_style", "onda_ui")

    suspend fun export(context: Context, destination: Uri) = withContext(Dispatchers.IO) {
        val json = toJson(context)
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("No se pudo abrir el destino")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
    }

    /** Construye el respaldo completo como texto JSON. Lo usan el respaldo local y el de la nube. */
    suspend fun toJson(context: Context): String = withContext(Dispatchers.IO) {
        val db = OndaDb.get(context)
        val dao = db.dao()
        val root = JSONObject().put("format", "rmusic-backup").put("version", VERSION)
        val prefs = JSONObject()
        preferenceFiles.forEach { name -> prefs.put(name, encodePrefs(context, name)) }
        root.put("preferences", prefs)

        root.put("favorites", JSONArray(dao.favs()))
        root.put("playlists", JSONArray().apply {
            val items = dao.items().groupBy { it.playlistId }
            dao.playlists().forEach { playlist ->
                put(JSONObject()
                    .put("id", playlist.id)
                    .put("name", playlist.name)
                    .put("created", playlist.created)
                    .put("ids", JSONArray(items[playlist.id].orEmpty().sortedBy { it.position }.map { it.trackId })))
            }
        })
        root.put("history", JSONArray().apply {
            dao.history().forEach { put(JSONObject().put("trackId", it.trackId).put("playedAt", it.playedAt)) }
        })
        root.put("bookmarks", JSONArray().apply {
            dao.bookmarks().forEach {
                put(JSONObject()
                    .put("trackId", it.trackId)
                    .put("positionMs", it.positionMs)
                    .put("label", it.label)
                    .put("createdAt", it.createdAt))
            }
        })
        root.put("playCounts", JSONArray().apply {
            dao.counts().forEach { put(JSONObject().put("trackId", it.trackId).put("count", it.count)) }
        })
        root.put("eqPresets", JSONArray().apply {
            dao.eqPresets().forEach { put(JSONObject().put("name", it.name).put("levels", it.levels)) }
        })
        dao.session()?.let { root.put("session", JSONObject().put("queue", it.queue).put("currentId", it.currentId).put("position", it.position)) }
        root.put("hidden", JSONArray(dao.hiddenIds()))
        root.put("skippedDuplicates", JSONArray(dao.skippedDups()))

        root.toString(2)
    }

    suspend fun restore(context: Context, source: Uri): String = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: error("No se pudo abrir el respaldo")
        restoreFromJson(context, input.bufferedReader(Charsets.UTF_8).use { it.readText() })
    }

    /** Valida y restaura un respaldo ya leído como texto. Reemplaza los datos actuales dentro de una transacción. */
    suspend fun restoreFromJson(context: Context, text: String): String = withContext(Dispatchers.IO) {
        val root = JSONObject(text)
        require(root.optString("format") == "rmusic-backup") { "Este archivo no es un respaldo de RMusic" }
        require(root.optInt("version", 0) in 1..VERSION) { "Versión de respaldo no compatible" }

        val db = OndaDb.get(context)
        val dao = db.dao()
        db.withTransaction {
            dao.clearFavorites()
            dao.clearAllPlaylists()
            dao.clearAllPlaylistItems()
            dao.clearHistory()
            dao.clearBookmarks()
            dao.clearPlayCounts()
            dao.clearEqPresets()
            dao.clearSession()
            dao.clearHidden()
            dao.clearSkippedDuplicates()

            root.optJSONArray("favorites")?.let { array ->
                val rows = (0 until array.length()).mapNotNull { array.optLong(it).takeIf { id -> id > 0 } }
                if (rows.isNotEmpty()) dao.addFavs(rows.map(::FavEntity))
            }
            root.optJSONArray("playlists")?.let { array ->
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = item.optString("name").ifBlank { "Mi lista" }
                    val idsJson = item.optJSONArray("ids") ?: JSONArray()
                    val ids = (0 until idsJson.length()).mapNotNull { idsJson.optLong(it).takeIf { idValue -> idValue > 0 } }
                    dao.savePlaylist(PlaylistEntity(id, name, item.optLong("created", System.currentTimeMillis())), ids)
                }
            }
            root.optJSONArray("history")?.let { array ->
                val rows = (0 until array.length()).mapNotNull { index ->
                    array.optJSONObject(index)?.let { obj ->
                        val id = obj.optLong("trackId", -1L)
                        if (id > 0) HistoryEntity(trackId = id, playedAt = obj.optLong("playedAt")) else null
                    }
                }
                if (rows.isNotEmpty()) dao.insertHistoryList(rows)
            }
            root.optJSONArray("bookmarks")?.let { array ->
                for (i in 0 until array.length()) array.optJSONObject(i)?.let { item ->
                    val trackId = item.optLong("trackId", 0L)
                    val position = item.optLong("positionMs", -1L)
                    if (trackId != 0L && position >= 0L) {
                        dao.addBookmark(
                            BookmarkEntity(
                                trackId = trackId,
                                positionMs = position,
                                label = item.optString("label").ifBlank { "Marcador" },
                                createdAt = item.optLong("createdAt", System.currentTimeMillis()),
                            )
                        )
                    }
                }
            }
            root.optJSONArray("playCounts")?.let { array ->
                for (i in 0 until array.length()) array.optJSONObject(i)?.let {
                    val id = it.optLong("trackId", -1L)
                    if (id > 0) dao.setCount(PlayCountEntity(id, it.optInt("count").coerceAtLeast(0)))
                }
            }
            root.optJSONArray("eqPresets")?.let { array ->
                for (i in 0 until array.length()) array.optJSONObject(i)?.let {
                    val name = it.optString("name")
                    if (name.isNotBlank()) dao.saveEq(EqPresetEntity(name, it.optString("levels")))
                }
            }
            root.optJSONObject("session")?.let {
                dao.saveSession(SessionEntity(0, it.optString("queue"), it.optLong("currentId", -1L), it.optLong("position", 0L)))
            }
            root.optJSONArray("hidden")?.let { array ->
                val ids = (0 until array.length()).mapNotNull { array.optLong(it).takeIf { id -> id > 0 } }
                if (ids.isNotEmpty()) dao.hide(ids.map(::HiddenEntity))
            }
            root.optJSONArray("skippedDuplicates")?.let { array ->
                val sigs = (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
                if (sigs.isNotEmpty()) dao.skipDups(sigs.map(::DupSkipEntity))
            }
        }

        root.optJSONObject("preferences")?.let { allPrefs ->
            preferenceFiles.forEach { name -> allPrefs.optJSONObject(name)?.let { restorePrefs(context, name, it) } }
        }
        "Respaldo restaurado. Las canciones deben seguir en el teléfono; Android no permite restaurar desde aquí los permisos de carpetas externas."
    }

    private fun encodePrefs(context: Context, name: String): JSONObject = JSONObject().apply {
        context.getSharedPreferences(name, Context.MODE_PRIVATE).all.forEach { (key, value) ->
            when (value) {
                is Boolean -> put(key, JSONObject().put("type", "boolean").put("value", value))
                is Int -> put(key, JSONObject().put("type", "int").put("value", value))
                is Long -> put(key, JSONObject().put("type", "long").put("value", value))
                is Float -> put(key, JSONObject().put("type", "float").put("value", value.toDouble()))
                is String -> put(key, JSONObject().put("type", "string").put("value", value))
                is Set<*> -> put(key, JSONObject().put("type", "strings").put("value", JSONArray(value.filterIsInstance<String>())))
            }
        }
    }

    private fun restorePrefs(context: Context, name: String, encoded: JSONObject) {
        val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
        val keys = encoded.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = encoded.optJSONObject(key) ?: continue
            when (entry.optString("type")) {
                "boolean" -> editor.putBoolean(key, entry.optBoolean("value"))
                "int" -> editor.putInt(key, entry.optInt("value"))
                "long" -> editor.putLong(key, entry.optLong("value"))
                "float" -> editor.putFloat(key, entry.optDouble("value").toFloat())
                "string" -> editor.putString(key, entry.optString("value"))
                "strings" -> {
                    val array = entry.optJSONArray("value") ?: JSONArray()
                    editor.putStringSet(key, (0 until array.length()).map { array.optString(it) }.toSet())
                }
            }
        }
        editor.apply()
    }
}
