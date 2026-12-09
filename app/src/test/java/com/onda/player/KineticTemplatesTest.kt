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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticTemplatesTest {
    @Test fun idsAreUniqueAndConsecutive() {
        val ids = KineticTemplates.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        assertEquals((1..ids.size).toList(), ids)
    }

    @Test fun everyTemplateHasAtLeastOneFace() {
        KineticTemplates.all.forEach { assertTrue(it.name, it.faces.isNotEmpty()) }
    }

    @Test fun zeroMeansClassicLyrics() {
        assertNull(KineticTemplates.byId(0))
        assertNotNull(KineticTemplates.byId(1))
        assertNull(KineticTemplates.byId(999))
    }

    @Test fun defaultStyleHasNoTemplate() {
        assertEquals(0, LyricStyle().template)
        assertEquals(0, LyricPresets.default.template)
    }
}
