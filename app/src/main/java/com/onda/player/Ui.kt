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
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ───────── Tema monocromático (claro / oscuro) ─────────
// IMPORTANTE: todo el contenido vive dentro de un Surface con contentColor, así textos e iconos
// nunca quedan en negro sobre fondo oscuro.

val LocalDark = compositionLocalOf { true }

/** Paleta de color: fondo, tarjetas y acento para modo oscuro y claro. */
class Palette(
    val name: String, val accent: Color,
    val darkBg: Color, val darkCard: Color, val darkCard2: Color,
    val lightBg: Color, val lightCard: Color, val lightCard2: Color,
)

object Palettes {
    const val MATERIAL_YOU = 7
    val all = listOf(
        Palette("Monocromo", Color.White, Color(0xFF0B0B0C), Color(0xFF1C1C1E), Color(0xFF2A2A2C), Color(0xFFF4F4F5), Color(0xFFFFFFFF), Color(0xFFE6E6E8)),
        Palette("Océano", Color(0xFF4FC3F7), Color(0xFF07131C), Color(0xFF0F2433), Color(0xFF173247), Color(0xFFEAF5FB), Color(0xFFFFFFFF), Color(0xFFD7EBF6)),
        Palette("Atardecer", Color(0xFFFF8A5B), Color(0xFF1A0E0B), Color(0xFF2B1814), Color(0xFF3D221B), Color(0xFFFFF1EB), Color(0xFFFFFFFF), Color(0xFFFBDDD0)),
        Palette("Bosque", Color(0xFF5BD68A), Color(0xFF08140C), Color(0xFF12241A), Color(0xFF1B3426), Color(0xFFEBF7EF), Color(0xFFFFFFFF), Color(0xFFD5EEDD)),
        Palette("Rosa", Color(0xFFFF6FAE), Color(0xFF190B13), Color(0xFF2B1421), Color(0xFF3D1C2F), Color(0xFFFFEFF6), Color(0xFFFFFFFF), Color(0xFFFBD8E8)),
        Palette("Violeta", Color(0xFFB388FF), Color(0xFF0F0B1B), Color(0xFF1B1530), Color(0xFF281F45), Color(0xFFF3EEFF), Color(0xFFFFFFFF), Color(0xFFE3D8FB)),
        Palette("Carbón", Color(0xFFE0E0E0), Color(0xFF000000), Color(0xFF111111), Color(0xFF1C1C1C), Color(0xFFF4F4F5), Color(0xFFFFFFFF), Color(0xFFE6E6E8)),
        // Reserva para Android 11 o anterior; en 12+ se sustituye por los colores del sistema.
        Palette("Material You", Color(0xFF6750A4), Color(0xFF141218), Color(0xFF211F26), Color(0xFF2B2930), Color(0xFFFEF7FF), Color(0xFFFFFFFF), Color(0xFFECE6F0)),
    )
    /** Colores sacados del fondo de pantalla del teléfono (Android 12+). Los rellena OndaTheme. */
    var dynamic by mutableStateOf<Palette?>(null)
    /** Esquema oscuro del sistema para las pantallas siempre oscuras (reproductor, MatchMix, editor). null = otro color elegido. */
    var darkScheme by mutableStateOf<androidx.compose.material3.ColorScheme?>(null)
    fun current() = dynamic?.takeIf { AppSettings.palette == MATERIAL_YOU } ?: all[AppSettings.palette.coerceIn(0, all.lastIndex)]
}

/** Devuelve el color de Material You si está elegido; si no, [fallback]. Sirve también dentro de un Canvas. */
internal fun you(fallback: Color, pick: androidx.compose.material3.ColorScheme.() -> Color): Color = Palettes.darkScheme?.pick() ?: fallback

/** ¿Hay un fondo propio visible? Si es así las pantallas y tarjetas dejan pasar parte de él. */
val hasBackdrop: Boolean get() = AppSettings.bgMode != 0 && AppSettings.bgFile.isNotEmpty()

