package com.onda.player

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Una opcion de menu ejecuta su accion EXACTAMENTE una vez por toque (no dos). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class MenuAnimadoTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)
    @After fun restaurar() { AppSettings.systemMotion = true }
    private var toques by mutableIntStateOf(0)

    private fun probar(movimiento: Boolean) {
        AppSettings.systemMotion = movimiento
        compose.setContent { OMenuItem({ Text("Renombrar") }, { toques++ }) }
        compose.waitForIdle()
        compose.onNodeWithText("Renombrar").performClick(); compose.waitForIdle()
    }

    @Test fun conAnimacion_unToqueEjecutaUnaVez() { probar(true); assertEquals(1, toques) }
    @Test fun sinAnimacion_unToqueEjecutaUnaVez() { probar(false); assertEquals(1, toques) }
}
