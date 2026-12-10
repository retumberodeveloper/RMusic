package com.onda.player

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import androidx.compose.ui.semantics.getOrNull

/** La hoja "Separar voz e instrumental" del menu ⋯: avisa de internet la primera vez y no intenta descargar sin conexion. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class SepararCancionTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)

    private val cancion = Track(7, "Mi cancion", "Mi artista", "Album", 1, 180_000, Uri.parse("content://media/7"), "/x/7.mp3", 0, "", 2020, 1234)
    private fun modeloFile() = File(File(RuntimeEnvironment.getApplication().filesDir, "models"), "uvr_mdx_voc_ft_fp32.tflite")
    @After fun limpiar() { modeloFile().delete() }

    private fun montar() {
        rule.mainClock.autoAdvance = true
        rule.setContent { SeparateCurrentContent(cancion) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)      // deja que la hoja termine de subir antes de tocarla
        rule.waitForIdle()
    }

    @Test fun sinModeloAvisaQueNecesitaInternetLaPrimeraVez() {
        modeloFile().delete()
        montar()
        assertEquals(1, rule.onAllNodesWithText("Necesita internet la primera vez").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithText("Descargar modelo y separar").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithText("Mi cancion", substring = true).fetchSemanticsNodes().size)
    }
    @Test fun elAvisoDiceQueDespuesFuncionaSinConexionYQueLaCancionNoSale() {
        modeloFile().delete()
        montar()
        assertTrue(rule.onAllNodesWithText("sin conexión", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("no se envía a ningún servidor", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
    @Test fun conElModeloInstaladoYaNoPideInternet() {
        modeloFile().apply { parentFile?.mkdirs(); writeBytes(ByteArray(11 * 1024 * 1024)) }
        montar()
        assertEquals(0, rule.onAllNodesWithText("Necesita internet la primera vez").fetchSemanticsNodes().size)
        assertEquals(1, rule.onAllNodesWithText("Separar esta canción").fetchSemanticsNodes().size)
        assertTrue(rule.onAllNodesWithText("la separación funciona sin internet", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
    @Test fun sinConexionNoIntentaDescargarYExplicaElMotivo() {
        modeloFile().delete()
        val cm = RuntimeEnvironment.getApplication().getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        org.robolectric.Shadows.shadowOf(cm).setActiveNetworkInfo(null)
        assertFalse("el simulador no debe tener internet", hasInternet(RuntimeEnvironment.getApplication()))
        montar()
        rule.onNodeWithText("Descargar modelo y separar").performClick()
        rule.waitForIdle()
        assertEquals("debe explicar que falta la conexion", 1, rule.onAllNodesWithText("Sin conexión a internet", substring = true).fetchSemanticsNodes().size)
        assertFalse("no debe haberse creado el modelo", modeloFile().exists())
        // y el boton sigue disponible para reintentar cuando haya red
        rule.onNodeWithText("Descargar modelo y separar").assertIsEnabled()
    }
}
