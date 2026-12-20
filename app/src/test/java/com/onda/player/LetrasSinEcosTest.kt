/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los adlibs entre paréntesis no pueden colarse dentro del verso del karaoke. */
class LetrasSinEcosTest {

    private fun w(vararg textos: String): List<LrcWord> =
        textos.mapIndexed { i, s -> LrcWord(i * 400L, i * 400L + 380L, s) }

    @Test fun unAdlibDeUnaPalabraSeQuedaFuera() {
        val palabras = w("Yo", "le", "pregunté", "por", "ti", "(okey)")
        assertEquals(listOf("Yo", "le", "pregunté", "por", "ti"), palabrasSinEcos(palabras).map { it.text })
    }

    @Test fun unAdlibPartidoEnDosPalabrasTambien() {
        val palabras = w("Yo", "le", "(o", "key)", "pregunté", "por", "ti")
        assertEquals(listOf("Yo", "le", "pregunté", "por", "ti"), palabrasSinEcos(palabras).map { it.text })
    }

    @Test fun unEcoAlFinalConCorchetes() {
        val palabras = w("Logré", "subir", "[lo", "logré]")
        assertEquals(listOf("Logré", "subir"), palabrasSinEcos(palabras).map { it.text })
    }

    @Test fun unVersoLimpioSeQuedaIgual() {
        val palabras = w("Nada", "importa", "si", "estás", "aquí")
        assertEquals(palabras.map { it.text }, palabrasSinEcos(palabras).map { it.text })
    }

    @Test fun unaLineaQueSoloTieneEcosQuedaVacia() {
        assertTrue(palabrasSinEcos(w("(okey)", "(oh)")).isEmpty())
    }
}
