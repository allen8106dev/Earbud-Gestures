package com.allen.pulse.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureInputsTest {
    @Test fun selectResolvesFromCurrentPlaybackState() {
        assertEquals(ResolvedGestureAction("media.play"),GestureInputs.resolve(GestureInputs.SELECT,PlaybackContext(playing=false,canSeek=true)))
        assertEquals(ResolvedGestureAction("media.pause"),GestureInputs.resolve(GestureInputs.SELECT,PlaybackContext(playing=true,canSeek=true)))
    }

    @Test fun forwardAndBackUseSeekWhenPlayingAndSkipWhenPausedOrUnseekable() {
        val playingAndSeekable=PlaybackContext(playing=true,canSeek=true)
        assertEquals("media.forward15",GestureInputs.resolve(GestureInputs.FORWARD,playingAndSeekable)?.action)
        assertEquals("media.back15",GestureInputs.resolve(GestureInputs.BACK,playingAndSeekable)?.action)

        assertEquals("media.next",GestureInputs.resolve(GestureInputs.FORWARD,PlaybackContext(playing=false,canSeek=true))?.action)
        assertEquals("media.previous",GestureInputs.resolve(GestureInputs.BACK,PlaybackContext(playing=false,canSeek=true))?.action)
        assertEquals("media.next",GestureInputs.resolve(GestureInputs.FORWARD,PlaybackContext(playing=true,canSeek=false))?.action)
        assertEquals("media.previous",GestureInputs.resolve(GestureInputs.BACK,PlaybackContext(playing=true,canSeek=false))?.action)
    }

    @Test fun directInputsResolveThroughLogicalLayerAndCustomActionsRemainAtExecutorBoundary() {
        assertEquals("volume.up",GestureInputs.resolve(GestureInputs.VOLUME_UP,PlaybackContext(false,false))?.action)
        assertEquals("volume.down",GestureInputs.resolve(GestureInputs.VOLUME_DOWN,PlaybackContext(false,false))?.action)
        assertNull(GestureInputs.resolve(GestureInputs.CUSTOM_ACTION,PlaybackContext(false,false)))
    }

    @Test fun legacyMappingsKeepTheirIntentWhenMigrated() {
        assertEquals(GestureInputs.SELECT,GestureInputs.fromLegacyAction("media.toggle"))
        assertEquals(GestureInputs.NEXT_TRACK,GestureInputs.fromLegacyAction("media.next"))
        assertEquals(GestureInputs.VOLUME_UP,GestureInputs.fromLegacyAction("volume.up"))
        assertEquals(GestureInputs.CUSTOM_ACTION,GestureInputs.fromLegacyAction("volume.set"))
    }
}
