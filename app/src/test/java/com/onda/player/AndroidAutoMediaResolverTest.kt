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
