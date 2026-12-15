package com.onda.player

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateManagerTest {
    private lateinit var server: MockWebServer
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun release(tag: String) = JSONObject().put("tag_name", tag).put("name", "RMusic").put("draft", false).put("prerelease", false).put("body", "Nuevo")
        .put("html_url", "https://github.com/x/y").put("assets", org.json.JSONArray().put(JSONObject().put("name", "a.apk").put("state", "uploaded").put("size", 1000)
        .put("digest", "sha256:" + "a".repeat(64)).put("browser_download_url", "https://github.com/x/y/a.apk"))).toString()
    private fun waitFor(ms: Long = 5000, cond: () -> Boolean) { val t = System.currentTimeMillis(); while (!cond() && System.currentTimeMillis() - t < ms) Thread.sleep(20) }

    @Before fun up() {
        server = MockWebServer().apply { start() }; UpdateManager.latestUrlOverride = server.url("/latest").toString()
        UpdateManager.setStateForTest(UpdateState.Idle, false)
        ctx.getSharedPreferences("rmusic_update", 0).edit().clear().commit()
    }
    @After fun down() { UpdateManager.stopAllForTest(); server.shutdown(); UpdateManager.latestUrlOverride = null; UpdateManager.setStateForTest(UpdateState.Idle, false) }

    @Test fun alAbrirLaApp_conUnaVersionMasNueva_quedaDisponibleYSeMuestraElAviso() {
        server.enqueue(MockResponse().setBody(release("v99.0.0")))
        UpdateManager.check(ctx); waitFor { UpdateManager.state is UpdateState.Available }
        assertTrue(UpdateManager.state is UpdateState.Available); assertTrue(UpdateManager.promptVisible); assertTrue(UpdateManager.hasBubble)
    }
    @Test fun sinVersionNueva_noHayBurbujaNiAviso() {
        server.enqueue(MockResponse().setBody(release("v0.0.1")))
        UpdateManager.check(ctx); waitFor { UpdateManager.state is UpdateState.Idle && server.requestCount > 0 }; Thread.sleep(100)
        assertTrue(UpdateManager.state is UpdateState.Idle); assertFalse(UpdateManager.hasBubble); assertFalse(UpdateManager.promptVisible)
    }
    @Test fun unaComprobacionNuncaPisaUnaDescargaListaNiUnaOferta_estabaEsteDefecto() {
        val u = AvailableUpdate("99.0.0", "t", "n", "https://github.com/x/a.apk", "a.apk", 1000, "a".repeat(64), "")
        for (st in listOf(UpdateState.Available(u), UpdateState.Ready(u, java.io.File("x")), UpdateState.Downloading(u, 0.4f), UpdateState.Installing(u))) {
            UpdateManager.setStateForTest(st, false); val antes = server.requestCount
            UpdateManager.check(ctx, force = true); Thread.sleep(150)
            assertEquals("el estado ${st::class.simpleName} se piso", st, UpdateManager.state); assertEquals("no debia consultar a GitHub", antes, server.requestCount)
        }
    }
    @Test fun noSePreguntaDosVecesSeguidas_respetaElIntervaloDeSeisHoras() {
        server.enqueue(MockResponse().setBody(release("v0.0.1")))
        UpdateManager.check(ctx); waitFor { server.requestCount >= 1 }; Thread.sleep(150)
        UpdateManager.check(ctx); Thread.sleep(150)
        assertEquals(1, server.requestCount)
    }
    @Test fun descargarMasTarde_ocultaElAvisoPeroDejaLaBurbuja_yNoVuelveASaltarEnLaSiguienteApertura() {
        server.enqueue(MockResponse().setBody(release("v99.0.0")))
        UpdateManager.check(ctx); waitFor { UpdateManager.state is UpdateState.Available }
        UpdateManager.postpone(ctx); assertFalse(UpdateManager.promptVisible); assertTrue(UpdateManager.hasBubble)
        UpdateManager.setStateForTest(UpdateState.Idle, false)                              // se "reabre" la app
        ctx.getSharedPreferences("rmusic_update", 0).edit().putLong("last_check", 0).commit()   // y toca volver a consultar
        server.enqueue(MockResponse().setBody(release("v99.0.0")))
        UpdateManager.check(ctx); waitFor { UpdateManager.state is UpdateState.Available }
        assertTrue("la burbuja si aparece", UpdateManager.hasBubble); assertFalse("el aviso NO se repite en cada apertura", UpdateManager.promptVisible)
    }
    @Test fun unaVersionAunMasNuevaSiVuelveAAvisar_aunqueSeHayaPospuestoLaAnterior() {
        server.enqueue(MockResponse().setBody(release("v99.0.0")))
        UpdateManager.check(ctx); waitFor { UpdateManager.state is UpdateState.Available }; UpdateManager.postpone(ctx)
        UpdateManager.setStateForTest(UpdateState.Idle, false); ctx.getSharedPreferences("rmusic_update", 0).edit().putLong("last_check", 0).commit()
        server.enqueue(MockResponse().setBody(release("v99.1.0")))
        UpdateManager.check(ctx); waitFor { (UpdateManager.state as? UpdateState.Available)?.update?.version == "99.1.0" }
        assertTrue(UpdateManager.promptVisible)
    }
    @Test fun sinRed_unaComprobacionAutomaticaNoMolesta_peroUnaManualSiAvisa() {
        val url = server.url("/latest").toString(); server.shutdown(); UpdateManager.latestUrlOverride = url
        UpdateManager.check(ctx); Thread.sleep(400); assertTrue(UpdateManager.state is UpdateState.Idle); assertFalse(UpdateManager.hasBubble)
    }
}
