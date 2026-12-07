package com.onda.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeHandoffPolicyTest {
    @Test fun manualCrossfadeCurveStartsAndEndsOnTheCorrectDeck() {
        val start = ManualCrossfadeCurve.at(0f)
        val middle = ManualCrossfadeCurve.at(0.5f)
        val end = ManualCrossfadeCurve.at(1f)
        assertTrue(start.outgoing > 0.999f && start.incoming < 0.001f)
        assertTrue(kotlin.math.abs(middle.outgoing - middle.incoming) < 0.001f)
        assertTrue(end.incoming > 0.999f && end.outgoing < 0.001f)
    }

    @Test fun noSwitchBeforePrimaryActuallyPlays() {
        assertFalse(CrossfadeHandoffPolicy.canSwitchToPrimary(false, true, 0L))
    }

    @Test fun switchesWhenPrimaryIsPlayingAndDecksAreAligned() {
        assertTrue(CrossfadeHandoffPolicy.canSwitchToPrimary(true, true, 45L))
    }

    @Test fun waitsWhenTwoCopiesWouldBeOutOfSync() {
        assertFalse(CrossfadeHandoffPolicy.canSwitchToPrimary(true, true, 310L))
    }

    @Test fun doesNotSwitchWhenDecoderDriftCouldRepeatAnAudibleFragment() {
        assertFalse(CrossfadeHandoffPolicy.canSwitchToPrimary(true, true, 46L))
        assertTrue(CrossfadeHandoffPolicy.canSwitchToPrimary(true, true, 45L))
    }

    @Test fun canSwitchIfHelperHasReachedEnd() {
        assertTrue(CrossfadeHandoffPolicy.canSwitchToPrimary(true, false, 900L))
    }
    @Test fun resyncIsLimitedAndRateLimited() {
        assertTrue(CrossfadeHandoffPolicy.shouldResync(90L, 0, 180L))
        assertFalse(CrossfadeHandoffPolicy.shouldResync(90L, 0, 179L))
        assertFalse(CrossfadeHandoffPolicy.shouldResync(90L, 2, 500L))
        assertFalse(CrossfadeHandoffPolicy.shouldResync(45L, 0, 500L))
    }

    @Test fun fallbackRequiresFinalSnapAndSettleWindow() {
        assertFalse(CrossfadeHandoffPolicy.shouldRequestFinalSnap(2_499L))
        assertTrue(CrossfadeHandoffPolicy.shouldRequestFinalSnap(2_500L))
        assertFalse(CrossfadeHandoffPolicy.isFinalSnapSettled(139L))
        assertTrue(CrossfadeHandoffPolicy.isFinalSnapSettled(140L))
    }

}