private val LocalBackdrop = compositionLocalOf { false }
/** Fondo de pantalla: transparente cuando hay imagen/video de fondo detrás, sólido si no. */
val Bg: Color @Composable get() = if (LocalBackdrop.current) Color.Transparent else {
    val p = Palettes.current(); if (LocalDark.current) p.darkBg else p.lightBg
}
/** Color base del fondo (para barras que deben ser opacas, p. ej. la navegación inferior). */
val BgSolid: Color @Composable get() { val p = Palettes.current(); return if (LocalDark.current) p.darkBg else p.lightBg }
val CardBg: Color @Composable get() {
    val p = Palettes.current(); val c = if (LocalDark.current) p.darkCard else p.lightCard
    return if (LocalBackdrop.current) c.copy(alpha = AppSettings.cardAlpha) else c
}
val Card2: Color @Composable get() {
    val p = Palettes.current(); return if (LocalDark.current) p.darkCard2 else p.lightCard2
}
/** Fondos sólidos para hojas, diálogos y menús. */
val PopBg: Color @Composable get() = CardBg
val MenuBg: Color @Composable get() = Card2

/** Contorno premium discreto para superficies sólidas: define los límites sin convertir la app en una cuadrícula de bloques. */
fun Modifier.premiumOutline(shape: Shape, emphasized: Boolean = false): Modifier = composed {
    val dark = LocalDark.current
    val colors = if (dark) {
        listOf(
            Color.White.copy(alpha = if (emphasized) 0.15f else 0.075f),
            Color.White.copy(alpha = 0.025f),
            Color.White.copy(alpha = if (emphasized) 0.09f else 0.045f)
        )
    } else {
        listOf(
            Color.Black.copy(alpha = if (emphasized) 0.13f else 0.075f),
            Color.Black.copy(alpha = 0.025f),
            Color.White.copy(alpha = 0.55f)
        )
    }
    this.border(if (emphasized) 0.9.dp else 0.7.dp, Brush.linearGradient(colors), shape)
}

/** Superficie sólida para tarjetas y controles. */
fun Modifier.cardSurface(shape: Shape, strong: Boolean = false): Modifier = composed {
    val palette = Palettes.current()
    val solid = if (LocalDark.current) {
        if (strong) palette.darkCard2 else palette.darkCard
    } else {
        if (strong) palette.lightCard2 else palette.lightCard
    }
    clip(shape).background(solid).premiumOutline(shape, emphasized = strong)
}
val Fg: Color @Composable get() = if (Palettes.darkScheme != null) MaterialTheme.colorScheme.onSurface else if (LocalDark.current) Color.White else Color(0xFF111113)
val Tx2: Color @Composable get() = if (Palettes.darkScheme != null) MaterialTheme.colorScheme.onSurfaceVariant else if (LocalDark.current) Color(0xFF9A9AA0) else Color(0xFF6B6B70)
/** Color de acento de la paleta elegida (botones principales, selección). */
val Accent: Color @Composable get() {
    val p = Palettes.current()
    return if (LocalDark.current || p === Palettes.dynamic) p.accent else p.accent.copy(red = p.accent.red * 0.78f, green = p.accent.green * 0.78f, blue = p.accent.blue * 0.78f)
}
/** Botón principal: en Monocromo conserva el estilo blanco/negro original; en los demás temas usa el acento. */
val AccentBtn: Color @Composable get() = if (AppSettings.palette == 0) Fg else Accent
val OnAccentBtn: Color @Composable get() = if (AppSettings.palette == 0) BgSolid else (if (Accent.luminance() > 0.5f) Color(0xFF0B0B0C) else Color.White)
val PlayerBg = Color(0xFF0B0B0C)

