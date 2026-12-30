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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalConfiguration

private val EdBg: Color get() = you(Color(0xFF07080D)) { surface }
private val EdPanel: Color get() = you(Color(0xFF0E1018)) { surfaceContainer }
private val EdAccent: Color get() = you(Color(0xFF2E86E6)) { primary }
private val EdMuted: Color get() = you(Color(0xFF9A9FB0)) { onSurfaceVariant }

/** Colores para elegir (acento y fondo). */
private val Swatches = listOf(
    0xFFFFFFFFL, 0xFFFFE27AL, 0xFFFFB86BL, 0xFFFF7A8AL, 0xFFFF8FD0L, 0xFFC6A2FFL,
    0xFF8FB4FFL, 0xFF3DF0FFL, 0xFF7CFF6BL, 0xFFBFD0A5L
)
private val BgSwatches = listOf(
    0xFF1B1B2FL, 0xFF2A0E4AL, 0xFF4A1530L, 0xFF0F2A3FL, 0xFF08160AL, 0xFF2B2418L, 0xFF3A0F0FL, 0xFF111111L
)

/**
 * Editor de letras a pantalla completa: previa en vivo + Diseño / Fondo / Texto / Sync.
 * Los cambios se ven al instante en la previa y solo se guardan al pulsar "Aplicar cambios".
 */
@Composable
fun LyricsEditor(vm: PlayerVM, t: Track, lines: List<LrcLine>?, cover: androidx.compose.ui.graphics.ImageBitmap?, onClose: () -> Unit) {
    var draft by remember { mutableStateOf(LyricStyles.current) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val changed = draft != LyricStyles.current
    val hasReal = lines != null && lines.isNotEmpty()
    val preview = if (hasReal) lines!! else SampleLyrics
    var confirmExit by remember { mutableStateOf(false) }
    val config = LocalConfiguration.current
    // En horizontal el editor se divide en dos columnas; así los controles nunca quedan debajo de la previa.
    val landscapeEditor = config.screenWidthDp > config.screenHeightDp && config.screenWidthDp >= 600

    val close: () -> Unit = { if (changed) confirmExit = true else onClose() }
    androidx.activity.compose.BackHandler(true) { close() }
    if (confirmExit) {
        OAlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("¿Descartar cambios?") },
            text = { Text("Tienes cambios sin aplicar en el estilo de la letra.") },
            confirmButton = { DialogAction({ confirmExit = false; onClose() }) { Text("Descartar", color = Color(0xFFFF6B6B)) } },
            dismissButton = { DialogAction({ confirmExit = false }) { Text("Seguir editando") } },
            containerColor = you(Color(0xFF1C1C1E)) { surfaceContainerHigh }, titleContentColor = Color.White, textContentColor = Color(0xFFCFCFD6), forceDark = true
        )
    }

    Column(Modifier.fillMaxSize().background(EdBg).systemBarsPadding()) {
        // Barra superior compacta para dejar espacio útil al editor en ambas orientaciones.
        Row(
            Modifier.fillMaxWidth().height(if (landscapeEditor) 58.dp else 64.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(48.dp)
                    .border(1.dp, Color.White.copy(0.25f), CircleShape)
                    .softClick(CircleShape, haptic = true) { close() },
                Alignment.Center
            ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(36.dp)).border(1.dp, Color.White.copy(0.22f), RoundedCornerShape(36.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(EdAccent))
                Spacer(Modifier.width(9.dp))
                Text("PREVIA EN VIVO", fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp, color = Color.White)
            }
        }

        if (landscapeEditor) {
            // Horizontal/tablet: vista previa izquierda, controles completos a la derecha.
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(Modifier.weight(0.88f).fillMaxHeight()) {
                    LyricsEditorPreview(vm, t, preview, hasReal, draft, cover, Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1.12f).fillMaxHeight()) {
                    LyricsEditorStyleSummary(draft, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), compact = true)
                    LyricsEditorTabsPanel(
                        draft = draft, tab = tab, onTabChange = { tab = it }, onDraftChange = { draft = it },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                    LyricsEditorActions(
                        changed = changed,
                        onReset = { draft = LyricPresets.default },
                        onApply = { LyricStyles.apply(draft); onClose() },
                        compact = true
                    )
                }
            }
        } else {
            // Vertical: previa contenida y panel desplazable. La pantalla completa ya no queda ocupada por la muestra.
            Box(Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 16.dp)) {
                LyricsEditorPreview(vm, t, preview, hasReal, draft, cover, Modifier.fillMaxSize())
            }
            if (!hasReal) {
                Text(
                    "Mostrando una letra de ejemplo. Con una canción con letra verás la tuya aquí.",
                    Modifier.padding(horizontal = 22.dp, vertical = 4.dp), fontSize = 12.sp, color = EdMuted
                )
            }
            LyricsEditorStyleSummary(draft, Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp), compact = false)
            LyricsEditorTabsPanel(
                draft = draft, tab = tab, onTabChange = { tab = it }, onDraftChange = { draft = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            LyricsEditorActions(
                changed = changed,
                onReset = { draft = LyricPresets.default },
                onApply = { LyricStyles.apply(draft); onClose() },
                compact = false
            )
        }
    }
}

