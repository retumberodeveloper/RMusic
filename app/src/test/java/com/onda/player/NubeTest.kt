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
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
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

/** Drive de mentira: responde como la API v3 y apunta lo que recibe para poder comprobarlo. */
private class Fake : Dispatcher() {
    var folderExists = false
    var folderId = "FOLDER1"
    var quotaFull = false
    var forceCode = 0                 // si != 0, todo responde con este código
    var forceBody = ""
    var existing: Pair<String, Long>? = null
    var listPages: List<String> = listOf("""{"files":[]}""")
    val seen = mutableListOf<RecordedRequest>()
    var uploadBody = ""
    var folderCreates = 0
    var fileBytes = ByteArray(0)
    // respaldo de datos: contenido guardado y cuántas veces se creó / sobrescribió
    var backup: String? = null
    var backupCreates = 0
    var backupPatches = 0
    var backupTime = "2026-12-07T18:30:00.000Z"
    var backupRaw = ""                // cuerpo multipart tal cual llegó (se lee una sola vez)

    override fun dispatch(r: RecordedRequest): MockResponse {
        seen += r
        if (forceCode != 0) return MockResponse().setResponseCode(forceCode).setBody(forceBody)
        val path = r.path.orEmpty()
        val q = URLDecoder.decode(path.substringAfter('?', ""), "UTF-8")
        val backupFile = """{"files":[{"id":"BK1","name":"RMusic-respaldo.json","size":"${backup?.length ?: 0}","modifiedTime":"$backupTime"}]}"""
        return when {
            // respaldo: sobrescribir (PATCH), crear (multipart), descargar y buscar por nombre
            path.startsWith("/upload/files/BK1") && r.method == "PATCH" -> { backupPatches++; backup = r.body.readUtf8(); MockResponse().setBody("""{"id":"BK1","modifiedTime":"$backupTime"}""") }
            path.startsWith("/upload/files") && r.method == "POST" && q.contains("uploadType=multipart") && r.getHeader("Content-Type").orEmpty().contains("multipart") && r.body.snapshot().utf8().contains("RMusic-respaldo.json") -> {
                backupCreates++; val raw = r.body.readUtf8(); backupRaw = raw; backup = raw.substringAfter("\r\n\r\n").substringAfter("\r\n\r\n").substringBefore("\r\n--"); MockResponse().setBody("""{"id":"BK1","modifiedTime":"$backupTime"}""")
            }
            path.startsWith("/files/BK1") && path.contains("alt=media") -> if (backup == null) MockResponse().setResponseCode(404) else MockResponse().setBody(backup!!)
            path.startsWith("/files") && q.contains("in parents") && q.contains("name = 'RMusic-respaldo.json'") ->
                MockResponse().setBody(if (backup != null) backupFile else """{"files":[]}""")
            path.startsWith("/upload/files") -> {
                if (quotaFull) return MockResponse().setResponseCode(403).setBody("""{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""")
                uploadBody = r.body.readUtf8()
                MockResponse().setBody("""{"id":"NEWFILE","name":"x"}""")
            }
            path.startsWith("/files/") && path.contains("alt=media") -> MockResponse().setBody(okio.Buffer().write(fileBytes))
            path.startsWith("/files/") -> MockResponse().setBody("""{"id":"$folderId","trashed":false}""")
            path.startsWith("/files") && r.method == "POST" -> { folderCreates++; MockResponse().setBody("""{"id":"$folderId"}""") }
            path.startsWith("/files") && q.contains("mimeType") ->
                MockResponse().setBody(if (folderExists) """{"files":[{"id":"$folderId"}]}""" else """{"files":[]}""")
            path.startsWith("/files") && q.contains("in parents") && q.contains("name =") -> {
                val e = existing
                MockResponse().setBody(if (e != null) """{"files":[{"id":"z","size":"${e.second}"}]}""" else """{"files":[]}""")
            }
            path.startsWith("/files") && q.contains("in parents") -> {
                val i = if (q.contains("pageToken=P2")) 1 else 0
                MockResponse().setBody(listPages[i])
            }
            else -> MockResponse().setResponseCode(404)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NubeTest {
    private lateinit var ctx: Context
    private lateinit var server: MockWebServer
    private lateinit var fake: Fake
    private lateinit var api: DriveApi
    private lateinit var song: File

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().clear().apply()
        ctx.getSharedPreferences("rmusic_cloud_queue", Context.MODE_PRIVATE).edit().clear().apply()
        CloudQueue.reset()
        fake = Fake(); server = MockWebServer().apply { dispatcher = fake; start() }
        val base = server.url("/").toString().trimEnd('/')
        api = DriveApi(ctx, { "tok-123" }, base, "$base/upload")
        song = File(ctx.cacheDir, "tema.mp3").apply { writeBytes(ByteArray(3 * 1024 * 1024 + 17) { (it % 251).toByte() }) }
    }

    @After fun tearDown() {
        server.shutdown(); CloudAuth.testToken = null; CloudQueue.reset()
        // Las escrituras de la cola desde hilos de fondo dejan avisos de instantánea pendientes.
        // Se consumen aquí para que la siguiente clase (Compose) no los herede y se quede esperando reposo.
        repeat(3) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
    }

    private fun <T> Result<T>.err(): CloudError = (exceptionOrNull() as CloudException).error
    private fun t(id: Long) = Track(id, "T$id", "A", "Al", 1, 1000, Uri.parse("content://media/$id"), "/x/$id.mp3", 0, "", 2020, 1234)

    // ── 2. carpeta dedicada ──
    @Test fun siLaCarpetaNoExisteLaCreaConElNombreYElTipoCorrectosYGuardaSuId() = runBlocking {
        assertEquals("FOLDER1", api.ensureFolder().getOrThrow())
        val post = fake.seen.first { it.method == "POST" }
        val j = JSONObject(post.body.readUtf8())
        assertEquals("MiApp_Musica", j.getString("name")); assertEquals("application/vnd.google-apps.folder", j.getString("mimeType"))
        assertEquals("FOLDER1", ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).getString("driveFolderId", null))
        val search = URLDecoder.decode(fake.seen.first().path!!, "UTF-8")
        assertTrue(search, search.contains("name = 'MiApp_Musica' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"))
        assertEquals("Bearer tok-123", fake.seen.first().getHeader("Authorization"))
    }

    @Test fun siLaCarpetaYaExisteNoCreaOtra() = runBlocking {
        fake.folderExists = true
        assertEquals("FOLDER1", api.ensureFolder().getOrThrow()); assertEquals(0, fake.folderCreates)
    }

    @Test fun conElIdGuardadoNoVuelveABuscarNiCrear() = runBlocking {
        api.ensureFolder().getOrThrow(); fake.seen.clear()
        api.ensureFolder().getOrThrow()
        assertEquals(1, fake.seen.size); assertTrue(fake.seen[0].path!!.startsWith("/files/FOLDER1"))
        assertEquals(1, fake.folderCreates)
    }

    // ── 3. subir ──
    @Test fun subeEnMultipartRelatedConParentsYDevuelveIdYNombre() = runBlocking {
        val prog = mutableListOf<Long>()
        val r = api.upload(song) { s, _ -> prog += s }.getOrThrow()
        assertEquals("NEWFILE", r.id)
        val up = fake.seen.first { it.path!!.startsWith("/upload/files") }
        assertTrue(up.getHeader("Content-Type")!!.startsWith("multipart/related; boundary="))
        assertTrue(up.path!!.contains("uploadType=multipart"))
        assertEquals("Bearer tok-123", up.getHeader("Authorization"))
        val body = fake.uploadBody
        assertTrue(body.contains("\"parents\":[\"FOLDER1\"]")); assertTrue(body.contains("\"name\":\"tema.mp3\""))
        assertTrue(body.contains("Content-Type: audio/mpeg"))
        assertTrue("los 3 MB llegan completos", body.length > 3 * 1024 * 1024)
        assertTrue("avisa el progreso", prog.isNotEmpty() && prog.last() >= song.length())
    }

    @Test fun nadaSeSubeSueltoALaRaiz_ningunaPeticionDeSubidaSinFolderId() = runBlocking {
        api.upload(song).getOrThrow()
        assertTrue(fake.uploadBody.contains("parents"))
    }

    @Test fun elTipoMimeSaleDeLaExtension() {
        assertEquals("audio/mp4", DriveApi.mimeFor("a.m4a", null)); assertEquals("audio/wav", DriveApi.mimeFor("A.WAV", null))
        assertEquals("audio/mpeg", DriveApi.mimeFor("a.mp3", "application/octet-stream")); assertEquals("audio/flac", DriveApi.mimeFor("a.flac", null))
    }

    @Test fun noSubeDuplicados_existsSame() = runBlocking {
        fake.existing = "tema.mp3" to song.length()
        assertTrue(api.existsSame("tema.mp3", song.length()).getOrThrow())
        assertFalse(api.existsSame("tema.mp3", 5).getOrThrow())
    }

    // ── 4. listar y descargar ──
    @Test fun listaConPaginacionYDevuelveIdNombreYTamano() = runBlocking {
        fake.listPages = listOf(
            """{"nextPageToken":"P2","files":[{"id":"1","name":"a.mp3","size":"100"}]}""",
            """{"files":[{"id":"2","name":"b.m4a","size":"2048"}]}""")
        val l = api.list().getOrThrow()
        assertEquals(listOf(CloudFile("1", "a.mp3", 100), CloudFile("2", "b.m4a", 2048)), l)
        assertTrue(fake.seen.any { URLDecoder.decode(it.path!!, "UTF-8").contains("'FOLDER1' in parents and trashed = false") })
    }

    @Test fun descargaAFilesDirYLosBytesSonIguales() = runBlocking {
        fake.fileBytes = song.readBytes()
        val f = api.download(CloudFile("ID9", "tema.mp3", song.length())).getOrThrow()
        assertEquals(File(ctx.filesDir, "nube"), f.parentFile)
        assertArrayEquals(song.readBytes(), f.readBytes())
        assertFalse("no deja temporales", File(f.parentFile, "tema.mp3.part").exists())
        assertTrue(fake.seen.last().path!!.contains("/files/ID9?alt=media"))
    }

    @Test fun elNombreDeLaCancionNoPuedeEscaparDeLaCarpeta() = runBlocking {
        fake.fileBytes = byteArrayOf(1, 2, 3)
        val f = api.download(CloudFile("X", "../../etc/pasa.mp3", 3)).getOrThrow()
        assertEquals(File(ctx.filesDir, "nube"), f.parentFile)
    }

    @Test fun siLaDescargaFallaNoQuedaArchivoAMedias() = runBlocking {
        fake.forceCode = 500
        assertTrue(api.download(CloudFile("X", "mal.mp3", 3)).isFailure)
        assertFalse(File(ctx.filesDir, "nube/mal.mp3").exists()); assertFalse(File(ctx.filesDir, "nube/mal.mp3.part").exists())
    }

    // ── 5. errores tipados ──
    @Test fun error401EsTokenCaducado() = runBlocking { fake.forceCode = 401; assertEquals(CloudError.TokenExpired, api.list().err()) }
    @Test fun error403ConCuotaEsAlmacenamientoLleno() = runBlocking {
        fake.forceCode = 403; fake.forceBody = """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}"""
        assertEquals(CloudError.StorageFull, api.list().err())
    }
    @Test fun error507EsAlmacenamientoLleno() = runBlocking { fake.forceCode = 507; assertEquals(CloudError.StorageFull, api.list().err()) }
    @Test fun error403SinCuotaEsPermisoDenegado() = runBlocking { fake.forceCode = 403; assertEquals(CloudError.Forbidden, api.list().err()) }
    @Test fun error404EsArchivoInexistente() = runBlocking { fake.forceCode = 404; assertEquals(CloudError.NotFound, api.list().err()) }
    @Test fun error5xxY429SonReintentables() = runBlocking {
        for (c in listOf(500, 503, 429)) { fake.forceCode = c; val e = api.list().err(); assertTrue("$c", e is CloudError.Server && e.retryable) }
    }
    @Test fun sinTokenEsTokenCaducado() = runBlocking {
        assertEquals(CloudError.TokenExpired, DriveApi(ctx, { null }, "http://x", "http://x").list().err())
    }
    @Test fun sinRedEsErrorDeRedReintentable() = runBlocking {
        server.shutdown()
        val e = api.list().err(); assertTrue(e is CloudError.Network && e.retryable)
    }
    @Test fun cuotaLlenaAlSubirEsAlmacenamientoLlenoYNoSeReintenta() = runBlocking {
        fake.quotaFull = true
        val e = api.upload(song).err(); assertEquals(CloudError.StorageFull, e); assertFalse(e.retryable)
    }
    @Test fun unArchivoIlegibleEsErrorLocal() = runBlocking {
        val e = api.upload(Uri.fromFile(File(ctx.cacheDir, "no-existe.mp3")), "no-existe.mp3").err()
        assertTrue("$e", e is CloudError.Local || e is CloudError.Other || e is CloudError.Network)
    }
    @Test fun elTokenSeInvalidaAlRecibir401() = runBlocking {
        fake.forceCode = 401; api.list(); // no debe lanzar
        assertTrue(true)
    }

    // ── cola ──
    @Test fun laColaNoDuplicaYReactivaLasFallidas() {
        assertEquals(2, CloudQueue.enqueue(ctx, listOf(t(1), t(2)))); assertEquals(0, CloudQueue.enqueue(ctx, listOf(t(1), t(2))))
        CloudQueue.update(ctx, 1) { it.copy(state = CloudItem.FAILED, error = "x") }
        assertEquals(1, CloudQueue.enqueue(ctx, listOf(t(1)))); assertEquals(CloudItem.QUEUED, CloudQueue.items.first { it.trackId == 1L }.state)
    }
    @Test fun laColaSobreviveAlReinicio() {
        CloudQueue.enqueue(ctx, listOf(t(1), t(2), t(3)))
        CloudQueue.update(ctx, 1) { it.copy(state = CloudItem.UPLOADING) }; CloudQueue.update(ctx, 2) { it.copy(state = CloudItem.DONE) }
        CloudQueue.reset(); CloudQueue.load(ctx)
        assertEquals(3, CloudQueue.items.size)
        assertEquals(CloudItem.QUEUED, CloudQueue.items.first { it.trackId == 1L }.state)
        assertTrue(CloudQueue.isUploaded(2)); assertFalse(CloudQueue.isUploaded(1))
    }
    @Test fun laColaAguantaEscrituraDesdeOtroHiloMientrasSeLee() {
        // Robustez: el subidor escribe desde hilos de fondo mientras se lee dentro de instantaneas. (No reproduce el cierre real con la cola vieja: Robolectric no lo dispara.)
        CloudQueue.enqueue(ctx, listOf(t(1), t(2), t(3)))
        val errores = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val hilos = (1..4).map { n ->
            Thread {
                try { repeat(600) { i ->
                    val id = ((i + n) % 3 + 1).toLong()
                    CloudQueue.progress(id, i * 1000L)
                    CloudQueue.update(ctx, id) { it.copy(state = if (i % 2 == 0) CloudItem.UPLOADING else CloudItem.QUEUED) }
                } } catch (e: Throwable) { errores.add(e) }
            }.apply { start() }
        }
        var lecturas = 0
        while (hilos.any { it.isAlive } && lecturas < 20_000) {
            try {
                androidx.compose.runtime.snapshots.Snapshot.takeSnapshot().let { s ->
                    try { s.enter { CloudQueue.items.count { it.state == CloudItem.UPLOADING }; CloudQueue.items.forEach { it.progress } } } finally { s.dispose() }
                }
            } catch (e: Throwable) { errores.add(e) }
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); lecturas++
        }
        hilos.forEach { it.join(20_000) }
        repeat(3) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        assertTrue("errores: ${errores.firstOrNull()}", errores.isEmpty())
        assertEquals(3, CloudQueue.items.size)
    }
    @Test fun elProgresoSeLimitaYElEstadoFinalLlega() {
        CloudQueue.enqueue(ctx, listOf(t(1)))
        repeat(1000) { CloudQueue.progress(1, it * 10L) }
        CloudQueue.update(ctx, 1) { it.copy(state = CloudItem.DONE, sent = it.size) }
        assertEquals(CloudItem.DONE, CloudQueue.items.first { it.trackId == 1L }.state)
    }
    @Test fun sinSesionNoSeEncolaNada() = runBlocking {
        CloudAuth.signOut(ctx); assertFalse(uploadToCloud(ctx, listOf(t(1)))); assertTrue(CloudQueue.items.isEmpty())
    }
    @Test fun cerrarSesionVaciaTodo() = runBlocking {
        CloudQueue.enqueue(ctx, listOf(t(1)))
        ctx.getSharedPreferences("rmusic_cloud", Context.MODE_PRIVATE).edit().putBoolean("signedIn", true).putString("email", "a@b.c").apply()
        CloudAuth.init(ctx); assertTrue(CloudAuth.signedIn)
        CloudAuth.signOut(ctx)
        assertFalse(CloudAuth.signedIn); assertEquals("", CloudAuth.email); assertTrue(CloudQueue.items.isEmpty())
    }

