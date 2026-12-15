package com.onda.player

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.RuntimeEnvironment
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class UpdateUiTest {
    private val rule = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(rule)
    // AppSettings es un objeto global compartido por toda la JVM de pruebas: sin fijar el movimiento, el aviso (que anima su entrada)
    // dependia de lo que hubiera dejado la prueba anterior y la pantalla nunca quedaba en reposo en la suite completa.
    @Before fun sinMovimiento() { AppSettings.systemMotion = false }
    @After fun reset() { UpdateManager.stopAllForTest(); UpdateManager.setStateForTest(UpdateState.Idle, false); AppSettings.systemMotion = true }

    private fun upd(notes: String = "• Quitavoz en vivo\n• Exportación ultra rápida") = AvailableUpdate(
        "1.32.76", "RMusic 1.32.76", notes, "https://github.com/x/y.apk", "y.apk", 22_970_841L, "a".repeat(64), "https://github.com/x/y")
    private fun show(state: UpdateState, prompt: Boolean = true) {
        UpdateManager.setStateForTest(state, prompt)
        rule.setContent { OndaTheme(true) { UpdateOverlay(autoCheck = false) } }
        rule.waitForIdle()
    }

    @Test fun conUnaVersionNueva_apareceElAvisoConLoNuevoYLosDosBotones() {
        show(UpdateState.Available(upd()))
        rule.onNodeWithText("Hay una actualización disponible").assertIsDisplayed()
        rule.onNodeWithText("RMusic 1.32.76").assertIsDisplayed()
        rule.onNodeWithText("Lo nuevo").assertIsDisplayed()
        rule.onNodeWithText("• Quitavoz en vivo\n• Exportación ultra rápida").assertIsDisplayed()
        rule.onNodeWithText("Descargar").assertIsEnabled()
        rule.onNodeWithText("Descargar más tarde").assertIsEnabled()
    }
    @Test fun elTamanoSeMuestraEnMegabytes() { show(UpdateState.Available(upd())); rule.onNodeWithText("Tamaño: 21,9 MB").assertIsDisplayed() }
    @Test fun sinNotas_sedice_noSeInventa() { show(UpdateState.Available(upd(notes = ""))); rule.onNodeWithText("Esta versión no incluye notas.").assertIsDisplayed() }

    @Test fun descargarMasTarde_cierraElAvisoPeroLaBurbujaSeQuedaArriba() {
        show(UpdateState.Available(upd()))
        rule.onNodeWithText("Descargar más tarde").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Hay una actualización disponible").assertDoesNotExist()
        rule.onNodeWithContentDescription("Actualización disponible").assertIsDisplayed()
        assertTrue(UpdateManager.state is UpdateState.Available)       // no se pierde ni se descarga nada
    }
    @Test fun tocarLaBurbuja_vuelveAAbrirElAviso() {
        show(UpdateState.Available(upd()), prompt = false)
        rule.onNodeWithText("Hay una actualización disponible").assertDoesNotExist()
        rule.onNodeWithContentDescription("Actualización disponible").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Hay una actualización disponible").assertIsDisplayed()
    }
    @Test fun sinActualizacion_nohayBurbujaNiAviso() {
        show(UpdateState.Idle, prompt = false)
        rule.onNodeWithContentDescription("Actualización disponible").assertDoesNotExist(); rule.onNodeWithText("Hay una actualización disponible").assertDoesNotExist()
    }
    @Test fun mientrasDescarga_muestraProgresoYSoloPermiteCancelar() {
        show(UpdateState.Downloading(upd(), 0.42f))
        rule.onNodeWithText("Descargando… 42 %").assertIsDisplayed()
        rule.onNodeWithText("Descargando…").assertIsNotEnabled()
        rule.onNodeWithText("Cancelar descarga").assertIsEnabled()
        rule.onNodeWithContentDescription("Descargando actualización 42 %").assertIsDisplayed()
    }
    @Test fun descargaLista_ofreceInstalar() {
        show(UpdateState.Ready(upd(), File("x.apk")))
        rule.onNodeWithText("Instalar").assertIsEnabled(); rule.onNodeWithText("Descarga lista y verificada. Android te pedirá confirmar la instalación.").assertIsDisplayed()
    }
    @Test fun unError_muestraElMotivoRealYPermiteReintentar() {
        show(UpdateState.Failed(upd(), "El archivo no coincide con el publicado (SHA-256 distinto). Se descartó."))
        rule.onNodeWithText("El archivo no coincide con el publicado (SHA-256 distinto). Se descartó.").assertIsDisplayed()
        rule.onNodeWithText("Reintentar").assertIsEnabled()
    }
    @Test fun laFirmaDistinta_seExplicaConsuMotivo() {
        show(UpdateState.Failed(upd(), "Está firmado con otra clave y Android no permite actualizar encima. No se instaló."))
        rule.onNodeWithText("Está firmado con otra clave y Android no permite actualizar encima. No se instaló.").assertIsDisplayed()
    }
    @Test fun descargarMasTarde_recuerdaLaVersion_paraNoRepetirElAvisoEnCadaApertura() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences("rmusic_update", 0).edit().clear().commit()
        UpdateManager.setStateForTest(UpdateState.Available(upd()), true)
        UpdateManager.postpone(ctx)
        val p = ctx.getSharedPreferences("rmusic_update", 0)
        assertEquals("1.32.76", p.getString("dismissed_version", null)); assertTrue(p.getLong("dismissed_at", 0L) > 0L)
    }
}