@Composable
private fun LyricsEditorPreview(
    vm: PlayerVM, t: Track, preview: List<LrcLine>, hasReal: Boolean, draft: LyricStyle,
    cover: androidx.compose.ui.graphics.ImageBitmap?, modifier: Modifier = Modifier
) {
    val tplDraft = KineticTemplates.byId(draft.template)?.takeIf { preview.any { it.ms >= 0 } }
    Box(modifier.clip(RoundedCornerShape(if (tplDraft != null) 26.dp else 16.dp)).background(Color.Black)) {
        if (tplDraft != null) {
            KineticLyrics(
                key = "prev-${t.id}-$hasReal-${tplDraft.id}", lines = preview, tpl = tplDraft, offsetMs = draft.offsetMs,
                modifier = Modifier.fillMaxSize(),
                posProvider = { if (hasReal) vm.position() else sampleClock() },
                speed = if (hasReal) vm.speed else 1f, playing = if (hasReal) vm.isPlaying else true,
                refresh = if (hasReal) vm.seekTick else 0, title = t.title, artist = t.artist
            )
        } else {
            PreviewBackground(draft, cover)
            StyledLyrics(
                key = "prev-${t.id}-$hasReal", lines = preview, st = draft.copy(follow = true),
                modifier = Modifier.fillMaxSize(),
                posProvider = { if (hasReal) vm.position() else sampleClock() },
                speed = if (hasReal) vm.speed else 1f, playing = if (hasReal) vm.isPlaying else true,
                onSeek = null, topPad = 72, bottomPad = 72, refresh = if (hasReal) vm.seekTick else 0
            )
        }
        Corners()
        if (!hasReal) {
            Text(
                "LETRA DE EJEMPLO", Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                fontSize = 9.sp, letterSpacing = 1.4.sp, color = Color.White.copy(0.65f), fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun LyricsEditorStyleSummary(draft: LyricStyle, modifier: Modifier = Modifier, compact: Boolean) {
    val tplCur = KineticTemplates.byId(draft.template)
    val cur = if (tplCur == null) LyricPresets.all.getOrNull(draft.preset) else null
    Column(modifier) {
        Text(if (tplCur != null) "PLANTILLA" else "ESTILO DE LETRA", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.2.sp, color = EdAccent)
        Spacer(Modifier.height(3.dp))
        Text(
            tplCur?.name ?: ((cur?.name ?: "Personalizado") + if (cur != null && draft != cur.style.copy(offsetMs = draft.offsetMs, follow = draft.follow)) " · editado" else ""),
            fontSize = if (compact) 22.sp else 27.sp, fontWeight = FontWeight.Normal, color = Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(tplCur?.tagline ?: cur?.tagline ?: "Tus propios ajustes", fontSize = if (compact) 12.sp else 14.sp, color = EdMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LyricsEditorTabsPanel(
    draft: LyricStyle, tab: Int, onTabChange: (Int) -> Unit, onDraftChange: (LyricStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 18.dp, bottomEnd = 18.dp))
            .background(EdPanel).border(1.dp, Color.White.copy(0.08f), RoundedCornerShape(24.dp))
    ) {
        val tabs = listOf("Diseño", "Fondo", "Texto", "Sync")
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            tabs.forEachIndexed { i, name ->
                Column(Modifier.weight(1f).softClick(RoundedCornerShape(12.dp)) { onTabChange(i) }.padding(top = 12.dp), horizontalAlignment = Alignment.Start) {
                    Text(name, fontSize = 14.sp, fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal, color = if (tab == i) Color.White else EdMuted, maxLines = 1)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (tab == i) EdAccent else Color.White.copy(0.1f)))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            when (tab) {
                0 -> DesignTab(draft, onDraftChange)
                1 -> BackgroundTab(draft, onDraftChange)
                2 -> TextTab(draft, onDraftChange)
                else -> SyncTab(draft, onDraftChange)
            }
        }
    }
}

@Composable
private fun LyricsEditorActions(changed: Boolean, onReset: () -> Unit, onApply: () -> Unit, compact: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(EdBg).padding(horizontal = if (compact) 4.dp else 16.dp, vertical = if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onReset, Modifier.height(if (compact) 46.dp else 52.dp)) {
            Icon(Icons.Rounded.History, null, tint = EdMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(5.dp))
            Text("Restablecer", color = EdMuted, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Button(
            onApply, Modifier.weight(1f).height(if (compact) 48.dp else 56.dp), shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = EdAccent, contentColor = Color.White, disabledContainerColor = EdAccent.copy(0.35f), disabledContentColor = Color.White.copy(0.6f)),
            enabled = changed
        ) {
            Icon(Icons.Rounded.Check, null, Modifier.size(21.dp)); Spacer(Modifier.width(7.dp))
            Text("Aplicar cambios", fontSize = if (compact) 14.sp else 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Reloj de la letra de ejemplo: ciclo continuo de 17 s. */
private val sampleStart = System.nanoTime()
private fun sampleClock(): Long = ((System.nanoTime() - sampleStart) / 1_000_000L) % 17_000L

private fun Modifier.pointerBlock(): Modifier = this.clickable(enabled = false) { }

@Composable
private fun Corners() {
    Canvas(Modifier.fillMaxSize()) {
        val l = 22.dp.toPx(); val sw = 2.dp.toPx(); val c = Color.White.copy(0.7f); val s = Stroke(sw)
        // esquinas: arriba-izq, arriba-der, abajo-izq, abajo-der
        drawLine(c, Offset(0f, 0f), Offset(l, 0f), sw); drawLine(c, Offset(0f, 0f), Offset(0f, l), sw)
        drawLine(c, Offset(size.width, 0f), Offset(size.width - l, 0f), sw); drawLine(c, Offset(size.width, 0f), Offset(size.width, l), sw)
        drawLine(c, Offset(0f, size.height), Offset(l, size.height), sw); drawLine(c, Offset(0f, size.height), Offset(0f, size.height - l), sw)
        drawLine(c, Offset(size.width, size.height), Offset(size.width - l, size.height), sw); drawLine(c, Offset(size.width, size.height), Offset(size.width, size.height - l), sw)
    }
}

/** Fondo de la letra según el estilo. Se usa en la previa y en el reproductor. */
@Composable
fun PreviewBackground(st: LyricStyle, cover: androidx.compose.ui.graphics.ImageBitmap?) {
    Box(Modifier.fillMaxSize()) {
        when (st.bg) {
            BgMode.BLACK -> Box(Modifier.fillMaxSize().background(Color.Black))
            BgMode.SOLID -> Box(Modifier.fillMaxSize().background(st.bgC))
            BgMode.GRADIENT -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(st.bgC, st.bgC.darken(0.35f), Color.Black))))
            BgMode.COVER -> {
                Box(Modifier.fillMaxSize().background(Color(0xFF14141A)))
                if (cover != null && android.os.Build.VERSION.SDK_INT >= 31) {
                    androidx.compose.foundation.Image(
                        cover, null,
                        Modifier.fillMaxSize().androidBlur(st.bgBlur),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                    )
                } else if (cover != null) {
                    androidx.compose.foundation.Image(cover, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alpha = 0.5f)
                }
            }
        }
        // Oscurecimiento (mejora la legibilidad)
        if (st.bg == BgMode.COVER || st.bg == BgMode.GRADIENT) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = st.bgDim.coerceIn(0f, 0.9f))))
    }
}

private fun Modifier.androidBlur(dp: Int): Modifier =
    this.then(Modifier.blur(dp.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded))

// ───────────────────────── Pestañas ─────────────────────────

@Composable
private fun SectionTitle(t: String, sub: String? = null) {
    Text(t, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
    if (sub != null) Text(sub, fontSize = 15.sp, color = EdMuted, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun DesignTab(d: LyricStyle, set: (LyricStyle) -> Unit) {
    SectionTitle("Plantillas", "Letra animada como en los videos: palabra por palabra, con fondo y movimiento propios.")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        KineticTemplates.all.forEachIndexed { i, tp ->
            TemplateCard(i, tp, selected = d.template == tp.id) { set(d.copy(template = tp.id)) }
        }
    }
    Text("Necesitan una letra con tiempos (la mayoría de las que se descargan los traen).", fontSize = 12.sp, color = EdMuted, modifier = Modifier.padding(bottom = 18.dp))
    SectionTitle("Colección", "Cada diseño trae su propia paleta, tipografía y movimiento.")
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LyricPresets.all.forEachIndexed { i, p ->
            PresetCard(i, p, selected = d.template == 0 && d.preset == i) {
                // Al elegir un diseño se conserva el desfase de sincronía y el seguimiento (son del usuario, no del diseño).
                set(p.style.copy(offsetMs = d.offsetMs, follow = d.follow))
            }
        }
    }
}

/** Tarjeta de una plantilla: su fondo, su tipografía y su color, en pequeño. */
@Composable
private fun TemplateCard(i: Int, tp: Tpl, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(32.dp)
    val f = tp.faces.first()
    val fam = rememberTplFamily(tp, tp.sysItalic)
    Box(
        Modifier.size(width = 150.dp, height = 210.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(f.bg, f.bg2)))
            .border(if (selected) BorderStroke(3.dp, EdAccent) else BorderStroke(1.dp, Color.White.copy(0.14f)), shape)
            .softClick(shape, scale = 0.96f, onClick = onClick).padding(16.dp)
    ) {
        Text("%02d".format(i + 1), Modifier.align(Alignment.TopStart), fontSize = 13.sp, color = f.fg.copy(0.6f), letterSpacing = 1.sp)
        if (selected) Box(Modifier.align(Alignment.TopEnd).size(30.dp).clip(CircleShape).background(EdAccent), Alignment.Center) {
            Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = Color.White)
        }
        val sample = if (tp.caps) "AA" else "Aa"
        when (tp.layout) {
            TLayout.BUBBLE -> Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(26.dp)).background(f.acc).padding(horizontal = 16.dp, vertical = 9.dp)) {
                Text(sample, fontSize = 26.sp, fontFamily = fam, color = f.fg)
            }
            TLayout.CHIPS -> Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF4B7C0)).padding(horizontal = 10.dp, vertical = 3.dp)) {
                Text(sample, fontSize = 30.sp, fontFamily = fam, color = Color(0xFF9B2C3B))
            }
            else -> Text(sample, Modifier.align(Alignment.Center), fontSize = 52.sp, fontFamily = fam, color = f.fg)
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(tp.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = f.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tp.tagline, fontSize = 11.sp, color = f.fg.copy(0.7f), maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp)
        }
    }
}

