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

/** Resuelve las solicitudes de reproducción heredadas que Android Auto envía solo con mediaId o URI. */
internal object AndroidAutoMediaResolver {
    fun findTrack(mediaId: String, mediaUri: Uri?, tracks: List<Track>): Track? {
        tracks.firstOrNull { it.id.toString() == mediaId }?.let { return it }
        return mediaUri?.let { requestedUri -> tracks.firstOrNull { it.uri == requestedUri } }
    }
}
