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

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HiResPcmConversionTest {
    private fun packed24(vararg values: Int): ByteBuffer {
        val result = ByteBuffer.allocateDirect(values.size * 3).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { value ->
            result.put((value and 0xFF).toByte())
            result.put(((value shr 8) and 0xFF).toByte())
            result.put(((value shr 16) and 0xFF).toByte())
        }
        return result.apply { flip() }
    }

    @Test fun pcm24LittleEndianSeConvierteAFloat32ConSigno() {
        val input = packed24(0x400000, 0xC00000) // +0,5 y -0,5
        val output = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        val bytes = Pcm.highResolutionToFloat(input, output, input.remaining(), 2, true, 0f, 1f) {}
        assertEquals(8, bytes)
        output.flip()
        assertEquals(0.5f, output.getFloat(), 0.00001f)
        assertEquals(-0.5f, output.getFloat(), 0.00001f)
    }

    @Test fun pcm32LittleEndianSeConvierteAFloat32ConSigno() {
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1_073_741_824).putInt(-1_073_741_824).apply { flip() }
        val output = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        val bytes = Pcm.highResolutionToFloat(input, output, input.remaining(), 2, false, 0f, 1f) {}
        assertEquals(8, bytes)
        output.flip()
        assertEquals(0.5f, output.getFloat(), 0.00001f)
        assertEquals(-0.5f, output.getFloat(), 0.00001f)
    }

    @Test fun bytesIncompletosNoSeConsumenNiDesalineanLaTrama() {
        val completeAndTail = ByteBuffer.allocateDirect(7).order(ByteOrder.LITTLE_ENDIAN)
            .put(0x00.toByte()).put(0x00.toByte()).put(0x40.toByte())
            .put(0x00.toByte()).put(0x00.toByte()).put(0xC0.toByte())
            .put(0x7F.toByte()).apply { flip() }
        val output = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        val bytes = Pcm.highResolutionToFloat(completeAndTail, output, 7, 2, true, 0f, 1f) {}
        assertEquals(8, bytes)
        assertEquals(1, completeAndTail.remaining())
        assertEquals(0x7F.toByte(), completeAndTail.get())
    }
}
