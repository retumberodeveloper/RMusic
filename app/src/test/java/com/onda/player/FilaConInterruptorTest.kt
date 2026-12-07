package com.onda.player

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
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

/** En una fila con interruptor, tocar la fila O el interruptor cambia el ajuste UNA vez (nunca dos, que lo dejaria igual). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xxhdpi")
class FilaConInterruptorTest {
    private val compose = createComposeRule()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)
    @After fun restaurar() { AppSettings.resetMotion(); AppSettings.systemMotion = true }

    private fun montar() { compose.setContent { PersonalizeScreen(onBack = {}, openAppearance = {}) }; compose.waitForIdle() }
    private val esInterruptor = SemanticsMatcher("rol Switch") { node ->
        SemanticsProperties.Role in node.config && node.config[SemanticsProperties.Role] == Role.Switch
    }

    @Test fun tocarLaFila_cambiaElAjusteUnaVez() {
        montar(); assertEquals(true, AppSettings.playerStagger)
        compose.onNodeWithText("Contenido escalonado").performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(false, AppSettings.playerStagger)
    }

    @Test fun tocarElInterruptor_cambiaElAjusteUnaVez() {
        montar(); assertEquals(true, AppSettings.playerStagger)
        // El interruptor de esa fila: el unico con rol Switch en la pantalla de Personalizar.
        compose.onNode(esInterruptor).performScrollTo().performClick(); compose.waitForIdle()
        assertEquals(false, AppSettings.playerStagger)
    }
}
