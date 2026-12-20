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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Comparación de versiones y lectura de la respuesta de GitHub del actualizador.
 * Con Robolectric porque org.json no existe de verdad en la JVM de pruebas.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCheckerTest {

    @Test fun detectaCuandoHayVersionNueva() {
        assertTrue(UpdateChecker.isNewer("1.32.79", "1.32.78"))
        assertTrue(UpdateChecker.isNewer("v1.33.0", "1.32.99"))
        assertTrue(UpdateChecker.isNewer("2.0", "1.99.99"))
        assertTrue("los ceros a la izquierda no cuentan", UpdateChecker.isNewer("1.32.100", "1.32.99"))
    }

    @Test fun noAvisaSiYaEsLaUltimaOMasNueva() {
        assertFalse(UpdateChecker.isNewer("1.32.78", "1.32.78"))
        assertFalse(UpdateChecker.isNewer("1.32.77", "1.32.78"))
        assertFalse(UpdateChecker.isNewer("1.32", "1.32.0"))
        assertFalse("texto raro no rompe", UpdateChecker.isNewer("", "1.32.78"))
    }

    @Test fun leeLaUltimaVersionConSuApk() {
        val json = """
            {"tag_name":"v1.32.79","html_url":"https://github.com/retumberodeveloper/RMusic/releases/tag/v1.32.79",
             "body":"Arreglos de letras y actualizador",
             "assets":[{"name":"RMusic-1.32.79.apk","browser_download_url":"https://example.com/RMusic-1.32.79.apk"}]}
        """.trimIndent()
        val r = UpdateChecker.parseRelease(json)
        assertEquals("1.32.79", r?.version)
        assertEquals("https://example.com/RMusic-1.32.79.apk", r?.apkUrl)
        assertEquals("Arreglos de letras y actualizador", r?.notes)
    }

    @Test fun siNoHayApkNoHayActualizacion() {
        val json = """{"tag_name":"v1.32.79","assets":[{"name":"codigo.zip","browser_download_url":"https://example.com/x.zip"}]}"""
        assertNull("sin APK publicado no se ofrece nada", UpdateChecker.parseRelease(json))
        assertNull(UpdateChecker.parseRelease("no es json"))
        assertNull(UpdateChecker.parseRelease("{}"))
    }

    @Test fun elRepositorioEsElDeRMusic() {
        assertEquals("retumberodeveloper/RMusic", UpdateChecker.REPO)
    }
}
