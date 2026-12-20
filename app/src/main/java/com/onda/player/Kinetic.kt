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

import android.graphics.Typeface
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * PLANTILLAS DE LETRA (estilo video de TikTok)
 * ────────────────────────────────────────────
 * Cada plantilla = fondo + tipografía + color + animación de entrada + forma de colocar las palabras.
 * Se muestra UNA frase a la vez; sus palabras van apareciendo en el instante en que se cantan (si la letra trae tiempos
 * por palabra se usan; si no, se reparten dentro de la frase). La palabra que viene se ve apagada ("fantasma") y se enciende.
 * La frase se coloca entera desde el principio (palabras aún no cantadas invisibles pero ocupando su sitio), así nada salta.
 *
 * Fuentes: se usan las del sistema (Roboto Black / Condensed, Serif, "casual" manuscrita...). Para clavar la tipografía exacta
 * de un video, copia un .ttf a app/src/main/res/font/ con el nombre de [Tpl.fontRes] (p. ej. tpl_ancho.ttf) y se usa sola.
 */

/** Paleta de una plantilla. Si trae varias, se alternan frase a frase (como los cambios de fondo de los videos). */
class TFace(val bg: Color, val bg2: Color = bg, val fg: Color, val ghost: Color = fg.copy(alpha = 0.25f), val acc: Color = fg)

enum class TBg { FLAT, GRAIN, RAIN, CRT, BANDS }
enum class TAnim { BLUR_IN, SLIDE_BLUR, POP, FADE, RISE }
enum class TLayout { JUSTIFY, BLOCK, CENTER, SCATTER, BANDS, BUBBLE, CHIPS }

class Tpl(
    val id: Int, val name: String, val tagline: String,
    val faces: List<TFace>, val bg: TBg, val layout: TLayout, val anim: TAnim,
    val sys: String, val sysBold: Boolean = false, val sysItalic: Boolean = false, val fontRes: String? = null,
    val italicFirst: Boolean = false, val caps: Boolean = true, val sizeSp: Float = 32f,
    val letterSp: Float = 0f, val lineH: Float = 1.08f,
    val shadow: Color? = null, val widthFrac: Float = 0.8f, val ghost: Boolean = true,
    val title: Boolean = false, val star: Boolean = false, val credit: String? = "RMusic"
)

object KineticTemplates {
    private fun c(v: Long) = Color(v)

