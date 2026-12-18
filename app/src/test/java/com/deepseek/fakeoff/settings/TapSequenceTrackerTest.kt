package com.deepseek.fakeoff.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class TapSequenceTrackerTest {
    @Test
    fun tapsWithinWindowKeepCounting() {
        val tracker = TapSequenceTracker(maxGapMs = 800)
        assertEquals(1, tracker.registerTap(1_000))
        assertEquals(2, tracker.registerTap(1_300))
        assertEquals(3, tracker.registerTap(2_100))
        assertEquals(4, tracker.registerTap(2_500))
    }

    @Test
    fun gapExactlyAtLimitStillCounts() {
        val tracker = TapSequenceTracker(maxGapMs = 800)
        tracker.registerTap(1_000)
        assertEquals(2, tracker.registerTap(1_800))
    }

    @Test
    fun slowTapRestartsSequenceInsteadOfUnlocking() {
        val tracker = TapSequenceTracker(maxGapMs = 800)
        tracker.registerTap(1_000)
        tracker.registerTap(1_500)
        assertEquals(1, tracker.registerTap(2_301))
        assertEquals(2, tracker.registerTap(2_600))
    }

    @Test
    fun resetForgetsPartialSequence() {
        val tracker = TapSequenceTracker(maxGapMs = 800)
        tracker.registerTap(1_000)
        tracker.registerTap(1_200)
        tracker.reset()
        assertEquals(1, tracker.registerTap(1_300))
    }

    @Test
    fun clockMovingBackwardsStartsANewSequence() {
        val tracker = TapSequenceTracker(maxGapMs = 800)
        tracker.registerTap(5_000)
        assertEquals(1, tracker.registerTap(4_999))
    }
}
