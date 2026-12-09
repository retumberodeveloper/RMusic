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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.Normalizer

/** Intercambio M3U/M3U8. Las listas guardan IDs internos; el archivo usa rutas/URI y metadatos EXTINF. */
object PlaylistInterchange {
    data class ImportResult(val ids: List<Long>, val declaredEntries: Int, val unmatched: Int)

    suspend fun export(context: Context, destination: Uri, playlist: Playlist, tracks: Map<Long, Track>) =
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(destination, "wt")
                ?: error("No se pudo abrir el destino")
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("#EXTM3U\n")
                playlist.ids.mapNotNull(tracks::get).forEach { track ->
                    val seconds = (track.durationMs / 1000L).coerceAtLeast(0L)
                    val display = listOf(track.artist, track.title).filter { it.isNotBlank() }.joinToString(" - ")
                    val safeDisplay = display.ifBlank { track.title }.replace('\r', ' ').replace('\n', ' ')
                    writer.write("#EXTINF:$seconds,$safeDisplay\n")
                    // MediaStore usa una ruta legible; las carpetas SAF deben exportar su URI real,
                    // no la ruta virtual que RMusic muestra en pantalla.
                    val isSafUri = track.uri.scheme == "content" && track.uri.authority != "media"
                    val source = if (isSafUri) track.uri.toString() else track.path.ifBlank { track.uri.toString() }
                    val location = source.replace("\r", "").replace("\n", "")
                    writer.write(location)
                    writer.write("\n")
                }
            }
        }

    suspend fun import(context: Context, source: Uri, tracks: List<Track>): ImportResult =
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(source) ?: error("No se pudo abrir la lista")
            val byPath = tracks.associateBy { normalizePath(it.path) }
            val byUri = tracks.associateBy { it.uri.toString() }
            val byMetadata = tracks.groupBy { key(it.artist, it.title) }
            val ids = LinkedHashSet<Long>()
            var pendingMetadata = ""
            var entries = 0
            var unmatched = 0
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                reader.forEachLine { raw ->
                    val line = raw.trim().removePrefix("\uFEFF")
                    when {
                        line.isEmpty() -> Unit
                        line.startsWith("#EXTINF:", ignoreCase = true) -> pendingMetadata = line.substringAfter(',', "").trim()
                        line.startsWith('#') -> Unit
                        else -> {
                            entries++
                            val normalizedLine = line.replace('\\', '/')
                            val parsedUri = runCatching { Uri.parse(line) }.getOrNull()
                            val candidatePath = if (parsedUri?.scheme == "file") parsedUri.path.orEmpty() else normalizedLine
                            val uriMatch = byUri[line] ?: byUri[parsedUri?.toString().orEmpty()]
                            val pathMatch = byPath[normalizePath(candidatePath)]
                            val metadataMatch = parseExtInf(pendingMetadata)?.let { (artist, title) ->
                                byMetadata[key(artist, title)]?.firstOrNull()
                            }
                            val found = uriMatch ?: pathMatch ?: metadataMatch
                            if (found != null) ids.add(found.id) else unmatched++
                            pendingMetadata = ""
                        }
                    }
                }
            }
            ImportResult(ids.toList(), entries, unmatched)
        }

    private fun normalizePath(value: String): String = value.trim().replace('\\', '/').trimEnd('/').lowercase()

    private fun key(artist: String, title: String): String =
        normalizeText(artist) + "|" + normalizeText(title)

    private fun normalizeText(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase().replace(Regex("\\s+"), " ")

    private fun parseExtInf(value: String): Pair<String, String>? {
        if (value.isBlank()) return null
        val cut = value.indexOf(" - ")
        return if (cut > 0) value.substring(0, cut).trim() to value.substring(cut + 3).trim()
        else "" to value.trim()
    }
}
