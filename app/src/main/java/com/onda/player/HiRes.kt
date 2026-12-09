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

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.animation.core.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile

val HiResGold = Color(0xFFFFC72C)

/** Calidad técnica de un archivo de audio. */
data class Quality(val lossless: Boolean, val bits: Int, val sampleRate: Int, val hiRes: Boolean)

/**
 * Detección de Hi-Res: sin pérdida (FLAC, ALAC, WAV, AIFF...) y con más de 16 bits
 * o más de 48 kHz (p. ej. 24 bit / 96 kHz). Un MP3/AAC o un FLAC de calidad CD no lo son.
 * Se lee una sola vez por canción y se guarda en caché; las lecturas van de a pocas a la vez.
 */
object HiRes {
    /** Bitrate de origen objetivo para archivos Hi-Res: 10 Mbps. No es un límite de rechazo. */
    const val TARGET_MAX_SOURCE_BITRATE_KBPS = 10_000
    const val TARGET_MAX_SOURCE_BITRATE_BPS = TARGET_MAX_SOURCE_BITRATE_KBPS * 1_000

    // Todo el índice en memoria (un Quality por canción pesa muy poco): consultar es instantáneo, sin tocar disco.
    private val mem = java.util.concurrent.ConcurrentHashMap<Long, Quality>()
    private val NONE = Quality(false, 0, 0, false)
    /** Cambia cada vez que se mide algo nuevo: las filas lo observan para mostrar la etiqueta en cuanto está lista. */
    var version by androidx.compose.runtime.mutableIntStateOf(0); private set
    private var job: kotlinx.coroutines.Job? = null

    fun peek(id: Long): Quality? = mem[id]

    /** Carga el índice guardado (rápido, una sola consulta) y devuelve cuántas canciones ya estaban medidas. */
    suspend fun loadIndex(dao: OndaDao, tracks: List<Track>) {
        val saved = dao.qualities().associateBy { it.trackId }
        for (t in tracks) {
            val q = saved[t.id] ?: continue
            if (q.size == t.size) mem[t.id] = Quality(q.lossless, q.bits, q.sampleRate, q.hiRes)   // mismo archivo: dato válido
        }
        version++
    }

    /**
     * Mide en segundo plano SOLO lo que falta, de a una canción y con prioridad baja, guardando por lotes.
     * Primero lo que no puede ser Hi-Res se descarta por extensión (MP3, AAC...) sin abrir el archivo.
     */
    fun measureMissing(scope: kotlinx.coroutines.CoroutineScope, ctx: Context, dao: OndaDao, tracks: List<Track>) {
        job?.cancel()
        job = scope.launch(Perf.bg) {
            val batch = ArrayList<QualityEntity>()
            suspend fun flush() { if (batch.isNotEmpty()) { dao.putQualities(batch.toList()); batch.clear(); version++ } }
            // Los posibles Hi-Res (sin pérdida) primero; el resto se descarta al instante por extensión.
            for (t in tracks) {
                if (mem.containsKey(t.id)) continue
                val ext = t.path.substringAfterLast('.', "").lowercase()
                if (ext in LOSSY) { mem[t.id] = NONE; batch.add(QualityEntity(t.id, t.size, false, 0, 0, false)) }
            }
            flush()
            // Lo que falta (solo posibles Hi-Res) se reparte entre varios hilos. Cada uno espera si la interfaz está ocupada.
            val todo = tracks.filter { !mem.containsKey(it.id) }
            val parts = Perf.hiResSlots
            val lock = Any()
            kotlinx.coroutines.coroutineScope {
                for (p in 0 until parts) launch(Perf.bg) {
                    var i = p
                    while (i < todo.size) {
                        if (!isActive) return@launch
                        Perf.yieldToUi()
                        val t = todo[i]; i += parts
                        if (mem.containsKey(t.id)) continue
                        val q = read(ctx, t, t.path.substringAfterLast('.', "").lowercase())
                        mem[t.id] = q
                        val full = synchronized(lock) {
                            batch.add(QualityEntity(t.id, t.size, q.lossless, q.bits, q.sampleRate, q.hiRes))
                            batch.size >= 25
                        }
                        if (full) { val chunk = synchronized(lock) { batch.toList().also { batch.clear() } }; dao.putQualities(chunk); version++ }
                        kotlinx.coroutines.yield()
                    }
                }
            }
            flush()
            dao.pruneQualities(tracks.map { it.id }.ifEmpty { listOf(-1L) })
        }
    }

