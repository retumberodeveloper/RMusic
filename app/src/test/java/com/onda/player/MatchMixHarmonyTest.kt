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
import org.junit.Test

class MatchMixHarmonyTest {
    @Test fun sameKeyIsStrongestHarmonicMatch() {
        val key = HarmonicKey(root = 0, major = true, confidence = 1f)
        assertEquals(1.0, HarmonicCompatibility.score(key, key), 0.0001)
    }

    @Test fun relativeMajorAndMinorAreCompatible() {
        val cMajor = HarmonicKey(root = 0, major = true, confidence = 1f)
        val aMinor = HarmonicKey(root = 9, major = false, confidence = 1f)
        assertTrue(HarmonicCompatibility.score(cMajor, aMinor) >= 0.95)
        assertTrue(HarmonicCompatibility.score(aMinor, cMajor) >= 0.95)
    }

    @Test fun nearbyFifthIsMoreCompatibleThanTritone() {
        val cMajor = HarmonicKey(root = 0, major = true, confidence = 1f)
        val gMajor = HarmonicKey(root = 7, major = true, confidence = 1f)
        val fSharpMajor = HarmonicKey(root = 6, major = true, confidence = 1f)
        assertTrue(HarmonicCompatibility.score(cMajor, gMajor) > HarmonicCompatibility.score(cMajor, fSharpMajor))
    }

    @Test fun uncertainKeyDoesNotDominateTheScore() {
        val certain = HarmonicKey(root = 0, major = true, confidence = 1f)
        val uncertain = HarmonicKey(root = 6, major = true, confidence = 0f)
        assertEquals(0.5, HarmonicCompatibility.score(certain, uncertain), 0.0001)
    }

    @Test fun automixSupportsHalfAndDoubleTempoInterpretations() {
        assertEquals(1.0, AutoDjTempoScore.affinity(120, 60), 0.0001)
        assertEquals(1.0, AutoDjTempoScore.affinity(90, 180), 0.0001)
    }

    private fun scan(first: Float, second: Float, waveform: List<Float>) = AudioScanResult(
        mime = "audio/test", sampleRate = 44_100, channels = 2, bitrate = 320_000,
        peakDbfs = -1f, rmsDbfs = -10f, firstHalfRmsDbfs = first, secondHalfRmsDbfs = second,
        estimatedBpm = 120, beatOffsetMs = 0L, waveform = waveform, analyzedSeconds = 10f,
        integratedLufs = null, truePeakDbtp = -1f, loudnessSupported = false,
        fingerprint = byteArrayOf(), harmonicKey = HarmonicKey(0, true, 1f),
    )

    @Test fun sameGrooveEnvelopeScoresHigherThanOppositeContour() {
        val groove = List(64) { i -> (0.1f + ((i % 8) / 8f) * 0.8f) }
        val opposite = groove.map { 1f - it }
        assertTrue(MatchMixGrooveAffinity.score(groove, groove) > MatchMixGrooveAffinity.score(groove, opposite))
    }

    @Test fun complementaryEnergyArcImprovesTransitionShape() {
        val waveform = List(64) { i -> (0.1f + ((i % 8) / 8f) * 0.8f) }
        val flatOut = scan(-10f, -10f, waveform)
        val flatIn = scan(-10f, -10f, waveform)
        val fallingOut = scan(-5f, -15f, waveform)
        val risingIn = scan(-15f, -5f, waveform)
        assertTrue(
            MatchMixGrooveAffinity.transitionShape(fallingOut, risingIn) >
                MatchMixGrooveAffinity.transitionShape(flatOut, flatIn)
        )
    }

    @Test fun automixBpmWeightIsSmallerThanHarmonyAndGrooveWeights() {
        val bpmOnly = MatchMixAutoScore.calculate(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val harmonyOnly = MatchMixAutoScore.calculate(0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        val grooveOnly = MatchMixAutoScore.calculate(0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0)
        assertEquals(0.10, bpmOnly, 0.0001)
        assertTrue(harmonyOnly > bpmOnly)
        assertTrue(grooveOnly > bpmOnly)
    }

    @Test fun phaseAffinityPrefersAlignedBeatPositions() {
        val aligned = requireNotNull(MatchMixPhaseAffinity.score(120, 0L, 2_000L, 120, 0L, 2_000L))
        val offset = requireNotNull(MatchMixPhaseAffinity.score(120, 0L, 2_000L, 120, 0L, 2_250L))
        assertEquals(1.0, aligned, 0.0001)
        assertTrue(offset < aligned)
    }

    @Test fun phaseAffinityIsUnknownWhenBeatDetectionIsMissing() {
        assertNull(MatchMixPhaseAffinity.score(120, null, 0L, 120, 0L, 0L))
    }

    @Test fun sectionQualityPenalizesSilentWindows() {
        val waveform = List(64) { 0.5f }
        val active = scan(-20f, -18f, waveform)
        val silent = active.copy(rmsDbfs = -100f)
        assertTrue(MatchMixGrooveAffinity.sectionQuality(active, outgoing = false) >
            MatchMixGrooveAffinity.sectionQuality(silent, outgoing = false))
        assertEquals(0.0, MatchMixGrooveAffinity.sectionQuality(silent, outgoing = false), 0.0001)
    }

    @Test fun scoreWeightsNormalizeToOne() {
        val perfect = MatchMixAutoScore.calculate(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0)
        assertEquals(1.0, perfect, 0.0001)
    }
}
