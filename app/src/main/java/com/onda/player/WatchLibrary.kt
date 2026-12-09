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

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Geometría pura de la vista Reloj (sin Compose), para poder probarla con números.
 * Rejilla hexagonal: la fila r se desplaza media celda en las impares. Índice i -> columna i % cols, fila i / cols.
 */
object WatchGeometry {
    /** Centro (px) de la burbuja [i] en el lienzo, con [cols] columnas y celdas de [cell] px. */
    fun center(i: Int, cols: Int, cell: Float): Offset {
        val r = i / cols; val c = i % cols
        val x = (c + if (r % 2 == 1) 0.5f else 0f) * cell + cell / 2f
        val y = r * cell * 0.866f + cell / 2f
        return Offset(x, y)
    }

    /**
     * Escala de una burbuja según su distancia al centro de la vista: [max] en el centro, [min] en el borde ([radius] px).
     * Valores (min 0,55 / max 1,5 / exponente 2 / celda 112 dp / base 62 dp) elegidos por barrido numérico en todas las
     * direcciones de la rejilla hexagonal: el hueco mínimo entre vecinas es +35 dp, nunca se solapan.
     */
    fun scale(dist: Float, radius: Float, min: Float = 0.55f, max: Float = 1.5f): Float {
        val k = (dist / radius).coerceIn(0f, 1f)
        val s = (1f - k) * (1f - k)
        return min + (max - min) * s
    }

    /**
     * Desplazamiento continuo del lienzo. Se aplica todo el delta del dedo;
     * no se convierte el gesto en un salto de una sola burbuja ni se recentra
     * al soltar. Los únicos límites son los extremos reales del contenido.
     */
    fun dragOffset(current: Float, fingerDelta: Float, lowerBound: Float, upperBound: Float): Float =
        (current - fingerDelta).coerceIn(lowerBound, upperBound)

    /** Intervalo de filas visibles (con margen) para componer solo lo necesario. */
    fun rows(scrollY: Float, viewH: Float, cell: Float, total: Int, cols: Int): IntRange {
        val rowH = cell * 0.866f
        val first = floor((scrollY - cell) / rowH).toInt().coerceAtLeast(0)
        val last = floor((scrollY + viewH + cell) / rowH).toInt()
        val maxRow = (total - 1).coerceAtLeast(0) / cols
        return first..last.coerceAtMost(maxRow)
    }

    /** Índice de la burbuja más cercana al punto [p] del lienzo, o -1 si no hay canciones. */
    fun nearest(p: Offset, cols: Int, cell: Float, total: Int): Int {
        if (total <= 0) return -1
        val rowH = cell * 0.866f
        val r0 = (p.y / rowH).roundToInt()
        var best = -1; var bd = Float.MAX_VALUE
        for (r in (r0 - 1)..(r0 + 1)) {
            if (r < 0) continue
            val shift = if (r % 2 == 1) 0.5f else 0f
            val c0 = ((p.x / cell) - shift).roundToInt()
            for (c in (c0 - 1)..(c0 + 1)) {
                if (c < 0 || c >= cols) continue
                val i = r * cols + c
                if (i >= total) continue
                val d = hypot(center(i, cols, cell).x - p.x, center(i, cols, cell).y - p.y)
                if (d < bd) { bd = d; best = i }
            }
        }
        return best
    }
}

/** Un grupo del Reloj: la canción que da la portada, todas las del álbum y la posición de la primera en la lista original. */
class WatchGroup(val cover: Track, val tracks: List<Track>, val firstIndex: Int)

object WatchGrouping {
    /** Una burbuja por álbum (mismo albumId, o mismo nombre de álbum si no hay id). Sin álbum: cada canción va suelta. Conserva el orden. */
    fun group(list: List<Track>): List<WatchGroup> {
        val order = LinkedHashMap<String, MutableList<Int>>()
        list.forEachIndexed { i, t ->
            val key = when {
                t.albumId > 0L -> "id:${t.albumId}"
                t.album.isNotBlank() -> "n:${t.album.trim().lowercase()}"
                else -> "s:${t.id}"
            }
            order.getOrPut(key) { ArrayList() }.add(i)
        }
        return order.values.map { idx -> WatchGroup(list[idx[0]], idx.map { list[it] }, idx[0]) }
    }
}

