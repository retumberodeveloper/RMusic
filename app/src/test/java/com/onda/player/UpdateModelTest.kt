package com.onda.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateModelTest {
    private val sha = "b97554640b65595c504be3266987300bdce0ba4035bee58eb5153e253795d33d"
    private fun real(): String = javaClass.getResource("/update/latest_real.json")!!.readText()

    private fun release(tag: String = "v1.32.76", draft: Boolean = false, pre: Boolean = false, body: String = "Lo nuevo",
                        assetName: String = "RMusic-1.32.76.apk", digest: String = "sha256:$sha", size: Long = 22970841,
                        url: String = "https://github.com/retumberodeveloper/RMusic/releases/download/v1.32.76/RMusic-1.32.76.apk",
                        state: String = "uploaded") = JSONObject()
        .put("tag_name", tag).put("name", "RMusic 1.32.76").put("draft", draft).put("prerelease", pre).put("body", body)
        .put("html_url", "https://github.com/retumberodeveloper/RMusic/releases/tag/$tag")
        .put("assets", org.json.JSONArray().put(JSONObject().put("name", assetName).put("state", state).put("size", size)
            .put("digest", digest).put("browser_download_url", url))).toString()

    // ---- comparacion de versiones ----
    @Test fun lasVersionesSeCompararNumericamente_noComoTexto() {
        assertTrue(compareVersions("1.32.10", "1.32.9") > 0)
        assertTrue(compareVersions("1.32.74", "1.32.75") < 0)
        assertEquals(0, compareVersions("1.32.75", "v1.32.75"))
        assertTrue(compareVersions("1.33", "1.32.99") > 0)
        assertEquals(0, compareVersions("1.32", "1.32.0"))
        assertTrue(compareVersions("2.0.0", "1.99.99") > 0)
    }
    @Test fun unaEtiquetaQueNoEsVersion_noSeTrataComoActualizacion() {
        assertNull(versionFromTag("nightly")); assertNull(versionFromTag("")); assertNull(versionFromTag("latest"))
        assertEquals("1.32.75", versionFromTag("v1.32.75")); assertEquals("1.32.75", versionFromTag("1.32.75"))
    }

    // ---- lectura de la respuesta de GitHub ----
    @Test fun conLaRespuestaRealDeGitHub_laVersionIgualNoSeOfrece_yUnaAnteriorSi() {
        val real = real()
        val tag = JSONObject(real).getString("tag_name").removePrefix("v")
        assertNull("la misma version no es una actualizacion", parseLatestRelease(real, tag))
        val u = parseLatestRelease(real, "1.0.0")
        assertNotNull("el release real debe poder leerse", u)
        assertEquals(tag, u!!.version); assertTrue(u.apkName.endsWith(".apk")); assertEquals(64, u.apkSha256.length); assertTrue(u.apkSizeBytes > 1_000_000)
        assertTrue(isTrustedDownloadUrl(u.apkUrl))
    }
    @Test fun unaVersionMasNueva_seOfreceConSusNotasYSuHuella() {
        val u = parseLatestRelease(release(), "1.32.75")!!
        assertEquals("1.32.76", u.version); assertEquals("Lo nuevo", u.notes); assertEquals(sha, u.apkSha256); assertEquals(22970841L, u.apkSizeBytes)
    }
    @Test fun lasVersionesIgualesOMasViejas_nuncaSeOfrecen() {
        assertNull(parseLatestRelease(release(tag = "v1.32.75"), "1.32.75"))
        assertNull(parseLatestRelease(release(tag = "v1.32.70"), "1.32.75"))
    }
    @Test fun borradoresYPrereleases_nuncaSeOfrecen() {
        assertNull(parseLatestRelease(release(draft = true), "1.0.0")); assertNull(parseLatestRelease(release(pre = true), "1.0.0"))
    }
    @Test fun sinHuellaOSinTamano_noSeOfrece_porqueNoSePodriaVerificar() {
        assertNull(parseLatestRelease(release(digest = ""), "1.0.0"))
        assertNull(parseLatestRelease(release(digest = "sha256:abc"), "1.0.0"))
        assertNull(parseLatestRelease(release(size = 0), "1.0.0"))
    }
    @Test fun unEnlaceQueNoEsDeGitHubOSinHttps_noSeOfrece() {
        assertNull(parseLatestRelease(release(url = "http://github.com/x/y.apk"), "1.0.0"))
        assertNull(parseLatestRelease(release(url = "https://evil.example.com/RMusic.apk"), "1.0.0"))
        assertNull(parseLatestRelease(release(url = "https://github.com.evil.com/x.apk"), "1.0.0"))
        assertNull(parseLatestRelease(release(url = "https://github.com/a/../b.apk"), "1.0.0"))
    }
    @Test fun unAdjuntoQueNoEsApkOQueNoSeSubioDel_todo_noSeOfrece() {
        assertNull(parseLatestRelease(release(assetName = "fuente.zip"), "1.0.0"))
        assertNull(parseLatestRelease(release(state = "starter"), "1.0.0"))
    }
    @Test fun unaRespuestaRotaOVacia_noRompeNada() {
        assertNull(parseLatestRelease("", "1.0.0")); assertNull(parseLatestRelease("{", "1.0.0")); assertNull(parseLatestRelease("[]", "1.0.0"))
        assertNull(parseLatestRelease("{\"message\":\"Not Found\"}", "1.0.0"))
    }
    @Test fun lasNotasVaciasSeAceptan_peroNoSeInventan() {
        assertEquals("", parseLatestRelease(release(body = ""), "1.0.0")!!.notes)
    }
    @Test fun lasNotasSeLimpianYSeAcotan() {
        assertEquals("a\n\nb", cleanNotes("a\r\n\r\n\r\n\r\nb")); assertEquals("x", cleanNotes("  x \n"))
        assertTrue(cleanNotes("y".repeat(5000)).length <= 2_001)
    }

    // ---- cuando preguntar y cuando avisar ----
    @Test fun noSePreguntaAGitHubMasDeUnaVezCadaSeisHoras_salvoSiSeForza() {
        val h = 3_600_000L
        assertTrue(shouldCheckNow(0, 1000, false)); assertFalse(shouldCheckNow(10 * h, 12 * h, false))
        assertTrue(shouldCheckNow(10 * h, 16 * h, false)); assertTrue(shouldCheckNow(10 * h, 11 * h, true))
        assertTrue("si el reloj retrocede, se vuelve a comprobar", shouldCheckNow(10 * h, 5 * h, false))
    }
    @Test fun descargarMasTarde_noRepiteElAvisoEnCadaApertura_peroUnaVersionNuevaSiSeAvisa() {
        val u = parseLatestRelease(release(), "1.32.75")!!; val h = 3_600_000L
        assertTrue(shouldShowPrompt(u, null, 0, 100 * h))
        assertFalse(shouldShowPrompt(u, "1.32.76", 100 * h, 110 * h))
        assertTrue(shouldShowPrompt(u, "1.32.76", 100 * h, 125 * h))
        assertTrue(shouldShowPrompt(u, "1.32.75", 100 * h, 101 * h))
    }
}

