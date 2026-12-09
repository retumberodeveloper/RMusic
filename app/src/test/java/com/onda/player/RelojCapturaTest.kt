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

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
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

/** Captura REAL (píxeles) de la vista Reloj para mirarla: sirve para ver si las burbujas se pegan o se encimán. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class RelojCapturaTest {
    private val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val registrar = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            org.robolectric.Shadows.shadowOf(app.packageManager)
                .addActivityIfNotPresent(android.content.ComponentName(app.packageName, "androidx.activity.ComponentActivity"))
            AppSettings.init(app)
        }
    }
    @get:Rule val cadena: RuleChain = RuleChain.outerRule(registrar).around(compose)

    private fun pista(i: Int) = Track(id = 1000L + i, title = "Canción número $i con un nombre bastante largo", artist = "Artista $i", album = "A", albumId = 0L, durationMs = 200000L,
        uri = Uri.parse("content://media/external/audio/media/${1000 + i}"), path = "/sdcard/Music/c$i.mp3", added = 0L, genre = "", year = 0, size = 1L)

    @Test fun capturaDelReloj() {
        val lista = List(120) { pista(it) }
        compose.setContent { Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0C))) { WatchLibraryContent(lista, currentId = lista[40].id, onPlay = {}) } }
        compose.mainClock.autoAdvance = false
        repeat(30) { compose.mainClock.advanceTimeByFrame() }
        // Se dibuja la vista raíz real a un Bitmap (sin esperar al reposo de Compose, que nunca llega con animaciones infinitas).
        val raiz = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(raiz.width.coerceAtLeast(1080), raiz.height.coerceAtLeast(2340), Bitmap.Config.ARGB_8888)
        raiz.draw(android.graphics.Canvas(bmp))
        val out = File("/app/conversations/6b0267a7b373ebbb5a095880/proj/captura_reloj.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("RESULTADO captura ${bmp.width}x${bmp.height} -> ${out.absolutePath}")
        assertTrue(bmp.width > 100 && bmp.height > 100)
    }
}
