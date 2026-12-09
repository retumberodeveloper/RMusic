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
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.pow

class AutoDjEngineTest {
    @Test fun sameTempoHasMaximumAffinity() {
        assertEquals(1.0, RMusicAutoDj.tempoAffinity(120, 120), 0.0001)
    }

    @Test fun halfTimeAndDoubleTimeAreCompatible() {
        assertEquals(1.0, RMusicAutoDj.tempoAffinity(120, 60), 0.0001)
        assertEquals(1.0, RMusicAutoDj.tempoAffinity(90, 180), 0.0001)
    }

    @Test fun distantTemposHaveLowerAffinity() {
        assertTrue(RMusicAutoDj.tempoAffinity(65, 170) < RMusicAutoDj.tempoAffinity(120, 124))
    }

    @Test fun missingTempoIsNeutralRatherThanInvented() {
        assertEquals(0.42, RMusicAutoDj.tempoAffinity(null, 120), 0.0001)
    }

    @Test fun beatMatchAdjustsIncomingTrackWithinSixPercent() {
        val speed = AutoDjBeatMatch.playbackSpeed(1f, 120, 124)
        assertTrue(speed != null && speed in 0.94f..1.06f)
        assertEquals(120f / 124f, speed!!, 0.0001f)
    }

    @Test fun beatMatchRejectsLargeTempoJump() {
        assertNull(AutoDjBeatMatch.playbackSpeed(1f, 120, 105))
    }
    @Test fun halfOrDoubleTimeInterpretationCanMatchWithoutSpeedChange() {
        assertEquals(1f, AutoDjBeatMatch.playbackSpeed(1f, 120, 60)!!, 0.0001f)
        assertEquals(1f, AutoDjBeatMatch.playbackSpeed(1f, 80, 160)!!, 0.0001f)
    }

    @Test fun tempoToleranceCanBeSelected() {
        assertNull(AutoDjBeatMatch.playbackSpeed(1f, 120, 125, 3))
        assertTrue(AutoDjBeatMatch.playbackSpeed(1f, 120, 125, 6) != null)
    }

    @Test fun gridDelayFindsNextBeatAndBar() {
        assertEquals(250L, AutoDjBeatMatch.delayToGridMs(1250L, 0L, 120, 1))
        assertEquals(750L, AutoDjBeatMatch.delayToGridMs(1250L, 0L, 120, 4))
    }

    @Test fun gridDelayUsesNextPhraseBoundary() {
        assertEquals(5500L, AutoDjBeatMatch.delayToGridMs(2500L, 0L, 120, 16))
    }

    @Test fun gridDelayRecognizesBoundaryTolerance() {
        assertEquals(0L, AutoDjBeatMatch.delayToGridMs(2025L, 0L, 120, 4))
    }

    @Test fun similarRmsEnergyHasHighAffinity() {
        assertEquals(1.0, AutoDjEnergyMatch.affinity(-18f, -18f), 0.0001)
        assertEquals(0.5, AutoDjEnergyMatch.affinity(-18f, -27f), 0.0001)
    }

    @Test fun unavailableEnergyIsNeutral() {
        assertEquals(0.5, AutoDjEnergyMatch.affinity(null, -18f), 0.0001)
        assertNull(AutoDjEnergyMatch.percent(-120f, -18f))
    }

    @Test fun progressiveOpeningAndSoftEndingGetBetterStructureAffinity() {
        val outgoing = AutoDjTrackProfile(120, 0, -18f, -22f, -1f, 6f)
        val incoming = AutoDjTrackProfile(122, 0, -24f, -18f, 6f, -1f)
        val smooth = RMusicAutoDj.structureAffinity(outgoing, incoming)!!
        val flat = AutoDjTrackProfile(120, 0, -18f, -20f, 0f, 0f)
        assertTrue(smooth > RMusicAutoDj.structureAffinity(flat, flat)!!)
    }

    @Test fun structureAffinityIsUnavailableWhenProfileIsMissing() {
        assertNull(RMusicAutoDj.structureAffinity(null, null))
    }


