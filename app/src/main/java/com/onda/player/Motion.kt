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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.launch

/**
 * Lenguaje de movimiento de la app (estilo Material 3 Expressive / Android 16-17):
 * todo se mueve con resortes, no con tiempos fijos. Así el gesto del dedo se "transfiere" a la animación
 * y los movimientos se pueden interrumpir sin saltos. Con las animaciones desactivadas, todo es instantáneo.
 */
object Motion {
    /** Multiplicador de rigidez según la velocidad elegida: suave 0.72, normal 1.0, ágil 1.38. */
    internal fun stiffnessScale(speed: Int): Float = when (speed) { 0 -> 0.72f; 2 -> 1.38f; else -> 1f }
    /** Multiplicador de duración (inverso de la velocidad): suave 1.35, normal 1.0, ágil 0.75. */
    internal fun durationScale(speed: Int): Float = when (speed) { 0 -> 1.35f; 2 -> 0.75f; else -> 1f }
    /** Amortiguación según el rebote elegido: sin rebote 1.0, normal = base, elástico = base - 0.2. Nunca por debajo de 0.25. */
    internal fun damping(base: Float, bounce: Int): Float = when (bounce) {
        0 -> Spring.DampingRatioNoBouncy
        2 -> (base - 0.20f).coerceAtLeast(0.25f)
        else -> base
    }
    private val k: Float get() = stiffnessScale(AppSettings.motionSpeed)
    private fun d(base: Float): Float = damping(base, AppSettings.motionBounce)

    /** Resorte con valores propios que respeta el perfil elegido (velocidad y rebote). Para animaciones sueltas de interfaz. */
    fun <T> tune(dampingRatio: Float, stiffness: Float): androidx.compose.animation.core.SpringSpec<T> =
        spring(dampingRatio = d(dampingRatio), stiffness = stiffness * k)

    /** Resorte espacial: mover/escalar elementos. Un poco de rebote, sensación viva. */
    fun <T> spatial(): androidx.compose.animation.core.SpringSpec<T> =
        spring(dampingRatio = d(0.82f), stiffness = 420f * k)
    /** Resorte espacial lento: pantallas completas y hojas. */
    fun <T> spatialSlow(): androidx.compose.animation.core.SpringSpec<T> =
        spring(dampingRatio = d(0.86f), stiffness = 300f * k)
    /** Duración del morph del reproductor en milisegundos, según la velocidad elegida (620 ms en Normal). */
    fun playerMorphMillis(): Int = (620 * durationScale(AppSettings.motionSpeed)).toInt()
    /** Morph compartido de entrada y salida: hoja y portada recorren exactamente el mismo arco en ambos sentidos. */
    fun <T> playerMorph(): androidx.compose.animation.core.TweenSpec<T> =
        tween(durationMillis = playerMorphMillis(), easing = FastOutSlowInEasing)
    /** Resorte de efectos: opacidad y color. Sin rebote (la opacidad no "rebota"). */
    fun <T> effects(): androidx.compose.animation.core.SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 900f * k)
    /** Pulsación: respuesta inmediata y vuelta con rebote suave. */
    fun <T> press(): androidx.compose.animation.core.SpringSpec<T> =
        spring(dampingRatio = d(0.55f), stiffness = 650f * k)

    val on: Boolean get() = AppSettings.motion
}

/**
 * Efecto de pulsación: el elemento se encoge mientras lo tocas y vuelve con rebote al soltar (resorte, interrumpible).
 * La escala vive en un Animatable que solo se lee al dibujar: no recompone nada. No consume el toque
 * (no interfiere con click, long click ni con el scroll de la lista).
 */
fun Modifier.pressScale(minScale: Float = 0.965f): Modifier = composed {
    if (!Motion.on) return@composed this
    val s = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                // Pass.Initial: observamos el toque sin consumirlo.
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                scope.launch { s.animateTo(minScale, Motion.tune(0.9f, 900f)) }
                waitForUpOrCancellation(PointerEventPass.Initial)
                scope.launch { s.animateTo(1f, Motion.press()) }
            }
        }
        .graphicsLayer { scaleX = s.value; scaleY = s.value }
}

/**
 * "Pop": cuando [key] cambia (p. ej. un favorito que se activa) el elemento se encoge y vuelve con un rebote marcado.
 * La primera composición no anima. Solo toca la capa gráfica: no recompone.
 */