    val all: List<Tpl> = listOf(
        Tpl(1, "Prohibida", "Blanco limpio, palabra a palabra",
            listOf(TFace(c(0xFFFFFFFF), fg = c(0xFF1E1E1E))), TBg.FLAT, TLayout.JUSTIFY, TAnim.BLUR_IN,
            sys = "sans-serif-condensed", fontRes = "tpl_prohibida", sizeSp = 36f, lineH = 1.02f, widthFrac = 0.66f, ghost = false, credit = null),
        Tpl(2, "Ancho", "Palabras gigantes con movimiento",
            listOf(
                TFace(c(0xFFFFFFFF), fg = c(0xFF0A0A0A)),
                TFace(c(0xFF000000), fg = c(0xFFFFFFFF)),
                TFace(c(0xFFA9D5CA), fg = c(0xFF3D2A30))
            ), TBg.GRAIN, TLayout.CENTER, TAnim.SLIDE_BLUR,
            sys = "sans-serif-black", fontRes = "tpl_ancho", sizeSp = 46f, letterSp = 1.5f, lineH = 1.0f, widthFrac = 0.92f, ghost = false),
        Tpl(3, "Chuyin", "Rojo vino y letra dorada",
            listOf(TFace(c(0xFF500000), c(0xFF230000), c(0xFFF7E7B6), c(0xFF6B2F25))), TBg.FLAT, TLayout.BLOCK, TAnim.RISE,
            sys = "sans-serif-black", sysItalic = true, fontRes = "tpl_chuyin", sizeSp = 34f, lineH = 0.98f,
            shadow = c(0xFF8C6B3A), widthFrac = 0.86f, title = true, star = true, credit = null),
        Tpl(4, "Lluvia", "Negro con gotas de lluvia",
            listOf(TFace(c(0xFF070707), fg = c(0xFFF4F4F4), ghost = c(0xFF3D3D3D))), TBg.RAIN, TLayout.BLOCK, TAnim.POP,
            sys = "sans-serif-black", fontRes = "tpl_lluvia", italicFirst = true, sizeSp = 26f, letterSp = 0.6f, lineH = 1.0f, widthFrac = 0.8f),
        Tpl(5, "Subtítulo", "Limpio, estilo iPhone",
            listOf(TFace(c(0xFF000000), fg = c(0xFFFFFFFF))), TBg.FLAT, TLayout.CENTER, TAnim.FADE,
            sys = "sans-serif", fontRes = "tpl_subtitulo", caps = false, sizeSp = 28f, lineH = 1.15f, widthFrac = 0.86f, ghost = false, credit = null),
        Tpl(6, "Subtítulo claro", "Blanco suave, texto oscuro",
            listOf(TFace(c(0xFFFBFBFB), c(0xFFE3E3E6), c(0xFF111111))), TBg.FLAT, TLayout.CENTER, TAnim.FADE,
            sys = "sans-serif", fontRes = "tpl_subtitulo", caps = false, sizeSp = 28f, lineH = 1.15f, widthFrac = 0.86f, ghost = false, credit = null),
        Tpl(7, "Burbuja", "Mensaje de chat que se escribe",
            listOf(
                TFace(c(0xFF0C0C12), c(0xFF1C1C28), c(0xFFFFFFFF), acc = c(0xFF0A84FF)),
                TFace(c(0xFF0C0C12), c(0xFF1C1C28), c(0xFFFFFFFF), acc = c(0xFF30D158))
            ), TBg.FLAT, TLayout.BUBBLE, TAnim.FADE,
            sys = "sans-serif-medium", caps = false, sizeSp = 24f, lineH = 1.15f, widthFrac = 0.78f, ghost = false, credit = null),
        Tpl(8, "Franjas", "Tres bandas con serif elegante",
            listOf(TFace(c(0xFF7C90D6), c(0xFF240A12), c(0xFF2A0A18), acc = c(0xFFFFFFFF))), TBg.BANDS, TLayout.BANDS, TAnim.FADE,
            sys = "sans-serif-black", fontRes = "tpl_franjas", sizeSp = 26f, letterSp = 0.8f, widthFrac = 0.9f, ghost = false, credit = null),
        Tpl(9, "CRT", "Pantalla retro con ruido",
            listOf(TFace(c(0xFF2A4C52), c(0xFF183338), c(0xFFFFFFFF), c(0x66FFFFFF))), TBg.CRT, TLayout.BLOCK, TAnim.RISE,
            sys = "sans-serif-black", sysItalic = true, fontRes = "tpl_crt", sizeSp = 24f, lineH = 1.0f, widthFrac = 0.74f, credit = "RMUSIC"),
        Tpl(10, "Marcador", "Palabras con resaltador de colores",
            listOf(TFace(c(0xFFFDFDFD), fg = c(0xFF111111))), TBg.FLAT, TLayout.CHIPS, TAnim.POP,
            sys = "sans-serif", fontRes = "tpl_marcador", caps = false, sizeSp = 21f, lineH = 1.3f, widthFrac = 0.8f, ghost = false, credit = null),
        Tpl(11, "Rojo", "Condensada roja sobre negro",
            listOf(TFace(c(0xFF000000), fg = c(0xFFE5142B), ghost = c(0xFF4A0A12))), TBg.FLAT, TLayout.CENTER, TAnim.POP,
            sys = "sans-serif-condensed", sysBold = true, fontRes = "tpl_rojo", italicFirst = true, sizeSp = 38f, lineH = 0.98f, widthFrac = 0.66f, credit = null),
        Tpl(12, "Garabato", "Escrito a mano, palabras sueltas",
            listOf(
                TFace(c(0xFF111C42), fg = c(0xFFFFFFFF), ghost = c(0xFF6D7699)),
                TFace(c(0xFFE5D2A9), c(0xFFDCC699), c(0xFF141414), c(0xFF8E836B))
            ), TBg.FLAT, TLayout.SCATTER, TAnim.FADE,
            sys = "casual", sysBold = true, fontRes = "tpl_garabato", sizeSp = 32f, lineH = 1.05f, widthFrac = 0.8f, credit = null)
    )

