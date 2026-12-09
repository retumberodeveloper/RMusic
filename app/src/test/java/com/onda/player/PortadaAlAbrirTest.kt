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

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Verifica la caché de portadas usando la identidad completa de cada pista. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PortadaAlAbrirTest {
    private fun track(
        id: Long = 777001L,
        title: String = "Canción A",
        artist: String = "Artista A",
        album: String = "Álbum A",
        size: Long = 1024L
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = 55L,
        durationMs = 180000L,
        uri = android.net.Uri.parse("content://media/external/audio/media/$id"),
        path = "/sdcard/Music/$title.mp3",
        added = 0L,
        genre = "",
        year = 2026,
        size = size
    )

    private fun ponerMiniatura(t: Track, color: Int = AColor.RED) {
        val f = Covers::class.java.getDeclaredField("thumbs")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val c = f.get(Covers) as android.util.LruCache<Long, CoverData>
        val b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).also { it.eraseColor(color) }
        c.put(Covers.cacheKey(t), CoverData(b.asImageBitmap(), null, b.byteCount))
    }

    @Test fun laPortadaSeRecuperaPorIdentidadCompletaDeLaPista() {
        val current = track()
        ponerMiniatura(current)
        assertNotNull(Covers.peekAny(current))
        assertNotNull(Covers.peekColor(current))
    }

    @Test fun dosCancionesQueCompartenIdPeroCambianArchivoOMetadatosNoCompartenPortada() {
        val a = track(id = 4242L, title = "Canción A", artist = "Artista A", size = 2048L)
        val b = track(id = 4242L, title = "Canción B", artist = "Artista B", size = 4096L)
        assertNotEquals(Covers.cacheKey(a), Covers.cacheKey(b))
        ponerMiniatura(a, AColor.RED)
        assertNotNull(Covers.peekAny(a))
        assertNull("la otra pista no debe heredar la carátula anterior", Covers.peekAny(b))
    }

    @Test fun colorDeUnaMiniaturaRojaSeCalculaDesdeLaMiniaturaCorrecta() {
        val t = track(id = 777002L)
        ponerMiniatura(t, AColor.RED)
        val c = Covers.peekColor(t)!!
        println("RESULTADO color de portada roja: r=${c.red} g=${c.green} b=${c.blue}")
        assertTrue("domina el rojo", c.red > 0.8f && c.green < 0.2f && c.blue < 0.2f)
    }

    @Test fun sinMiniatura_noInventaColor_yNoFalla() {
        assertNull(Covers.peekColor(track(id = 999999L)))
    }

    @Test fun preloadDejaLaPortadaGrandeEnMemoria() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val t = track(id = 4242L, title = "x", artist = "y", album = "z", size = 1L)
        kotlinx.coroutines.runBlocking { Covers.preload(ctx, t) }
        val enMemoria = Covers.peekBig(t)
        assertNotNull("preload deja el resultado en caché", enMemoria)
        val t0 = System.nanoTime()
        kotlinx.coroutines.runBlocking { Covers.get(ctx, t) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("RESULTADO segunda lectura desde caché: $ms ms")
        assertTrue("la segunda lectura debe salir de memoria (<50 ms)", ms < 50)
    }
}