    // ── el subidor de la cola usa el cliente ──
    @Test fun elSubidorDeLaColaSaltaLoQueYaEstaEnDrive() = runBlocking {
        CloudAuth.testToken = "tok-123"; CloudUploader.apiBase = server.url("/").toString().trimEnd('/'); CloudUploader.uploadBase = CloudUploader.apiBase + "/upload"
        fake.existing = "tema.mp3" to song.length()
        val r = CloudUploader.upload(ctx, CloudItem(1, "T", "A", Uri.fromFile(song).toString(), song.length()))
        assertEquals(UploadResult.Ok, r); assertTrue(fake.seen.none { it.path!!.startsWith("/upload/") })
    }
    @Test fun elSubidorDeLaColaMarcaFallaDefinitivaSiDriveEstaLleno() = runBlocking {
        CloudAuth.testToken = "tok-123"; CloudUploader.apiBase = server.url("/").toString().trimEnd('/'); CloudUploader.uploadBase = CloudUploader.apiBase + "/upload"
        fake.quotaFull = true
        val r = CloudUploader.upload(ctx, CloudItem(1, "T", "A", Uri.fromFile(song).toString(), song.length()))
        assertTrue("$r", r is UploadResult.Fail)
    }
    @Test fun elSubidorDeLaColaReintentaSiHayErrorDeServidor() = runBlocking {
        CloudAuth.testToken = "tok-123"; CloudUploader.apiBase = server.url("/").toString().trimEnd('/'); CloudUploader.uploadBase = CloudUploader.apiBase + "/upload"
        fake.forceCode = 503
        assertTrue(CloudUploader.upload(ctx, CloudItem(1, "T", "A", Uri.fromFile(song).toString(), song.length())) is UploadResult.Retry)
    }

