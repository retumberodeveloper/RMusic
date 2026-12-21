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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exportar vídeo: el tramo que se corta, la palabra que se ilumina y la animación del logo. */
class ExportVideoTest {

    private fun palabra(desde: Long, hasta: Long, texto: String) = LrcWord(desde, hasta, texto)

    @Test fun elTramoCompletoVaDePrincipioAFin() {
        assertEquals(0L to 200_000L, tramoExport(200_000L, DuracionExport.COMPLETA))
    }

    @Test fun treintaYSesentaNoPasanDeLaCancion() {
        assertEquals(0L to 30_000L, tramoExport(200_000L, DuracionExport.TREINTA))
        assertEquals(0L to 60_000L, tramoExport(200_000L, DuracionExport.SESENTA))
        assertEquals("una canción de 20 s no inventa 30", 0L to 20_000L, tramoExport(20_000L, DuracionExport.TREINTA))
    }

    @Test fun elTramoPersonalizadoRespetaElOrdenYElFinal() {
        assertEquals(10_000L to 25_000L, tramoExport(200_000L, DuracionExport.PERSONALIZADA, 10_000L, 25_000L))
        val (desde, hasta) = tramoExport(200_000L, DuracionExport.PERSONALIZADA, 10_000L, 2_000L)
        assertTrue("si el final está antes, se arregla solo", hasta > desde)
        val (d2, h2) = tramoExport(200_000L, DuracionExport.PERSONALIZADA, 190_000L, 900_000L)
        assertEquals("no se pasa del final de la canción", 200_000L, h2)
        assertTrue(d2 < h2)
    }

    @Test fun laPalabraSeIluminaCuandoEmpieza() {
        val palabras = listOf(palabra(1_000, 1_400, "Mirando"), palabra(1_400, 1_900, "la"), palabra(1_900, 2_600, "luna"))
        assertEquals("antes de cantar no hay palabra", -1, palabraActiva(palabras, 500))
        assertEquals(0, palabraActiva(palabras, 1_000))
        assertEquals(1, palabraActiva(palabras, 1_450))
        assertEquals(2, palabraActiva(palabras, 9_000))
        assertEquals("sin palabras no se ilumina nada", -1, palabraActiva(emptyList(), 5_000))
    }

    @Test fun elVersoActivoEsElUltimoQueEmpezo() {
        val lineas = listOf(LrcLine(0, "uno"), LrcLine(5_000, "dos"), LrcLine(9_000, "tres"))
        assertEquals("el primero ya vale desde el segundo cero", 0, lineaActiva(lineas, 1_000))
        assertEquals("sin letra no hay verso", -1, lineaActiva(emptyList(), 1_000))
        assertEquals("a los 5 s ya empezó la segunda", 1, lineaActiva(lineas, 5_000))
        assertEquals(2, lineaActiva(lineas, 20_000))
    }

    @Test fun elRelojSeLeeComoEnLaCaptura() {
        assertEquals("0:00", reloj(0))
        assertEquals("2:18", reloj(138_000))
        assertEquals("4:24", reloj(264_000))
        assertEquals("0:05", reloj(5_000))
        assertEquals("0:00", reloj(-40))
    }

    @Test fun elLogoArrancaEnElCentroYTerminaEnLaEsquina() {
        assertEquals("al principio está quieto en el centro", 0f, logoEn(0).first, 0.001f)
        assertEquals("el logo empieza grande", 1.15f, logoEn(0).second, 0.01f)
        val medio = logoEn(1_150).first
        assertTrue("a mitad de camino va entre los dos sitios", medio > 0.1f && medio < 0.9f)
        assertEquals("al final está en la esquina", 1f, logoEn(5_000).first, 0.001f)
        assertEquals("y pequeño", 0.55f, logoEn(5_000).second, 0.01f)
    }

    @Test fun elBitrateSubeConElTamanoYLosFotogramas() {
        assertTrue(bitrateVideo(1920, 1080, 30) > bitrateVideo(1280, 720, 30))
        assertTrue(bitrateVideo(1920, 1080, 60) > bitrateVideo(1920, 1080, 30))
    }

    @Test fun laCalidadSeLeeCuandoNoHayDatosDelArchivo() {
        assertEquals("Audio de la biblioteca", calidadTexto(null))
        val spec = TrackAudioSpec(
            codec = "MP3", mime = "audio/mpeg", sampleRate = 44_100, channels = 2,
            bitrate = 320_000, bitrateEstimated = false, sourceBits = null
        )
        assertTrue(calidadTexto(spec).contains("320 kbps"))
        assertTrue(calidadTexto(spec).contains("44.1 kHz"))
    }

    private val versos = listOf(LrcLine(0, "uno"), LrcLine(6_000, "dos"), LrcLine(12_000, "tres"))

    @Test fun laLecturaSeQuedaQuietaDentroDelVerso() {
        assertEquals(0f, posicionDeLectura(versos, 1_000, 650), 0.0001f)
        assertEquals(0f, posicionDeLectura(versos, 5_000, 650), 0.0001f)
        assertEquals(1f, posicionDeLectura(versos, 7_000, 650), 0.0001f)
    }

    @Test fun laLecturaSeDeslizaSinSaltosAlCambiarDeVerso() {
        // Justo antes de la ventana sigue en el verso; justo al empezar el siguiente ya llegó; en medio, a medias.
        assertEquals(0f, posicionDeLectura(versos, 5_350, 650), 0.0001f)
        assertEquals(0.5f, posicionDeLectura(versos, 5_675, 650), 0.01f)
        assertEquals(1f, posicionDeLectura(versos, 6_000, 650), 0.0001f)
        // Es monótona: nunca retrocede mientras avanza el tiempo.
        var anterior = -1f
        for (ms in 0L..14_000L step 20L) {
            val p = posicionDeLectura(versos, ms, 650)
            assertTrue("retrocedió en $ms ms", p >= anterior - 1e-4f)
            anterior = p
        }
    }

    @Test fun elUltimoVersoNoSeDeslizaHaciaNingunaParte() {
        assertEquals(2f, posicionDeLectura(versos, 20_000, 650), 0.0001f)
        assertEquals(0f, posicionDeLectura(emptyList(), 1_000, 650), 0.0001f)
    }
}
