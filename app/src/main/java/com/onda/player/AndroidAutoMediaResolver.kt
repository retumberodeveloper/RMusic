package com.onda.player

import android.net.Uri

/** Resuelve las solicitudes de reproducción heredadas que Android Auto envía solo con mediaId o URI. */
internal object AndroidAutoMediaResolver {
    fun findTrack(mediaId: String, mediaUri: Uri?, tracks: List<Track>): Track? {
        tracks.firstOrNull { it.id.toString() == mediaId }?.let { return it }
        return mediaUri?.let { requestedUri -> tracks.firstOrNull { it.uri == requestedUri } }
    }
}
