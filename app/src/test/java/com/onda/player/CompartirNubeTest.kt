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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLDecoder

private const val IDX = "1IndiceRMusicAbCdEfGhIjKlMnOp0123"
private const val S1 = "1CancionUnoAbCdEfGhIjKlMnOpQr0123"
private const val S2 = "1CancionDosAbCdEfGhIjKlMnOpQr4567"

/** Drive de mentira para compartir: lleva la cuenta de permisos, del indice y de las descargas publicas. */
private class FakeShare : Dispatcher() {
    val songs = listOf(Triple(S1, "uno.mp3", 5L), Triple(S2, "dos.mp3", 7L))
    val publicIds = mutableSetOf<String>()
    var permCalls = 0
    var index: String? = null
    var indexCreates = 0
    var indexPatches = 0
    var failPermissionFor: String? = null
    var htmlInstead = false
    var publicCode = 0
    val bytes = mapOf(S1 to "AAAAA".toByteArray(), S2 to "BBBBBBB".toByteArray())

    override fun dispatch(r: RecordedRequest): MockResponse {
        val path = r.path.orEmpty()
        val q = URLDecoder.decode(path.substringAfter('?', ""), "UTF-8")
        return when {
            // descarga publica (sin token)
            path.startsWith("/download") -> {
                if (publicCode != 0) return MockResponse().setResponseCode(publicCode)
                val id = q.substringAfter("id=").substringBefore("&")
                if (htmlInstead) return MockResponse().setHeader("Content-Type", "text/html").setBody("<html>limite</html>")
                if (id == IDX) { if (index != null && IDX in publicIds) MockResponse().setHeader("Content-Type", "application/json").setBody(index!!) else MockResponse().setResponseCode(404) }
                else if (id in publicIds && bytes[id] != null) MockResponse().setHeader("Content-Type", "audio/mpeg").setBody(okio.Buffer().write(bytes[id]!!))
                else MockResponse().setResponseCode(404)
            }
            // permisos
            path.contains("/permissions") && r.method == "POST" -> {
                val id = path.substringAfter("/files/").substringBefore("/")
                val b = JSONObject(r.body.readUtf8())
                if (failPermissionFor == id) return MockResponse().setResponseCode(403)
                assertEquals("reader", b.getString("role")); assertEquals("anyone", b.getString("type"))
                permCalls++; publicIds += id; MockResponse().setBody("""{"id":"perm"}""")
            }
            // indice: sobrescribir / crear
            path.startsWith("/upload/files/$IDX") && r.method == "PATCH" -> { indexPatches++; index = r.body.readUtf8(); MockResponse().setBody("""{"id":"$IDX"}""") }
            path.startsWith("/upload/files") && r.method == "POST" && r.body.snapshot().utf8().contains("RMusic-compartido.json") -> {
                indexCreates++; val raw = r.body.readUtf8(); index = raw.substringAfter("\r\n\r\n").substringAfter("\r\n\r\n").substringBefore("\r\n--"); MockResponse().setBody("""{"id":"$IDX"}""")
            }
            path.startsWith("/files") && q.contains("in parents") && q.contains("name = 'RMusic-compartido.json'") ->
                MockResponse().setBody(if (index != null) """{"files":[{"id":"$IDX"}]}""" else """{"files":[]}""")
            // carpeta
            path.startsWith("/files/FOLDER1") -> MockResponse().setBody("""{"id":"FOLDER1","trashed":false}""")
            path.startsWith("/files") && q.contains("mimeType") -> MockResponse().setBody("""{"files":[{"id":"FOLDER1"}]}""")
            // lista de canciones de la carpeta
            path.startsWith("/files") && q.contains("in parents") ->
                MockResponse().setBody("""{"files":[${songs.joinToString(",") { """{"id":"${it.first}","name":"${it.second}","size":"${it.third}"}""" }}]}""")
            else -> MockResponse().setResponseCode(404)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompartirNubeTest {
    private lateinit var ctx: Context
    private lateinit var server: MockWebServer
    private lateinit var fake: FakeShare
    private lateinit var api: DriveApi
    private lateinit var pub: PublicDrive

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().clear().apply()
        File(ctx.filesDir, "nube").deleteRecursively()
        fake = FakeShare(); server = MockWebServer().apply { dispatcher = fake; start() }
        val base = server.url("/").toString().trimEnd('/')
        api = DriveApi(ctx, { "tok-123" }, base, "$base/upload")
        pub = PublicDrive(ctx, base)
    }
    @After fun tearDown() { server.shutdown() }

    // ── enlaces ──
    @Test fun sacaElIdDeLosFormatosDeEnlace() {
        val id = "1AbCdEfGhIjKlMnOpQrStUvWxYz012345"
        assertEquals(id, PublicDrive.parseId("https://drive.google.com/file/d/$id/view?usp=sharing"))
        assertEquals(id, PublicDrive.parseId("https://drive.google.com/open?id=$id"))
        assertEquals(id, PublicDrive.parseId("  $id  "))
        assertEquals(id, PublicDrive.parseId("Mira esto: https://drive.google.com/file/d/$id/view"))
        assertNull(PublicDrive.parseId("hola mundo")); assertNull(PublicDrive.parseId("")); assertNull(PublicDrive.parseId("https://google.com"))
    }
    @Test fun elEnlaceQueSeMandaApuntaAlIndice() {
        assertEquals("https://drive.google.com/file/d/$IDX/view?usp=sharing", PublicDrive.linkFor(IDX))
        assertEquals(IDX, PublicDrive.parseId(PublicDrive.linkFor(IDX)))
    }

    // ── compartir ──
    @Test fun compartirHaceCadaCancionPublicaYPublicaElIndice() = runBlocking {
        val progreso = mutableListOf<Int>()
        val id = api.shareAll { d, _ -> progreso += d }.getOrThrow()
        assertEquals(IDX, id)
        assertEquals(setOf(S1, S2, IDX), fake.publicIds)       // canciones + indice, nada mas
        assertEquals(3, fake.permCalls)
        assertEquals(listOf(1, 2), progreso)
        val o = JSONObject(fake.index!!)
        assertEquals("RMusic", o.getString("app")); assertEquals(2, o.getJSONArray("songs").length())
        assertEquals(S1, o.getJSONArray("songs").getJSONObject(0).getString("id"))
    }
    @Test fun compartirDosVecesSobrescribeElMismoIndice() = runBlocking {
        api.shareAll().getOrThrow(); api.shareAll().getOrThrow()
        assertEquals(1, fake.indexCreates); assertEquals(1, fake.indexPatches)
    }
    @Test fun sinCancionesNoSeCompartenada() = runBlocking {
        val vacio = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val q = URLDecoder.decode(r.path.orEmpty().substringAfter('?', ""), "UTF-8")
                return when {
                    r.path.orEmpty().startsWith("/files/FOLDER1") -> MockResponse().setBody("""{"id":"FOLDER1","trashed":false}""")
                    q.contains("mimeType") -> MockResponse().setBody("""{"files":[{"id":"FOLDER1"}]}""")
                    else -> MockResponse().setBody("""{"files":[]}""")
                }
            }
        }
        server.dispatcher = vacio
        val e = (api.shareAll().exceptionOrNull() as CloudException).error
        assertTrue(e is CloudError.Local)
    }
    @Test fun siDriveRechazaUnPermisoElErrorSeAvisa() = runBlocking {
        fake.failPermissionFor = S2
        val r = api.shareAll()
        assertTrue(r.exceptionOrNull() is CloudException)
        assertTrue((r.exceptionOrNull() as CloudException).error is CloudError.Forbidden)
    }

