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
