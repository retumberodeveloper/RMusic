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

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.util.Random

/** RMusic Share: servidor y cliente hablando de verdad por sockets, sin simular nada. */
class ShareProtocolTest {

    private val abiertos = ArrayList<ServidorShare>()
    private val temporales = ArrayList<File>()

    @After fun limpiar() { abiertos.forEach { it.cerrar() }; temporales.forEach { it.deleteRecursively() } }

    private fun archivo(bytes: Int, semilla: Long = 1L): File {
        val f = File.createTempFile("share", ".bin"); temporales += f
        f.writeBytes(ByteArray(bytes).also { Random(semilla).nextBytes(it) })
        return f
    }

    private fun fuente(id: Int, titulo: String, bytes: Int, letra: String? = null): FuenteShare {
        val a = archivo(bytes, id.toLong())
        val l = letra?.let { File.createTempFile("letra", ".lrc").also { f -> f.writeText(it); temporales += f } }
        return FuenteShare(OfertaShare(id, titulo, "Artista $id", "Álbum", 180_000, a.length(), "mp3", tieneLetra = l != null, tienePortada = false), a, l)
    }

    private fun servidor(codigo: String, vararg f: FuenteShare): ServidorShare {
        val s = ServidorShare(codigo, f.toList(), "Teléfono de prueba"); s.abrir(); abiertos += s; return s
    }

    // ---------------------------------------------------------------- el código

    @Test fun elCodigoNuevoTieneSeisCaracteresSinLosQueSeConfunden() {
        repeat(300) {
            val c = CodigoShare.nuevo()
            assertEquals(6, c.length)
            assertTrue("sin 0/1/O/I/L: $c", c.none { it in "01OIL" })
            assertTrue(CodigoShare.valido(c))
        }
    }

    @Test fun losCodigosNoSeRepitenEnLaPractica() {
        assertTrue(List(500) { CodigoShare.nuevo() }.toSet().size > 495)
    }

    @Test fun loQueEscribeLaGenteSeNormaliza() {
        assertEquals("K7M2QP", CodigoShare.normalizar(" k7-m2 qp "))
        assertFalse("un código con caracteres que no existen no vale", CodigoShare.valido(CodigoShare.normalizar("K7M2O0")))
    }

    @Test fun laHuellaNoRevelaElCodigoYLaClaveEsOtraCosa() {
        val h = CodigoShare.huella("K7M2QP")
        assertFalse("la huella no contiene el código", h.contains("K7M2QP", ignoreCase = true))
        assertNotEquals("la huella pública no es la clave de acceso", h, CodigoShare.clave("K7M2QP"))
        assertEquals(CodigoShare.huella("K7M2QP"), CodigoShare.huella("K7M2QP"))
        assertNotEquals(CodigoShare.huella("K7M2QP"), CodigoShare.huella("K7M2QR"))
    }

    // ---------------------------------------------------------------- servidor y cliente

