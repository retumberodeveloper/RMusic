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

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** El Reloj debe mostrar UNA burbuja por álbum: antes la misma portada salía decenas de veces seguidas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchAgrupadoTest {
    private fun t(id: Long, album: String, albumId: Long, artist: String = "A") = Track(id = id, title = "Canción $id", artist = artist, album = album, albumId = albumId,
        durationMs = 200000L, uri = Uri.parse("content://media/external/audio/media/$id"), path = "/m/$id.mp3", added = 0L, genre = "", year = 0, size = 1L)

    @Test fun variasCancionesDelMismoAlbum_danUnaSolaBurbuja_yConservanElOrden() {
        val l = ArrayList<Track>()
        repeat(8) { l.add(t(100L + it, "Diana Reyes Vol 1", 7L, "Diana Reyes")) }
        repeat(6) { l.add(t(200L + it, "Miénteme", 9L, "Tini")) }
        l.add(t(300L, "", 0L)); l.add(t(301L, "", 0L))          // sueltas, sin álbum
        l.add(t(400L, "Diana Reyes Vol 1", 7L, "Diana Reyes"))   // otra del primer álbum, más adelante en la lista
        val g = WatchGrouping.group(l)
        println("RESULTADO ${l.size} canciones -> ${g.size} burbujas: " + g.joinToString { "${it.cover.albumName}(${it.tracks.size})" })
        assertEquals("2 álbumes + 2 sueltas = 4 burbujas", 4, g.size)
        assertEquals("el álbum de Diana junta sus 9 canciones (también la que estaba lejos)", 9, g[0].tracks.size)
        assertEquals(6, g[1].tracks.size)
        assertEquals("orden de aparición: Diana primero, Miénteme después", listOf(7L, 9L), g.take(2).map { it.cover.albumId })
        assertEquals("las sueltas siguen siendo una burbuja cada una", listOf(1, 1), g.drop(2).map { it.tracks.size })
        assertEquals("la suma de canciones no se pierde ni se duplica", l.size, g.sumOf { it.tracks.size })
    }

    @Test fun alElegirAlbum_conservaIndiceDeLaPrimeraCancionEnLaColaCompleta() {
        val l = listOf(
            t(1, "Primero", 1L),
            t(2, "Segundo", 2L),
            t(3, "Primero", 1L),
            t(4, "Tercero", 3L),
            t(5, "Segundo", 2L),
        )
        val groups = WatchGrouping.group(l)
        assertEquals(listOf(0, 1, 3), groups.map { it.firstIndex })
        // firstIndex points to the first album track in the original full library.
        groups.forEach { group -> assertEquals(group.cover.id, l[group.firstIndex].id) }
        assertEquals(listOf(2, 2, 1), groups.map { it.tracks.size })   // 2+2+1 = las 5 canciones
    }

    @Test fun sinAlbumId_agrupaPorNombre_ignorandoMayusculasYEspacios() {
        val l = listOf(t(1, "Mi Álbum", 0L), t(2, "  mi álbum ", 0L), t(3, "Otro", 0L))
        val g = WatchGrouping.group(l)
        println("RESULTADO por nombre: ${g.map { it.tracks.size }}")
        assertEquals(listOf(2, 1), g.map { it.tracks.size })
    }

    @Test fun listaVacia_yUnaCancion() {
        assertTrue(WatchGrouping.group(emptyList()).isEmpty())
        assertEquals(1, WatchGrouping.group(listOf(t(1, "X", 1L))).size)
    }

    @Test fun conMilCancionesDe40Albumes_quedan40Burbujas() {
        val l = List(1000) { t(it.toLong(), "Álbum ${it % 40}", (it % 40 + 1).toLong()) }
        val g = WatchGrouping.group(l)
        println("RESULTADO 1000 canciones -> ${g.size} burbujas")
        assertEquals(40, g.size); assertEquals(1000, g.sumOf { it.tracks.size })
    }
}