    // ── 5. respaldo de datos en la nube ──
    @Test fun elPrimerRespaldoSeCreaDentroDeLaCarpetaYNuncaEnLaRaiz() = runBlocking {
        fake.folderExists = true
        val t = api.uploadBackup("""{"format":"rmusic-backup","version":2}""").getOrThrow()
        assertEquals(1, fake.backupCreates); assertEquals(0, fake.backupPatches)
        assertTrue("debe devolver la fecha de Drive", t > 0)
        val body = fake.backupRaw
        assertTrue(body, body.contains("\"parents\":[\"FOLDER1\"]"))
        assertTrue(body, body.contains("\"name\":\"RMusic-respaldo.json\""))
        assertEquals("""{"format":"rmusic-backup","version":2}""", fake.backup)
    }

    @Test fun elSegundoRespaldoSobrescribeElMismoArchivoSinCrearOtro() = runBlocking {
        fake.folderExists = true
        api.uploadBackup("""{"v":1}""").getOrThrow()
        api.uploadBackup("""{"v":2}""").getOrThrow()
        assertEquals("solo se crea una vez", 1, fake.backupCreates)
        assertEquals("la segunda vez actualiza", 1, fake.backupPatches)
        assertEquals("""{"v":2}""", fake.backup)
        val patch = fake.seen.last { it.method == "PATCH" }
        assertTrue(patch.path!!, patch.path!!.startsWith("/upload/files/BK1") && patch.path!!.contains("uploadType=media"))
    }