    /** id 0 = sin plantilla (letra clásica). */
    fun byId(id: Int): Tpl? = all.firstOrNull { it.id == id }
}

/** Familia tipográfica de la plantilla: el .ttf del usuario en res/font si existe, y si no la del sistema. */
@Composable
internal fun rememberTplFamily(tp: Tpl, italic: Boolean): FontFamily {
    val ctx = LocalContext.current
    return remember(tp.id, italic) {
        val res = tp.fontRes?.let { ctx.resources.getIdentifier(it, "font", ctx.packageName) } ?: 0
        if (res != 0) FontFamily(Font(res, FontWeight.Normal, if (italic) FontStyle.Italic else FontStyle.Normal))
        else FontFamily(Typeface.create(tp.sys, (if (tp.sysBold) Typeface.BOLD else Typeface.NORMAL) or (if (italic) Typeface.ITALIC else 0)))
    }
}

private class KW(val text: String, val start: Long)

/** Palabras de la frase [i] con su instante de aparición (reales si la letra los trae; si no, repartidos en la frase). */
private fun kWords(lines: List<LrcLine>, i: Int): List<KW> {
    val ln = lines[i]
    // Los ecos entre paréntesis no van dentro del verso: se muestran aparte, debajo.
    if (ln.words.isNotEmpty()) {
        return palabrasSinEcos(ln.words).filter { it.text.isNotBlank() }.map { KW(it.text.trim(), it.startMs) }
    }
    val parts = splitEcho(ln.text).first.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return emptyList()
    val next = lines.getOrNull(i + 1)?.ms?.takeIf { it > ln.ms }
    val end = if (ln.endMs > ln.ms) ln.endMs else (next ?: (ln.ms + 3500L))
    val span = ((end - ln.ms) * 0.82f).toLong().coerceAtLeast(500L)
    return parts.mapIndexed { k, w -> KW(w, ln.ms + span * k / parts.size) }
}

private fun backOut(t: Float): Float {
    val c1 = 1.70158f; val c3 = c1 + 1f
    val x = t - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}

/** Progreso 0→1 de la entrada de una palabra, desde el momento en que se "revela". Solo recompone a esa palabra. */
@Composable
private fun rememberReveal(revealed: Boolean, ms: Int): Float {
    val a = remember { Animatable(0f) }
    LaunchedEffect(revealed) {
        if (!revealed) a.snapTo(0f)
        else if (AppSettings.motion) a.animateTo(1f, tween(ms, easing = LinearEasing))
        else a.snapTo(1f)
    }
    return a.value
}

/**
 * Letra con plantilla. Ocupa todo el espacio que se le da (el marco del video). La usa el reproductor y la previa del editor.
 * El reloj se lee dentro de derivedStateOf: solo se recompone cuando cambia la frase o aparece una palabra, no en cada fotograma.
 */
