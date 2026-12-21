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
        ex.pintar(lienzo, escena(), 6_000, 6_000, 240_000)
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
        ex.pintar(lienzo, escena(), 5_100, 5_100, 240_000)
        val antes = bmp.copy(Bitmap.Config.ARGB_8888, false)
        ex.pintar(lienzo, escena(), 7_400, 7_400, 240_000)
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
        ex.pintar(lienzo, escena().let { Escena(it.titulo, it.artista, it.calidad, null, null, emptyList(), 0, 240_000, 0, 1) }, 3_000, 3_000, 240_000)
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
            ex.pintar(Canvas(bmp), Escena("T", "A", "", null, null, listOf(LrcLine(0, "intro"), versoConPalabras), 0, 60_000, 0, 1), ms, ms, 60_000)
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

    // ---- Barra, tiempos, corazón y borde de la portada

    private fun pintarEn(pos: Long, total: Long, inicioVideo: Long = 0L, portada: Bitmap? = null): Bitmap {
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val ex = ExportadorVideo(RuntimeEnvironment.getApplication())
        val e = Escena("CAPAZ (MERENGUETON)", "Alleh y Yorghaki", "44,1 kHz · AAC LC", portada, null, lineas, 0, total, 0, 1)
        ex.pintar(Canvas(bmp), e, pos - inicioVideo, pos, total)
        return bmp
    }

    /** Largo (en px) de lo que está encendido en blanco sobre la fila de la barra. */
    private fun largoLleno(bmp: Bitmap): Int {
        val y = (720 * 0.7695f).toInt()
        var n = 0
        for (x in 0 until 1280) { val c = bmp.getPixel(x, y); if (Color.red(c) > 240 && Color.green(c) > 240 && Color.blue(c) > 240) n++ }
        return n
    }

    @Test fun laBarraLlevaLaPosicionRealYNoSiempreLlena() {
        val total = 240_000L
        val a = largoLleno(pintarEn(0, total))
        val b = largoLleno(pintarEn(60_000, total))
        val c = largoLleno(pintarEn(120_000, total))
        val d = largoLleno(pintarEn(239_000, total))
        println("barra: $a $b $c $d")
        assertTrue("al empezar la barra está vacía (no un punto suelto): $a", a < 5)
        assertTrue("a un cuarto: $b", b in 128..152)          // la pista mide ≈ 564 px: un cuarto son ≈ 141
        assertTrue("a la mitad: $c", c in 270..294)
        assertTrue("al final casi llena: $d", d > 540)
        assertTrue("crece de forma monótona", a < b && b < c && c < d)
    }

    @Test fun laBarraDeUnTramoSigueLaPosicionDeLaCancionNoLaDelVideo() {
        // Un tramo de 30 s que empieza en el minuto 2: el vídeo arranca en 0 s pero la canción va por 2:00.
        val enTramo = largoLleno(pintarEn(pos = 120_000, total = 240_000, inicioVideo = 120_000))
        val enCero = largoLleno(pintarEn(pos = 120_000, total = 240_000))
        assertEquals("la barra no depende de cuándo empezó el vídeo", enCero, enTramo)
        assertTrue("y marca la mitad, no el principio: $enTramo", enTramo > 250)
    }

    @Test fun elTiempoTotalEsElDeLaCancionYNoElInstanteActual() {
        // Si el total fuera el instante actual, la barra estaría siempre llena. Con 26 s de 4:24 apenas se ve avance.
        val casiVacia = largoLleno(pintarEn(26_000, 264_000))
        assertTrue("26 s de 4:24 es el 10 %, no el 100 %: $casiVacia", casiVacia in 40..75)
    }

    @Test fun noHayCorazonEnLaEscena() {
        // Zona donde estaba el corazón (derecha del título, borde de la portada): sin trazo blanco fino.
        val bmp = pintarEn(10_000, 240_000)
        var blancos = 0
        for (y in 425 until 455) for (x in 600 until 664) {
            val c = bmp.getPixel(x, y); if (Color.red(c) > 235 && Color.green(c) > 235 && Color.blue(c) > 235) blancos++
        }
        assertEquals("el corazón se quitó", 0, blancos)
    }

    @Test fun laPortadaClaraSeFundeConElNegroSinCorte() {
        // Portada completamente blanca: el caso peor, porque cualquier borde se nota.
        val blanca = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val bmp = pintarEn(10_000, 240_000, portada = blanca)
        val y = 100                                           // arriba, lejos del título y de la barra
        val mitad = (1280 * 0.52f).toInt()
        fun luz(x: Int) = Color.red(bmp.getPixel(x, y))
        println("luz en el borde: " + listOf(mitad - 260, mitad - 150, mitad - 80, mitad - 30, mitad - 6, mitad + 6, mitad + 60).map { luz(it) })
        assertEquals("a la derecha del borde es negro puro", 0, luz(mitad + 6))
        assertTrue("justo antes del borde ya casi no hay luz: ${luz(mitad - 6)}", luz(mitad - 6) < 12)
        // Sin escalón: la luz baja de forma gradual, ningún salto grande entre columnas vecinas.
        var salto = 0
        for (x in mitad - 260 until mitad + 20) salto = maxOf(salto, Math.abs(luz(x) - luz(x + 1)))
        assertTrue("sin escalón visible, el mayor salto entre píxeles vecinos es $salto", salto <= 4)
        // Y baja de verdad: lejos del borde sigue siendo clara.
        assertTrue("lejos del borde la portada se ve: ${luz(mitad - 260)}", luz(mitad - 260) > 150)
    }
}
