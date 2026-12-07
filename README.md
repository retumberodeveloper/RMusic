# RMusic 1.32.57

Versión actual: 1.32.57. Incluye una ruta PCM de alta resolución para fuentes enteras de 24/32 bits, con expansión interna a Float32 para los DSP, y solicita salida float de Media3 cuando la ruta Android lo permite. El objetivo de compatibilidad de origen es hasta 10.000 kbps; RMusic no impone un límite artificial al bitrate. La salida real sigue dependiendo del decodificador, Android y el DAC conectado.

La calidad de audio se selecciona automáticamente: Bit-perfect solo cuando Android 14+ y un DAC USB anuncian y confirman el formato PCM exacto; en caso contrario, Hi-Res sigue por la ruta PCM de RMusic. AAC/MP3/Opus usan decodificación estándar de buena calidad, sin fingir que son lossless ni forzar sobremuestreo. Consulta `CHANGELOG_1.32.56.md` y `BIT_PERFECT_AUTO_1.32.56.md` para sus condiciones y límites.

Se mantienen la biblioteca local, Media3, MatchMix, EQ/Bass Boost PCM, Apple Motion Artwork, los diseños RMusic 1/RMusic 2 y los controles existentes.
