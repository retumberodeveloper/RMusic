package com.onda.player

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateClientTest {
    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private val http = OkHttpClient()
    private val apk = ByteArray(300_000) { (it * 31 + 7).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Before fun up() { server = MockWebServer().apply { start() }; dir = File(System.getProperty("java.io.tmpdir"), "upd_${System.nanoTime()}").apply { mkdirs() } }
    @After fun down() { server.shutdown(); dir.deleteRecursively() }

    private fun releaseJson(tag: String = "v1.32.76") = JSONObject().put("tag_name", tag).put("name", "RMusic").put("draft", false).put("prerelease", false)
        .put("body", "Novedades").put("html_url", "https://github.com/x/y")
        .put("assets", org.json.JSONArray().put(JSONObject().put("name", "RMusic.apk").put("state", "uploaded").put("size", apk.size)
            .put("digest", "sha256:" + sha(apk)).put("browser_download_url", "https://github.com/x/y/releases/download/$tag/RMusic.apk"))).toString()

    private fun client() = UpdateClient(http, server.url("/latest").toString())
    /** El cliente solo descarga de github.com, asi que en la prueba se apunta la URL del APK al servidor local con un update a mano. */
    private fun update(sizeOverride: Long = apk.size.toLong(), shaOverride: String = sha(apk)) = AvailableUpdate("1.32.76", "t", "n",
        "https://github.com/x/RMusic.apk", "RMusic.apk", sizeOverride, shaOverride, "")
    private fun clientForDownload(): UpdateClient {
        val rewrite = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/apk")).build()) }.build()
        return UpdateClient(rewrite, server.url("/latest").toString())
    }

    // ---- consulta ----
    @Test fun hayVersionNueva_seDevuelveConSusDatos() {
        server.enqueue(MockResponse().setBody(releaseJson()))
        val r = client().check("1.32.75"); assertTrue(r is UpdateCheck.Available)
        assertEquals("1.32.76", (r as UpdateCheck.Available).update.version)
        val req = server.takeRequest(); assertEquals("application/vnd.github+json", req.getHeader("Accept"))
    }
    @Test fun siEstaAlDia_dice_alDia() { server.enqueue(MockResponse().setBody(releaseJson("v1.32.75"))); assertTrue(client().check("1.32.75") is UpdateCheck.UpToDate) }
    @Test fun sinReleasesTodavia_404_noEsUnError() { server.enqueue(MockResponse().setResponseCode(404)); assertTrue(client().check("1.32.75") is UpdateCheck.UpToDate) }
    @Test fun limiteDeGitHub_403_seExplicaYNoSeFingeQueEstaAlDia() {
        server.enqueue(MockResponse().setResponseCode(403)); val r = client().check("1.32.75")
        assertTrue(r is UpdateCheck.Failed); assertTrue((r as UpdateCheck.Failed).reason.contains("limit"))
    }
    @Test fun errorDelServidor_seReportaComoFallo() { server.enqueue(MockResponse().setResponseCode(500)); assertTrue(client().check("1.0.0") is UpdateCheck.Failed) }
    @Test fun respuestaQueNoEsUnRelease_esFallo_noAlDia() { server.enqueue(MockResponse().setBody("<html>proxy</html>")); assertTrue(client().check("1.0.0") is UpdateCheck.Failed) }
    @Test fun sinConexion_esFalloNoExcepcion() { val url = server.url("/latest").toString(); server.shutdown(); assertTrue(UpdateClient(http, url).check("1.0.0") is UpdateCheck.Failed) }

    // ---- descarga ----
    @Test fun descargaCorrecta_dejaElArchivoIgualYReportaProgreso() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk))); val t = File(dir, "u.apk"); val prog = ArrayList<Float>()
        clientForDownload().download(update(), t, onProgress = { prog.add(it) })
        assertTrue(t.exists()); assertEquals(sha(apk), sha(t.readBytes())); assertEquals(1f, prog.last(), 0f)
        assertTrue("el progreso no baja", prog.zipWithNext().all { (a, b) -> b >= a }); assertFalse(File(dir, "u.apk.part").exists())
    }
    @Test fun archivoAlterado_seDescartaYNoQuedaNada() {
        val bad = apk.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(bad))); val t = File(dir, "u.apk")
        val e = runCatching { clientForDownload().download(update(), t) }.exceptionOrNull()
        assertTrue(e is UpdateDownloadException); assertTrue(e!!.message!!.contains("SHA-256"))
        assertFalse(t.exists()); assertFalse(File(dir, "u.apk.part").exists())
    }
    @Test fun descargaIncompleta_seDescarta() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk.copyOf(100_000)))); val t = File(dir, "u.apk")
        val e = runCatching { clientForDownload().download(update(), t) }.exceptionOrNull()
        assertTrue(e is UpdateDownloadException); assertTrue(e!!.message!!.contains("incompleta")); assertFalse(t.exists())
    }
    @Test fun archivoMasGrandeDeLoPublicado_seCortaAlMomento() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk + ByteArray(50_000)))); val t = File(dir, "u.apk")
        val e = runCatching { clientForDownload().download(update(), t) }.exceptionOrNull()
        assertTrue(e is UpdateDownloadException); assertTrue(e!!.message!!.contains("más grande")); assertFalse(t.exists())
    }
    @Test fun conexionCortadaAMitad_seReportaYNoDejaBasura() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)); val t = File(dir, "u.apk")
        val e = runCatching { clientForDownload().download(update(), t) }.exceptionOrNull()
        assertTrue("debia fallar con UpdateDownloadException, fue $e", e is UpdateDownloadException); assertFalse(t.exists()); assertFalse(File(dir, "u.apk.part").exists())
    }
    @Test fun httpDeErrorEnLaDescarga_seReporta() {
        server.enqueue(MockResponse().setResponseCode(404)); val t = File(dir, "u.apk")
        assertTrue(runCatching { clientForDownload().download(update(), t) }.exceptionOrNull() is UpdateDownloadException)
    }
    @Test fun cancelarAMitad_paraYBorraLoDescargado_sinDisfrazarseDeErrorDeRed() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk))); val t = File(dir, "u.apk"); var n = 0
        val e = runCatching { clientForDownload().download(update(), t, isCancelled = { ++n > 2 }) }.exceptionOrNull()
        assertTrue("debia ser UpdateCancelledException, fue $e", e is UpdateCancelledException); assertFalse(t.exists()); assertFalse(File(dir, "u.apk.part").exists())
    }
    @Test fun unEnlaceQueNoEsDeGitHub_seRechazaAntesDeConectar() {
        val u = update().copy(apkUrl = "https://evil.example.com/a.apk")
        assertTrue(runCatching { clientForDownload().download(u, File(dir, "u.apk")) }.exceptionOrNull() is IllegalArgumentException); assertEquals(0, server.requestCount)
    }
    @Test fun unaDescargaAnteriorAjenaSeSobreescribe_noSeMezcla() {
        val t = File(dir, "u.apk").apply { writeBytes(ByteArray(10) { 9 }) }
        server.enqueue(MockResponse().setBody(Buffer().write(apk))); clientForDownload().download(update(), t)
        assertEquals(sha(apk), sha(t.readBytes()))
    }
}