@Composable
fun KineticLyrics(
    key: Any, lines: List<LrcLine>, tpl: Tpl, offsetMs: Int, modifier: Modifier,
    posProvider: () -> Long, speed: Float, playing: Boolean, refresh: Int, title: String, artist: String
) {
    val synced = lines.any { it.ms >= 0 }
    val pos = remember(key) { mutableLongStateOf(0L) }
    val speedNow by rememberUpdatedState(speed)
    val prov by rememberUpdatedState(posProvider)
    // Reloj suave (igual que la letra clásica): una lectura al entrar y, si suena, interpolación por fotograma.
    LaunchedEffect(key, playing, refresh) {
        var basePos = prov()
        var baseNanos = withFrameNanos { it }
        pos.longValue = basePos
        if (!playing) return@LaunchedEffect
        var lastRead = baseNanos
        while (true) {
            val now = withFrameNanos { it }
            if (now - lastRead > 250_000_000L) { basePos = prov(); baseNanos = now; lastRead = now }
            pos.longValue = basePos + ((now - baseNanos) / 1_000_000L * speedNow).toLong()
        }
    }
    val offNow by rememberUpdatedState(offsetMs)
    val effNow: () -> Long = remember(pos) { { pos.longValue + offNow } }
    val cur by remember(lines, synced) {
        derivedStateOf { if (synced) lines.indexOfLast { it.ms in 0..effNow() } else -1 }
    }
    val face = tpl.faces[(if (cur < 0) 0 else cur) % tpl.faces.size]
    val dur = if (AppSettings.motion) 260 else 0
    val bg by animateColorAsState(face.bg, tween(dur), label = "tplBg")
    val bg2 by animateColorAsState(face.bg2, tween(dur), label = "tplBg2")
    val flash = remember { Animatable(0f) }
    LaunchedEffect(cur) {
        if (AppSettings.motion && tpl.bg == TBg.CRT) { flash.snapTo(0.20f); flash.animateTo(0f, tween(320)) }
    }

    Box(modifier) {
        TplBackground(tpl, bg, bg2, playing, flash.value)
        if (!synced) {
            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Text(
                    "Esta plantilla necesita una letra sincronizada", color = face.fg.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center, fontSize = 15.sp
                )
            }
        } else {
            AnimatedContent(
                targetState = cur, modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (AppSettings.motion) fadeIn(tween(70)) togetherWith fadeOut(tween(170))
                    else EnterTransition.None togetherWith ExitTransition.None
                },
                label = "tplFrase"
            ) { idx ->
                if (idx in lines.indices && lines[idx].text.isNotBlank()) KLine(idx, lines, effNow, tpl, face)
                else Box(Modifier.fillMaxSize())
            }
        }
        if (tpl.title) {
            Text(
                "$title - $artist", Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 16.dp, end = 16.dp),
                color = face.fg.copy(alpha = 0.92f), fontFamily = FontFamily.Serif, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (tpl.star) {
            Icon(Icons.Rounded.Star, null, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(22.dp), tint = face.fg)
        }
        tpl.credit?.let {
            Text(
                it, Modifier.align(Alignment.BottomCenter).padding(bottom = 9.dp), color = face.fg.copy(alpha = 0.7f),
                fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp
            )
        }
    }
}

