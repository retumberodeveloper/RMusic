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

/** Estilos de biblioteca: medidas de cada preset y que el ajuste se guarde. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryStyleTest {
    private fun t(album: String = "Un álbum") = Track(
        id = 1, title = "Canción", artist = "Artista", album = album, albumId = 1,
        durationMs = 1000, uri = Uri.parse("content://media/external/audio/media/1"), path = "/m/1.mp3",
        added = 0, genre = "", year = 2020, size = 1
    )

    @Test fun hayCuatroEstilosConNombresDistintos() {
        val estilos = LibraryStyle.all()
        assertEquals(4, estilos.size)
        assertEquals(estilos.size, estilos.map { it.label }.toSet().size)
        assertEquals(LibraryStyle.COMPLETO, estilos.first())
        // Nombres descriptivos: nada de marcas de otras apps.
        assertTrue("sin marcas en los nombres", estilos.none { e -> listOf("spotify", "apple", "youtube").any { e.label.lowercase().contains(it) } })
    }

    @Test fun of_acotaLoQueVengaDeLosAjustes() {
        assertEquals(LibraryStyle.COMPLETO, LibraryStyle.of(0))
        assertEquals(LibraryStyle.COMPACTO, LibraryStyle.of(1))
        assertEquals(LibraryStyle.DETALLADO, LibraryStyle.of(2))
        assertEquals(LibraryStyle.SOLO_TEXTO, LibraryStyle.of(3))
        assertEquals("un valor raro cae en el estilo de siempre", LibraryStyle.COMPLETO, LibraryStyle.of(99))
        assertEquals(LibraryStyle.COMPLETO, LibraryStyle.of(-5))
    }

    @Test fun elTamanoDeLaPortada_sigueAlEstiloYAjusteDeTamano() {
        assertEquals(52, LibraryStyle.COMPLETO.coverDp(1))
        assertEquals(48, LibraryStyle.COMPLETO.coverDp(0))
        assertEquals(60, LibraryStyle.COMPLETO.coverDp(2))
        assertEquals("Solo texto no lleva portada", 0, LibraryStyle.SOLO_TEXTO.coverDp(1))
        assertEquals(0, LibraryStyle.SOLO_TEXTO.coverDp(2))
        assertTrue("nunca queda una portada diminuta", LibraryStyle.COMPACTO.coverDp(0) >= 32)
    }

    @Test fun muyJuntas_mandaSobreElAireDelEstilo() {
        assertEquals(8 to 8, LibraryStyle.DETALLADO.rowPadding(false))
        assertEquals(1 to 1, LibraryStyle.DETALLADO.rowPadding(true))
    }

    @Test fun soloDetalladoPoneElAlbumEnElSubtitulo() {
        assertEquals("Artista · Un álbum", LibraryStyle.DETALLADO.subtitle(t()))
        assertEquals("Artista", LibraryStyle.COMPLETO.subtitle(t()))
        assertEquals("Artista", LibraryStyle.COMPACTO.subtitle(t()))
        assertEquals("Artista", LibraryStyle.SOLO_TEXTO.subtitle(t()))
        assertEquals("sin álbum no inventa el separador", "Artista", LibraryStyle.DETALLADO.subtitle(t("")))
    }

    @Test fun cadaEstiloTieneSuPropiaFormaDeFila() {
        // Diferencias reales entre estilos: si dos quedaran iguales, el ajuste no serviría de nada.
        assertEquals("Compacto aprieta las filas y deja la portada casi cuadrada", true, LibraryStyle.COMPACTO.coverCorner <= 4)
        assertEquals("Detallado deja más aire y separa con línea", true, LibraryStyle.DETALLADO.rowTop > LibraryStyle.COMPACTO.rowTop && LibraryStyle.DETALLADO.separator)
        assertEquals("Solo texto no lleva portada y separa con línea", true, LibraryStyle.SOLO_TEXTO.cover == 0 && LibraryStyle.SOLO_TEXTO.separator)
        assertEquals("el de siempre no separa", false, LibraryStyle.COMPLETO.separator)
        assertEquals("todos los estilos con portada la piden redondeada", true, LibraryStyle.all().filter { it.cover > 0 }.all { it.coverCorner > 0 })
    }
}
