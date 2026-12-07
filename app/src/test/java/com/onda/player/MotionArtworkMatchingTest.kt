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
