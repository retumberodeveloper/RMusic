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

import java.util.Random

/**
 * Lo que se enseña en Inicio: recomendaciones y portadas del banner.
 *
 * Todo se calcula con la biblioteca y los contadores de reproducción que ya existen, sin depender de Compose
 * ni de Android, para poder probarlo con listas y números fijos.
 *
 * La idea de las recomendaciones es descubrir: primero lo que MENOS has escuchado, no lo de siempre.
 */
object HomeDiscovery {

    /** Reproducciones totales por artista (los nombres se comparan sin espacios sobrantes). */
    private fun playsByArtist(tracks: List<Track>, plays: Map<Long, Int>): Map<String, Int> {
        val total = HashMap<String, Int>()
        for (t in tracks) {
            val artista = t.artist.trim()
            if (artista.isEmpty() || artista == UNKNOWN) continue
            total[artista] = (total[artista] ?: 0) + (plays[t.id] ?: 0)
        }
        return total
    }

    /**
     * Artistas para "Descubre artistas nuevos": los que menos has escuchado primero.
     * Devuelve una canción representativa por artista (la primera de la biblioteca) para sacar su portada.
     */
    fun artists(tracks: List<Track>, plays: Map<Long, Int>, limit: Int = 12): List<Track> {
        if (limit <= 0) return emptyList()
        val total = playsByArtist(tracks, plays)
        val primero = LinkedHashMap<String, Track>()
        for (t in tracks) {
            val artista = t.artist.trim()
            if (artista.isEmpty() || artista == UNKNOWN) continue
            primero.getOrPut(artista) { t }
        }
        return primero.values
            .sortedWith(compareBy({ total[it.artist.trim()] ?: 0 }, { it.artist.trim().lowercase() }))
            .take(limit)
    }

    /**
     * Álbumes recomendados: uno por álbum, empezando por los de los artistas que menos has escuchado.
     * Así la fila de álbumes propone música nueva en vez de repetir lo último que sonó.
     */
    fun albums(tracks: List<Track>, plays: Map<Long, Int>, limit: Int = 10): List<Track> {
        if (limit <= 0) return emptyList()
        val total = playsByArtist(tracks, plays)
        val primero = LinkedHashMap<String, Track>()
        for (t in tracks) {
            if (t.album.isBlank()) continue
            primero.getOrPut(t.albumName) { t }
        }
        return primero.values
            .sortedWith(
                compareBy(
                    { total[it.artist.trim()] ?: 0 },     // artista menos escuchado primero
                    { plays[it.id] ?: 0 },                // y dentro, la canción menos escuchada
                    { -it.added },                        // a igualdad, lo más nuevo
                    { it.albumName.lowercase() },
                )
            )
            .take(limit)
    }

    /**
     * Cuadrícula de Inicio: las músicas recientes primero y, si faltan, las recién agregadas.
     * Una entrada por canción (sin repetir), para que cada tarjeta suene al tocarla.
     */
    fun tiles(recent: List<Track>, added: List<Track>, limit: Int = 12): List<Track> {
        if (limit <= 0) return emptyList()
        return (recent + added).distinctBy { it.id }.take(limit)
    }

    /**
     * Géneros de la biblioteca, del que más canciones tiene al que menos, sin los vacíos.
     * Sirve para la fila de géneros de Inicio: una tarjeta por género con su cuenta.
     */
    fun genres(tracks: List<Track>, limit: Int = 10): List<Pair<String, Int>> {
        if (limit <= 0) return emptyList()
        val cuenta = HashMap<String, Int>()
        for (t in tracks) {
            val g = t.genre.trim()
            if (g.isEmpty()) continue
            cuenta[g] = (cuenta[g] ?: 0) + 1
        }
        return cuenta.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .take(limit).map { it.key to it.value }
    }

    /**
     * Portadas del banner grande: [count] canciones de álbumes distintos, elegidas al azar con [seed].
     * La misma semilla devuelve siempre lo mismo (las portadas no cambian en cada recomposición) y
     * con la biblioteca pequeña devuelve lo que haya, sin repetir álbum.
     */
    fun heroPicks(tracks: List<Track>, seed: Long, count: Int = 3): List<Track> {
        if (count <= 0 || tracks.isEmpty()) return emptyList()
        val porAlbum = tracks.distinctBy { it.albumName }
        if (porAlbum.size <= count) return porAlbum.take(count)
        val resto = porAlbum.toMutableList()
        val rnd = Random(seed)
        val out = ArrayList<Track>(count)
        repeat(count) { out.add(resto.removeAt(rnd.nextInt(resto.size))) }
        return out
    }
}