@Composable
fun OndaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val materialYou = AppSettings.palette == Palettes.MATERIAL_YOU && android.os.Build.VERSION.SDK_INT >= 31
    // Sin remember por claves de color: al cambiar el fondo de pantalla Android recrea la actividad y se vuelve a leer.
    val system = if (materialYou) remember(ctx, dark) { if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) } else null
    val dynamicPalette = if (materialYou) remember(ctx, dark) {
        val d = dynamicDarkColorScheme(ctx); val l = dynamicLightColorScheme(ctx)
        Palette("Material You", if (dark) d.primary else l.primary,
            d.primaryContainer.copy(alpha = 0.14f).compositeOver(d.surface),
            d.primaryContainer.copy(alpha = 0.24f).compositeOver(d.surfaceContainerHigh),
            d.primaryContainer.copy(alpha = 0.34f).compositeOver(d.surfaceContainerHighest),
            l.primaryContainer.copy(alpha = 0.28f).compositeOver(l.surface),
            l.primaryContainer.copy(alpha = 0.50f).compositeOver(l.surface),
            l.primaryContainer.copy(alpha = 0.75f).compositeOver(l.surface))
    } else null
    if (Palettes.dynamic !== dynamicPalette) Palettes.dynamic = dynamicPalette
    val dark_ = if (materialYou) remember(ctx) { dynamicDarkColorScheme(ctx) } else null
    if (Palettes.darkScheme !== dark_) Palettes.darkScheme = dark_
    val p = dynamicPalette ?: Palettes.current()
    val backdrop = hasBackdrop
    CompositionLocalProvider(LocalDark provides dark, LocalBackdrop provides backdrop) {
        val accent = if (dark || materialYou) p.accent else p.accent.copy(red = p.accent.red * 0.78f, green = p.accent.green * 0.78f, blue = p.accent.blue * 0.78f)
        val onAccent = if (accent.luminance() > 0.5f) Color(0xFF0B0B0C) else Color.White
        MaterialTheme(
            shapes = Shapes(
                extraSmall = RoundedCornerShape(16.dp), small = RoundedCornerShape(20.dp), medium = RoundedCornerShape(28.dp),
                large = RoundedCornerShape(36.dp), extraLarge = RoundedCornerShape(44.dp)
            ),
            colorScheme = system ?: if (dark) darkColorScheme(
                primary = if (AppSettings.palette == 0) Color.White else accent, onPrimary = if (AppSettings.palette == 0) Color(0xFF0B0B0C) else onAccent,
                background = p.darkBg, surface = p.darkCard, onSurface = Color.White, onBackground = Color.White
            ) else lightColorScheme(
                primary = if (AppSettings.palette == 0) Color(0xFF111113) else accent, onPrimary = if (AppSettings.palette == 0) Color.White else onAccent,
                background = p.lightBg, surface = p.lightCard, onSurface = Color(0xFF111113), onBackground = Color(0xFF111113)
            )
        ) {
            // Capa inferior: color sólido de la paleta + fondo propio (si hay). El contenido va encima.
            Box(Modifier.fillMaxSize().background(BgSolid)) {
                if (backdrop) Backdrop(dark, AppSettings.playerOpen)
                Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = Fg, content = content)
            }
        }
    }
}

fun fmt(ms: Long): String {
    val s = ms / 1000
    val m = s / 60; val r = s % 60
    return if (r < 10) "$m:0$r" else "$m:$r"
}

fun fmtTotal(ms: Long): String {
    val m = ms / 60000
    return if (m >= 60) "${m / 60} h ${"%02d".format(m % 60)} min" else "$m min"
}

fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

fun Color.darken(f: Float) = Color(red * f, green * f, blue * f, alpha)

fun Color.tone(): Color {
    val l = luminance()
    return when {
        l > 0.3f -> darken(0.3f / l)
        l < 0.03f -> Color(0xFF26262B)
        else -> this
    }
}

/** Efecto cristal: degradado translúcido y borde de luz (se usa sobre el fondo del reproductor). */
fun Modifier.glass(shape: Shape): Modifier = this
    .clip(shape)
    .background(Brush.linearGradient(listOf(Color.White.copy(0.22f), Color.White.copy(0.06f))))
    .border(
        1.dp,
        Brush.linearGradient(listOf(Color.White.copy(0.55f), Color.White.copy(0.06f), Color.White.copy(0.25f))),
        shape
    )

// ───────── Acciones globales (navegación, diálogos) ─────────
class Actions(
    val addToList: (List<Track>) -> Unit,
    val info: (Track) -> Unit,
    val push: (Route) -> Unit,
    val openFolder: (String) -> Unit,
    val openPlayer: () -> Unit,
    val addFolder: () -> Unit,
)

val LocalActions = staticCompositionLocalOf<Actions> { error("Actions no disponible") }

// ───────── Portadas ─────────
@Composable
fun coverColor(t: Track?): Color? {
    val ctx = LocalContext.current
    val trackKey = remember(t) { t?.let { Covers.cacheKey(it) } ?: Long.MIN_VALUE }
    // key() crea un estado distinto por pista. produceState por sí solo conserva su State
    // cuando cambian las claves de LaunchedEffect, lo que podía dejar el color de la portada anterior.
    val c by key(trackKey) {
        produceState<Color?>(t?.let { Covers.peekColor(it) }) {
            val track = t
            value = track?.let { Covers.peekColor(it) }
            if (track != null) value = Covers.get(ctx, track).color
        }
    }
    return c
}