    /** Medida inmediata de UNA canción (la que está sonando), sin esperar al relleno general. */
    suspend fun of(ctx: Context, t: Track): Quality {
        mem[t.id]?.let { return it }
        return withContext(Dispatchers.IO) { read(ctx, t, t.path.substringAfterLast('.', "").lowercase()).also { mem[t.id] = it; version++ } }
    }

    private val LOSSY = setOf("mp3", "aac", "opus", "wma", "amr", "mid", "midi", "3gp")

    private fun read(ctx: Context, t: Track, ext: String): Quality {
        // FLAC: STREAMINFO da la frecuencia y los bits exactos sin decodificar nada.
        if (ext == "flac" && t.path.isNotEmpty()) flacInfo(t.path)?.let { return it }
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, t.uri, null)
            if (ex.trackCount == 0) return NONE
            var audioFormat: MediaFormat? = null
            for (index in 0 until ex.trackCount) {
                val candidate = ex.getTrackFormat(index)
                if (candidate.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                    audioFormat = candidate
                    break
                }
            }
            val f = audioFormat ?: return NONE
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
            val lossless = mime.contains("flac") || mime.contains("alac") || mime.contains("raw") || mime.contains("wav") ||
                mime.contains("x-wav") || mime.contains("aiff") || mime.contains("ape") || mime.contains("wavpack") ||
                ext in setOf("wav", "aif", "aiff", "alac", "ape", "wv", "dsf", "dff")
            if (!lossless) return NONE
            // Bits: el códec los informa como codificación PCM (16 / 24 / 32 float). Si no, se estima por el bitrate.
            var bits = 16
            // ALAC (dentro de .m4a): el códec no informa la codificación PCM; la profundidad real va en el "magic cookie"
            // (csd-0): tras la cabecera de 24 bytes de ALACSpecificConfig, el byte 9 es bitDepth.
            if (mime.contains("alac") && f.containsKey("csd-0")) {
                alacBits(f.getByteBuffer("csd-0"))?.let { bits = it }
            } else if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                bits = when (f.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                    android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                    android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, 21 -> 24
                    android.media.AudioFormat.ENCODING_PCM_32BIT, android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                    else -> 16
                }
            } else if (f.containsKey(MediaFormat.KEY_BIT_RATE) && rate > 0) {
                val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1) else 2
                val perSample = f.getInteger(MediaFormat.KEY_BIT_RATE).toDouble() / (rate * ch)
                if (mime.contains("raw") || mime.contains("wav")) bits = (perSample.toInt() / 8 * 8).coerceIn(16, 32)
            }
            Quality(true, bits, rate, bits > 16 || rate > 48000)
        } catch (e: Exception) { NONE } finally { try { ex.release() } catch (e: Exception) { } }
    }

    /**
     * Profundidad de bits de un ALAC a partir de su "magic cookie". El cookie puede venir con o sin las cajas "frma/alac"
     * delante: se busca la caja "alac" y, después de su cabecera (12 bytes), ALACSpecificConfig tiene frameLength(4),
     * compatibleVersion(1), bitDepth(1)... Devuelve null si no se puede leer con seguridad.
     */
    private fun alacBits(buf: java.nio.ByteBuffer?): Int? {
        if (buf == null) return null
        val b = ByteArray(buf.remaining()).also { buf.duplicate().get(it) }
        // Posición de la config: tras una caja "alac" (si la hay) + 4 de versión/flags; si no, el cookie ya empieza en la config.
        var p = -1
        for (i in 0..b.size - 4) if (b[i] == 'a'.code.toByte() && b[i + 1] == 'l'.code.toByte() && b[i + 2] == 'a'.code.toByte() && b[i + 3] == 'c'.code.toByte()) p = i + 4 + 4
        if (p < 0) p = 0
        val bd = b.getOrNull(p + 4 + 1)?.toInt()?.and(0xFF) ?: return null     // frameLength(4) + compatibleVersion(1) -> bitDepth
        return if (bd in 8..32) bd else null
    }

    /** Lee el bloque STREAMINFO de un FLAC (20 bits de frecuencia y 5 de profundidad). */
    private fun flacInfo(path: String): Quality? = try {
        RandomAccessFile(path, "r").use { f ->
            val head = ByteArray(4); f.readFully(head)
            if (String(head) != "fLaC") return null
            val hdr = ByteArray(4); f.readFully(hdr)             // cabecera del primer bloque (STREAMINFO = tipo 0)
            if ((hdr[0].toInt() and 0x7F) != 0) return null
            val b = ByteArray(34); f.readFully(b)
            val rate = ((b[10].toInt() and 0xFF) shl 12) or ((b[11].toInt() and 0xFF) shl 4) or ((b[12].toInt() and 0xF0) shr 4)
            val bits = ((((b[12].toInt() and 0x01) shl 4) or ((b[13].toInt() and 0xF0) shr 4)) + 1)
            Quality(true, bits, rate, bits > 16 || rate > 48000)
        }
    } catch (e: Exception) { null }
}