/** Una frase con su layout y sus animaciones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KLine(idx: Int, lines: List<LrcLine>, effNow: () -> Long, tp: Tpl, face: TFace) {
    val words = remember(idx, lines) { kWords(lines, idx) }
    if (words.isEmpty()) return
    val fam = rememberTplFamily(tp, tp.sysItalic)
    val famFirst = rememberTplFamily(tp, tp.sysItalic || tp.italicFirst)
    val lineEnd = maxOf(lines[idx].endMs, words.last().start + 1200L)
    // Cuántas palabras ya se cantaron / si la frase sigue "viva" (tras su final se desvanece sola).
    val reveal by remember(idx, lines) {
        derivedStateOf { words.indexOfFirst { effNow() < it.start }.let { if (it < 0) words.size else it } }
    }
    val alive by remember(idx, lines) { derivedStateOf { effNow() < lineEnd + 2300L } }
    val shown by animateFloatAsState(if (alive) 1f else 0f, tween(if (AppSettings.motion) 320 else 0), label = "tplVis")
    val animMs = if (tp.anim == TAnim.BLUR_IN) 420 else 280

    val fs = tp.sizeSp
    val base = TextStyle(
        fontSize = fs.sp, lineHeight = (fs * tp.lineH).sp, letterSpacing = tp.letterSp.sp,
        fontWeight = FontWeight.Normal, textAlign = TextAlign.Start
    )
    fun txt(w: String) = if (tp.caps) w.uppercase() else w

    @Composable
    fun Word(i: Int, modifier: Modifier = Modifier, fg: Color = face.fg, family: FontFamily? = null, scatter: Boolean = false) {
        KWordText(
            txt(words[i].text), i, i < reveal, tp.ghost && i == reveal, tp, fg, face.ghost,
            family ?: (if (i == 0 && tp.italicFirst) famFirst else fam), base, scatter, animMs, modifier
        )
    }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        when (tp.layout) {
            TLayout.JUSTIFY -> Box(Modifier.fillMaxSize().padding(start = 30.dp, top = 38.dp), Alignment.TopStart) {
                FlowRow(Modifier.fillMaxWidth(tp.widthFrac), horizontalArrangement = Arrangement.SpaceBetween) {
                    words.indices.forEach { i -> Word(i, Modifier.padding(horizontal = 4.dp)) }
                }
            }
            TLayout.BLOCK, TLayout.CENTER, TLayout.SCATTER -> BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 18.dp), Alignment.Center) {
                val gap = if (tp.layout == TLayout.SCATTER) 12.dp else (fs * 0.28f).dp
                FlowRow(
                    Modifier.widthIn(max = maxWidth * tp.widthFrac),
                    horizontalArrangement = if (tp.layout == TLayout.BLOCK) Arrangement.spacedBy(gap) else Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(if (tp.layout == TLayout.SCATTER) 6.dp else 0.dp)
                ) {
                    words.indices.forEach { i -> Word(i, scatter = tp.layout == TLayout.SCATTER) }
                }
            }
            TLayout.BANDS -> {
                val n = words.size
                val k = minOf(3, n)
                val sizes = List(k) { r -> n / k + if (r < n % k) 1 else 0 }
                var from = 0
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    sizes.forEachIndexed { r, cnt ->
                        val range = from until from + cnt
                        from += cnt
                        val band = r == 1
                        Box(
                            Modifier.fillMaxWidth().then(if (band) Modifier.background(face.bg2) else Modifier).padding(vertical = 12.dp),
                            Alignment.Center
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                range.forEach { i ->
                                    if (band) Word(i, fg = face.acc, family = FontFamily.Serif)
                                    else Word(i)
                                }
                            }
                        }
                    }
                }
            }
            TLayout.BUBBLE -> BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 18.dp), Alignment.Center) {
                if (reveal > 0) {
                    Box(
                        Modifier.widthIn(max = maxWidth * tp.widthFrac).padding(bottom = 14.dp)
                            .animateContentSize(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium))
                            .background(face.acc, BubbleShape(22.dp, 12.dp)).padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (i in 0 until reveal) Word(i)
                        }
                    }
                }
            }
            TLayout.CHIPS -> Column(Modifier.fillMaxSize().padding(start = 34.dp, end = 34.dp), verticalArrangement = Arrangement.Center) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0 until reveal) {
                        KChip(txt(words[i].text), ChipPal[i % ChipPal.size], base, fam, animMs)
                    }
                }
            }
        }
    }
}

/** Resaltadores del estilo "Marcador": fondo y color del texto. */
private val ChipPal = listOf(
    0xFFF4B7C0L to 0xFF9B2C3BL, 0xFF2F6B3AL to 0xFFEAF6EAL, 0xFFEEF2A8L to 0xFF4F5E14L,
    0xFFA8423FL to 0xFFFBE9E7L, 0xFF4D5A47L to 0xFFE9EDE6L, 0xFFFBF2B3L to 0xFFD9777AL
)

