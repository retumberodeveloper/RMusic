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
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionArtworkMatchingTest {
    @Test fun artistMatchingIgnoresAccentsAndFeaturingText() {
        assertTrue(MotionArtworkResolver.artistNamesMatch("Beyoncé", "Beyonce"))
        assertTrue(MotionArtworkResolver.artistNamesMatch("Slash", "Slash feat. Myles Kennedy"))
        assertFalse(MotionArtworkResolver.artistNamesMatch("Adele", "Addison Rae"))
    }

    @Test fun albumMatchingPrefersExactAndAcceptsEditionQualifiers() {
        assertEquals(2, MotionArtworkResolver.albumNameScore("El Mal Querer", "El Mal Querer"))
        assertEquals(1, MotionArtworkResolver.albumNameScore("The Fame", "The Fame (Deluxe Edition)"))
        assertEquals(0, MotionArtworkResolver.albumNameScore("Future Nostalgia", "Radical Optimism"))
    }
}
