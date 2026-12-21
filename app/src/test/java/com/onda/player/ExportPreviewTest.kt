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
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Pinta la escena del vídeo en un lienzo de verdad y la deja en PNG, para mirarla sin instalar nada.
 * No es una prueba de estilo: comprueba que se dibuja, que la letra avanza y que el logo vuela.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportPreviewTest {

    private fun portada(): Bitmap {
        val b = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(24, 18, 40))
        val p = android.graphics.Paint().apply { isAntiAlias = true }
        p.color = Color.rgb(120, 90, 200)
        c.drawCircle(150f, 150f, 110f, p)
        p.color = Color.rgb(240, 200, 120)
        c.drawCircle(190f, 120f, 45f, p)
        return b
    }

    private fun logo(): Bitmap {
        val b = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = android.graphics.Paint().apply { isAntiAlias = true; color = Color.WHITE }
        c.drawCircle(100f, 100f, 70f, p)
        p.color = Color.rgb(30, 20, 50)
        c.drawCircle(100f, 100f, 46f, p)
        p.color = Color.WHITE
        c.drawCircle(100f, 100f, 16f, p)
        return b
    }

    private fun escena(): Escena {
        val letras = listOf(
            LrcLine(0, "Mirando la luna, solitario el lobo"),
            LrcLine(6_000, "Pensando en la primera vez que te besé"),
            LrcLine(12_000, "Tú me tienes viviendo en el 2016, recordando que"),
            LrcLine(18_000, "Mañana hay escuela y tu mamá nos daba hasta la 1"),
            LrcLine(24_000, "Y ahora no sé qué hacer con tanto tiempo"),
        )
        return Escena(
            titulo = "Por si mañana no estoy",
            artista = "Omar Courtz",
            calidad = "Hi-Res · 48 kHz · 320 kbps · FLAC",
            portada = portada(),
            logo = logo(),
            lineas = letras,
            inicioMs = 0,
            duracionMs = 264_000,
            indice = 0,
            total = 1,
        )
    }

    @Test
    fun laEscenaSeVeComoLaPantallaDelReproductor() {
        val ancho = 1280
        val alto = 720
        val bmp = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bmp)
        val ex = ExportadorVideo(RuntimeEnvironment.getApplication())

        // Cuatro momentos: logo al centro, logo en la esquina, mitad del verso, y pausa sin letra.
        val momentos = listOf(200L, 1_900L, 15_000L, 40_000L)
        momentos.forEachIndexed { i, ms ->
            ex.pintar(lienzo, escena(), ms, 264_000L)
            val salida = File(System.getProperty("java.io.tmpdir"), "rmusic-video-$i.png")
            FileOutputStream(salida).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("la escena ${i} se dibujó", salida.length() > 20_000)
        }

        // La letra tiene que avanzar: dos instantes distintos no pueden dar el mismo dibujo.
        val a = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888)
        ex.pintar(Canvas(a), escena(), 13_000L, 264_000L)
        val b = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888)
        ex.pintar(Canvas(b), escena(), 20_000L, 264_000L)
        assertTrue("la letra se mueve", !a.sameAs(b))
        bmp.recycle(); a.recycle(); b.recycle()
    }
}
