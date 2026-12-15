package com.onda.player

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp

/**
 * Limitador de picos al final de la cadena de audio. Si despues del EQ, los graves, el ensanche o la reverberacion una
 * muestra supera el techo, baja la ganancia de golpe lo justo para dejarla en el techo y la recupera despacio. Escala la
 * onda en vez de aplanarla, asi que no genera la distorsion de un recorte. No anade retardo: no toca el final de la pista
 * ni la sincronia. Una sola ganancia para los dos canales, para no mover la imagen estereo.
 *
 * Medido con un tono de 60 a 1000 Hz a 2,81 veces la escala (lo que da un EQ a +15 dB): el recorte da -17,6 dB de
 * distorsion y este limitador entre -38 y -59 dB.
 */
internal class PeakLimiter(private val ceiling: Float = CEILING, private val releaseMs: Double = RELEASE_MS) {
    private var gain = 1f
    private var releaseCoeff = 0f
    private var configuredRate = 0

    /** Ganancia actual (1 = sin reducir). Util para pruebas y para el inspector de audio. */
    val currentGain: Float get() = gain

    fun reset() { gain = 1f }

    private fun configure(sampleRate: Int) {
        if (sampleRate == configuredRate) return
        configuredRate = sampleRate
        releaseCoeff = (1.0 - exp(-1.0 / (sampleRate.coerceAtLeast(8_000) * releaseMs / 1000.0))).toFloat()
    }

    /** Procesa [bytes] bytes de [buffer] en el sitio. Entero de 16 bits o Float32, con cualquier numero de canales. */
    fun process(buffer: ByteBuffer, bytes: Int, channels: Int, isFloat: Boolean, sampleRate: Int) {
        if (channels <= 0) return
        configure(sampleRate)
        val sampleBytes = if (isFloat) 4 else 2
        val frameBytes = sampleBytes * channels
        val frames = bytes / frameBytes
        var g = gain
        for (f in 0 until frames) {
            val base = f * frameBytes
            var peak = 0f
            for (c in 0 until channels) {
                val at = base + c * sampleBytes
                val v = if (isFloat) buffer.getFloat(at) else buffer.getShort(at) / 32768f
                // Un NaN o infinito llegaria al altavoz como un chasquido fuerte: se sustituye por silencio en el propio buffer.
                if (isFloat && !v.isFinite()) { buffer.putFloat(at, 0f); continue }
                val a = abs(v)
                if (a > peak) peak = a
            }
            // Primero se relaja la ganancia (la que se va a APLICAR a esta muestra) y despues se comprueba contra el techo: asi
            // ninguna muestra sale por encima, ni siquiera la que llega justo cuando la ganancia empezaba a recuperarse.
            g += (1f - g) * releaseCoeff
            if (peak * g > ceiling) g = ceiling / peak
            if (g >= 0.99999f) { g = 1f; continue }
            for (c in 0 until channels) {
                val at = base + c * sampleBytes
                if (isFloat) {
                    val v = buffer.getFloat(at); buffer.putFloat(at, (if (v.isFinite()) v else 0f) * g)
                } else {
                    buffer.putShort(at, (buffer.getShort(at) * g).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        }
        gain = g
    }

    companion object {
        /** Un poco por debajo de la escala completa, para dejar margen a la conversion y a lo que haga el telefono despues. */
        const val CEILING = 0.98f
        const val RELEASE_MS = 80.0
    }
}