    @Test fun volumeMatchAttenuatesOnlyTheLouderIncomingTrack() {
        val gains = AutoDjVolumeMatch.calculate(-24f, -18f, 6)
        assertEquals(1f, gains.outgoing, 0.0001f)
        assertEquals(10.0.pow(-6.0 / 20.0).toFloat(), gains.incoming, 0.0001f)
    }

    @Test fun volumeMatchAttenuatesTheLouderOutgoingTrack() {
        val gains = AutoDjVolumeMatch.calculate(-18f, -22f, 4)
        assertEquals(10.0.pow(-4.0 / 20.0).toFloat(), gains.outgoing, 0.0001f)
        assertEquals(1f, gains.incoming, 0.0001f)
    }

    @Test fun volumeMatchNeverBoostsAndHonorsTheCorrectionLimit() {
        val gains = AutoDjVolumeMatch.calculate(-30f, -10f, 3)
        assertEquals(1f, gains.outgoing, 0.0001f)
        assertEquals(10.0.pow(-3.0 / 20.0).toFloat(), gains.incoming, 0.0001f)
        assertTrue(gains.outgoing <= 1f && gains.incoming <= 1f)
    }

    @Test fun unavailableVolumeProfileFallsBackToUnity() {
        val gains = AutoDjVolumeMatch.calculate(null, -20f, 6)
        assertEquals(1f, gains.outgoing, 0.0001f)
        assertEquals(1f, gains.incoming, 0.0001f)
    }

    @Test fun energyCurvesStayInsideTheCrossfadeRange() {
        assertEquals(0f, AutoDjVolumeMatch.outgoingProgress(0f, 5f), 0.0001f)
        assertEquals(1f, AutoDjVolumeMatch.outgoingProgress(1f, 5f), 0.0001f)
        assertTrue(AutoDjVolumeMatch.incomingProgress(0.5f, 6f) < 0.5f)
        assertTrue(AutoDjVolumeMatch.outgoingProgress(0.5f, 6f) > 0.5f)
    }

    @Test fun tempoAffinityUsesRelativeTempoAndHalfDoubleTime() {
        assertEquals(1.0, AutoDjTempoScore.affinity(120, 60), 0.0001)
        assertEquals(1.0, AutoDjTempoScore.affinity(90, 180), 0.0001)
        assertTrue(AutoDjTempoScore.affinity(120, 150) < AutoDjTempoScore.affinity(120, 126))
    }

    @Test fun keyConsensusRejectsTwoConflictingWindowsWithSimilarConfidence() {
        val first = HarmonicKey(root = 0, major = true, confidence = 0.72f)
        val second = HarmonicKey(root = 6, major = false, confidence = 0.69f)
        assertNull(AutoDjKeyConsensus.choose(first, second))
    }

    @Test fun keyConsensusKeepsRepeatedKeyAcrossWindows() {
        val first = HarmonicKey(root = 7, major = false, confidence = 0.65f)
        val second = HarmonicKey(root = 7, major = false, confidence = 0.85f)
        val selected = AutoDjKeyConsensus.choose(first, second)!!
        assertEquals(7, selected.root)
        assertEquals(false, selected.major)
        assertEquals(0.75f, selected.confidence, 0.0001f)
    }

    @Test fun professionalAutoDjDoesNotLetBpmOutweighHarmony() {
        val poorHarmony = AutoDjProfessionalScore.calculate(
            AutoDjMode.FLOW, bpm = 1.0, harmony = 0.28, energy = 0.5,
            structure = 0.5, genre = 0.5, artist = 0.5, familiarity = 0.5, freshness = 1.0
        )
        val betterHarmony = AutoDjProfessionalScore.calculate(
            AutoDjMode.FLOW, bpm = 0.5, harmony = 1.0, energy = 0.5,
            structure = 0.5, genre = 0.5, artist = 0.5, familiarity = 0.5, freshness = 1.0
        )
        assertTrue(betterHarmony > poorHarmony)
    }

