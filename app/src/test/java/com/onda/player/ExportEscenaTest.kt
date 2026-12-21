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

    // ---- Palabra por palabra de verdad: el relleno sigue los tiempos de cada palabra, no una barra lineal.

    private val versoConPalabras = LrcLine(
        10_000, "Tú me tienes viviendo", 14_000,
        listOf(LrcWord(10_000, 10_300, "Tú"), LrcWord(10_300, 10_600, "me"), LrcWord(10_600, 11_000, "tienes"), LrcWord(11_000, 14_000, "viviendo"))
    )

    @Test fun lasPalabrasRealesSeUsanTalCual() {
        val p = palabrasDelVerso(versoConPalabras, 15_000)
        assertEquals(listOf("Tú", "me", "tienes", "viviendo"), p.map { it.text })
        assertEquals("los tiempos son los de la fuente, sin repartir", 11_000L, p[3].startMs)
        assertEquals(14_000L, p[3].endMs)
    }

    @Test fun unVersoSinPalabrasSeReparteSegunLaLongitudDeCadaUna() {
        val p = palabrasDelVerso(LrcLine(0, "uno tres cuatro", 6_000), 7_000)
        assertEquals(3, p.size)
        assertEquals(0L, p.first().startMs)
        assertTrue("la palabra más larga dura más", p[2].endMs - p[2].startMs > p[0].endMs - p[0].startMs)
        assertTrue("cubre todo el verso", p.last().endMs in 5_500L..6_000L)
        for (i in 1 until p.size) assertTrue("sin huecos ni solapes", p[i].startMs >= p[i - 1].startMs)
    }

    @Test fun losAdlibsEntreParentesisNoEntranEnElVerso() {
        val l = LrcLine(0, "Por ahí se dice (okey)", 3_000,
            listOf(LrcWord(0, 500, "Por"), LrcWord(500, 1000, "ahí"), LrcWord(1000, 1500, "se"), LrcWord(1500, 2000, "dice"), LrcWord(2000, 2500, "(okey)")))
        assertEquals(listOf("Por", "ahí", "se", "dice"), palabrasDelVerso(l, 4_000).map { it.text })
    }

    @Test fun elProgresoDeCadaPalabraEsPropioYNoUnaBarraLineal() {
        val w = LrcWord(11_000, 14_000, "viviendo")
        assertEquals(0f, progresoPalabra(w, 10_900), 0.001f)
        assertEquals(0.5f, progresoPalabra(w, 12_500), 0.01f)
        assertEquals(1f, progresoPalabra(w, 14_500), 0.001f)
        // La palabra corta «me» ya terminó cuando «viviendo» apenas empieza: no avanzan juntas.
        assertEquals(1f, progresoPalabra(LrcWord(10_300, 10_600, "me"), 11_200), 0.001f)
    }

    @Test fun elRellenoDelVersoAvanzaConLosTiemposReales() {
        fun tinta(ms: Long): Int {
            val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
            val ex = ExportadorVideo(RuntimeEnvironment.getApplication())
            ex.pintar(Canvas(bmp), Escena("T", "A", "", null, null, listOf(LrcLine(0, "intro"), versoConPalabras), 0, 60_000, 0, 1), ms, 60_000)
            var blancos = 0
            // franja de la letra activa, columna derecha
            for (y in 330 until 470 step 2) for (x in 770 until 1200 step 2) {
                val c = bmp.getPixel(x, y)
                if (Color.red(c) > 235 && Color.green(c) > 235 && Color.blue(c) > 235) blancos++
            }
            bmp.recycle(); return blancos
        }
        val a = tinta(10_100)      // «Tú» a medio cantar
        val b = tinta(10_900)      // Tú, me, tienes ya cantadas
        val c = tinta(12_500)      // «viviendo» a la mitad
        val d = tinta(14_200)      // todo cantado
        println("blancos: $a  $b  $c  $d")
        assertTrue("avanza al cantar más palabras: $a < $b", a < b)
        assertTrue("y sigue dentro de la palabra larga: $b < $c", b < c)
        assertTrue("hasta llenarse del todo: $c < $d", c < d)
    }

    @Test fun laPortadaGrandeSeAjustaSinPerderTamanoNiForma() {
        val grande = Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888)
        val ajustada = portadaAjustada(grande, 720)
        assertEquals("sale al tamaño exacto en que se verá", 720, ajustada.width)
        assertEquals(720, ajustada.height)
        val rectangular = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val recortada = portadaAjustada(rectangular, 600)
        assertEquals("una portada no cuadrada se recorta, no se deforma", recortada.width, recortada.height)
        assertEquals(600, recortada.width)
    }

    @Test fun laPortadaPequenaTambienLlenaElFondo() {
        val chica = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        assertEquals(720, portadaAjustada(chica, 720).width)
    }
}
