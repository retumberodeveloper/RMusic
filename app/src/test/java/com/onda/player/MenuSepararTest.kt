package com.onda.player

import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** El menu ⋯ del reproductor: la entrada "Separar voz e instrumental" existe, esta junto a "Velocidad y tono" y dispara su accion. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MenuSepararTest {
    private val cancion = Track(1, "T", "A", "Al", 1, 1000, Uri.parse("content://media/1"), "/x/1.mp3", 0, "", 2020, 1)
    private var cerrado = 0
    private var separar = 0

    private fun entradas(): List<MenuEntry> {
        cerrado = 0; separar = 0
        AppSettings.init(RuntimeEnvironment.getApplication())
        val vm = PlayerVM(RuntimeEnvironment.getApplication())
        val acciones = Actions({}, {}, {}, {}, {}, {})
        return playerMenuEntries(
            vm, cancion, acciones, { cerrado++ }, {}, {}, {}, videoAttached = false, onPickVideo = {}, onRemoveVideo = {},
            onMatchMix = {}, onSeparate = { separar++ },
        )
    }

    @Test fun laEntradaExisteUnaSolaVez() {
        assertEquals(1, entradas().count { it.label == "Separar voz e instrumental" })
    }
    @Test fun estaJuntoAVelocidadYTono() {
        val etiquetas = entradas().map { it.label }
        assertEquals(etiquetas.indexOf("Velocidad y tono") + 1, etiquetas.indexOf("Separar voz e instrumental"))
    }
    @Test fun alTocarlaCierraElMenuYAbreLaHoja() {
        val e = entradas().first { it.label == "Separar voz e instrumental" }
        e.onClick()
        assertEquals("debe cerrar el menu", 1, cerrado)
        assertEquals("debe pedir abrir la hoja", 1, separar)
    }
    @Test fun lasDemasEntradasSiguenAhi() {
        val etiquetas = entradas().map { it.label }
        for (esperada in listOf("MatchMix Studio", "Temporizador", "Transmitir la música a otros equipos", "Velocidad y tono", "Información del archivo")) {
            assertTrue("falta: $esperada", esperada in etiquetas)
        }
    }
}