/** Forma reutilizada: crear un RoundedCornerShape por fila en cada recomposición cuesta al deslizar rápido. */
private val CoverBg: Color get() = Palettes.dynamic?.darkCard2 ?: Color(0xFF2E2E31)
private val CoverIcon: Color get() = you(Color(0xFF8E8E93)) { onSurfaceVariant }

/**
 * Portada de la canción para listas. Usa la miniatura (160 px) y, si ya está en caché, la pinta en el primer
 * fotograma. Al salir de pantalla la carga se cancela sola. Sin portada: marcador discreto y consistente.
 */
@Composable
fun Cover(t: Track, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(18.dp), large: Boolean = false) {
    val ctx = LocalContext.current.applicationContext
    val show = AppSettings.showCovers
    val scrolling = LocalScrolling.current      // State: leerlo dentro de la corrutina no recompone la fila
    val trackKey = remember(t) { Covers.cacheKey(t) }
    // key() reemplaza el State completo al cambiar de pista. Además, el productor limpia explícitamente
    // la imagen anterior antes de iniciar una lectura asíncrona; nunca conserva la portada del tema previo.
    val data by key(trackKey, show, large) {
        produceState<CoverData?>(if (show) (if (large) Covers.peekAny(t) else Covers.peekThumb(t)) else null) {
            if (!show) { value = null; return@produceState }
            val track = t
            val currentKey = trackKey
            val cached = if (large) Covers.peekAny(track) else Covers.peekThumb(track)
            value = cached
            if (cached?.bitmap != null || (cached != null && !large)) return@produceState
            // Con el scroll en marcha y la miniatura SIN guardar aún, se espera un instante para no leer audios de filas
            // que ya pasaron. Si está en disco (lo normal tras el primer uso) no hay espera: aparece en milisegundos.
            if (!large && scrolling.value && !Covers.onDisk(ctx, track)) kotlinx.coroutines.delay(90)
            val loaded = if (large) Covers.get(ctx, track) else Covers.thumb(ctx, track)
            if (Covers.cacheKey(track) == currentKey) value = loaded
        }
    }
    Box(modifier.clip(shape).background(CoverBg), contentAlignment = Alignment.Center) {
        val b = if (show) data?.bitmap else null
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.MusicNote, null, tint = CoverIcon, modifier = Modifier.fillMaxSize(0.42f))
    }
}