    // ── recibir (sin token) ──
    @Test fun elReceptorLeeElIndiceYListaLasCancionesSinSesion() = runBlocking {
        api.shareAll().getOrThrow()
        val lista = pub.readIndex(PublicDrive.linkFor(IDX)).getOrThrow()
        assertEquals(listOf(S1, S2), lista.map { it.id })
        assertEquals(listOf("uno.mp3", "dos.mp3"), lista.map { it.name })
        assertEquals(listOf(5L, 7L), lista.map { it.size })
    }
    @Test fun unEnlaceDeOtraCosaQueNoEsRMusicSeRechaza() = runBlocking {
        fake.publicIds += IDX; fake.index = """{"hola":"mundo"}"""
        val e = (pub.readIndex(PublicDrive.linkFor(IDX)).exceptionOrNull() as CloudException).error
        assertTrue(e is CloudError.Local); assertTrue(e.message.contains("RMusic"))
    }
    @Test fun unIndiceQueNoSePublicoDa404Tipado() = runBlocking {
        val e = (pub.readIndex(PublicDrive.linkFor(IDX)).exceptionOrNull() as CloudException).error
        assertTrue(e is CloudError.NotFound)
    }
    @Test fun recibirTodoDePuntaAPunta() = runBlocking {
        api.shareAll().getOrThrow()
        val lista = pub.readIndex(PublicDrive.linkFor(IDX)).getOrThrow()
        val archivos = lista.map { pub.download(it).getOrThrow() }
        assertEquals(listOf("AAAAA", "BBBBBBB"), archivos.map { it.readText() })
    }
    @Test fun enlaceQueNoEsDeDriveDaErrorClaro() = runBlocking {
        val e = (pub.readIndex("hola").exceptionOrNull() as CloudException).error
        assertTrue(e is CloudError.Local); assertTrue(e.message.contains("Drive"))
    }
    @Test fun descargarUnaCancionPublicaLaGuardaCompleta() = runBlocking {
        api.shareAll().getOrThrow()
        val f = pub.download(SharedSong(S1, "uno.mp3", 5)).getOrThrow()
        assertEquals("uno.mp3", f.name); assertEquals("AAAAA", f.readText())
        assertFalse(File(f.parentFile, "uno.mp3.part").exists())
    }
    @Test fun unaCancionNoPublicaDa404TipadoYNoDejaTemporales() = runBlocking {
        val r = pub.download(SharedSong(S2, "dos.mp3", 7))             // nadie la hizo publica
        assertTrue((r.exceptionOrNull() as CloudException).error is CloudError.NotFound)
        assertFalse(File(ctx.filesDir, "nube/dos.mp3.part").exists()); assertFalse(File(ctx.filesDir, "nube/dos.mp3").exists())
    }
    @Test fun siDriveDevuelveUnaPaginaHtmlNoSeGuardaComoCancion() = runBlocking {
        api.shareAll().getOrThrow(); fake.htmlInstead = true
        val r = pub.download(SharedSong(S1, "uno.mp3", 5))
        assertTrue((r.exceptionOrNull() as CloudException).error is CloudError.Local)
        assertFalse(File(ctx.filesDir, "nube/uno.mp3").exists()); assertFalse(File(ctx.filesDir, "nube/uno.mp3.part").exists())
    }
    @Test fun errorDelServidorEsReintentable() = runBlocking {
        fake.publicCode = 503
        val e = (pub.download(SharedSong(S1, "uno.mp3", 5)).exceptionOrNull() as CloudException).error
        assertTrue(e is CloudError.Server); assertTrue(e.retryable)
    }
    @Test fun noMandaNingunTokenAlDescargarPublico() = runBlocking {
        api.shareAll().getOrThrow()
        while (server.requestCount > 0 && runCatching { server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull() != null) { /* vaciar lo de compartir, que si lleva token */ }
        pub.readIndex(PublicDrive.linkFor(IDX)).getOrThrow()
        pub.download(SharedSong(S1, "uno.mp3", 5)).getOrThrow()
        val vistas = generateSequence { server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) }.toList()
        assertEquals(2, vistas.size)
        vistas.forEach { assertTrue(it.path!!.startsWith("/download")); assertNull(it.getHeader("Authorization")) }
    }
    @Test fun nombresConCaracteresRarosSeLimpian() = runBlocking {
        api.shareAll().getOrThrow()
        val f = pub.download(SharedSong(S1, "a/b:c*d.mp3", 5)).getOrThrow()
        assertEquals("a_b_c_d.mp3", f.name); assertEquals(File(ctx.filesDir, "nube").canonicalPath, f.parentFile!!.canonicalPath)
    }
}
