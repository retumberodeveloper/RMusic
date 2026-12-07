package com.onda.player

/** Reglas puras para cambiar del deck auxiliar al principal sin escuchar dos copias del mismo tema. */
internal object CrossfadeHandoffPolicy {
    /** Diferencia máxima tolerada entre decoders antes de cambiar el deck audible. */
    const val MAX_POSITION_DRIFT_MS = 45L
    const val MAX_RESYNC_ATTEMPTS = 2
    const val MIN_RESYNC_INTERVAL_MS = 180L
    const val FINAL_SYNC_TIMEOUT_MS = 2_500L
    const val FINAL_SYNC_SETTLE_MS = 140L

    /** Una seek correctiva solo cuando hace falta y nunca en un bucle ilimitado. */
    fun shouldResync(positionDriftMs: Long, attempts: Int, elapsedSinceLastMs: Long): Boolean =
        kotlin.math.abs(positionDriftMs) > MAX_POSITION_DRIFT_MS &&
            attempts < MAX_RESYNC_ATTEMPTS && elapsedSinceLastMs >= MIN_RESYNC_INTERVAL_MS

    fun shouldRequestFinalSnap(elapsedSinceStartMs: Long): Boolean =
        elapsedSinceStartMs >= FINAL_SYNC_TIMEOUT_MS

    fun isFinalSnapSettled(elapsedSinceSnapMs: Long): Boolean =
        elapsedSinceSnapMs >= FINAL_SYNC_SETTLE_MS

    fun canSwitchToPrimary(
        primaryIsPlaying: Boolean,
        helperIsPlaying: Boolean,
        positionDriftMs: Long,
        toleranceMs: Long = MAX_POSITION_DRIFT_MS,
    ): Boolean {
        if (!primaryIsPlaying) return false
        if (!helperIsPlaying) return true
        return kotlin.math.abs(positionDriftMs) <= toleranceMs.coerceAtLeast(0L)
    }
}