/** Etiqueta dorada "Hi-Res" que va junto al título. */
@Composable
fun HiResTag(modifier: Modifier = Modifier) {
    Box(modifier.border(1.dp, HiResGold, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp, vertical = 0.5.dp)) {
        Text("Hi-Res", color = HiResGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * ¿Es Hi-Res esta canción? Lee el índice en memoria: nunca abre el archivo ni espera al scroll.
 * Se recompone solo cuando el relleno en segundo plano termina un lote nuevo.
 */
@Composable
fun rememberHiRes(t: Track?, scrolling: State<Boolean>? = null): Quality? {
    if (t == null) return null
    val v = HiRes.version          // se lee para suscribirse a los lotes nuevos
    return remember(t.id, v) { HiRes.peek(t.id) }
}

/** Para la canción que SUENA: si aún no está en el índice, se mide ya mismo para que el borde aparezca sin esperar. */
@Composable
fun rememberPlayingHiRes(t: Track?): Quality? {
    val ctx = LocalContext.current.applicationContext
    if (t == null) return null
    val v = HiRes.version
    val known = remember(t.id, v) { HiRes.peek(t.id) }
    val q by produceState<Quality?>(known, t.id, v) { if (value == null) value = HiRes.of(ctx, t) }
    return known ?: q
}

/**
 * Borde amarillo alrededor de la pantalla (no la cubre entera) mientras suena una canción Hi-Res.
 * Respira suavemente; con animaciones desactivadas queda fijo.
 */
@Composable
fun HiResFrame(active: Boolean) {
    if (!active) return
    // La opacidad se anima dentro de graphicsLayer: cambia solo en la fase de dibujo (GPU),
    // sin recomponer nada ni tocar la lista que hay debajo.
    val alphaState: State<Float> = if (AppSettings.motion) {
        val tr = rememberInfiniteTransition(label = "hires")
        tr.animateFloat(0.55f, 1f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "a")
    } else remember { mutableStateOf(0.9f) }
    val brush = remember { Brush.verticalGradient(listOf(HiResGold, Color(0xFFFFE27A), HiResGold)) }
    val shape = remember { RoundedCornerShape(32.dp) }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = alphaState.value }
            .border(3.dp, brush, shape)
    )
}