/** Aviso de pestañas que no aplican a una plantilla (ella trae su fondo, su tipografía y su color). */
@Composable
private fun TemplateNote(d: LyricStyle, set: (LyricStyle) -> Unit) {
    val tp = KineticTemplates.byId(d.template) ?: return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color.White.copy(0.05f)).padding(16.dp)
    ) {
        Text("Plantilla «${tp.name}»", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(
            "Las plantillas traen su propio fondo, tipografía, tamaño y color, así que aquí no hay nada que ajustar. " +
                "Para editar esto, elige un diseño de la Colección o vuelve a la letra clásica.",
            fontSize = 14.sp, color = EdMuted
        )
        TextButton({ set(d.copy(template = 0)) }) { Text("Volver a la letra clásica", color = EdAccent) }
    }
}

@Composable
private fun PresetCard(i: Int, p: LyricPreset, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(36.dp)
    Box(
        Modifier.size(width = 196.dp, height = 252.dp).clip(shape)
            .background(Brush.linearGradient(listOf(p.c1, p.c2), Offset(0f, 0f), Offset(300f, 900f)))
            .then(if (selected) Modifier.border(BorderStroke(3.dp, EdAccent), shape) else Modifier)
            .softClick(shape, scale = 0.96f, onClick = onClick).padding(18.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("%02d".format(i + 1), fontSize = 14.sp, color = Color.White.copy(0.75f), letterSpacing = 1.sp)
            if (selected) Box(Modifier.size(34.dp).clip(CircleShape).background(EdAccent), Alignment.Center) {
                Icon(Icons.Rounded.Check, null, Modifier.size(22.dp), tint = Color.White)
            }
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(
                "Aa", fontSize = 56.sp, fontWeight = p.style.fw, fontFamily = p.style.fam.family,
                color = if (p.style.accentC == Color.White) Color.White else p.style.accentC
            )
            Text(p.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(p.tagline, fontSize = 13.sp, color = Color.White.copy(0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text("✦ ${p.feature}", fontSize = 12.sp, color = Color.White.copy(0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BackgroundTab(d: LyricStyle, set: (LyricStyle) -> Unit) {
    if (d.template != 0) { TemplateNote(d, set); return }
    SectionTitle("Fondo", "Qué hay detrás de la letra.")
    Chips(BgMode.values().map { it.label }, d.bg.ordinal) { set(d.copy(bg = BgMode.values()[it])) }
    Spacer(Modifier.height(18.dp))
    if (d.bg == BgMode.COVER) {
        Param("Desenfoque de la portada", "${d.bgBlur}", d.bgBlur.toFloat(), 0f..140f) { set(d.copy(bgBlur = it.toInt())) }
    }
    if (d.bg == BgMode.COVER || d.bg == BgMode.GRADIENT) {
        Param("Oscurecimiento", "${(d.bgDim * 100).toInt()} %", d.bgDim, 0f..0.9f) { set(d.copy(bgDim = it)) }
    }
    if (d.bg == BgMode.SOLID || d.bg == BgMode.GRADIENT) {
        Text("Color del fondo", fontSize = 16.sp, color = Color.White)
        Spacer(Modifier.height(10.dp))
        Swatch(BgSwatches, d.bgColor) { set(d.copy(bgColor = it)) }
    }
    if (d.bg == BgMode.BLACK) Text("Fondo negro puro: ideal para pantallas AMOLED y ahorrar batería.", color = EdMuted, fontSize = 14.sp)
}

@Composable
private fun TextTab(d: LyricStyle, set: (LyricStyle) -> Unit) {
    if (d.template != 0) { TemplateNote(d, set); return }
    SectionTitle("Texto", "Tipografía, tamaño y color.")
    Label("Tipografía"); Chips(Fam.values().map { it.label }, d.fam.ordinal) { set(d.copy(fam = Fam.values()[it])) }
    Spacer(Modifier.height(16.dp))
    Label("Alineación"); Chips(Align.values().map { it.label }, d.align.ordinal) { set(d.copy(align = Align.values()[it])) }
    Spacer(Modifier.height(16.dp))
    Param("Tamaño", "${d.size} sp", d.size.toFloat(), 18f..52f) { set(d.copy(size = it.toInt())) }
    Param("Grosor", "${d.weight}", d.weight.toFloat(), 300f..900f, steps = 5) { set(d.copy(weight = (Math.round(it / 100f) * 100))) }
    Param("Interlineado", "%.2f×".format(d.lineGap), d.lineGap, 1f..1.8f) { set(d.copy(lineGap = Math.round(it * 20f) / 20f)) }
    Param("Separación entre frases", "${d.spacing} dp", d.spacing.toFloat(), 6f..48f) { set(d.copy(spacing = it.toInt())) }
    SwitchLine("Todo en mayúsculas", d.caps) { set(d.copy(caps = it)) }
    Spacer(Modifier.height(14.dp))
    Label("Color de la letra"); Swatch(Swatches, d.accent) { set(d.copy(accent = it)) }
    Spacer(Modifier.height(10.dp))
    Param("Brillo de lo que falta", "${(d.dim * 100).toInt()} %", d.dim, 0.1f..0.7f) { set(d.copy(dim = it)) }
}

@Composable
private fun SyncTab(d: LyricStyle, set: (LyricStyle) -> Unit) {
    if (d.template != 0) {
        // Una plantilla solo usa el desfase de tiempo: lo demás (resaltado, desenfoque, tamaño) lo decide ella.
        SectionTitle("Sincronía", "Las palabras de la plantilla aparecen en el instante en que se cantan.")
        Param("Desfase de tiempo", (if (d.offsetMs > 0) "+" else "") + "${d.offsetMs} ms", d.offsetMs.toFloat(), -2000f..2000f) { set(d.copy(offsetMs = (Math.round(it / 50f) * 50))) }
        Text("Si la letra va adelantada, baja el valor; si va atrasada, súbelo.", fontSize = 12.sp, color = EdMuted, modifier = Modifier.padding(bottom = 10.dp))
        TextButton({ set(d.copy(offsetMs = 0)) }, enabled = d.offsetMs != 0) { Text("Volver a 0 ms", color = if (d.offsetMs != 0) EdAccent else EdMuted) }
        return
    }
    SectionTitle("Sincronía", "Cómo se ilumina la letra al cantarse.")
    Label("Resaltado")
    Hl.values().forEach { h ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(24.dp))
                .background(if (d.hl == h) EdAccent.copy(0.18f) else Color.White.copy(0.05f))
                .then(if (d.hl == h) Modifier.border(1.5.dp, EdAccent, RoundedCornerShape(24.dp)) else Modifier)
                .softClick(RoundedCornerShape(24.dp)) { set(d.copy(hl = h)) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(h.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(h.sub, fontSize = 13.sp, color = EdMuted)
            }
            if (d.hl == h) Icon(Icons.Rounded.Check, null, tint = EdAccent)
        }
    }
    Text("Si la fuente solo trae tiempo por frase, se ilumina la frase completa.", fontSize = 12.sp, color = EdMuted, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
    Param("Desenfoque de frases lejanas", if (d.blurFar < 0.05f) "Sin desenfoque" else "%.1f".format(d.blurFar), d.blurFar, 0f..3f) { set(d.copy(blurFar = Math.round(it * 10f) / 10f)) }
    Param("Tamaño de la frase activa", "%.2f×".format(d.grow), d.grow, 1f..1.2f) { set(d.copy(grow = Math.round(it * 100f) / 100f)) }
    Param("Desfase de tiempo", (if (d.offsetMs > 0) "+" else "") + "${d.offsetMs} ms", d.offsetMs.toFloat(), -2000f..2000f) { set(d.copy(offsetMs = (Math.round(it / 50f) * 50))) }
    Text("Si la letra va adelantada, baja el valor; si va atrasada, súbelo.", fontSize = 12.sp, color = EdMuted, modifier = Modifier.padding(bottom = 10.dp))
    TextButton({ set(d.copy(offsetMs = 0)) }, enabled = d.offsetMs != 0) { Text("Volver a 0 ms", color = if (d.offsetMs != 0) EdAccent else EdMuted) }
    SwitchLine("Seguir la frase activa", d.follow) { set(d.copy(follow = it)) }
}

// ───────────────────────── Controles ─────────────────────────

@Composable private fun Label(t: String) { Text(t, fontSize = 16.sp, color = Color.White, modifier = Modifier.padding(bottom = 8.dp)) }

@Composable
private fun Chips(opts: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        opts.forEachIndexed { i, o ->
            Text(
                o, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (i == sel) Color.White else EdMuted,
                modifier = Modifier.clip(RoundedCornerShape(30.dp))
                    .background(if (i == sel) EdAccent else Color.White.copy(0.07f)).softClick(RoundedCornerShape(30.dp)) { onSel(i) }
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Param(title: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, color = Color.White, modifier = Modifier.weight(1f))
        Text(value, fontSize = 14.sp, color = EdAccent, fontWeight = FontWeight.SemiBold)
    }
    OSlider(
        v.coerceIn(range.start, range.endInclusive), onChange, valueRange = range, steps = steps,
        colors = SliderDefaults.colors(thumbColor = EdAccent, activeTrackColor = EdAccent, inactiveTrackColor = Color.White.copy(0.14f)),
        forceDark = true, fill = EdAccent
    )
}

@Composable
private fun SwitchLine(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, color = Color.White, modifier = Modifier.weight(1f))
        OSwitch(on, onChange, track = EdAccent, thumb = Color.White, forceDark = true)
    }
}

@Composable
private fun Swatch(colors: List<Long>, sel: Long, onSel: (Long) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        colors.forEach { c ->
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color(c))
                    .border(if (c == sel) 3.dp else 1.dp, if (c == sel) EdAccent else Color.White.copy(0.25f), CircleShape)
                    .softClick(CircleShape, scale = 0.9f) { onSel(c) },
                Alignment.Center
            ) { if (c == sel) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = if (Color(c).luminance() > 0.5f) Color.Black else Color.White) }
        }
    }
}