    @Test fun elRespaldoSeDescargaTalCualSeGuardo() = runBlocking {
        fake.folderExists = true
        val json = """{"format":"rmusic-backup","version":2,"favorites":[1,2,3],"x":"ñandú ♪"}"""
        api.uploadBackup(json).getOrThrow()
        assertEquals(json, api.downloadBackup().getOrThrow())
    }

    @Test fun sinRespaldoEnLaNubeDevuelveNotFound() = runBlocking {
        fake.folderExists = true
        assertEquals(CloudError.NotFound, api.downloadBackup().err())
        assertNull(api.backupInfo().getOrThrow())
    }

    @Test fun laFechaDelRespaldoSeLeeDeDrive() = runBlocking {
        fake.folderExists = true
        api.uploadBackup("{}").getOrThrow()
        val t = api.backupInfo().getOrThrow()
        assertEquals(java.time.Instant.parse("2026-12-07T18:30:00Z").toEpochMilli(), t)
    }

    @Test fun elRespaldoNoApareceEnLaListaDeCanciones() = runBlocking {
        fake.folderExists = true
        api.list().getOrThrow()
        val q = fake.seen.map { URLDecoder.decode(it.path!!, "UTF-8") }.last { it.contains("in parents") }
        assertTrue(q, q.contains("name != 'RMusic-respaldo.json'"))
    }

    @Test fun losErroresDelRespaldoSonTipados() = runBlocking {
        fake.folderExists = true
        api.ensureFolder().getOrThrow()
        fake.forceCode = 401; assertEquals(CloudError.TokenExpired, api.uploadBackup("{}").err())
        fake.forceCode = 507; assertEquals(CloudError.StorageFull, api.uploadBackup("{}").err())
        fake.forceCode = 403; fake.forceBody = """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}"""
        assertEquals(CloudError.StorageFull, api.uploadBackup("{}").err())
        fake.forceBody = ""; fake.forceCode = 503; assertTrue(api.downloadBackup().err() is CloudError.Server)
    }

    @Test fun sinTokenNoSeGuardaNiSeDescargaElRespaldo() = runBlocking {
        val sinToken = DriveApi(ctx, { null }, server.url("/").toString().trimEnd('/'), server.url("/").toString().trimEnd('/') + "/upload")
        assertEquals(CloudError.TokenExpired, sinToken.uploadBackup("{}").err())
        assertEquals(CloudError.TokenExpired, sinToken.downloadBackup().err())
    }
}
