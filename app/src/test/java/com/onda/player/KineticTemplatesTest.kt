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
