package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTrackSkipPolicyTest {
    @Test fun estimatesCurrentPositionOnlyWhenPlayingAndKnown() {
        assertNull(MediaTrackSkipPolicy.estimatePositionMs(3, -1L, 1000L, 1f, 2000L))
        assertEquals(15_000L, MediaTrackSkipPolicy.estimatePositionMs(3, 10_000L, 1000L, 1f, 6000L))
        assertEquals(20_000L, MediaTrackSkipPolicy.estimatePositionMs(3, 10_000L, 1000L, 2f, 6000L))
        assertEquals(10_000L, MediaTrackSkipPolicy.estimatePositionMs(2, 10_000L, 1000L, 1f, 6000L))
    }

    @Test fun buildsTrackSignatureWhenAnyMetadataPresent() {
        assertNull(MediaTrackSkipPolicy.trackSignature(null, "", "  ", null, 0L))
        val trackA = MediaTrackSkipPolicy.trackSignature("id1", "Song A", "Artist", "Album", 180_000L)
        val trackB = MediaTrackSkipPolicy.trackSignature("id2", "Song B", "Artist", "Album", 200_000L)
        val noIdA = MediaTrackSkipPolicy.trackSignature(null, "Song A", "Artist", null, 180_000L)
        assertNotEquals(trackA, trackB)
        assertNotEquals(trackA, noIdA)
    }

    @Test fun decideOnUpdateDetectsTrackChangeSkippingAndRewind() {
        val sigA = MediaTrackSkipPolicy.trackSignature("1", "Song A", "Artist", null, 200_000L)
        val sigB = MediaTrackSkipPolicy.trackSignature("2", "Song B", "Artist", null, 210_000L)

        assertEquals(
            SkipUpdateDecision.CANCEL,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 90_000L, sigB, 0L, MediaTrackSkipPolicy.STATE_PLAYING),
        )
        assertEquals(
            SkipUpdateDecision.CANCEL,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 90_000L, sigA, 0L, MediaTrackSkipPolicy.STATE_SKIPPING_TO_PREVIOUS),
        )
        assertEquals(
            SkipUpdateDecision.SCHEDULE_SETTLE,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 90_000L, sigA, 100L, MediaTrackSkipPolicy.STATE_PLAYING),
        )
        assertEquals(
            SkipUpdateDecision.SCHEDULE_SETTLE,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 1_500L, sigA, 0L, MediaTrackSkipPolicy.STATE_PLAYING),
        )
        assertEquals(
            SkipUpdateDecision.WAIT,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 90_000L, sigA, 90_200L, MediaTrackSkipPolicy.STATE_PLAYING),
        )
        assertEquals(
            SkipUpdateDecision.WAIT,
            MediaTrackSkipPolicy.decideOnUpdate(sigA, 0L, sigA, 0L, MediaTrackSkipPolicy.STATE_PLAYING),
        )
    }

    @Test fun timeoutSendsSecondPressOnlyWhenTrackDidNotAlreadySkip() {
        val sigA = MediaTrackSkipPolicy.trackSignature("1", "Song A", "Artist", null, 200_000L)
        val sigB = MediaTrackSkipPolicy.trackSignature("2", "Song B", "Artist", null, 210_000L)

        assertFalse(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 90_000L, sigB, 0L, MediaTrackSkipPolicy.STATE_PLAYING))
        assertFalse(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 90_000L, sigA, 0L, MediaTrackSkipPolicy.STATE_SKIPPING_TO_PREVIOUS))
        assertTrue(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, null, sigA, null, MediaTrackSkipPolicy.STATE_PLAYING))
        assertTrue(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 90_000L, sigA, 500L, MediaTrackSkipPolicy.STATE_PLAYING))
        assertTrue(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 10_000L, sigA, 10_200L, MediaTrackSkipPolicy.STATE_PLAYING))
        assertFalse(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 1_000L, sigA, 1_200L, MediaTrackSkipPolicy.STATE_PLAYING))
        assertFalse(MediaTrackSkipPolicy.shouldSendSecondOnTimeout(sigA, 0L, sigA, 0L, MediaTrackSkipPolicy.STATE_PLAYING))
    }
}
