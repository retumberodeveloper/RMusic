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

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ejecuta el procesador REAL de la app (OndaAudioProcessor) y los procesadores reales de Media3 con audio de 24 bits.
 * Comprueba qué ocurre con 24 bits empaquetado: ExoPlayer lo pasa a float antes de nuestro procesador cuando la salida float está activa.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@UnstableApi
class Pcm24Test {
    private fun pcm24(vararg v: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(v.size * 3).order(ByteOrder.LITTLE_ENDIAN)
        for (x in v) { b.put((x and 0xFF).toByte()); b.put(((x shr 8) and 0xFF).toByte()); b.put(((x shr 16) and 0xFF).toByte()) }
        b.flip(); return b
    }
    private fun drain(p: AudioProcessor): ByteBuffer { val o = p.output; val c = ByteBuffer.allocate(o.remaining()).order(ByteOrder.LITTLE_ENDIAN); c.put(o); c.flip(); return c }

    @Test fun nuestroProcesadorExpande24BitsEmpaquetadosAFloat32() {
        val tap = OndaAudioProcessor()
        val f24 = AudioFormat(192000, 2, C.ENCODING_PCM_24BIT)
        val out = tap.configure(f24)
        assertEquals(AudioFormat(192000, 2, C.ENCODING_PCM_FLOAT), out)
        assertTrue(tap.isActive)
    }

    @Test fun nuestroProcesadorExpande32BitsEnterosAFloat32() {
        val tap = OndaAudioProcessor()
        val f32 = AudioFormat(192000, 2, C.ENCODING_PCM_32BIT)
        val out = tap.configure(f32)
        assertEquals(AudioFormat(192000, 2, C.ENCODING_PCM_FLOAT), out)
        assertTrue(tap.isActive)
    }

    /**
     * La prueba que de verdad responde la pregunta: se monta el DefaultAudioSink REAL de Media3 (con nuestro procesador dentro,
     * igual que PlaybackService) y se le configura un formato PCM de 24 bits. Se registra qué formato recibe nuestro procesador.
     */
    @Test fun defaultAudioSinkReal_conFormato24Bits_quienLlegaANuestroProcesador() {
        for (enc in listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) for (floatOutput in listOf(true, false)) {
            val seen = ArrayList<String>()
            val tap = object : androidx.media3.common.audio.BaseAudioProcessor() {
                override fun onConfigure(f: AudioFormat): AudioFormat { seen.add("enc=${f.encoding}"); return f }
                override fun queueInput(b: ByteBuffer) { replaceOutputBuffer(b.remaining()).put(b).flip() }
            }
            val ctx = org.robolectric.RuntimeEnvironment.getApplication()
            val sink = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(ctx)
                .setEnableFloatOutput(floatOutput).setAudioProcessors(arrayOf<AudioProcessor>(tap)).build()
            val fmt = androidx.media3.common.Format.Builder().setSampleMimeType("audio/raw").setPcmEncoding(enc)
                .setChannelCount(2).setSampleRate(48000).build()
            var err = ""
            try { sink.configure(fmt, 0, null) } catch (e: Throwable) { err = " EXCEPCIÓN ${e.javaClass.simpleName}: ${e.message}" }
            println("RESULTADO entrada=${encName(enc)} floatOutput=$floatOutput -> a nuestro procesador llega: ${seen.map { encName(it.removePrefix("enc=").toInt()) }}$err")
        }
    }
    private fun encName(e: Int) = when (e) { C.ENCODING_PCM_16BIT -> "16bit"; C.ENCODING_PCM_24BIT -> "24bit"; C.ENCODING_PCM_32BIT -> "32bit"; C.ENCODING_PCM_FLOAT -> "float"; else -> "enc$e" }
}
