package com.onda.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Curva de potencia constante para los cambios manuales entre los dos decks. */
internal data class CrossfadeGains(val outgoing: Float, val incoming: Float)

internal object ManualCrossfadeCurve {
    fun at(progress: Float): CrossfadeGains {
        val p = progress.coerceIn(0f, 1f) * (PI.toFloat() / 2f)
        return CrossfadeGains(
            outgoing = cos(p).coerceIn(0f, 1f),
            incoming = sin(p).coerceIn(0f, 1f),
        )
    }
}