/** Mosaico de hasta 4 portadas (para listas de reproducción). */
@Composable
fun Mosaic(list: List<Track>, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(18.dp)) {
    val pics = list.distinctBy { if (it.albumId > 0) it.albumId else it.id }.take(4)
    Box(modifier.clip(shape).background(Color(0xFF2E2E31)), contentAlignment = Alignment.Center) {
        when {
            pics.isEmpty() -> Icon(Icons.Rounded.LibraryMusic, null, tint = Color(0xFF8E8E93), modifier = Modifier.fillMaxSize(0.42f))
            pics.size < 4 -> Cover(pics.first(), Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    Cover(pics[0], Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                    Cover(pics[1], Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                }
                Row(Modifier.weight(1f)) {
                    Cover(pics[2], Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                    Cover(pics[3], Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                }
            }
        }
    }
}

// ───────── Componentes ─────────
@Composable
fun TopBar(title: String, leading: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = if (leading == null) 28.dp else 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(6.dp)) }
        Text(title, fontSize = if (leading == null) 36.sp else 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.clip(CircleShape).background(CardBg), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
fun BackBtn(onBack: () -> Unit) {
    OIconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
}

@Composable
fun SectionHeader(title: String, onMore: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = AccentBtn, modifier = Modifier.weight(1f))
        if (onMore != null) {
            Text("Ver todo ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Fg, modifier = Modifier.clip(CircleShape).background(CardBg).softClick(CircleShape, onClick = onMore).padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, color = Tx2, modifier = Modifier.padding(20.dp))

private val RowShape = RoundedCornerShape(24.dp)
private val RowCoverShape = RoundedCornerShape(16.dp)

/** Estado compartido: ¿se está deslizando la lista? Mientras sí, no se lanzan trabajos pesados por fila. */
val LocalScrolling = compositionLocalOf<State<Boolean>> { mutableStateOf(false) }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    t: Track, vm: PlayerVM, modifier: Modifier = Modifier, plId: String? = null,
    showDuration: Boolean = false, subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null, shape: Shape = RowShape, onClick: () -> Unit
) {
    // derivedStateOf: la fila solo se recompone cuando cambia SU resultado, no con cada cambio global.
    val on by remember(t.id) { derivedStateOf { vm.currentId == t.id } }
    val picked by remember(t.id) { derivedStateOf { vm.selected.isNotEmpty() && vm.selected.any { it.id == t.id } } }
    val selecting by remember { derivedStateOf { vm.selected.isNotEmpty() } }
    // Estilo de la biblioteca (RMusic / Spotify / Apple Music / Compacta): manda en portada, aire y tipografía.
    val estilo = LibraryStyle.of(AppSettings.libraryStyle)
    val size = estilo.coverDp(AppSettings.density).dp
    val coverShape = remember(estilo) { RoundedCornerShape(estilo.coverCorner.dp) }
    val (arriba, abajo) = estilo.rowPadding(AppSettings.rowGap == 1)
    var sheet by remember { mutableStateOf(false) }
    if (sheet) TrackSheet(t, vm, plId) { sheet = false }
    val fg = Fg
    val tx2 = Tx2
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val bg = if (picked) PickedBg else if (on) AccentBtn.copy(0.28f).compositeOver(CardBg) else CardBg
    val isFav = t.id in vm.favs
    SwipeActions(
        enabled = !selecting, modifier = modifier.fillMaxWidth().padding(vertical = 1.5.dp).clip(shape),
        rightIcon = Icons.Rounded.PlaylistPlay, leftIcon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        rightTint = fg, leftTint = Color(0xFFFF5C8A),
        onSwipeRight = { vm.playNext(t) }, onSwipeLeft = { vm.toggleFav(t.id) }
    ) {
    Row(
        Modifier.fillMaxWidth().pressScale(0.975f)
            .clip(shape).background(bg)
            .combinedClickable(
                onClick = { if (selecting) vm.toggleSelect(t) else onClick() },
                // Mantener pulsada: entra en selección con esta canción marcada y permite elegir más.
                onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); vm.startSelect(t) }
            ).padding(start = 8.dp, top = arriba.dp, bottom = abajo.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selecting) { SelectMark(picked); Spacer(Modifier.width(10.dp)) }
        if (estilo.cover > 0) {
            Cover(t, Modifier.size(size), coverShape)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            // Hi-Res: solo se consulta con la lista quieta (en la caché no cuesta nada).
            val hq = rememberHiRes(t, LocalScrolling.current)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = estilo.titleSize.sp,
                    fontWeight = if (on || estilo.titleBold) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (hq?.hiRes == true) { Spacer(Modifier.width(6.dp)); HiResTag() }
            }
            Text(subtitle ?: estilo.subtitle(t), maxLines = 1, overflow = TextOverflow.Ellipsis, color = tx2, fontSize = estilo.subtitleSize.sp)
        }
        if (showDuration) Text(remember(t.durationMs) { fmt(t.durationMs) }, color = tx2, fontSize = 12.sp)
        trailing?.invoke()
        if (!selecting) MoreButton(tx2) { sheet = true } else Spacer(Modifier.width(12.dp))
    }
    if (estilo.separator) Box(Modifier.fillMaxWidth().padding(start = if (estilo.cover > 0) 8.dp + size + 14.dp else 12.dp).height(1.dp).background(tx2.copy(0.18f)))
    }
}

private val PickedBg: Color get() = you(Color(0xFF3B9BFF)) { primary }.copy(0.16f)

/**
 * Deslizar una fila para una acción rápida (estilo Android 16/17): el contenido sigue al dedo con resistencia creciente,
 * el icono de la acción crece y da un toque háptico al pasar el umbral, y al soltar todo vuelve con un resorte.
 * Derecha = [onSwipeRight], izquierda = [onSwipeLeft]. Sin animaciones o con [enabled] en falso no hace nada.
 */
@Composable
fun SwipeActions(
    enabled: Boolean, rightIcon: ImageVector, leftIcon: ImageVector, rightTint: Color, leftTint: Color,
    onSwipeRight: () -> Unit, onSwipeLeft: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit
) {
    if (!enabled || !Motion.on) { Box(modifier) { content() }; return }
    val off = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val d = LocalDensity.current
    val trigger = with(d) { 84.dp.toPx() }
    val maxPull = with(d) { 140.dp.toPx() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val armed = remember { BooleanArray(1) }
    val right by rememberUpdatedState(onSwipeRight)
    val left by rememberUpdatedState(onSwipeLeft)
    Box(
        modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { armed[0] = false },
                onDragEnd = {
                    val o = off.value
                    if (o >= trigger) right() else if (o <= -trigger) left()
                    armed[0] = false
                    scope.launch { off.animateTo(0f, Motion.press()) }
                },
                onDragCancel = { armed[0] = false; scope.launch { off.animateTo(0f, Motion.spatial()) } },
                onHorizontalDrag = { change, dx ->
                    change.consume()
                    val cur = off.value
                    val k = 1f - (kotlin.math.abs(cur) / maxPull).coerceIn(0f, 0.85f)   // resistencia progresiva
                    val next = (cur + dx * k).coerceIn(-maxPull, maxPull)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { off.snapTo(next) }
                    val now = kotlin.math.abs(next) >= trigger
                    if (now && !armed[0]) { armed[0] = true; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove) }
                    else if (!now) armed[0] = false
                }
            )
        }
    ) {
        // Iconos de acción detrás de la fila: aparecen y crecen según se desliza.
        Box(Modifier.matchParentSize()) {
            SwipeBadge(rightIcon, rightTint, Modifier.align(Alignment.CenterStart).padding(start = 18.dp)) { (off.value / trigger).coerceIn(0f, 1.2f) }
            SwipeBadge(leftIcon, leftTint, Modifier.align(Alignment.CenterEnd).padding(end = 18.dp)) { (-off.value / trigger).coerceIn(0f, 1.2f) }
        }
        Box(Modifier.graphicsLayer { translationX = off.value }) { content() }
    }
}