@Composable
private fun KChip(text: String, pal: Pair<Long, Long>, base: TextStyle, fam: FontFamily, ms: Int) {
    val p = rememberReveal(true, ms)
    Box(
        Modifier
            .graphicsLayer {
                val s = 0.75f + 0.25f * backOut(p.coerceIn(0f, 1f))
                scaleX = s; scaleY = s; alpha = (p * 3f).coerceIn(0f, 1f)
            }
            .background(Color(pal.first), RoundedCornerShape(3.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text, style = base.copy(color = Color(pal.second), fontFamily = fam))
    }
}

/** Una palabra con su animación de entrada y, si toca, su estado "fantasma" (la siguiente, apagada). */
@Composable
private fun KWordText(
    text: String, i: Int, revealed: Boolean, ghostNow: Boolean, tp: Tpl, fg: Color, ghostC: Color, family: FontFamily,
    base: TextStyle, scatter: Boolean, animMs: Int, modifier: Modifier
) {
    val p = rememberReveal(revealed, animMs)
    val e = FastOutSlowInEasing.transform(p.coerceIn(0f, 1f))
    var a = 1f; var tx = 0f; var ty = 0f; var sc = 1f; var blurDp = 0f
    if (!revealed) {
        a = if (ghostNow) 1f else 0f
    } else if (AppSettings.motion) {
        when (tp.anim) {
            TAnim.BLUR_IN -> { a = e; blurDp = (1f - e) * 10f }
            TAnim.SLIDE_BLUR -> { a = e; tx = -(1f - e) * 70f; blurDp = (1f - e) * 14f }
            TAnim.POP -> { a = (p * 3f).coerceIn(0f, 1f); sc = 0.6f + 0.4f * backOut(p.coerceIn(0f, 1f)) }
            TAnim.FADE -> a = e
            TAnim.RISE -> { a = e; ty = (1f - e) * 12f }
        }
    }
    val color = if (revealed) lerp(ghostC, fg, if (tp.ghost) e else 1f) else ghostC
    // Garabato: cada palabra va un poco girada y desplazada, siempre igual para la misma palabra.
    val h = (text.hashCode() * 31 + i * 17) and 0x7fffffff
    val rot = if (scatter) ((h % 17) - 8) * 0.9f else 0f
    val dy = if (scatter) ((h / 17 % 21) - 10).toFloat() else 0f
    val aF = a; val txF = tx; val tyF = ty; val scF = sc
    val sh = tp.shadow
    Text(
        text, maxLines = 3,
        style = base.copy(
            color = color, fontFamily = family,
            shadow = if (sh != null && revealed) Shadow(sh, Offset(4f, 6f), 0f) else null
        ),
        modifier = modifier
            .then(if (Build.VERSION.SDK_INT >= 31 && blurDp > 0.3f) Modifier.blur(blurDp.dp, BlurredEdgeTreatment.Unbounded) else Modifier)
            .graphicsLayer {
                alpha = aF
                translationX = txF.dp.toPx(); translationY = (tyF + dy).dp.toPx()
                scaleX = scF; scaleY = scF; rotationZ = rot
            }
    )
}

/** Burbuja de mensaje con colita abajo a la izquierda. */
private class BubbleShape(private val radius: Dp, private val tail: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(size.height / 2f)
        val t = with(density) { tail.toPx() }
        val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r))) }
        val tl = Path().apply {
            moveTo(r * 0.5f, size.height - 3f)
            lineTo(-t * 0.1f, size.height + t)
            lineTo(r * 1.6f, size.height - 3f)
            close()
        }
        return Outline.Generic(Path.combine(PathOperation.Union, body, tl))
    }
}

// ───────────────────────── Fondos ─────────────────────────

private class Drop(val x: Float, val y: Float, val r: Float, val k: Int)

