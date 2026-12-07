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
