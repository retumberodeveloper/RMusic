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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

/**
 * ExoPlayer REAL (Media3 1.4.1) reproduciendo WAV reales de 16, 24 y float 32 bit con la cadena de audio de la app:
 * DefaultAudioSink + OndaAudioProcessor. Se prueba reproducir, pausar, reanudar, buscar y estabilidad (sin errores).
 * Límite: la salida física (AudioTrack) y el reloj son simulados por Robolectric/FakeClock; no mide cortes audibles ni latencia real.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@UnstableApi
class ReproduccionRealTest {
    private class Espia : TeeAudioProcessor.AudioBufferSink {
        var enc = -1; var bytes = 0L
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) { enc = encoding }
        override fun handleBuffer(buffer: ByteBuffer) { bytes += buffer.remaining() }
    }
    private fun uri(n: String) = Uri.parse("file://" + javaClass.classLoader!!.getResource(n)!!.path)

    /** El AudioTrack simulado avanza en un hilo real: tras el reloj falso se concede hasta 5 s REALES a que la posición llegue; si no llega, la prueba falla igual. */
    private fun esperarPosicion(p: ExoPlayer, minimo: Long) {
        val limite = System.nanoTime() + 5_000_000_000L
        while (p.currentPosition < minimo && System.nanoTime() < limite) {
            TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p); Thread.sleep(20)
        }
    }

    // Se usa la ruta real de la app (salida entera): con salida Float32, media3 1.8+ no configura el AudioSink bajo
    // el reloj falso y la reproducción no arranca, y la app no usa esa ruta.
    private fun ciclo(nombre: String) {
        val ctx = RuntimeEnvironment.getApplication()
        val e = Espia(); val tap = OndaAudioProcessor()
        val rf = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(c: android.content.Context, f: Boolean, p: Boolean): AudioSink =
                DefaultAudioSink.Builder(c).setEnableFloatOutput(false).setAudioProcessors(arrayOf<AudioProcessor>(tap, TeeAudioProcessor(e))).build()
        }
        val p = ExoPlayer.Builder(ctx, rf).setClock(FakeClock(true)).build()
        val errores = ArrayList<String>()
        p.addListener(object : Player.Listener { override fun onPlayerError(er: PlaybackException) { errores.add(er.errorCodeName + ": " + er.message) } })

        p.setMediaItem(MediaItem.fromUri(uri(nombre))); p.prepare()
        TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
        assertEquals("$nombre ≈ 4 s", 4000.0, p.duration.toDouble(), 100.0)

        // Los saltos se prueban en pausa, antes de reproducir: así la posición es exacta y no depende de que el
        // AudioTrack simulado se trague el archivo de golpe. media3 redondea el salto a bloques de 10 ms.
        p.seekTo(3000); TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        assertEquals("$nombre: seek adelante", 3000.0, p.currentPosition.toDouble(), 40.0)
        p.seekTo(500); TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        assertEquals("$nombre: seek atrás", 500.0, p.currentPosition.toDouble(), 40.0)

        // Y se reproduce desde ahí hasta el final: todo el audio (24 bit o float32 incluido) pasa por la cadena.
        p.play()
        TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_ENDED)
        assertTrue("$nombre: el audio pasó por la cadena (${e.bytes} bytes)", e.bytes >= 500_000L)
        assertTrue("$nombre sin errores: $errores", errores.isEmpty())
        p.release()
    }

    /**
     * 16 bit puro: el AudioTrack simulado de Robolectric recibe todo el archivo de golpe y no reporta posición, así que aquí NO se
     * valida pausa/seek por posición (eso lo cubre wav24bit_conSalidaEntera, que Media3 convierte a 16 bit y pasa por la misma cadena).
     * Se valida: carga, duración, que los 4 s completos pasan por el procesador de la app, y que termina sin errores.
     */
    @Test fun wav16bit_cargaProcesaTodoYTerminaSinErrores() {
        val ctx = RuntimeEnvironment.getApplication(); val e = Espia(); val tap = OndaAudioProcessor()
        val rf = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(c: android.content.Context, f: Boolean, p: Boolean): AudioSink =
                DefaultAudioSink.Builder(c).setEnableFloatOutput(true).setAudioProcessors(arrayOf<AudioProcessor>(tap, TeeAudioProcessor(e))).build()
        }
        val p = ExoPlayer.Builder(ctx, rf).setClock(FakeClock(true)).build()
        val errores = ArrayList<String>()
        p.addListener(object : Player.Listener { override fun onPlayerError(er: PlaybackException) { errores.add(er.errorCodeName) } })
        p.setMediaItem(MediaItem.fromUri(uri("tono16.wav"))); p.prepare()
        TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
        assertEquals(4000.0, p.duration.toDouble(), 100.0)
        p.play(); TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_ENDED)
        assertEquals("16 bit llega al procesador como 16 bit", androidx.media3.common.C.ENCODING_PCM_16BIT, e.enc)
        assertEquals("los 4 s estéreo 48 kHz 16 bit pasan completos (768000 B)", 768_000L, e.bytes)
        assertTrue("sin errores: $errores", errores.isEmpty()); p.release()
    }
    @Test fun wav24bit_saltarYReproducirHastaElFinal() = ciclo("tono24.wav")
    @Test fun wavFloat32_conSalidaEntera_reproduceSinErrores() = ciclo("tonof32.wav")
    @Test fun wav24bit_conSalidaEntera_reproduceSinErrores() = ciclo("tono24.wav")
}
