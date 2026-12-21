/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * La escena del video se dibuja de verdad, fotograma a fotograma, para que un fallo de pintado no aparezca recién
 * cuando el usuario exporta: aquí se pinta en un lienzo real de 720p y se comprueba que no revienta y que cambia.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ExportEscenaTest {

    private val lineas = listOf(
        LrcLine(0, "Mirando la luna, solitario el lobo"),
        LrcLine(5_000, "Pensando en la primera vez que te besé"),
        LrcLine(9_000, "Tú me tienes viviendo en el 2016"),
    )

    private fun escena() = Escena(
        titulo = "POR SI MAÑANA NO ESTOY",
        artista = "Omar Courtz",
        calidad = "Lossless · 44.1 kHz · 1411 kbps · FLAC",
        portada = null,
        logo = null,
        lineas = lineas,
        inicioMs = 0,
        duracionMs = 240_000,
        indice = 2,
        total = 5,
    )

    @Test fun pintarUnFotogramaNoRevientaYNiegaElFondo() {
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bmp)
        val ex = ExportadorVideo(RuntimeEnvironment.getApplication())
        ex.pintar(lienzo, escena(), 6_000, 6_000)
        // Se pintó algo: el título arriba a la izquierda tiene que estar encendido.
        var encendidos = 0
        for (y in 410 until 470 step 2) for (x in 180 until 560 step 2) if (bmp.getPixel(x, y) != Color.BLACK) encendidos++   // franja del título, abajo a la izquierda
        assertTrue("el lienzo quedó vacío: no hay título", encendidos > 200)
        bmp.recycle()
    }

    @Test fun laLetraSeRellenaLetraPorLetra() {
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bmp)
        val ex = ExportadorVideo(RuntimeEnvironment.getApplication())
        // Misma canción, dos instantes distintos del mismo verso: el dibujo no puede ser idéntico.
        ex.pintar(lienzo, escena(), 5_100, 5_100)
        val antes = bmp.copy(Bitmap.Config.ARGB_8888, false)
        ex.pintar(lienzo, escena(), 7_400, 7_400)
        val despues = bmp.copy(Bitmap.Config.ARGB_8888, false)
        var distintos = 0
        for (y in 0 until 720 step 4) for (x in 0 until 1280 step 4) if (antes.getPixel(x, y) != despues.getPixel(x, y)) distintos++
        println("pixeles distintos entre los dos instantes: " + distintos)
        assertTrue("la letra no se rellena sola", distintos > 50)
        antes.recycle(); despues.recycle(); bmp.recycle()
    }

    @Test fun unaCancionSinLetraIgualSePinta() {
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(bmp)
        val ex = ExportadorVideo(RuntimeEnvironment.getApplication())
        ex.pintar(lienzo, escena().let { Escena(it.titulo, it.artista, it.calidad, null, null, emptyList(), 0, 240_000, 0, 1) }, 3_000, 240_000)
        var encendidos = 0
        for (y in 410 until 470 step 2) for (x in 180 until 560 step 2) if (bmp.getPixel(x, y) != Color.BLACK) encendidos++   // franja del título, abajo a la izquierda
        assertTrue("sin letra la escena sigue viva", encendidos > 200)
        bmp.recycle()
    }

    @Test fun elLogoArrancaGrandeYTerminaPequeno() {
        assertEquals(1.15f, logoEn(0).second, 0.02f)
        assertTrue("el logo tiene que encogerse", logoEn(5_000).second < logoEn(0).second)
    }
}
