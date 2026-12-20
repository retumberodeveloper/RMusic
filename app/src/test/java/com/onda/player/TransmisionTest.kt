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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket

/** Modo «transmitir audio»: la página, los saltos (Range) y el servidor de verdad por socket. */
@RunWith(RobolectricTestRunner::class)
class TransmisionTest {

    // ------------------------------------------------------------ piezas puras

    @Test fun elTramoCompletoCuandoNoHayCabecera() {
        assertEquals(0L to 999L, tramo(null, 1000))
    }

    @Test fun elTramoDesdeHastaSeRecortaAlArchivo() {
        assertEquals(0L to 99L, tramo("bytes=0-99", 1000))
        assertEquals(500L to 999L, tramo("bytes=500-", 1000))
        assertEquals(500L to 999L, tramo("bytes=500-5000", 1000))     // pide de más: se corta al final
    }

    @Test fun elTramoDeLosUltimosBytes() {
        assertEquals(800L to 999L, tramo("bytes=-200", 1000))
        assertEquals(0L to 999L, tramo("bytes=-5000", 1000))          // más largo que el archivo: todo
    }

    @Test fun unTramoImposibleSeMarcaFueraDeRango() {
        val (desde, hasta) = tramo("bytes=2000-3000", 1000)
        assertTrue("no se puede servir un tramo que empieza después del final", hasta < desde)
    }

    @Test fun elTipoDeAudioSaleDeLaExtension() {
        assertEquals("audio/mpeg", tipoAudio("/m/a.mp3"))
        assertEquals("audio/flac", tipoAudio("/m/a.FLAC"))
        assertEquals("audio/mp4", tipoAudio("/m/a.m4a"))
        assertEquals("audio/wav", tipoAudio("/m/a.wav"))
        assertEquals("application/octet-stream", tipoAudio("/m/a.xyz"))
    }

    @Test fun unTituloConSimbolosNoRompeLaPagina() {
        assertEquals("Rock &amp; Roll &lt;3 &quot;ya&quot;", esc("Rock & Roll <3 \"ya\""))
    }

    @Test fun laDuracionSeVeEnMinutosYSegundos() {
        assertEquals("0:00", dur(0))
        assertEquals("3:07", dur(187_000))
        assertEquals("60:00", dur(3_600_000))                          // los minutos no tienen tope
    }

    // ------------------------------------------------------------ página

    private fun pista(id: Long, titulo: String, artista: String = "Alguien", ruta: String = "/no/existe.mp3") = Track(
        id = id, title = titulo, artist = artista, album = "Disco", albumId = 1, durationMs = 187_000,
        uri = Uri.parse("file://$ruta"), path = ruta, added = 0, genre = "", year = 2026, size = 1000
    )

    @Test fun laPaginaListaLaBibliotecaYEscapaLosTitulos() {
        val html = ServidorLocal(listOf(pista(7, "Rock & Roll"), pista(8, "Otra")), idioma = "es").pagina()
        assertTrue("aparece el título escapado", html.contains("Rock &amp; Roll"))
        assertTrue("el título crudo no aparece", !html.contains("Rock & Roll<"))
        assertTrue("cada canción se puede poner a sonar", html.contains("poner(7, this)") && html.contains("poner(8, this)"))
        assertTrue("cada canción tiene su portada", html.contains("/c/7"))
        assertTrue("lleva el reproductor", html.contains("<audio"))
    }

    @Test fun laPaginaCambiaDeIdioma() {
        val es = ServidorLocal(listOf(pista(1, "Uno")), idioma = "es").pagina()
        val en = ServidorLocal(listOf(pista(1, "Uno")), idioma = "en").pagina()
        assertTrue(es.contains("Tu música en RMusic"))
        assertTrue(en.contains("Your music in RMusic"))
        assertTrue(en.contains("Search song, artist or album"))
    }

    // ------------------------------------------------------------ servidor real

    @Test fun elServidorEntregaLaPaginaYElAudioConSaltos() {
        val dir = File(System.getProperty("java.io.tmpdir"), "rmusic-transmision-${System.nanoTime()}")
        dir.mkdirs()
        val audio = File(dir, "cancion.mp3")
        audio.writeBytes(ByteArray(4000) { (it % 251).toByte() })

        val servidor = ServidorLocal(listOf(pista(42, "Prueba", "Artista", audio.absolutePath)))
        val puerto = servidor.abrir()
        try {
            val (codigo, cuerpo) = pedir(puerto, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertEquals(200, codigo)
            assertTrue("la página trae la canción", cuerpo.contains("Prueba"))

            val (codigoAudio, _) = pedir(puerto, "GET /a/42 HTTP/1.1\r\nHost: localhost\r\n\r\n", leerCuerpo = false)
            assertEquals(200, codigoAudio)

            val (codigoRango, cabeceras) = pedir(puerto, "GET /a/42 HTTP/1.1\r\nHost: localhost\r\nRange: bytes=1000-1999\r\n\r\n", leerCuerpo = false)
            assertEquals(206, codigoRango)
            assertTrue("responde el tramo pedido", cabeceras.contains("Content-Range: bytes 1000-1999/4000"))
            assertTrue("dice cuánto manda", cabeceras.contains("Content-Length: 1000"))

            val (codigo404, _) = pedir(puerto, "GET /a/999 HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertEquals(404, codigo404)
        } finally {
            servidor.cerrar(); dir.deleteRecursively()
        }
    }

    @Test fun elServidorNoSirveRutasQueNoEstenEnLaBiblioteca() {
        val servidor = ServidorLocal(emptyList())
        val puerto = servidor.abrir()
        try {
            val (codigo, _) = pedir(puerto, "GET /etc/passwd HTTP/1.1\r\nHost: localhost\r\n\r\n")
            assertEquals(404, codigo)
        } finally { servidor.cerrar() }
    }

    private fun pedir(puerto: Int, peticion: String, leerCuerpo: Boolean = true): Pair<Int, String> {
        Socket("127.0.0.1", puerto).use { s ->
            s.soTimeout = 5000
            s.getOutputStream().write(peticion.toByteArray()); s.getOutputStream().flush()
            val entrada = s.getInputStream()
            val lector = BufferedReader(InputStreamReader(entrada))
            val estado = lector.readLine()
            assertNotNull("el servidor responde", estado)
            val codigo = estado!!.split(" ")[1].toInt()
            val cabeceras = StringBuilder()
            while (true) {
                val l = lector.readLine() ?: break
                if (l.isEmpty()) break
                cabeceras.append(l).append('\n')
            }
            if (leerCuerpo) cabeceras.append(lector.readText())
            return codigo to cabeceras.toString()
        }
    }
}