    @Test fun elCodigoCorrectoListaSoloLoQueSeEligio() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 5_000, "[00:01.00]hola"), fuente(2, "Dos", 6_000))
        val (equipo, lista) = ClienteShare("127.0.0.1", s.puerto, "K7M2QP").lista()
        assertEquals("Teléfono de prueba", equipo)
        assertEquals(listOf("Uno", "Dos"), lista.map { it.titulo })
        assertTrue("avisa que la primera trae letra", lista[0].tieneLetra)
        assertFalse(lista[1].tieneLetra)
        assertEquals(5_000L, lista[0].bytes)
    }

    @Test fun conUnCodigoIncorrectoNoSeEntregaNiLaLista() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 3_000))
        try { ClienteShare("127.0.0.1", s.puerto, "ZZZZZZ").lista(); fail("debió rechazar") }
        catch (e: ClienteShare.CodigoIncorrecto) { /* bien */ }
        assertTrue("queda anotado el intento fallido", s.intentosFallidos.get() >= 1)
    }

    @Test fun conUnCodigoIncorrectoTampocoSeBajaElAudio() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 3_000))
        val destino = File.createTempFile("bajada", ".mp3"); temporales += destino; destino.delete()
        try {
            ClienteShare("127.0.0.1", s.puerto, "AAAAAA").descargar(OfertaShare(1, "Uno", "A", "", 0, 3_000, "mp3"), destino)
            fail("debió rechazar")
        } catch (e: ClienteShare.CodigoIncorrecto) { /* bien */ }
        assertFalse("no se escribió nada", destino.exists() && destino.length() > 0)
    }

    @Test fun unaCancionNoElegidaNoSeAlcanzaAunqueSeAdivineSuId() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 3_000))
        val destino = File.createTempFile("bajada", ".mp3"); temporales += destino; destino.delete()
        try {
            ClienteShare("127.0.0.1", s.puerto, "K7M2QP").descargar(OfertaShare(99, "Otra", "A", "", 0, 3_000, "mp3"), destino)
            fail("no existe")
        } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("404")) }
    }

    @Test fun laDescargaLlegaIdenticaByteAByte() {
        val f = fuente(1, "Uno", 700_000)
        val s = servidor("K7M2QP", f)
        val destino = File.createTempFile("bajada", ".mp3"); temporales += destino; destino.delete()
        val avances = ArrayList<Long>()
        val n = ClienteShare("127.0.0.1", s.puerto, "K7M2QP").descargar(f.oferta, destino) { b, _ -> avances += b }
        assertEquals(700_000L, n)
        assertArrayEquals(f.archivo.readBytes(), destino.readBytes())
        assertTrue("informó el avance varias veces", avances.size > 3)
        assertEquals("y terminó en el total", 700_000L, avances.last())
        assertEquals("el que envía también sabe cuánto entregó", 700_000L, s.entregado[1]!!.get())
    }

    @Test fun siSeCayoALaMitadReanudaDondeQuedo() {
        val f = fuente(1, "Uno", 900_000)
        val s = servidor("K7M2QP", f)
        val destino = File.createTempFile("bajada", ".mp3"); temporales += destino
        // Quedó a medias: los primeros 300 000 bytes ya están.
        destino.writeBytes(f.archivo.readBytes().copyOfRange(0, 300_000))
        var primero = -1L
        ClienteShare("127.0.0.1", s.puerto, "K7M2QP").descargar(f.oferta, destino) { b, _ -> if (primero < 0) primero = b }
        assertEquals(900_000L, destino.length())
        assertArrayEquals("el archivo final es igual al original", f.archivo.readBytes(), destino.readBytes())
        assertTrue("no volvió a bajar lo que ya tenía: arrancó en $primero", primero > 300_000L)
        assertTrue("y el servidor entregó solo lo que faltaba", s.entregado[1]!!.get() <= 600_000L)
    }

    @Test fun unArchivoYaCompletoNoSeVuelveABajar() {
        val f = fuente(1, "Uno", 50_000)
        val s = servidor("K7M2QP", f)
        val destino = File.createTempFile("bajada", ".mp3"); temporales += destino
        destino.writeBytes(f.archivo.readBytes())
        ClienteShare("127.0.0.1", s.puerto, "K7M2QP").descargar(f.oferta, destino)
        assertEquals("no pidió nada", 0L, s.entregado[1]?.get() ?: 0L)
    }

    @Test fun laLetraViajaConLaCancion() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 2_000, "[00:01.00]Yo, por mí, me quedo contigo"))
        val c = ClienteShare("127.0.0.1", s.puerto, "K7M2QP")
        val o = c.lista().second[0]
        assertEquals("[00:01.00]Yo, por mí, me quedo contigo", c.letra(o))
    }

    @Test fun unaCancionSinLetraNoDaLetraYNoRompe() {
        val s = servidor("K7M2QP", fuente(1, "Uno", 2_000))
        val c = ClienteShare("127.0.0.1", s.puerto, "K7M2QP")
        assertNull(c.letra(c.lista().second[0]))
    }

    @Test fun losTitulosConComillasYAcentosViajanSinRomperLaLista() {
        val a = archivo(1_000)
        val f = FuenteShare(OfertaShare(1, "Dímelo \"ya\" \\ ñandú", "Beyoncé & Co", "Álbum", 1000, 1000, "flac"), a)
        val s = servidor("K7M2QP", f)
        val o = ClienteShare("127.0.0.1", s.puerto, "K7M2QP").lista().second[0]
        assertEquals("Dímelo \"ya\" \\ ñandú", o.titulo)
        assertEquals("Beyoncé & Co", o.artista)
    }

    @Test fun variosEquiposBajanAlMismoTiempoSinMezclarse() {
        val fs = (1..3).map { fuente(it, "T$it", 400_000 + it * 1000) }
        val s = servidor("K7M2QP", *fs.toTypedArray())
        val resultados = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()
        val hilos = fs.map { f ->
            Thread {
                val d = File.createTempFile("par", ".mp3"); temporales += d; d.delete()
                ClienteShare("127.0.0.1", s.puerto, "K7M2QP", "equipo-${f.oferta.id}").descargar(f.oferta, d)
                resultados[f.oferta.id] = d.readBytes().contentEquals(f.archivo.readBytes())
            }.also { it.start() }
        }
        hilos.forEach { it.join(20_000) }
        assertEquals(mapOf(1 to true, 2 to true, 3 to true), resultados.toMap())
        assertEquals("el que envía ve quiénes se conectaron", 3, s.equiposConectados.size)
    }

    @Test fun elRangoDeHttpSeInterpretaBien() {
        assertEquals(0L to 99L, tramoShare(null, 100))
        assertEquals(10L to 99L, tramoShare("bytes=10-", 100))
        assertEquals(10L to 19L, tramoShare("bytes=10-19", 100))
        assertEquals("el final se acota al archivo", 90L to 99L, tramoShare("bytes=90-5000", 100))
        assertEquals("los últimos 20 bytes", 80L to 99L, tramoShare("bytes=-20", 100))
        assertEquals("un archivo vacío no revienta", 0L to -1L, tramoShare("bytes=0-", 0))
    }

    @Test fun laComparacionDeClavesNoSeDejaEngañar() {
        assertTrue(comparacionConstante("abc123", "abc123"))
        assertFalse(comparacionConstante("abc123", "abc124"))
        assertFalse(comparacionConstante("abc", "abc123"))
        assertFalse(comparacionConstante("", "x"))
    }

    @Test fun losNombresDeArchivoSonSegurosYLegibles() {
        val n = nombreArchivoShare(OfertaShare(1, "A/B:C*D?\"E<F>G|H", "Art\\ista", "", 0, 0, "MP3"))
        assertFalse("sin caracteres prohibidos: $n", n.any { it in "\\/:*?\"<>|" })
        assertTrue(n.endsWith(".mp3"))
        assertTrue(nombreArchivoShare(OfertaShare(1, "", "", "", 0, 0, "")).isNotBlank())
        assertTrue("no pasa de un largo razonable", nombreArchivoShare(OfertaShare(1, "x".repeat(500), "y", "", 0, 0, "mp3")).length < 130)
        assertFalse("no se escapa de la carpeta", nombreArchivoShare(OfertaShare(1, "../../etc/passwd", "a", "", 0, 0, "mp3")).contains(".."))
    }

    // ---------------------------------------------------------------- descubrimiento por la red

    @Test fun elAnuncioSoloLoEntiendeQuienBuscaEsaHuella() {
        val d = DescubrimientoShare.anuncio("aabbcc", 8123, "Móvil de Ana")
        assertEquals("Móvil de Ana", DescubrimientoShare.leer(d, d.size, "192.168.1.20", "aabbcc")!!.equipo)
        assertEquals(8123, DescubrimientoShare.leer(d, d.size, "192.168.1.20", "aabbcc")!!.puerto)
        assertNull("otra huella no lo ve", DescubrimientoShare.leer(d, d.size, "192.168.1.20", "ffffff"))
        assertNull("basura de la red se ignora", DescubrimientoShare.leer("hola".toByteArray(), 4, "1.1.1.1", "aabbcc"))
        assertNull("un puerto imposible se ignora", DescubrimientoShare.leer("RMUSIC-SHARE1|aabbcc|99999|x".toByteArray(), 28, "1.1.1.1", "aabbcc"))
    }

    @Test fun elReceptorEncuentraAlEmisorPorUdpYNoConfundeSesiones() {
        val puertoUdp = 45_900 + Random().nextInt(80)
        val huella = CodigoShare.huella("K7M2QP")
        val otra = CodigoShare.huella("ABCDEF")
        var seguir = true
        val loopback = InetAddress.getByName("127.0.0.1")
        // Dos emisores en la misma red: el de otra sesión no debe colarse.
        val t1 = Thread { DescubrimientoShare.emitir(huella, 7001, "Casa de Ana", loopback, puertoUdp) { seguir } }
        val t2 = Thread { DescubrimientoShare.emitir(otra, 7002, "Casa de Luis", loopback, puertoUdp) { seguir } }
        t1.start(); t2.start()
        try {
            val h = DescubrimientoShare.buscar(huella, 4_000, puertoUdp)
            assertNotNull("lo encontró", h)
            assertEquals(7001, h!!.puerto)
            assertEquals("Casa de Ana", h.equipo)
        } finally { seguir = false; t1.interrupt(); t2.interrupt() }
    }

    @Test fun siNadieAnunciaLaBusquedaTerminaSinColgarse() {
        val t = System.currentTimeMillis()
        assertNull(DescubrimientoShare.buscar(CodigoShare.huella("NADIEE"), 700, 45_990 + Random().nextInt(9)))
        assertTrue("respetó la espera", System.currentTimeMillis() - t < 3_000)
    }
}
