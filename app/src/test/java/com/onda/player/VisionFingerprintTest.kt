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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VisionFingerprintTest {
    private fun sampleCover(): Bitmap {
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(24, 35, 90))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(230, 70, 45)
        canvas.drawCircle(80f, 80f, 48f, paint)
        paint.color = Color.rgb(245, 210, 90)
        canvas.drawRect(16f, 18f, 54f, 42f, paint)
        return bitmap
    }

    @Test
    fun identicalCoverHasMaximumSimilarity() {
        val cover = sampleCover()
        val a = RMusicVision.signature(cover)
        val b = RMusicVision.signature(cover)
        assertEquals(1.0, RMusicVision.similarity(a, b), 0.0001)
        cover.recycle()
    }

    @Test
    fun unrelatedFlatCoverIsNotAConfidentMatch() {
        val coverA = sampleCover()
        val coverB = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val similarity = RMusicVision.similarity(RMusicVision.signature(coverA), RMusicVision.signature(coverB))
        assertTrue("A unrelated cover should remain below the visual match threshold", similarity < 0.765)
        coverA.recycle()
        coverB.recycle()
    }
}
