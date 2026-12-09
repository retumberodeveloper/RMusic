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

import java.text.Normalizer

/** Resultado de una búsqueda, ya calculado en segundo plano. */
class SearchResult(
    val songs: List<Track>, val artists: List<String>, val albums: List<Track>,
    val genres: List<String>, val folders: List<String>,
) {
    val isEmpty get() = songs.isEmpty() && artists.isEmpty() && albums.isEmpty() && genres.isEmpty() && folders.isEmpty()
    companion object { val EMPTY = SearchResult(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()) }
}

/**
 * Índice de búsqueda: los textos se normalizan UNA vez (minúsculas y sin acentos) al cargar la biblioteca, y cada consulta
 * solo compara contra esos campos ya preparados. Antes, cada tecla reconstruía y pasaba a minúsculas una cadena por canción.
 * Se construye y se consulta fuera del hilo principal; "cancion" encuentra "Canción".
 */
class SearchIndex(tracks: List<Track>) {
    private class Row(val t: Track, val text: String, val albumKey: String)

    private val rows: List<Row> = tracks.map { Row(it, norm("${it.title} ${it.artist} ${it.album}"), norm(it.albumName)) }
    private val artistList: List<Pair<String, String>> = tracks.map { it.artist }.distinct().map { it to norm(it) }
    private val genreList: List<Pair<String, String>> = tracks.map { it.genre }.filter { it.isNotBlank() }.distinct().map { it to norm(it) }
    private val folderList: List<Pair<String, String>> = tracks.map { it.dir }.distinct().map { it to norm(it.substringAfterLast('/')) }

    fun query(raw: String, isActive: () -> Boolean = { true }): SearchResult {
        val k = norm(raw.trim())
        if (k.isEmpty()) return SearchResult.EMPTY
        val songs = ArrayList<Track>(30)
        val albums = LinkedHashMap<String, Track>()
        for ((i, r) in rows.withIndex()) {
            // Una consulta nueva cancela la anterior: se comprueba de vez en cuando, no en cada fila.
            if (i and 1023 == 0 && !isActive()) return SearchResult.EMPTY
            if (songs.size < 30 && r.text.contains(k)) songs.add(r.t)
            if (albums.size < 10 && r.albumKey.contains(k) && r.albumKey !in albums) albums[r.albumKey] = r.t
            if (songs.size >= 30 && albums.size >= 10) break
        }
        return SearchResult(
            songs,
            artistList.filter { it.second.contains(k) }.take(10).map { it.first },
            albums.values.toList(),
            genreList.filter { it.second.contains(k) }.take(10).map { it.first },
            folderList.filter { it.second.contains(k) }.take(10).map { it.first },
        )
    }

    companion object {
        private val MARKS = Regex("\\p{M}+")
        /** Minúsculas y sin acentos: "Canción" -> "cancion". */
        fun norm(s: String): String = MARKS.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")
    }
}
