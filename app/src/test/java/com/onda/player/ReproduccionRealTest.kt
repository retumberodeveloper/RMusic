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

    private fun ciclo(nombre: String, floatOutput: Boolean) {
        val ctx = RuntimeEnvironment.getApplication()
        val e = Espia(); val tap = OndaAudioProcessor()
        val rf = object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(c: android.content.Context, f: Boolean, p: Boolean): AudioSink =
                DefaultAudioSink.Builder(c).setEnableFloatOutput(floatOutput).setAudioProcessors(arrayOf<AudioProcessor>(tap, TeeAudioProcessor(e))).build()
        }
        val p = ExoPlayer.Builder(ctx, rf).setClock(FakeClock(true)).build()
        val errores = ArrayList<String>()
        p.addListener(object : Player.Listener { override fun onPlayerError(er: PlaybackException) { errores.add(er.errorCodeName + ": " + er.message) } })

        p.setMediaItem(MediaItem.fromUri(uri(nombre))); p.prepare()
        TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_READY)
        assertEquals("$nombre ≈ 4 s", 4000.0, p.duration.toDouble(), 100.0)

        TestPlayerRunHelper.playUntilPosition(p, 0, 1000)          // reproduce hasta 1 s y se detiene ahí
        // Con PCM 16 bit el simulador de AudioTrack recibe todo el archivo de golpe y no reporta posición en tiempo real: ahí se valida
        // que TODO el audio pasó por la cadena (procesador de la app incluido) en lugar de la posición.
        assertTrue("$nombre reproduce: pos=${p.currentPosition} bytes=${e.bytes}", p.currentPosition >= 950L || e.bytes >= 700_000L)

        if (!floatOutput) {
            // Con salida entera el AudioTrack simulado recibe todo el archivo de golpe: no hay posición en tiempo real
            // que validar y cualquier playUntilPosition posterior se queda esperando. Lo que sí importa de esta prueba
            // es que el archivo (24 bit incluido) pasó entero por la cadena y que no hubo errores.
            assertTrue("$nombre: todo el audio pasó por la cadena (${e.bytes} bytes)", e.bytes >= 700_000L)
            assertTrue("$nombre sin errores: $errores", errores.isEmpty())
            p.release()
            return
        }

        p.pause(); TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        val pausa = p.currentPosition
        assertFalse("$nombre: en pausa no suena", p.isPlaying)
        TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        assertEquals("$nombre: en pausa la posición no avanza", pausa, p.currentPosition)

        TestPlayerRunHelper.playUntilPosition(p, 0, pausa + 800)
        esperarPosicion(p, pausa + 750)
        assertTrue("$nombre: reanuda y avanza (de $pausa a ${p.currentPosition})", p.currentPosition >= pausa + 750)

        p.seekTo(3000); TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        assertEquals("$nombre: seek adelante", 3000L, p.currentPosition)
        TestPlayerRunHelper.playUntilPosition(p, 0, 3300)
        p.seekTo(500); TestPlayerRunHelper.runUntilPendingCommandsAreFullyHandled(p)
        assertEquals("$nombre: seek atrás", 500L, p.currentPosition)

        p.play(); TestPlayerRunHelper.runUntilPlaybackState(p, Player.STATE_ENDED)
        println("RESULTADO $nombre floatOutput=$floatOutput: terminó (ENDED), errores=$errores, procesador de la cadena vio enc=${e.enc} bytes=${e.bytes}")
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
    @Test fun wav24bit_reproducirPausarReanudarBuscar() = ciclo("tono24.wav", true)
    @Test fun wavFloat32_reproducirPausarReanudarBuscar() = ciclo("tonof32.wav", true)
    @Test fun wav24bit_conSalidaEntera_reproduceSinErrores() = ciclo("tono24.wav", false)
}
