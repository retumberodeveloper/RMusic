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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Pistas ya separadas (voz e instrumental) y el modo de escucha activo.
 *
 * Antes la separación terminaba en una tarjeta con su propio reproductor aparte: había que darle play allí y el
 * reproductor de la canción seguía sonando igual. Ahora las pistas quedan asociadas a la canción y el reproductor
 * normal las usa, así los botones "Quitar voz" y "Quitar instrumental" funcionan sobre la canción que ya suena.
 */
object Stems {
    /** 0 = canción original, 1 = sin voz (solo instrumental), 2 = sin instrumental (solo voz). */
    const val BOTH = 0
    const val NO_VOCALS = 1
    const val NO_INSTRUMENTAL = 2

    private const val PREFS = "onda"
    private const val KEY = "stems_v1"

    /** Modo activo. Vive aquí para que la pantalla y el motor lean lo mismo. */
    var mode by mutableStateOf(BOTH)
        private set

    /** Sube cada vez que se guarda una separación, para que la pantalla se entere sin volver a abrirla. */
    var revision by mutableStateOf(0)
        private set

    private val map = HashMap<Long, Pair<String, String>>()
    private var loaded = false

    private fun ensureLoaded(ctx: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            val raw = ctx.applicationContext.getSharedPreferences(PREFS, 0).getString(KEY, null) ?: return
            val o = JSONObject(raw)
            for (key in o.keys()) {
                val id = key.toLongOrNull() ?: continue
                val arr = o.optJSONArray(key) ?: continue
                val vocal = arr.optString(0)
                val instrumental = arr.optString(1)
                if (vocal.isNotBlank() && instrumental.isNotBlank()) map[id] = vocal to instrumental
            }
        }
    }

    /** Guarda las dos pistas de una canción y las deja listas para el reproductor. */
    fun save(ctx: Context, trackId: Long, vocal: Uri, instrumental: Uri) {
        ensureLoaded(ctx)
        map[trackId] = vocal.toString() to instrumental.toString()
        persist(ctx)
        revision++
    }

    private fun persist(ctx: Context) {
        runCatching {
            val o = JSONObject()
            map.forEach { (id, pair) ->
                o.put(id.toString(), org.json.JSONArray().put(pair.first).put(pair.second))
            }
            ctx.applicationContext.getSharedPreferences(PREFS, 0).edit().putString(KEY, o.toString()).apply()
        }
    }

    /** La canción ya está separada. */
    fun has(ctx: Context, trackId: Long): Boolean {
        ensureLoaded(ctx)
        return map.containsKey(trackId)
    }

    fun vocal(ctx: Context, trackId: Long): Uri? {
        ensureLoaded(ctx)
        return map[trackId]?.first?.let { Uri.parse(it) }
    }

    fun instrumental(ctx: Context, trackId: Long): Uri? {
        ensureLoaded(ctx)
        return map[trackId]?.second?.let { Uri.parse(it) }
    }

    /** Pista que corresponde al modo pedido; null si ese modo no está disponible. */
    fun uriFor(ctx: Context, trackId: Long, mode: Int): Uri? = when (mode) {
        NO_VOCALS -> instrumental(ctx, trackId)
        NO_INSTRUMENTAL -> vocal(ctx, trackId)
        else -> null
    }

    /** Cambia el modo solo si la canción tiene pistas separadas. */
    fun setMode(ctx: Context, trackId: Long, mode: Int): Boolean {
        if (mode != BOTH && !has(ctx, trackId)) return false
        this.mode = mode
        return true
    }

    fun resetMode() { mode = BOTH }

    /** Texto del modo para avisos y notificaciones. */
    fun label(mode: Int): String = when (mode) {
        NO_VOCALS -> "Sin voz"
        NO_INSTRUMENTAL -> "Sin instrumental"
        else -> "Original"
    }

    /** Solo para pruebas: borra el registro en memoria y el guardado. */
    internal fun clearForTest(ctx: Context? = null) {
        map.clear()
        mode = BOTH
        loaded = false
        revision++
        ctx?.applicationContext?.getSharedPreferences(PREFS, 0)?.edit()?.remove(KEY)?.apply()
    }

    /** Solo para pruebas: registra sin tocar disco. */
    internal fun putForTest(trackId: Long, vocal: String, instrumental: String) {
        map[trackId] = vocal to instrumental
        loaded = true
    }
}
