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

@RunWith(RobolectricTestRunner::class)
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