fun Modifier.pop(key: Any?, from: Float = 0.55f): Modifier = composed {
    if (!Motion.on) return@composed this
    val s = remember { Animatable(1f) }
    val first = remember { BooleanArray(1) { true } }
    LaunchedEffect(key) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        s.snapTo(from)
        s.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 520f))
    }
    this.graphicsLayer { scaleX = s.value; scaleY = s.value }
}

/**
 * Toque "suave" (estilo Android 16/17 / Material 3 Expressive): sin el cuadro rectangular del ripple.
 * Al pulsar el elemento se encoge con un resorte espacial (usa el perfil de movimiento elegido) y se ilumina una pastilla
 * que sigue la forma del elemento; al soltar vuelve con rebote suave y la pastilla se desvanece con un resorte de efectos
 * (sin rebote: la opacidad no rebota). Opcionalmente da un toque háptico al pulsar. No consume el toque de otros gestos.
 */
fun Modifier.softClick(
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
    enabled: Boolean = true,
    highlight: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f),
    scale: Float = 0.97f,
    haptic: Boolean = false,
    onClick: () -> Unit
): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(pressed) {
        if (pressed && haptic && enabled && Motion.on) feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
    }
    val a by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 1f else 0f, if (Motion.on) Motion.effects() else androidx.compose.animation.core.snap(), label = "toqueSuave"
    )
    this
        .pressScale(scale)
        .clip(shape)
        .drawWithContent { drawContent(); if (a > 0.01f) drawRect(highlight.copy(alpha = highlight.alpha * a)) }   // la pastilla va ENCIMA del fondo del elemento
        .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
}

/**
 * Toque para elementos que NO se recortan (por ejemplo, con sombra o contenido que sobresale): solo encoge con resorte, sin pastilla.
 * Mismo perfil de movimiento y misma respuesta que [softClick].
 */
fun Modifier.pressClick(
    enabled: Boolean = true,
    scale: Float = 0.94f,
    haptic: Boolean = false,
    onClick: () -> Unit
): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(pressed) {
        if (pressed && haptic && enabled && Motion.on) feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
    }
    this.pressScale(scale).clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
}

/**
 * Empujón: cada vez que [trigger] cambia, el elemento sale disparado [dx] hacia un lado y vuelve con un rebote marcado
 * (siguiente / anterior). La primera composición no anima. Solo toca la capa gráfica.
 */
fun Modifier.nudge(trigger: Int, dx: androidx.compose.ui.unit.Dp): Modifier = composed {
    if (!Motion.on) return@composed this
    val x = remember { Animatable(0f) }
    val first = remember { BooleanArray(1) { true } }
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { dx.toPx() }
    LaunchedEffect(trigger) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        x.animateTo(px, androidx.compose.animation.core.tween(70, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        x.animateTo(0f, spring(dampingRatio = 0.38f, stiffness = 420f))
    }
    this.graphicsLayer { translationX = x.value }
}

/**
 * Onda de pulsación: cada vez que [trigger] cambia sale un anillo suave desde el centro que crece y se desvanece
 * (se ve al pausar, reproducir, cambiar de canción...). Se dibuja detrás del elemento.
 */
fun Modifier.pulse(trigger: Int, color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.White): Modifier = composed {
    if (!Motion.on) return@composed this
    val p = remember { Animatable(1f) }
    val first = remember { BooleanArray(1) { true } }
    LaunchedEffect(trigger) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        p.snapTo(0f)
        p.animateTo(1f, androidx.compose.animation.core.tween(520, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    this.drawBehind {
        val v = p.value
        if (v < 1f) drawCircle(color.copy(alpha = 0.34f * (1f - v)), size.minDimension / 2f * (0.75f + 0.75f * v))
    }
}

/** Entrada escalonada: el elemento aparece subiendo y con fundido, con un pequeño retraso según su posición. */
fun Modifier.enterStagger(index: Int, key: Any? = Unit): Modifier = composed {
    if (!Motion.on) return@composed this
    val p = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        // Entrada breve y discreta: menos tareas simultáneas y sin salto vertical grande.
        kotlinx.coroutines.delay((index.coerceAtMost(5) * 14).toLong())
        p.animateTo(1f, spring(dampingRatio = 0.94f, stiffness = 560f))
    }
    this.graphicsLayer {
        alpha = p.value.coerceIn(0f, 1f)
        translationY = (1f - p.value) * 14f
    }
}

/** Solo las primeras seis filas animan su entrada; el resto aparece inmediatamente para mantener fluido el scroll. */
fun Modifier.rowEnter(index: Int, key: Any? = Unit): Modifier = if (index < 6) enterStagger(index, key) else this

/** Resorte para desplazamientos de pantalla (IntOffset). */
fun slideSpec(): androidx.compose.animation.core.SpringSpec<IntOffset> =
    spring(dampingRatio = 0.9f, stiffness = 380f, visibilityThreshold = IntOffset(1, 1))

fun sizeSpec(): androidx.compose.animation.core.SpringSpec<IntSize> =
    spring(dampingRatio = 0.85f, stiffness = 420f, visibilityThreshold = IntSize(1, 1))

/**
 * Salida rápida: la pantalla que se va se retira en pocos fotogramas (sin resorte ni escala) para que no siga
 * ocupando CPU/GPU mientras entra la nueva. Esto evita que el toque "tarde" cuando ambas son pantallas pesadas.
 */
fun quickExit(): androidx.compose.animation.ExitTransition =
    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90, easing = androidx.compose.animation.core.LinearEasing))