@Composable
private fun SwipeBadge(icon: ImageVector, tint: Color, modifier: Modifier, progress: () -> Float) {
    Box(
        modifier.size(40.dp).graphicsLayer {
            val p = progress()
            alpha = p.coerceIn(0f, 1f)
            val sc = if (p >= 1f) 1f + 0.35f * (p - 1f) / 0.2f + 0.0f else 0.5f + 0.5f * p
            scaleX = sc; scaleY = sc
        }.clip(CircleShape).background(tint.copy(alpha = 0.22f)),
        Alignment.Center
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp)) }
}

/** Botón ⋮ ligero: un clic simple sin el área táctil mínima ni el ripple de IconButton. */
@Composable
private fun MoreButton(tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).softClick(CircleShape, scale = 0.85f, onClick = onClick), Alignment.Center) {
        Icon(Icons.Rounded.MoreVert, "Más opciones", tint = tint)
    }
}

@Composable
fun SheetAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().softClick(RoundedCornerShape(24.dp), highlight = Fg.copy(alpha = 0.10f), scale = 0.98f, onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp))
        Spacer(Modifier.width(20.dp))
        Text(label, fontSize = 16.sp)
    }
}

@Composable
fun CoverCard(
    t: Track?, title: String, sub: String, modifier: Modifier = Modifier, mosaic: List<Track>? = null,
    sub2: String? = null, onClick: () -> Unit, badge: (@Composable BoxScope.() -> Unit)? = null
) {
    val cardShape = RoundedCornerShape(36.dp)
    Column(
        modifier
            .clip(cardShape).background(tone(1).first)
            .softClick(cardShape, scale = 0.95f, onClick = onClick).padding(8.dp)
    ) {
        Box {
            val m = Modifier.fillMaxWidth().aspectRatio(1f)
            if (mosaic != null) Mosaic(mosaic, m, RoundedCornerShape(30.dp))
            else if (t != null) Cover(t, m, RoundedCornerShape(30.dp), large = true)
            badge?.invoke(this)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = tone(1).second, modifier = Modifier.padding(horizontal = 6.dp))
        Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tone(1).second.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
        if (sub2 != null) Text(sub2, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tone(1).second.copy(alpha = 0.8f), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
    }
}

@Composable
fun NameDialog(title: String, initial: String, onOk: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    OAlertDialog(
        onDismissRequest = onDismiss, containerColor = PopBg, titleContentColor = Fg, textContentColor = Fg,
        title = { Text(title) },
        text = {
            TextField(
                text, { text = it }, singleLine = true, placeholder = { Text("Nombre de la lista") },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Card2, unfocusedContainerColor = Card2,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                )
            )
        },
        confirmButton = { DialogAction({ onOk(text) }) { Text("Aceptar") } },
        dismissButton = { DialogAction(onDismiss) { Text("Cancelar") } }
    )
}