class InstallRuleTest {
    private val a = "aa".repeat(32); private val b = "bb".repeat(32)
    private val inst = ApkIdentity("com.retum.music", 134, setOf(a))
    private fun ok(r: InstallCheck) = r is InstallCheck.Ok
    private fun why(r: InstallCheck) = (r as InstallCheck.Rejected).reason
    @Test fun mismaAppMasNuevaYMismaFirma_seInstala() { assertTrue(ok(checkInstallable(inst, ApkIdentity("com.retum.music", 135, setOf(a))))) }
    @Test fun firmaDistinta_seRechazaConElMotivoReal() { assertTrue(why(checkInstallable(inst, ApkIdentity("com.retum.music", 135, setOf(b)))).contains("otra clave")) }
    @Test fun otraAplicacion_seRechaza() { assertFalse(ok(checkInstallable(inst, ApkIdentity("com.otra.app", 999, setOf(a))))) }
    @Test fun igualOMasViejo_seRechaza() {
        assertFalse(ok(checkInstallable(inst, ApkIdentity("com.retum.music", 134, setOf(a)))))
        assertFalse(ok(checkInstallable(inst, ApkIdentity("com.retum.music", 100, setOf(a)))))
    }
    @Test fun sinFirmaLegible_seRechaza_nuncaSeAsumeQueCoincide() {
        assertFalse(ok(checkInstallable(inst, ApkIdentity("com.retum.music", 135, emptySet()))))
        assertFalse(ok(checkInstallable(ApkIdentity("com.retum.music", 134, emptySet()), ApkIdentity("com.retum.music", 135, setOf(a)))))
    }
    @Test fun archivoIlegible_seRechaza() { assertFalse(ok(checkInstallable(inst, null))) }
    @Test fun conRotacionDeClaves_basta_unaFirmaEnComun() { assertTrue(ok(checkInstallable(ApkIdentity("p", 1, setOf(a, b)), ApkIdentity("p", 2, setOf(b))))) }
}
