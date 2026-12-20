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

/**
 * Estilos de la lista de canciones ("biblioteca").
 *
 * Cada estilo agrupa las medidas y los detalles de la fila (portada, tamaños, separadores) para que la
 * biblioteca se vea como otras apps conocidas. No toca el motor de audio ni los datos: solo la pintura.
 * Los nombres son solo una referencia del look; no hay ninguna relación con esas apps.
 */
enum class LibraryStyle(
    val label: String,
    /** Lado de la portada en dp. 0 = fila sin portada (solo texto, más canciones a la vista). */
    val cover: Int,
    /** Redondeo de la portada en dp: cuadrado tipo rejilla, redondo tipo tarjeta. */
    val coverCorner: Int,
    val titleSize: Int,
    val titleBold: Boolean,
    val subtitleSize: Int,
    /** Aire arriba y abajo de cada fila, en dp (el ajuste "Muy juntas" manda si está activo). */
    val rowTop: Int,
    val rowBottom: Int,
    /** Línea fina entre canciones, como en las listas clásicas. */
    val separator: Boolean,
    /** El subtítulo añade el álbum: "Artista · Álbum". */
    val albumInSubtitle: Boolean,
) {
    /** El de siempre en RMusic. */
    COMPLETO("Completo", cover = 52, coverCorner = 16, titleSize = 16, titleBold = false, subtitleSize = 13, rowTop = 6, rowBottom = 6, separator = false, albumInSubtitle = false),

    /** Filas apretadas, portada casi cuadrada y título en negrita. */
    COMPACTO("Compacto", cover = 48, coverCorner = 4, titleSize = 15, titleBold = true, subtitleSize = 13, rowTop = 4, rowBottom = 4, separator = false, albumInSubtitle = false),

    /** Filas más altas, portada redondeada, separador fino y el álbum en el subtítulo. */
    DETALLADO("Detallado", cover = 56, coverCorner = 8, titleSize = 16, titleBold = false, subtitleSize = 13, rowTop = 8, rowBottom = 8, separator = true, albumInSubtitle = true),

    /** Sin portada: solo título y artista, para ver muchas canciones de un vistazo. */
    SOLO_TEXTO("Solo texto", cover = 0, coverCorner = 0, titleSize = 15, titleBold = false, subtitleSize = 12, rowTop = 2, rowBottom = 2, separator = true, albumInSubtitle = false);

    /** Lado real de la portada según el estilo y el ajuste de tamaño (Compacto / Normal / Grande). */
    fun coverDp(density: Int): Int {
        if (cover <= 0) return 0
        val extra = when (density) { 0 -> -4; 2 -> 8; else -> 0 }
        return (cover + extra).coerceAtLeast(32)
    }

    /** Aire de la fila: 1 dp si el ajuste "Muy juntas" está activo (manda sobre el estilo). */
    fun rowPadding(muyJuntas: Boolean): Pair<Int, Int> = if (muyJuntas) 1 to 1 else rowTop to rowBottom

    /** Texto secundario de la fila: el álbum solo si el estilo lo pide y la canción tiene álbum. */
    fun subtitle(track: Track): String =
        if (albumInSubtitle && track.album.isNotBlank()) "${track.artist} · ${track.albumName}" else track.artist

    companion object {
        /** Todos los estilos, en el orden en que se enseñan en Ajustes. */
        fun all(): List<LibraryStyle> = values().toList()

        /** Estilo guardado en los ajustes, con la posición acotada por si el archivo trae otra cosa. */
        fun of(value: Int): LibraryStyle = values().getOrElse(value) { COMPLETO }
    }
}