/** Resultado del cálculo del pliegue para un bloque: valores de la capa gráfica. */
class FoldResult(
    val rotationX: Float,
    /** Escala exclusivamente vertical: la fila nunca se estrecha horizontalmente ni forma un bloque cuadrado. */
    val scale: Float,
    val translationY: Float,
    val alpha: Float,
    val topOrigin: Boolean,
    val active: Boolean
)

/** Curva quintica de entrada/salida: velocidad y aceleración nulas en ambos extremos. */
private fun foldEase(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/**
 * Pliegue redondeado de biblioteca. Conserva la personalidad de la animación original,
 * pero reparte la deformación en una zona más amplia y con una curva ease-in-out quintica.
 * Así la fila empieza a doblarse antes, llega al máximo de forma gradual y recupera su forma
 * sin crear el bloque rectangular que aparecía cuando la transición era demasiado abrupta.
 * Los bloques grandes reciben una versión atenuada del mismo pliegue para no deformar secciones completas.
 */
fun foldMath(
    top: Float,
    bottom: Float,
    viewTop: Float,
    viewBottom: Float,
    zone: Float,
    suave: Boolean = false,
    puedeSubir: Boolean = true,
    puedeBajar: Boolean = true
): FoldResult {
    val safeZone = zone.coerceAtLeast(1f)
    val out = if (!puedeSubir) 0f else if (suave) {
        ((viewTop - top) / safeZone).coerceIn(0f, 1f)
    } else {
        ((viewTop + safeZone - top) / safeZone).coerceIn(0f, 1f)
    }
    val into = if (!puedeBajar) 0f else if (suave) {
        ((bottom - viewBottom) / safeZone).coerceIn(0f, 1f)
    } else {
        ((bottom - (viewBottom - safeZone)) / safeZone).coerceIn(0f, 1f)
    }

    return when {
        out > 0f -> {
            val e = foldEase(out)
            if (suave) {
                // Los bloques grandes también se doblan, pero con menos ángulo para no deformar secciones enteras.
                FoldResult(14f * e, 1f - 0.022f * e, -4f * e, 1f - 0.26f * e, false, true)
            } else {
                // Pliegue visible hacia atrás al salir por arriba. La deformación aumenta con easing quintico
                // y conserva el ancho completo; los bordes redondeados se aplican en la capa de dibujo.
                FoldResult(27f * e, 1f - 0.048f * e, -8f * e, 1f - 0.54f * e, false, true)
            }
        }
        into > 0f -> {
            val e = foldEase(into)
            if (suave) {
                // La entrada desde abajo es el movimiento inverso del pliegue de salida.
                FoldResult(-13f * e, 1f - 0.022f * e, 10f * e, 1f - 0.24f * e, true, true)
            } else {
                // La fila llega doblada desde abajo y se despliega conforme entra en la ventana.
                FoldResult(-25f * e, 1f - 0.044f * e, 20f * e, 1f - 0.52f * e, true, true)
            }
        }
        else -> FoldResult(0f, 1f, 0f, 1f, true, false)
    }
}

/**
 * Efecto de desplazamiento de la biblioteca: la fila que sale por ARRIBA se dobla hacia atrás y se desvanece,
 * y la que entra por ABAJO aparece subiendo con un fundido.
 *
 * Todo se calcula DENTRO de graphicsLayer (fase de dibujo): no recompone nada ni cambia el layout, así que no
 * añade tirones. Solo se mide la posición de la propia fila respecto a la ventana visible de la lista.
 */
fun Modifier.scrollFold(state: androidx.compose.foundation.lazy.LazyListState, index: Int): Modifier {
    if (!Motion.on) return this     // el pliegue de biblioteca funciona igual en ambos temas
    return this.graphicsLayer {
        val info = state.layoutInfo
        val vis = info.visibleItemsInfo
        if (vis.isEmpty()) return@graphicsLayer
        // Búsqueda directa: los items visibles son consecutivos, así que su posición se calcula con una resta.
        val item = vis.getOrNull(index - vis[0].index) ?: return@graphicsLayer
        if (item.index != index) return@graphicsLayer
        val h = item.size.toFloat().coerceAtLeast(1f)
        // La animación se distribuye en ~2,1 alturas de fila: empieza con tiempo suficiente y mantiene un pliegue visible.
        val grande = h > 130.dp.toPx()
        // La zona amplia hace que el pliegue empiece antes, pero el ángulo recuperado vuelve a ser claramente visible.
        val zone = if (grande) maxOf(h * 1.35f, 180.dp.toPx()) else h * 2.1f
        val r = foldMath(item.offset.toFloat(), item.offset + h, info.viewportStartOffset.toFloat(), info.viewportEndOffset.toFloat(), zone, suave = grande,
            puedeSubir = state.canScrollBackward, puedeBajar = state.canScrollForward)
        applyFold(r, roundedEdges = true)
    }
}

/**
 * Misma animación para bibliotecas mostradas como cuadrícula en ventanas anchas.
 * Cada tarjeta usa su posición vertical real, de modo que las dos columnas se pliegan
 * con el mismo ritmo y no en función del índice horizontal.
 */
fun Modifier.scrollFold(
    state: androidx.compose.foundation.lazy.grid.LazyGridState,
    index: Int
): Modifier {
    if (!Motion.on) return this
    return this.graphicsLayer {
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return@graphicsLayer
        val h = item.size.height.toFloat().coerceAtLeast(1f)
        val large = h > 130.dp.toPx()
        val zone = if (large) maxOf(h * 1.35f, 180.dp.toPx()) else h * 2.1f
        val r = foldMath(
            item.offset.y.toFloat(),
            item.offset.y + h,
            info.viewportStartOffset.toFloat(),
            info.viewportEndOffset.toFloat(),
            zone,
            suave = large,
            puedeSubir = state.canScrollBackward,
            puedeBajar = state.canScrollForward
        )
        applyFold(r, roundedEdges = true)
    }
}

/** Aplica un resultado de pliegue a la capa gráfica actual. */
private fun androidx.compose.ui.graphics.GraphicsLayerScope.applyFold(r: FoldResult, roundedEdges: Boolean = false) {
    // El redondeo pertenece a la MISMA capa que rota: así el rectángulo del layer no aparece como un cuadrado
    // por encima de la fila. No se elimina el pliegue; se recortan sus cuatro esquinas con el radio de la tarjeta.
    shape = if (roundedEdges) RoundedCornerShape(22.dp) else androidx.compose.ui.graphics.RectangleShape
    clip = roundedEdges
    // Restablecer primero todas las propiedades evita que una capa reutilizada conserve transformaciones.
    rotationX = 0f
    scaleX = 1f
    scaleY = 1f
    translationY = 0f
    alpha = 1f
    cameraDistance = 24f * density
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
    if (!r.active) return
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, if (r.topOrigin) 0f else 1f)
    rotationX = r.rotationX
    scaleY = r.scale
    translationY = r.translationY
    alpha = r.alpha
}