@Composable
private fun TplBackground(tp: Tpl, bg: Color, bg2: Color, playing: Boolean, flash: Float) {
    val grad = Brush.verticalGradient(listOf(bg, bg2))
    when (tp.bg) {
        TBg.FLAT -> Box(Modifier.fillMaxSize().background(grad))
        TBg.GRAIN -> {
            val specks = remember { val r = java.util.Random(5); List(70) { Triple(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 1.8f) } }
            Canvas(Modifier.fillMaxSize()) {
                drawRect(grad)
                // Motas de polvo solo sobre fondos de tono medio (el de color); en blanco o negro puros no se ven.
                if (bg.luminance() in 0.25f..0.92f) {
                    specks.forEach { (x, y, r) -> drawCircle(Color.Black.copy(alpha = 0.16f), r.dp.toPx(), Offset(x * size.width, y * size.height)) }
                }
            }
        }
        TBg.RAIN -> {
            val drops = remember { val r = java.util.Random(11); List(48) { Drop(r.nextFloat(), r.nextFloat(), 1.2f + r.nextFloat() * 3.2f, 1 + r.nextInt(3)) } }
            val phase = if (playing && AppSettings.motion) {
                rememberInfiniteTransition(label = "lluvia").animateFloat(0f, 1f, infiniteRepeatable(tween(45000, easing = LinearEasing)), label = "fase")
            } else null
            Canvas(Modifier.fillMaxSize()) {
                drawRect(bg)
                val ph = phase?.value ?: 0f
                drops.forEach { d ->
                    val y = ((d.y + ph * d.k) % 1f) * size.height
                    val c = Offset(d.x * size.width, y)
                    val r = d.r.dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.07f), r, c)
                    drawCircle(Color.White.copy(alpha = 0.26f), r, c, style = Stroke(1f))
                    drawCircle(Color.White.copy(alpha = 0.45f), r * 0.28f, Offset(c.x - r * 0.3f, c.y - r * 0.3f))
                }
            }
        }
        TBg.CRT -> Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF05100F))
            val l = 8.dp.toPx(); val t = 12.dp.toPx(); val c = 30.dp.toPx(); val bow = 10.dp.toPx()
            val w = size.width; val h = size.height
            val cx = w / 2f; val cy = h / 2f
            // Pantalla abombada: bordes que se curvan hacia fuera, esquinas redondeadas.
            val screen = Path().apply {
                moveTo(l + c, t)
                quadraticBezierTo(cx, t - bow, w - l - c, t)
                quadraticBezierTo(w - l, t, w - l, t + c)
                quadraticBezierTo(w - l + bow, cy, w - l, h - t - c)
                quadraticBezierTo(w - l, h - t, w - l - c, h - t)
                quadraticBezierTo(cx, h - t + bow, l + c, h - t)
                quadraticBezierTo(l, h - t, l, h - t - c)
                quadraticBezierTo(l - bow, cy, l, t + c)
                quadraticBezierTo(l, t, l + c, t)
                close()
            }
            clipPath(screen) {
                drawRect(grad)
                var y = t
                while (y < h - t) { drawLine(Color.Black.copy(alpha = 0.12f), Offset(0f, y), Offset(w, y), 1f); y += 3.dp.toPx() }
                drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f)), Offset(cx, cy), maxOf(w, h) * 0.75f))
                if (flash > 0.005f) drawRect(Color.White.copy(alpha = flash))
            }
        }
        TBg.BANDS -> {
            val phase = if (AppSettings.motion) {
                rememberInfiniteTransition(label = "franjas").animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "fase")
            } else null
            Canvas(Modifier.fillMaxSize()) {
                drawRect(grad)
                val ph = (phase?.value ?: 0f) * 260f
                val st = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 15f), ph))
                val col = Color.White.copy(alpha = 0.55f)
                drawCircle(col, 30.dp.toPx(), Offset(size.width * 0.10f, size.height * 0.24f), style = st)
                drawCircle(col, 24.dp.toPx(), Offset(size.width * 0.90f, size.height * 0.20f), style = st)
                drawCircle(col, 36.dp.toPx(), Offset(size.width * 0.86f, size.height * 0.84f), style = st)
                drawCircle(col, 22.dp.toPx(), Offset(size.width * 0.14f, size.height * 0.86f), style = st)
            }
        }
    }
}