/** Biblioteca en modo Reloj: burbujas de portadas que se arrastran en cualquier dirección; la central se agranda y muestra su nombre. */
@Composable
fun WatchLibrary(vm: PlayerVM, list: List<Track>) {
    if (list.isEmpty()) { Hint(if (vm.loaded) "No hay canciones en tu teléfono." else "Leyendo tu música…"); return }
    // Una burbuja por álbum: antes salía una por canción y la misma portada se repetía decenas de veces.
    val grupos = remember(list) { WatchGrouping.group(list) }
    val actualId = vm.currentId
    WatchLibraryContent(
        grupos.map { it.cover }, actualId,
        onPlay = { i -> val g = grupos[i]; vm.play(list, g.firstIndex) },
        counts = grupos.map { it.tracks.size },
    )
}

/** Contenido real del modo Reloj, sin depender del PlayerVM (así se puede probar con Compose real). */
@Composable
fun WatchLibraryContent(list: List<Track>, currentId: Long?, onPlay: (Int) -> Unit, onCenter: (Int) -> Unit = {}, counts: List<Int>? = null) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val cols = 5
    val cell = with(density) { 112.dp.toPx() }
    val total = list.size
    val contentW = cols * cell + cell / 2f
    val contentH = ((total - 1) / cols + 1) * cell * 0.866f + cell

    var viewW by remember { mutableStateOf(0f) }
    var viewH by remember { mutableStateOf(0f) }
    // Posición del lienzo (esquina superior izquierda visible). Animatable para tener inercia.
    val px = remember { Animatable(0f) }
    val py = remember { Animatable(0f) }
    // Margen: la primera y la última burbuja también pueden quedar en el centro (como en el reloj).
    fun minX() = -viewW / 2f
    fun maxX() = (contentW - viewW / 2f).coerceAtLeast(minX())
    fun minY() = -viewH / 2f
    fun maxY() = (contentH - viewH / 2f).coerceAtLeast(minY())
    val scrolling = remember { mutableStateOf(false) }
    var lastCenter by remember { mutableStateOf(-1) }

    // Al entrar, se centra la canción que suena (o la primera).
    LaunchedEffect(viewW, viewH, total) {
        if (viewW <= 0f || viewH <= 0f) return@LaunchedEffect
        val idx = list.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        val c = WatchGeometry.center(idx, cols, cell)
        px.snapTo((c.x - viewW / 2f).coerceIn(minX(), maxX()))
        py.snapTo((c.y - viewH / 2f).coerceIn(minY(), maxY()))
    }

    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
    BoxWithConstraints(
        Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("lienzo_reloj")
            .onSizeChanged { viewW = it.width.toFloat(); viewH = it.height.toFloat() }
            .pointerInput(total, viewW, viewH) {
                val lo = Offset(minX(), minY())
                val hi = Offset(maxX(), maxY())
                // Los límites coinciden con el principio y el final reales de la biblioteca.
                // No hay holgura que provoque un rebote hacia una posición anterior.
                px.updateBounds(lowerBound = lo.x, upperBound = hi.x)
                py.updateBounds(lowerBound = lo.y, upperBound = hi.y)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Animatable.stop/snapTo son suspendidas: ejecutarlas desde el scope
                    // de Compose evita suspender directamente el AwaitPointerEventScope.
                    // Ambas operaciones suspendidas se ejecutan fuera de AwaitPointerEventScope.
                    // Se paran en paralelo para que el eje lento no retrase el inicio del gesto.
                    val stopXJob = scope.launch { px.stop() }
                    val stopYJob = scope.launch { py.stop() }
                    val stopJob = scope.launch {
                        stopXJob.join()
                        stopYJob.join()
                    }
                    var targetX = px.value
                    var targetY = py.value
                    var updateJob: Job? = null
                    val vt = VelocityTracker()
                    vt.addPosition(down.uptimeMillis, down.position)
                    scrolling.value = true
                    drag(down.id) { ch ->
                        val d = ch.positionChange()
                        if (d != Offset.Zero) {
                            vt.addPosition(ch.uptimeMillis, ch.position)
                            // Acumular el delta en el gesto y aplicar solo el objetivo más reciente.
                            targetX = WatchGeometry.dragOffset(targetX, d.x, lo.x, hi.x)
                            targetY = WatchGeometry.dragOffset(targetY, d.y, lo.y, hi.y)
                            val x = targetX
                            val y = targetY
                            updateJob?.cancel()
                            updateJob = scope.launch {
                                stopJob.join()
                                // snapTo también es suspendida: nunca se invoca en el scope del gesto.
                                px.snapTo(x)
                                py.snapTo(y)
                            }
                            ch.consume()
                        }
                    }
                    // La inercia espera a que se aplique el último punto del dedo.
                    val velocity = vt.calculateVelocity()
                    val decay = exponentialDecay<Float>(frictionMultiplier = 2.0f)
                    val vx = (-velocity.x).coerceIn(-6000f, 6000f)
                    val vy = (-velocity.y).coerceIn(-6000f, 6000f)
                    scope.launch {
                        stopJob.join()
                        updateJob?.join()
                        if (kotlin.math.abs(vx) > 30f) px.animateDecay(vx, decay)
                    }
                    scope.launch {
                        stopJob.join()
                        updateJob?.join()
                        if (kotlin.math.abs(vy) > 30f) py.animateDecay(vy, decay)
                    }
                    scrolling.value = false
                }
            }
    ) {
        val scrollingState = remember { derivedStateOf { scrolling.value || px.isRunning || py.isRunning } }
        androidx.compose.runtime.CompositionLocalProvider(LocalScrolling provides scrollingState) {
            val sx = px.value; val sy = py.value
            val radius = (hypot(viewW, viewH) / 2f) * 0.92f
            val cx = sx + viewW / 2f; val cy = sy + viewH / 2f
            val rowsVisible = WatchGeometry.rows(sy, viewH, cell, total, cols)
            val centerIdx = WatchGeometry.nearest(Offset(cx, cy), cols, cell, total)
            // Solo se informa cuando el lienzo ya tiene tamaño (en el primer fotograma mediría 0 x 0 y daría un centro falso).
            LaunchedEffect(centerIdx, viewW > 0f) { if (viewW > 0f && centerIdx >= 0) { lastCenter = centerIdx; onCenter(centerIdx) } }

            // Se calculan las visibles y se dibujan de la más lejana a la más cercana: la central queda encima de sus vecinas.
            val visibles = ArrayList<Pair<Int, Float>>()
            for (r in rowsVisible) for (c in 0 until cols) {
                val i = r * cols + c
                if (i >= total) break
                val ctr = WatchGeometry.center(i, cols, cell)
                val dist = hypot(ctr.x - cx, ctr.y - cy)
                if (dist <= radius * 1.25f) visibles.add(i to dist)
            }
            visibles.sortByDescending { it.second }
            for ((i, dist) in visibles) {
                val ctr = WatchGeometry.center(i, cols, cell)
                val s = WatchGeometry.scale(dist, radius)
                val base = with(density) { 62.dp.toPx() }
                val t = list[i]
                val x = ctr.x - sx - base / 2f; val y = ctr.y - sy - base / 2f
                val esCentral = i == centerIdx
                Box(
                    Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                        .size(with(density) { base.toDp() })
                        .graphicsLayer { scaleX = s; scaleY = s; alpha = if (esCentral) 1f else (0.55f + 0.45f * (s / 1.5f)).coerceIn(0f, 1f) }
                        .then(if (esCentral) Modifier.shadow(16.dp, RoundedCornerShape(26.dp), ambientColor = Accent, spotColor = Accent) else Modifier)
                        .testTag("burbuja_$i")
                        .softClick(RoundedCornerShape(26.dp), scale = 0.94f) { onPlay(i) }
                ) {
                    // La central se ve más grande: usa la portada grande (la del reproductor) para que no salga borrosa ni vacía.
                    Cover(t, Modifier.fillMaxSize(), RoundedCornerShape(26.dp), large = esCentral)
                }
            }
        }
    }

    // Panel del nombre: fuera del lienzo y con fondo propio, así nunca queda tapado por las portadas.
    val actual = if (lastCenter in list.indices) list[lastCenter] else null
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().background(CardBg).padding(horizontal = 16.dp, vertical = 12.dp).testTag("nombre_central"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (actual != null) {
            // key por canción: sin esto, Compose reutiliza la portada de la canción anterior hasta que carga la nueva.
            androidx.compose.runtime.key(actual.id) { Cover(actual, Modifier.size(52.dp), RoundedCornerShape(18.dp)) }
            androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            val n = counts?.getOrNull(lastCenter) ?: 1
            if (n > 1 && actual != null) {
                Text(actual.albumName, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${actual.artist} · $n canciones", fontSize = 14.sp, color = Tx2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(actual?.title ?: "", fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(actual?.artist ?: "", fontSize = 14.sp, color = Tx2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    }
}