/**
 * Mismo efecto de pliegue para pantallas con scroll NORMAL (Column + verticalScroll, p. ej. Ajustes), que no tienen
 * LazyListState. La posición de cada bloque se mide una sola vez por cambio de layout (onGloballyPositioned guarda dos
 * enteros) y el pliegue se calcula en la fase de dibujo (graphicsLayer), igual que en la lista de canciones: no recompone.
 *
 * [view] es la ventana visible de la pantalla (arriba/abajo, en píxeles de la raíz): se rellena con [Modifier.foldViewport].
 */
class FoldViewport {
    var top = 0f; var bottom = 0f; var ready = false
    /** Estado de scroll de la pantalla (si lo hay): se lee en la fase de dibujo, así siempre está al día sin recomponer. */
    var scroll: androidx.compose.foundation.ScrollState? = null
    val puedeSubir: Boolean get() = scroll?.let { it.value > 0 } ?: true
    val puedeBajar: Boolean get() = scroll?.let { it.value < it.maxValue } ?: true
}

@androidx.compose.runtime.Composable
fun rememberFoldViewport(): FoldViewport = androidx.compose.runtime.remember { FoldViewport() }

/** Marca el contenedor que desplaza como la "ventana" contra la que se miden los bloques. */
fun Modifier.foldViewport(v: FoldViewport): Modifier = this.onGloballyPositioned {
    val r = it.positionInRoot(); v.top = r.y; v.bottom = r.y + it.size.height; v.ready = true
}

