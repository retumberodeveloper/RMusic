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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class MatchMixStudioTest {
    @Test fun durationSliderSnapsToNearestHalfSecond() {
        assertEquals(7_000, MatchMixMath.snapDurationMs(6.9f))
        assertEquals(6_500, MatchMixMath.snapDurationMs(6.74f))
    }

    @Test fun durationSliderIsClampedToSupportedRange() {
        assertEquals(500, MatchMixMath.snapDurationMs(-4f))
        assertEquals(20_000, MatchMixMath.snapDurationMs(35f))
    }

    @Test fun nonFiniteDurationFallsBackToSixSeconds() {
        assertEquals(6_000, MatchMixMath.snapDurationMs(Float.NaN))
    }

    @Test fun twoBarsAt120BpmLastFourSeconds() {
        assertEquals(4_000L, MatchMixMath.durationForBars(120, 120, 2))
    }

    @Test fun mixedTempoUsesAverageTempoForBarDuration() {
        assertEquals(4_137L, MatchMixMath.durationForBars(120, 112, 2))
    }

    @Test fun missingBpmDoesNotPretendItKnowsBarDuration() {
        assertNull(MatchMixMath.durationForBars(null, null, 4))
    }

    @Test fun requestedFadeIsClampedToBothAvailableFragments() {
        assertEquals(2_500L, MatchMixMath.safeDuration(6_000L, 2_500L, 8_000L))
    }

    @Test fun armedMixTriggersOnlyForTheSelectedSongAtOrAfterThePoint() {
        assertTrue(MatchMixMath.shouldTriggerArmedMix(true, "12", "12", 30_000L, 30_000L))
        assertTrue(MatchMixMath.shouldTriggerArmedMix(true, "12", "12", 30_100L, 30_000L))
        assertFalse(MatchMixMath.shouldTriggerArmedMix(true, "13", "12", 40_000L, 30_000L))
        assertFalse(MatchMixMath.shouldTriggerArmedMix(false, "12", "12", 40_000L, 30_000L))
        assertFalse(MatchMixMath.shouldTriggerArmedMix(true, "12", "12", 29_999L, 30_000L))
    }

    @Test fun waveformDragMapsHorizontalFractionToTrackTime() {
        assertEquals(0L, MatchMixMath.positionForWaveformDrag(0f, 180_000L))
        assertEquals(89_750L, MatchMixMath.positionForWaveformDrag(0.5f, 180_000L))
        assertEquals(179_500L, MatchMixMath.positionForWaveformDrag(1f, 180_000L))
    }

    @Test fun waveformDragClampsInvalidAndShortTrackValues() {
        assertEquals(0L, MatchMixMath.positionForWaveformDrag(Float.NaN, 180_000L))
        assertEquals(0L, MatchMixMath.positionForWaveformDrag(-3f, 400L))
        assertEquals(0L, MatchMixMath.positionForWaveformDrag(9f, 500L))
    }

    @Test fun cannotMixWhenOneSelectedPointIsAtTheEnd() {
        assertNull(MatchMixMath.safeDuration(3_000L, 400L, 4_000L))
    }
}