    @Test fun confidentKeyClashIsPenalizedButUnknownKeysRemainNeutral() {
        val base = MatchMixAutoScore.calculate(0.8, 0.8, 0.7, 0.7, 0.75, 0.8, 0.9, 0.8, 0.9)
        val conflict = MatchMixAutoScore.calculate(0.8, 0.28, 0.7, 0.7, 0.75, 0.8, 0.9, 0.8, 0.9, confidentKeyConflict = true)
        val unknown = MatchMixAutoScore.calculate(0.8, 0.5, 0.7, 0.7, 0.75, 0.8, 0.9, 0.8, 0.9)
        assertTrue(conflict < unknown)
        assertTrue(unknown < base)
    }

    @Test fun smoothTransitionStartsAndEndsOnTheCorrectDeck() {
        val start = AutoDjTransitionCurves.gains(AutoDjTransitionStyle.SMOOTH, 0f)
        val end = AutoDjTransitionCurves.gains(AutoDjTransitionStyle.SMOOTH, 1f)
        assertEquals(1f, start.first, 0.0001f)
        assertEquals(0f, start.second, 0.0001f)
        assertEquals(0f, end.first, 0.0001f)
        assertEquals(1f, end.second, 0.0001f)
    }

    @Test fun punchTransitionRemainsPowerNormalized() {
        for (step in 0..100) {
            val (outgoing, incoming) = AutoDjTransitionCurves.gains(AutoDjTransitionStyle.PUNCH, step / 100f)
            assertTrue(outgoing in 0f..1f)
            assertTrue(incoming in 0f..1f)
            assertTrue(outgoing * outgoing + incoming * incoming <= 1.0001f)
        }
    }

    @Test fun bassSwapMovesTheCrossoverFromTheFullBandToTheLowBand() {
        val start = AutoDjTransitionCurves.bassSwapCutoffs(0f)
        val middle = AutoDjTransitionCurves.bassSwapCutoffs(0.5f)
        val end = AutoDjTransitionCurves.bassSwapCutoffs(1f)
        assertTrue(start.first > middle.first && middle.first > end.first)
        assertTrue(start.second > middle.second && middle.second > end.second)
        assertEquals(180f, end.first, 0.1f)
        assertEquals(24f, end.second, 0.1f)
    }

    @Test fun autoTransitionUsesBassSwapForSimilarGenreAndTempo() {
        val style = AutoDjTransitionPlanner.choose(120, 122, -19f, -20f, "House", "house")
        assertEquals(AutoDjTransitionStyle.BASS_SWAP, style)
    }

    @Test fun autoTransitionUsesPunchForLargeEnergyDifference() {
        val style = AutoDjTransitionPlanner.choose(120, 121, -25f, -18f, "Pop", "Pop")
        assertEquals(AutoDjTransitionStyle.PUNCH, style)
    }

    @Test fun autoTransitionFallsBackToSmoothWithoutReliableMetadata() {
        val style = AutoDjTransitionPlanner.choose(null, null, null, -20f, null, "Rock")
        assertEquals(AutoDjTransitionStyle.SMOOTH, style)
    }

    @Test fun tempoEstimatorPrefersFastGridWhenHalfDoubleCandidatesAreEquivalent() {
        val envelope = MutableList(1200) { 0f }
        for (index in envelope.indices step 50) envelope[index] = 1f
        val estimate = RMusicAudioAnalyzer.detectTempo(envelope)
        assertEquals(120, estimate?.bpm)
        assertEquals(500L, estimate?.beatOffsetMs)
    }

    @Test fun tempoEstimatorKeepsTrueSlowTempoWhenNoHalfBeatAttacksExist() {
        val envelope = MutableList(1200) { 0f }
        for (index in envelope.indices step 100) envelope[index] = 1f
        val estimate = RMusicAudioAnalyzer.detectTempo(envelope)
        assertEquals(60, estimate?.bpm)
    }

    @Test fun tempoEstimatorRejectsFlatSignalInsteadOfInventingBpm() {
        assertNull(RMusicAudioAnalyzer.detectTempo(List(1200) { 0f }))
    }

}