@Composable
fun NumberDialog(title: String, initial: Int, onOk: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial.toString()) }
    OAlertDialog(
        onDismissRequest = onDismiss, containerColor = PopBg, titleContentColor = Fg, textContentColor = Fg,
        title = { Text(title) },
        text = {
            TextField(
                text, { text = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                suffix = { Text("minutos") },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Card2, unfocusedContainerColor = Card2,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                )
            )
        },
        confirmButton = { DialogAction({ onOk((text.toIntOrNull() ?: 0).coerceIn(1, 600)) }) { Text("Aceptar") } },
        dismissButton = { DialogAction(onDismiss) { Text("Cancelar") } }
    )
}

@Composable
fun AddToListDialog(vm: PlayerVM, tracks: List<Track>, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NameDialog("Nueva lista", "", { vm.createPlaylist(it, tracks.map { t -> t.id }); onDismiss() }, { creating = false })
        return
    }
    OAlertDialog(
        onDismissRequest = onDismiss, containerColor = PopBg, titleContentColor = Fg, textContentColor = Fg,
        title = { Text(if (tracks.size == 1) "Añadir a una lista" else "Añadir ${tracks.size} canciones a una lista") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    Modifier.fillMaxWidth().softClick(RoundedCornerShape(18.dp)) { creating = true }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(12.dp))
                    Text("Nueva lista", fontWeight = FontWeight.SemiBold)
                }
                vm.playlists.forEach { p ->
                    Text(
                        "${p.name}  ·  ${p.ids.size}",
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .softClick(RoundedCornerShape(18.dp)) { vm.addToPlaylist(p.id, tracks.map { t -> t.id }); onDismiss() }.padding(vertical = 12.dp)
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { DialogAction(onDismiss) { Text("Cancelar") } }
    )
}

/**
 * Selector de opciones en pastillas. La pastilla de la opción elegida se DESLIZA y cambia de ancho con un resorte espacial hasta la nueva
 * opción (en lugar de apagarse en una y encenderse en otra), el texto cambia de color con un resorte de efectos y cada chip se encoge al pulsarlo.
 * Con las animaciones desactivadas el cambio es instantáneo.
 */
@Composable
fun ChipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val xs = remember(options.size) { androidx.compose.runtime.mutableStateListOf<Float>().apply { repeat(options.size) { add(0f) } } }
    val ws = remember(options.size) { androidx.compose.runtime.mutableStateListOf<Float>().apply { repeat(options.size) { add(0f) } } }
    val sel = selected.coerceIn(-1, options.lastIndex)
    val move = if (Motion.on) Motion.spatial<Float>() else androidx.compose.animation.core.snap()
    val targetX = if (sel >= 0) xs[sel] else 0f
    val targetW = if (sel >= 0) ws[sel] else 0f
    val pillX by androidx.compose.animation.core.animateFloatAsState(targetX, move, label = "chipX")
    val pillW by androidx.compose.animation.core.animateFloatAsState(targetW, move, label = "chipAncho")
    val pillOn by androidx.compose.animation.core.animateFloatAsState(if (sel >= 0 && targetW > 0f) 1f else 0f, if (Motion.on) Motion.effects() else androidx.compose.animation.core.snap(), label = "chipVisible")
    val pillColor = AccentBtn
    Box(Modifier.horizontalScrollCompat()) {
        // Pastilla deslizante (detrás del texto).
        Box(
            Modifier.matchParentSize().drawBehind {
                if (pillOn > 0.01f && pillW > 0f) {
                    drawRoundRect(
                        pillColor.copy(alpha = pillOn), androidx.compose.ui.geometry.Offset(pillX, 0f),
                        androidx.compose.ui.geometry.Size(pillW, size.height), androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                    )
                }
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, o ->
                val on = i == sel
                val textColor by androidx.compose.animation.animateColorAsState(if (on) OnAccentBtn else Fg, if (Motion.on) Motion.effects() else androidx.compose.animation.core.snap(), label = "chipTexto")
                Text(
                    o, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = textColor,
                    modifier = Modifier
                        .onGloballyPositioned { c -> xs[i] = c.positionInParent().x; ws[i] = c.size.width.toFloat() }
                        .clip(CircleShape).background(if (on) Color.Transparent else Card2)
                        .softClick(CircleShape, scale = 0.94f) { onSelect(i) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier = this.then(Modifier.horizontalScroll(rememberScrollState()))
