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

/** Estado visible de un vídeo: nunca se revela antes de que ExoPlayer entregue un frame. */
internal fun shouldShowMusicVideo(
    attachedUri: String?,
    firstFrameRendered: Boolean,
    ended: Boolean,
    failed: Boolean,
): Boolean = !attachedUri.isNullOrBlank() && firstFrameRendered && !ended && !failed

/** La superficie debe existir durante la preparación, aunque la portada siga cubriéndola. */
internal fun shouldAttachMusicVideoSurface(
    attachedUri: String?,
    ended: Boolean,
    failed: Boolean,
): Boolean = !attachedUri.isNullOrBlank() && !ended && !failed
