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

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidAutoMediaResolverTest {
    private fun track(id: Long, uri: String) = Track(
        id = id,
        title = "Canción $id",
        artist = "Artista",
        album = "Álbum",
        albumId = 1L,
        durationMs = 180_000L,
        uri = Uri.parse(uri),
        path = "",
        added = 0L,
        genre = "",
        year = 2025,
        size = 1L,
    )

    @Test fun resolvesLegacyMediaIdEvenWhenNoUriWasPassed() {
        val song = track(42L, "content://media/external/audio/media/42")
        assertEquals(song, AndroidAutoMediaResolver.findTrack("42", null, listOf(song)))
    }

    @Test fun resolvesByRequestUriWhenMediaIdIsNotNumeric() {
        val song = track(42L, "content://media/external/audio/media/42")
        assertEquals(song, AndroidAutoMediaResolver.findTrack("legacy-id", song.uri, listOf(song)))
    }

    @Test fun unknownSelectionReturnsNullInsteadOfWrongSong() {
        val song = track(42L, "content://media/external/audio/media/42")
        assertNull(AndroidAutoMediaResolver.findTrack("999", null, listOf(song)))
    }
}
