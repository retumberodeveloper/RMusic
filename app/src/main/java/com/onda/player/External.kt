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
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract

/** Carpetas adicionales elegidas con el Storage Access Framework: exploración y lectura de metadatos reales. */
object External {
    const val ROOT = "/Carpetas añadidas"
    private val EXT = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "amr", "mid")

    class Doc(val uri: Uri, val name: String, val size: Long, val modified: Long, val rel: String)

    /** Id estable y negativo (no choca con los ids de MediaStore, que son positivos). */
    fun stableId(s: String): Long {
        var h = -3750763034362895579L
        for (c in s) { h = h xor c.code.toLong(); h *= 1099511628211L }
        return -(h and Long.MAX_VALUE) - 1
    }

    fun treeName(tree: Uri): String =
        DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfter(':').ifBlank { "Carpeta" }

    /** Recorre el árbol completo y devuelve todos los archivos de audio. */
    fun walk(ctx: Context, tree: Uri): List<Doc> {
        val out = ArrayList<Doc>()
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        fun rec(docId: String, rel: String) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            try {
                ctx.contentResolver.query(children, proj, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            rec(id, "$rel/$name")
                        } else if (mime.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in EXT) {
                            out.add(Doc(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3), c.getLong(4), "$rel/$name"))
                        }
                    }
                }
            } catch (e: Exception) { }
        }
        rec(DocumentsContract.getTreeDocumentId(tree), "")
        return out
    }

    /** Lee título, artista, álbum, género, año y duración reales del archivo. Devuelve null si no es música (<30 s). */
    fun meta(ctx: Context, tree: Uri, d: Doc): ExtTrackEntity? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, d.uri)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (dur < 30000) return null
            val artist = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))?.takeIf { it.isNotBlank() } ?: UNKNOWN
            ExtTrackEntity(
                uri = d.uri.toString(), treeUri = tree.toString(), treeName = treeName(tree), relPath = d.rel,
                title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                    ?: d.name.substringBeforeLast('.'),
                artist = artist,
                album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "",
                genre = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.takeIf { !it.all { c -> c.isDigit() || c == '(' || c == ')' } } ?: "",
                year = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.take(4)?.toIntOrNull() ?: 0,
                durationMs = dur, size = d.size,
                added = if (d.modified > 0) d.modified / 1000 else System.currentTimeMillis() / 1000,
            )
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }

    fun toTrack(e: ExtTrackEntity) = Track(
        id = stableId(e.uri), title = e.title, artist = e.artist, album = e.album, albumId = 0,
        durationMs = e.durationMs, uri = Uri.parse(e.uri), path = "$ROOT/${e.treeName}${e.relPath}",
        added = e.added, genre = e.genre, year = e.year, size = e.size,
    )
}
