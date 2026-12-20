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

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Progreso (0..1) de una palabra en el instante pos. */
private fun wordProgress(w: LrcWord, pos: Long): Float {
    if (pos <= w.startMs) return 0f
    val dur = (w.endMs - w.startMs).coerceAtLeast(120L)
    return ((pos - w.startMs).toFloat() / dur).coerceIn(0f, 1f)
}

/** Línea con sincronía por palabra, resaltada según el modo del estilo (letra por letra o palabra). */
private fun karaoke(words: List<LrcWord>, pos: Long, st: LyricStyle): AnnotatedString {
    val on = st.accentC
    val off = on.copy(alpha = st.dim)
    fun cs(s: String) = if (st.caps) s.uppercase() else s
    return buildAnnotatedString {
        words.forEachIndexed { wi, w ->
            val p = wordProgress(w, pos)
            val txt = cs(w.text)
            when {
                p >= 1f -> withStyle(SpanStyle(color = on)) { append(txt) }
                p <= 0f -> withStyle(SpanStyle(color = off)) { append(txt) }
                st.hl == Hl.WORD -> withStyle(SpanStyle(color = lerp(off, on, p))) { append(txt) }
                else -> {
                    val exact = p * txt.length
                    val full = exact.toInt().coerceIn(0, txt.length)
                    val frac = exact - full
                    withStyle(SpanStyle(color = on)) { append(txt.substring(0, full)) }
                    if (full < txt.length) {
                        withStyle(SpanStyle(color = lerp(off, on, frac.coerceIn(0f, 1f)))) { append(txt[full].toString()) }
                        withStyle(SpanStyle(color = off)) { append(txt.substring(full + 1)) }
                    }
                }
            }
            if (wi < words.lastIndex) append(" ")
        }
    }
}

/**
 * La traducción, palabra por palabra: se ilumina igual que el verso original pero más tenue, para que se
 * lea como traducción y no como la letra principal.
 */
internal fun karaokeTraducido(words: List<LrcWord>, pos: Long, st: LyricStyle): AnnotatedString {
    val on = st.accentC.copy(alpha = 0.90f)
    val off = st.accentC.copy(alpha = 0.38f)
    fun cs(s: String) = if (st.caps) s.uppercase() else s
    return buildAnnotatedString {
        words.forEachIndexed { wi, w ->
            val p = wordProgress(w, pos)
            val txt = cs(w.text)
            when {
                p >= 1f -> withStyle(SpanStyle(color = on, fontWeight = FontWeight.Medium)) { append(txt) }
                p <= 0f -> withStyle(SpanStyle(color = off)) { append(txt) }
                st.hl == Hl.WORD -> withStyle(SpanStyle(color = lerp(off, on, p), fontWeight = FontWeight.Medium)) { append(txt) }
                else -> {
                    val exact = p * txt.length
                    val full = exact.toInt().coerceIn(0, txt.length)
                    val frac = exact - full
                    withStyle(SpanStyle(color = on, fontWeight = FontWeight.Medium)) { append(txt.substring(0, full)) }
                    if (full < txt.length) {
                        withStyle(SpanStyle(color = lerp(off, on, frac.coerceIn(0f, 1f)), fontWeight = FontWeight.Medium)) { append(txt[full].toString()) }
                        withStyle(SpanStyle(color = off)) { append(txt.substring(full + 1)) }
                    }
                }
            }
            if (wi < words.lastIndex) append(" ")
        }
    }
}

/**
 * Letra sincronizada dibujada con un estilo editable. La usa el reproductor y la previa en vivo del editor.
 * [posProvider] devuelve la posición real (ms); aquí se suaviza con el reloj de fotogramas.
 * Mientras suena hay un ciclo por fotograma (desplazamiento suave). En PAUSA no hay ciclo: se lee la posición una vez y la
 * corrutina termina; solo se relee si cambia [refresh] (cualquier salto de posición) o [key] (otra pista), y el ciclo
 * se reanuda al volver a sonar.
 */
/** Traducción de cada línea (misma cantidad que las líneas) o null si no hay traducción visible. */
val LocalLyricsTranslation = androidx.compose.runtime.compositionLocalOf<List<String>?> { null }

