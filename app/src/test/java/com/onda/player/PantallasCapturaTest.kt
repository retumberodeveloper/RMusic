package com.onda.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Dibuja las pantallas reales de la app y las guarda como PNG en build/reports/tests/capturas. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class PantallasCapturaTest {
    private val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            org.robolectric.Shadows.shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, PlaybackService::class.java))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)

    private val nombres = listOf("Aurora", "Brisa azul", "Camino largo", "Destello", "Eco del sur", "Fuego lento", "Girasol", "Horizonte", "Isla", "Jardín")
    private fun pista(i: Int) = Track(id = 1000L + i, title = nombres[i], artist = listOf("Nova Luna", "Mar Adentro", "Los Faros")[i % 3],
        album = listOf("Cielos", "Costa", "Rutas")[i % 3], albumId = 0L, durationMs = 200000L + i * 7000,
        uri = Uri.parse("content://media/external/audio/media/${1000 + i}"), path = "/sdcard/Music/c$i.mp3", added = i.toLong(), genre = "Pop", year = 2026, size = 1L)

    @Suppress("UNCHECKED_CAST")
    private fun <T> poner(vm: PlayerVM, campo: String, valor: T) {
        val f = PlayerVM::class.java.getDeclaredField("$campo\$delegate").apply { isAccessible = true }
        (f.get(vm) as MutableState<T>).value = valor
    }

    private fun foto(nombre: String) {
        repeat(90) { compose.mainClock.advanceTimeByFrame() }
        Thread.sleep(600)
        repeat(30) { compose.mainClock.advanceTimeByFrame() }
        val raiz = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(raiz.width, raiz.height, Bitmap.Config.ARGB_8888)
        try {
            raiz.draw(android.graphics.Canvas(bmp))
        } catch (e: IllegalArgumentException) {
            // El reproductor usa capas por hardware: se copia la ventana con PixelCopy.
            System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
            android.view.PixelCopy.request(compose.activity.window, bmp, {}, android.os.Handler(android.os.Looper.getMainLooper()))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        val dir = File("build/reports/tests/capturas").apply { mkdirs() }
        File(dir, "$nombre.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tocar(texto: String) {
        val n = compose.onAllNodesWithText(texto)
        val total = n.fetchSemanticsNodes().size
        if (total > 0) n[total - 1].performClick()
    }

    @Test fun capturas() {
        val vm = PlayerVM(RuntimeEnvironment.getApplication())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OndaTheme(true) { MainScreen(vm, granted = true, blocked = false, onAsk = {}, onPermSettings = {}, onExit = {}, onAddFolder = {}) }
        }
        Thread.sleep(1500)
        compose.runOnUiThread { poner(vm, "tracks", List(nombres.size) { pista(it) }); poner(vm, "loaded", true) }
        foto("1-inicio")
        tocar("Buscar"); foto("2-buscar")
        tocar("Biblioteca"); foto("3-biblioteca")
        tocar("Álbumes"); foto("5-albumes")
        tocar("Artistas"); foto("6-artistas")
        tocar("Ajustes"); foto("4-ajustes")
        tocar("Inicio"); compose.runOnUiThread { poner<Long?>(vm, "currentId", 1000L) }
        foto("7-mini"); tocar("Aurora"); foto("8-reproductor")
    }
}