fun Modifier.scrollFoldPlain(v: FoldViewport): Modifier {
    if (!Motion.on) return this
    return composed {
        // Se guarda el rectángulo en la raíz; al desplazarse, positionInRoot cambia y onGloballyPositioned se vuelve a llamar
        // (solo escribe dos floats, sin recomponer).
        val pos = androidx.compose.runtime.remember { floatArrayOf(0f, 0f) }
        this.onGloballyPositioned { c -> val r = c.positionInRoot(); pos[0] = r.y; pos[1] = c.size.height.toFloat() }
            .graphicsLayer {
                if (!v.ready) return@graphicsLayer
                val h = pos[1].coerceAtLeast(1f)
                val grande = h > 130.dp.toPx()
                val zone = if (grande) 88.dp.toPx() else h * 2.0f
                applyFold(foldMath(pos[0], pos[0] + h, v.top, v.bottom, zone, suave = grande, puedeSubir = v.puedeSubir, puedeBajar = v.puedeBajar))
            }
    }
}

/**
 * Desvanecido de transparencia arriba y abajo: el contenido se vuelve transparente al llegar a los bordes, como si se
 * disolviera. Se dibuja en una capa aparte con una máscara (DstIn): no cambia el layout ni recompone nada.
 * Con las animaciones del sistema desactivadas no hace nada (el contenido se ve completo y nítido).
 */
fun Modifier.edgeFade(top: androidx.compose.ui.unit.Dp = 14.dp, bottom: androidx.compose.ui.unit.Dp = 22.dp): Modifier {
    if (!Motion.on) return this
    return this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val t = top.toPx().coerceAtMost(size.height / 3f); val b = bottom.toPx().coerceAtMost(size.height / 3f)
            if (t > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.Transparent, 1f to androidx.compose.ui.graphics.Color.Black, startY = 0f, endY = t),
                size = androidx.compose.ui.geometry.Size(size.width, t), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
            )
            if (b > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.Black, 1f to androidx.compose.ui.graphics.Color.Transparent, startY = size.height - b, endY = size.height),
                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - b), size = androidx.compose.ui.geometry.Size(size.width, b), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
            )
        }
}


/** Mientras la lista se desliza, avisa al sistema para ajustar el rendimiento. En reposo no hace nada. */
@androidx.compose.runtime.Composable
fun ReportScroll(state: androidx.compose.foundation.lazy.LazyListState) {
    androidx.compose.runtime.LaunchedEffect(state) { androidx.compose.runtime.snapshotFlow { state.isScrollInProgress }.collect { Perf.setScrolling(it) } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Perf.setScrolling(false) } }
}

@androidx.compose.runtime.Composable
fun ReportScroll(state: androidx.compose.foundation.lazy.grid.LazyGridState) {
    androidx.compose.runtime.LaunchedEffect(state) { androidx.compose.runtime.snapshotFlow { state.isScrollInProgress }.collect { Perf.setScrolling(it) } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Perf.setScrolling(false) } }
}
