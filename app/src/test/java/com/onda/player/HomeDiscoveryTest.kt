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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Recomendaciones de Inicio: primero lo que menos has escuchado (descubrir), y el banner sin repetir álbum. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeDiscoveryTest {
    private fun t(id: Long, artista: String, album: String = "Álbum $id", added: Long = id) = Track(
        id = id, title = "Canción $id", artist = artista, album = album, albumId = if (album.isBlank()) 0L else id,
        durationMs = 200000L, uri = Uri.parse("content://media/external/audio/media/$id"), path = "/m/$id.mp3",
        added = added, genre = "", year = 2020, size = 1L
    )

    @Test fun artistas_menosEscuchadosPrimero_y_sinDesconocido() {
        val lista = listOf(
            t(1, "Muy escuchado"), t(2, "Muy escuchado"), t(3, "Nuevo"), t(4, "Otro nuevo"),
            t(5, UNKNOWN), t(6, "  Con espacios  ")
        )
        val plays = mapOf(1L to 40, 2L to 35, 3L to 0, 4L to 1)
        val r = HomeDiscovery.artists(lista, plays, limit = 10)
        // Con las mismas reproducciones (0) desempata el nombre: "con espacios" va antes que "Nuevo".
        assertEquals("un representante por artista, sin el desconocido", listOf(6L, 3L, 4L, 1L), r.map { it.id })
        assertTrue("no se cuela el artista desconocido", r.none { it.artist == UNKNOWN })
    }

    @Test fun artistas_respetaElLimite() {
        val lista = List(20) { t(it + 1L, "Artista $it") }
        assertEquals(5, HomeDiscovery.artists(lista, emptyMap(), limit = 5).size)
        assertTrue(HomeDiscovery.artists(lista, emptyMap(), limit = 0).isEmpty())
    }

    @Test fun albumes_unoPorAlbum_y_deLosArtistasMenosEscuchados() {
        val lista = listOf(
            t(1, "De siempre", "Hits"), t(2, "De siempre", "Hits"), t(3, "De siempre", "Otro"),
            t(4, "Poco escuchado", "Raro"), t(5, "Poco escuchado", "Raro"),
            t(6, "Sin álbum", ""),
        )
        val plays = mapOf(1L to 30, 2L to 30, 3L to 12, 4L to 1, 5L to 1)
        val r = HomeDiscovery.albums(lista, plays, limit = 10)
        assertEquals("un cover por álbum, el que no tiene álbum no entra", listOf("Raro", "Otro", "Hits"), r.map { it.albumName })
        assertEquals("el primero de cada álbum es el que da la portada", 4L, r.first().id)
    }

    @Test fun heroPicks_noRepiteAlbum_y_esEstableConLaMismaSemilla() {
        val lista = List(30) { t(it + 1L, "A${it % 4}", "Álbum ${it % 10}") }
        val a = HomeDiscovery.heroPicks(lista, seed = 7L, count = 3)
        val b = HomeDiscovery.heroPicks(lista, seed = 7L, count = 3)
        assertEquals(3, a.size)
        assertEquals("misma semilla, mismas portadas", a.map { it.id }, b.map { it.id })
        assertEquals("álbumes distintos", 3, a.map { it.albumName }.toSet().size)
        assertTrue("no salen de la biblioteca", a.all { p -> lista.any { it.id == p.id } })
        val c = HomeDiscovery.heroPicks(lista, seed = 99L, count = 3)
        assertNotEquals("otra semilla, otras portadas", a.map { it.id }, c.map { it.id })
    }

    @Test fun heroPicks_conBibliotecaPequena_devuelveLoQueHaya() {
        assertTrue(HomeDiscovery.heroPicks(emptyList(), 1L).isEmpty())
        val uno = listOf(t(1, "Solo"))
        assertEquals(1, HomeDiscovery.heroPicks(uno, 1L).size)
        val dos = listOf(t(1, "Uno", "A"), t(2, "Dos", "B"))
        assertEquals("no inventa portadas", 2, HomeDiscovery.heroPicks(dos, 5L, count = 3).size)
        assertEquals("no repite álbum", 1, HomeDiscovery.heroPicks(listOf(t(1, "X", "Mismo"), t(2, "Y", "Mismo")), 5L, count = 3).size)
    }

    @Test fun cuadriculaDelInicio_sonLasMusicasRecientes_sinRepetirCancion() {
        val uno = t(1, "A", album = "Uno")
        val dos = t(2, "B", album = "Dos")
        val unoOtraVez = t(3, "A", album = "Uno")
        val tres = t(4, "C", album = "Tres")
        val r = HomeDiscovery.tiles(listOf(uno, dos), listOf(unoOtraVez, tres), limit = 8)
        assertEquals("lo reciente primero y una canción por tarjeta", listOf(1L, 2L, 3L, 4L), r.map { it.id })
        assertEquals("no repite la misma canción si ya estaba en recientes", listOf(1L, 2L), HomeDiscovery.tiles(listOf(uno, dos), listOf(uno), limit = 8).map { it.id })
        assertEquals("respeta el límite de ocho", 2, HomeDiscovery.tiles(listOf(uno), listOf(dos), limit = 2).size)
        assertTrue("biblioteca vacía no inventa tarjetas", HomeDiscovery.tiles(emptyList(), emptyList()).isEmpty())
    }

    @Test fun generos_delQueMasCancionesTieneAlQueMenos() {
        fun c(id: Long, genero: String) = t(id, "A", album = "Álbum $id").copy(genre = genero)
        val lista = listOf(c(1, "Salsa"), c(2, "Salsa"), c(3, "Bolero"), c(4, ""), c(5, "  "))
        val g = HomeDiscovery.genres(lista, limit = 10)
        assertEquals("dos géneros y fuera los vacíos", listOf("Salsa" to 2, "Bolero" to 1), g)
        assertEquals(1, HomeDiscovery.genres(lista, limit = 1).size)
        assertTrue(HomeDiscovery.genres(listOf(c(1, "")), limit = 5).isEmpty())
    }
}
