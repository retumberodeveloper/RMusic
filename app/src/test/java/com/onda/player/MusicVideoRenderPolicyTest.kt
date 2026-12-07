package com.onda.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicVideoRenderPolicyTest {
    @Test fun surfaceIsAttachedWhileVideoPrepares() {
        assertTrue(shouldAttachMusicVideoSurface("content://media/video/1", ended = false, failed = false))
        assertFalse(shouldAttachMusicVideoSurface(null, ended = false, failed = false))
        assertFalse(shouldAttachMusicVideoSurface("content://media/video/1", ended = true, failed = false))
        assertFalse(shouldAttachMusicVideoSurface("content://media/video/1", ended = false, failed = true))
    }

    @Test fun videoIsNotShownUntilARealFrameArrives() {
        val uri = "content://media/video/1"
        assertFalse(shouldShowMusicVideo(uri, firstFrameRendered = false, ended = false, failed = false))
        assertTrue(shouldShowMusicVideo(uri, firstFrameRendered = true, ended = false, failed = false))
        assertFalse(shouldShowMusicVideo(uri, firstFrameRendered = true, ended = true, failed = false))
        assertFalse(shouldShowMusicVideo(uri, firstFrameRendered = true, ended = false, failed = true))
        assertFalse(shouldShowMusicVideo(null, firstFrameRendered = true, ended = false, failed = false))
    }
}
