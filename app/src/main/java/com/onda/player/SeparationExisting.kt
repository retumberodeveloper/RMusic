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

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore

/** Carpeta, dentro de Musica, donde se guardan las pistas separadas. */
internal const val STEMS_FOLDER = "RMusic Stems"

/** Una pista separada que ya existe en el telefono, tal como la ve MediaStore. */
internal data class StoredStem(val name: String, val mediaId: Long, val sizeBytes: Long, val durationMs: Long)

/** Nombre de archivo que se usa al guardar: debe ser el mismo al buscar, por eso vive en un solo sitio. */
internal fun stemBaseName(title: String): String =
    title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(60).ifBlank { "Cancion" }

internal fun vocalStemName(title: String) = "${stemBaseName(title)}_Voz.wav"
internal fun instrumentalStemName(title: String) = "${stemBaseName(title)}_Instrumental.wav"

/** Margen para aceptar que un WAV es de esta cancion: la duracion que guarda MediaStore puede variar unos milisegundos. */
internal const val STEM_DURATION_TOLERANCE_MS = 1500L

/**
 * Decide si [found] es la pista [expectedName] de una cancion de [trackDurationMs]. Un archivo vacio o truncado no cuenta,
 * y dos canciones con el mismo titulo no se confunden porque su duracion difiere. Si la cancion no trae duracion (0), solo
 * se exige que el archivo tenga contenido.
 */
internal fun isStemOf(found: StoredStem, expectedName: String, trackDurationMs: Long): Boolean {
    if (!found.name.equals(expectedName, ignoreCase = true)) return false
    if (found.sizeBytes < MIN_STEM_BYTES) return false
    if (trackDurationMs <= 0L) return true
    if (found.durationMs <= 0L) return false
    return kotlin.math.abs(found.durationMs - trackDurationMs) <= STEM_DURATION_TOLERANCE_MS
}

/** Un WAV con cabecera y algo de audio pesa mas que esto; por debajo es un archivo vacio o cortado. */
internal const val MIN_STEM_BYTES = 64L * 1024L

/** Los ids de MediaStore de las dos pistas de una cancion ya separada. */
internal data class ExistingStemIds(val vocalId: Long, val instrumentalId: Long)

/** Elige las dos pistas de [title] entre [candidates], o null si falta alguna. */
internal fun pickExistingStems(candidates: List<StoredStem>, title: String, trackDurationMs: Long): ExistingStemIds? {
    val vocal = candidates.firstOrNull { isStemOf(it, vocalStemName(title), trackDurationMs) } ?: return null
    val instrumental = candidates.firstOrNull { isStemOf(it, instrumentalStemName(title), trackDurationMs) } ?: return null
    return ExistingStemIds(vocal.mediaId, instrumental.mediaId)
}

internal fun stemUri(mediaId: Long): Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)

/**
 * Busca en Musica/RMusic Stems las pistas ya guardadas de [title]. Se llama fuera del hilo principal.
 * Devuelve null si no estan las dos o si Android no deja consultar (por ejemplo sin permiso de audio).
 */
internal fun findExistingStems(context: Context, title: String, trackDurationMs: Long): VocalStemResult? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val names = arrayOf(vocalStemName(title), instrumentalStemName(title))
    val relative = "${Environment.DIRECTORY_MUSIC}/$STEMS_FOLDER/"
    val found = ArrayList<StoredStem>()
    runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DURATION),
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.DISPLAY_NAME} IN (?, ?) AND ${MediaStore.Audio.Media.IS_PENDING} = 0",
            arrayOf(relative, names[0], names[1]),
            null
        )?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val size = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val dur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (c.moveToNext()) {
                found += StoredStem(c.getString(name), c.getLong(id), c.getLong(size), c.getLong(dur))
            }
        }
    }
    val ids = pickExistingStems(found, title, trackDurationMs) ?: return null
    return VocalStemResult(title, stemUri(ids.vocalId), stemUri(ids.instrumentalId), trackDurationMs)
}
