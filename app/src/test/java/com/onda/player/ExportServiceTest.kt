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

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** El pedido de exportación tiene que cruzar el Intent intacto: el servicio trabaja en otro proceso de la app. */
@RunWith(RobolectricTestRunner::class)
class ExportServiceTest {

    private val track = Track(7L, "Por si mañana no estoy", "Omar Courtz", "Álbum", 0L, 264_000L,
        Uri.parse("content://media/external/audio/media/7"), "", 0L, "", 0, 0L)

    @Test
    fun elPedidoViajaEnElIntentSinPerderse() {
        val ajustes = AjustesVideo(1920, 1080, 60, desdeMs = 30_000, hastaMs = 90_000)
        val ctx = RuntimeEnvironment.getApplication()
        val intent = ExportRequest.of(track, ajustes).writeTo(Intent(ctx, ExportService::class.java))
        val vuelta = ExportRequest.from(intent)
        assertNotNull("el servicio tiene que poder leer el pedido", vuelta)
        vuelta!!
        assertEquals("content://media/external/audio/media/7", vuelta.uri)
        assertEquals("Por si mañana no estoy", vuelta.titulo)
        assertEquals("Omar Courtz", vuelta.artista)
        assertEquals(1920, vuelta.ancho)
        assertEquals(1080, vuelta.alto)
        assertEquals(60, vuelta.fps)
        assertEquals(30_000L, vuelta.desdeMs)
        assertEquals(60_000L, vuelta.duracionTramoMs)
        assertEquals("el tramo llega al final pedido", 90_000L, vuelta.ajustes().hastaMs)
    }

    @Test
    fun unIntentIncompletoNoArrancaNada() {
        val ctx = RuntimeEnvironment.getApplication()
        assertNull("sin canción no hay nada que exportar", ExportRequest.from(Intent(ctx, ExportService::class.java)))
        val soloUri = Intent(ctx, ExportService::class.java).putExtra("x_uri", "content://x/1")
        assertNull("sin tamaño ni fotogramas tampoco", ExportRequest.from(soloUri))
    }

    @Test
    fun elNombreDelArchivoSeLimpiaYNoSePasaDeLargo() {
        val pedido = ExportRequest.of(track, AjustesVideo(1280, 720, 30, 0, 30_000))
        assertEquals("Por si mañana no estoy - Omar Courtz.mp4", pedido.nombreArchivo())

        val raro = pedido.copy(titulo = "a/b\\c:d*e?f\"g<h>i|j", artista = "")
        assertTrue("no quedan caracteres prohibidos", raro.nombreArchivo().none { it in "/\\:*?\"<>|" })

        val largo = pedido.copy(titulo = "x".repeat(200))
        assertTrue("el nombre no pasa de 90", largo.nombreArchivo().length <= 90)
        assertTrue("siempre termina en mp4", largo.nombreArchivo().endsWith(".mp4"))
    }

    // ---- La letra es la de ESA canción: el pedido conserva la identidad real de la pista.

    private fun pista(id: Long, titulo: String) =
        Track(id, titulo, "Artista", "Álbum $id", 40 + id, 180_000, android.net.Uri.parse("content://media/external/audio/media/$id"), "/storage/emulated/0/Music/$titulo.mp3", 0L, "", 0, 0L)

    @Test fun elPedidoConservaElIdLaRutaYElAlbumDeLaPista() {
        val r = ExportRequest.of(pista(77, "Capaz"), AjustesVideo(1920, 1080, 30, 0, 30_000))
        val t = r.toTrack()
        assertEquals("el id real, no -1: la caché de letras se indexa por él", 77L, t.id)
        assertEquals("/storage/emulated/0/Music/Capaz.mp3", t.path)
        assertEquals("Álbum 77", t.album)
        assertEquals(117L, t.albumId)
    }

    @Test fun dosCancionesDistintasNuncaComparteLaClaveDeLaLetra() {
        val a = ExportRequest.of(pista(1, "Capaz"), AjustesVideo(1280, 720, 30, 0, 30_000)).toTrack()
        val b = ExportRequest.of(pista(2, "Otra"), AjustesVideo(1280, 720, 30, 0, 30_000)).toTrack()
        assertNotEquals("con id -1 para todas, la letra de una salía en las demás", a.id, b.id)
        assertNotEquals(-1L, a.id)
        assertNotEquals(-1L, b.id)
    }

    @Test fun elTotalDeLaBarraEsLaDuracionDeLaCancionNoLaDelTramo() {
        // Un tramo de 30 s de una canción de 3 min: el total de la barra tiene que seguir siendo 3 min.
        val r = ExportRequest.of(pista(5, "Larga"), AjustesVideo(1280, 720, 30, 60_000, 90_000))
        assertEquals(30_000L, r.ajustes().duracionMs)
        assertEquals("la canción entera", 180_000L, r.duracionMs)
        assertTrue("y el total que se pasa al exportador es la mayor de las dos", maxOf(r.duracionMs, r.ajustes().hastaMs) == 180_000L)
    }
}