@Composable
fun StyledLyrics(
    key: Any, lines: List<LrcLine>, st: LyricStyle, modifier: Modifier,
    posProvider: () -> Long, speed: Float, playing: Boolean, onSeek: ((Long) -> Unit)?,
    topPad: Int = 40, bottomPad: Int = 220, state: LazyListState = rememberLazyListState(), refresh: Int = 0,
    fontScale: Float = 1f, horizontalPadding: Int = 22, topPadding: Int = topPad, bottomPadding: Int = bottomPad
) {
    val synced = lines.any { it.ms >= 0 }
    var pos by remember(key) { mutableLongStateOf(0L) }
    val speedNow by rememberUpdatedState(speed)
    val prov by rememberUpdatedState(posProvider)
    LaunchedEffect(key, playing, refresh) {
        var basePos = prov()
        var baseNanos = withFrameNanos { it }
        pos = basePos                                   // lectura única: en pausa la corrutina termina aquí
        if (!playing) return@LaunchedEffect
        var lastRead = baseNanos
        while (playing) {
            val now = withFrameNanos { it }
            if (now - lastRead > 250_000_000L) { basePos = prov(); baseNanos = now; lastRead = now }
            pos = basePos + ((now - baseNanos) / 1_000_000L * speedNow).toLong()
        }
    }
    // La línea activa se deriva de la posición: así el cuerpo de la lista NO se recompone en cada fotograma,
    // solo cuando cambia la línea (antes se recalculaba y se volvía a componer todo, y se notaba lento).
    val eff by remember(key, st.offsetMs) { derivedStateOf { pos + st.offsetMs } }
    val current by remember(key, synced, lines, st.offsetMs) {
        derivedStateOf { if (synced) currentLineIndex(lines, pos + st.offsetMs) else -1 }
    }
    LaunchedEffect(current, st.follow) {
        if (current >= 0 && st.follow) {
            if (AppSettings.motion) state.animateScrollToItem(current, scrollOffset = -140) else state.scrollToItem(current, -140)
        }
    }
    val blurOk = Build.VERSION.SDK_INT >= 31
    val dur = if (AppSettings.motion) 380 else 0
    LazyColumn(
        state = state, modifier = modifier,
        contentPadding = PaddingValues(start = horizontalPadding.dp, end = horizontalPadding.dp, top = topPadding.dp, bottom = bottomPadding.dp)
    ) {
        itemsIndexed(lines) { i, ln ->
            val dist = if (current < 0) 0 else Math.abs(i - current)
            val isCur = i == current
            val past = synced && current >= 0 && i < current
            // Desenfoque solo en las líneas vecinas: más lejos el texto ya está casi transparente y cada línea
            // desenfocada cuesta una capa de GPU (en móviles modestos se notaba al reproducir).
            val blur by animateFloatAsState(
                if (!synced || isCur || dist > 3) 0f else (dist * st.blurFar).coerceAtMost(4f), tween(dur), label = "blur"
            )
            val alpha by animateFloatAsState(if (!synced || isCur) 1f else (0.62f - dist * 0.1f).coerceAtLeast(0.22f), tween(dur), label = "alpha")
            val idle = if (st.grow > 1f) 0.96f else 1f   // si la activa crece, las demás se achican un poco
            val grow by animateFloatAsState(if (isCur) st.grow else idle, tween(dur), label = "grow")
            val lineColor by animateColorAsState(
                when { !synced || isCur -> st.accentC; past -> st.accentC.copy(alpha = (st.dim + 0.25f).coerceAtMost(0.8f)); else -> st.accentC.copy(alpha = st.dim) },
                tween(if (AppSettings.motion) 300 else 0), label = "color"
            )
            val origin = when (st.align) { Align.LEFT -> 0f; Align.CENTER -> 0.5f; Align.RIGHT -> 1f }
            val fs = (st.size * fontScale.coerceIn(0.85f, 1.3f)).sp
            // Ecos entre paréntesis: se pintan aparte, debajo del verso, y solo mientras el verso está activo.
            val traduccion = LocalLyricsTranslation.current?.getOrNull(i)?.takeIf { it.isNotBlank() }
            val (principal, ecos) = remember(ln.text) { splitEcho(ln.text) }
            // Las palabras del karaoke, sin los adlibs: si no, el "(okey)" aparece dentro del verso.
            val palabras = remember(ln.words) { palabrasSinEcos(ln.words) }
            val soloEcos = principal.isBlank() && ecos.isNotEmpty()
            val texto = if (soloEcos) ecos.joinToString(" · ") else principal
            val txt = if (st.caps) texto.uppercase() else texto
            Box(
                Modifier.fillMaxWidth().padding(vertical = (st.spacing / 2).dp).alpha(alpha)
                    .graphicsLayer { scaleX = grow; scaleY = grow; transformOrigin = TransformOrigin(origin, 0.5f) }
                    .then(if (blurOk && blur > 0.1f) Modifier.blur(blur.dp, BlurredEdgeTreatment.Unbounded) else Modifier)
                    .then(if (onSeek != null && ln.ms >= 0) Modifier.clickable { onSeek(ln.ms) } else Modifier)
            ) {
                when {
                    ln.text.isBlank() -> InstrumentalDots(isCur, playing, st.accentC)
                    palabras.isNotEmpty() && isCur && st.hl != Hl.LINE ->
                        Text(karaoke(palabras, eff, st), fontSize = fs, lineHeight = fs * st.lineGap, fontWeight = st.fw, fontFamily = st.fam.family, textAlign = st.align.v, modifier = Modifier.fillMaxWidth())
                    else ->
                        Text(txt, fontSize = fs, lineHeight = fs * st.lineGap, fontWeight = st.fw, fontFamily = st.fam.family, color = lineColor, textAlign = st.align.v, modifier = Modifier.fillMaxWidth())
                }
                if (traduccion != null) {
                    // La traducción sigue a la canción palabra por palabra, con el mismo tiempo del verso.
                    val tfs = (st.size * 0.72f * fontScale.coerceIn(0.85f, 1.3f)).sp
                    val palabrasTrad = remember(traduccion, ln.words, ln.ms, ln.endMs) {
                        tiemposTraducidos(ln.words, traduccion, ln.ms, ln.endMs)
                    }
                    val cantando = isCur && synced && palabrasTrad.isNotEmpty()
                    val texto = if (cantando) karaokeTraducido(palabrasTrad, eff, st)
                                else AnnotatedString(if (st.caps) traduccion.uppercase() else traduccion)
                    Text(
                        texto, fontSize = tfs,
                        lineHeight = (st.size * 0.72f * fontScale).sp * st.lineGap,
                        color = st.accentC.copy(alpha = 0.52f), fontWeight = FontWeight.Normal,
                        textAlign = st.align.v, modifier = Modifier.fillMaxWidth().padding(top = (st.spacing / 4).dp)
                    )
                }
                // El eco aparece cuando le toca al verso y se esconde al pasar al siguiente.
                if (ecos.isNotEmpty() && !soloEcos) {
                    AnimatedVisibility(
                        visible = isCur,
                        enter = if (AppSettings.motion) fadeIn(tween(200)) + slideInVertically(tween(200)) { -it / 4 } else EnterTransition.None,
                        exit = if (AppSettings.motion) fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 4 } else ExitTransition.None
                    ) {
                        Column(Modifier.fillMaxWidth().padding(top = (st.spacing / 4).dp)) {
                            ecos.forEach { eco ->
                                Text(
                                    "($eco)", fontSize = (st.size * 0.76f * fontScale.coerceIn(0.85f, 1.3f)).sp,
                                    lineHeight = (st.size * 0.76f * fontScale).sp * st.lineGap,
                                    color = st.accentC.copy(alpha = 0.62f), fontWeight = FontWeight.Medium,
                                    fontStyle = FontStyle.Italic, textAlign = st.align.v,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Letras de muestra para la previa del editor cuando no hay canción con letra. */
val SampleLyrics: List<LrcLine> = run {
    val l = listOf(
        "Tu voz se queda flotando en el aire", "Cada segundo se siente más lento",
        "Y esta canción ya no quiere acabar", "Bailamos bajo la luz de la ciudad", "Nada importa si estás aquí"
    )
    var t = 0L
    l.map { s ->
        val ws = s.split(" ")
        var wt = t
        val words = ws.map { w -> LrcWord(wt, wt + 380L, w).also { wt += 420L } }
        LrcLine(t, s, wt, words).also { t = wt + 500L }
    }
}


/** Puntitos de espera con ola (introducción / instrumental) dentro de la letra completa. */
@Composable
private fun InstrumentalDots(active: Boolean, playing: Boolean, color: Color) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active, playing) {
        while (active && playing) { withFrameNanos { t = ((it / 1_000_000L) % 2400L) / 2400f } }
    }
    Row(Modifier.padding(vertical = 10.dp)) {
        repeat(3) { i ->
            val w = if (active) 0.5f + 0.5f * kotlin.math.sin((t - i / 3f) * 6.2832f) else 0f
            val ease = w * w * (3f - 2f * w)
            Box(
                Modifier.padding(end = 10.dp).size(16.dp)
                    .graphicsLayer { val sc = 0.65f + 0.45f * ease; scaleX = sc; scaleY = sc; translationY = -6.dp.toPx() * ease }
                    .alpha(0.35f + 0.6f * ease).clip(androidx.compose.foundation.shape.CircleShape).background(color)
            )
        }
    }
}
