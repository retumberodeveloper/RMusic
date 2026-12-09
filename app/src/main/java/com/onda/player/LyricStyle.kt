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
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import org.json.JSONObject

/** Modo de resaltado de la letra activa. */
enum class Hl(val label: String, val sub: String) {
    LETTER("Letra por letra", "Se rellena cada letra"),
    WORD("Palabra", "Se enciende cada palabra"),
    LINE("Frase", "Se ilumina la frase completa")
}

enum class BgMode(val label: String) { COVER("Portada"), GRADIENT("Degradado"), SOLID("Sólido"), BLACK("Negro") }
enum class Fam(val label: String, val family: FontFamily) {
    SANS("Sans", FontFamily.SansSerif), SERIF("Serif", FontFamily.Serif),
    MONO("Mono", FontFamily.Monospace), CURSIVE("Cursiva", FontFamily.Cursive)
}
enum class Align(val label: String, val v: TextAlign) { LEFT("Izquierda", TextAlign.Start), CENTER("Centro", TextAlign.Center), RIGHT("Derecha", TextAlign.End) }

/** Todos los parámetros editables de la letra. */
data class LyricStyle(
    val preset: Int = 0,
    // Fondo
    val bg: BgMode = BgMode.COVER,
    val bgBlur: Int = 90,            // dp de desenfoque de la portada
    val bgDim: Float = 0.35f,        // oscurecimiento 0..0.9
    val bgColor: Long = 0xFF1B1B2F,  // color del modo sólido / segundo color del degradado
    // Texto
    val size: Int = 32,              // sp
    val weight: Int = 700,           // 300..900
    val fam: Fam = Fam.SANS,
    val align: Align = Align.LEFT,
    val lineGap: Float = 1.25f,      // interlineado (x tamaño)
    val spacing: Int = 22,           // separación entre frases (dp)
    val caps: Boolean = false,
    val accent: Long = 0xFFFFFFFF,   // color de la parte ya cantada
    val dim: Float = 0.38f,          // opacidad de lo que falta por cantar
    // Sync
    val hl: Hl = Hl.LETTER,
    val blurFar: Float = 1.6f,       // desenfoque por distancia (0 = sin)
    val grow: Float = 1.0f,          // escala de la frase activa (1.0 = igual)
    val offsetMs: Int = 0,           // desfase de tiempo -2000..+2000
    val follow: Boolean = true,      // seguir la frase activa automáticamente
    // Plantilla tipo video (0 = letra clásica con los ajustes de arriba; 1.. = ver KineticTemplates)
    val template: Int = 0
) {
    val accentC get() = Color(accent)
    val bgC get() = Color(bgColor)
    val fw get() = FontWeight(weight.coerceIn(100, 900))
}

/** Un diseño de la colección: ajustes + datos para dibujar su tarjeta. */
class LyricPreset(
    val name: String, val tagline: String, val feature: String,
    val c1: Color, val c2: Color, val style: LyricStyle
)

object LyricPresets {
    val all: List<LyricPreset> = listOf(
        LyricPreset("Aurora", "Cálido y cinematográfico", "Aparecer desenfocado", Color(0xFFF59E6C), Color(0xFF4A3A8C),
            LyricStyle(preset = 0, bg = BgMode.COVER, bgBlur = 90, bgDim = 0.35f, size = 32, weight = 700, hl = Hl.LETTER, blurFar = 1.6f, grow = 1f)),
        LyricPreset("Neón", "Karaoke eléctrico", "Karaoke por palabra", Color(0xFF12E0FF), Color(0xFF7B1F6E),
            LyricStyle(preset = 1, bg = BgMode.GRADIENT, bgColor = 0xFF2A0E4A, bgDim = 0.2f, size = 34, weight = 800, accent = 0xFF3DF0FF, dim = 0.30f, hl = Hl.WORD, blurFar = 0.8f, grow = 1.04f)),
        LyricPreset("Vintage", "Elegante y editorial", "Serif, letra por letra", Color(0xFFE9D8A6), Color(0xFF3B3320),
            LyricStyle(preset = 2, bg = BgMode.SOLID, bgColor = 0xFF2B2418, size = 30, weight = 500, fam = Fam.SERIF, align = Align.CENTER, accent = 0xFFF3E3B5, dim = 0.40f, hl = Hl.LETTER, blurFar = 0.6f, lineGap = 1.35f)),
        LyricPreset("Minimal", "Limpio y silencioso", "Frase completa", Color(0xFFEDEDED), Color(0xFF55565C),
            LyricStyle(preset = 3, bg = BgMode.BLACK, size = 28, weight = 600, align = Align.LEFT, accent = 0xFFFFFFFF, dim = 0.35f, hl = Hl.LINE, blurFar = 0f, grow = 1f, spacing = 18)),
        LyricPreset("Cine", "Subtítulos de película", "Centrado y grande", Color(0xFFB6C2D9), Color(0xFF111827),
            LyricStyle(preset = 4, bg = BgMode.COVER, bgBlur = 50, bgDim = 0.6f, size = 36, weight = 800, align = Align.CENTER, caps = false, hl = Hl.WORD, blurFar = 2.2f, grow = 1.06f)),
        LyricPreset("Arcade", "Retro, monoespaciado", "Mono, por palabra", Color(0xFF7CFF6B), Color(0xFF0D2B12),
            LyricStyle(preset = 5, bg = BgMode.SOLID, bgColor = 0xFF08160A, size = 26, weight = 700, fam = Fam.MONO, caps = true, accent = 0xFF7CFF6B, dim = 0.28f, hl = Hl.WORD, blurFar = 0f, spacing = 16)),
        LyricPreset("Romance", "Suave y manuscrito", "Cursiva, centrada", Color(0xFFFFB3C7), Color(0xFF5A1E3A),
            LyricStyle(preset = 6, bg = BgMode.GRADIENT, bgColor = 0xFF4A1530, bgDim = 0.25f, size = 34, weight = 500, fam = Fam.CURSIVE, align = Align.CENTER, accent = 0xFFFFD6E2, dim = 0.42f, hl = Hl.LETTER, blurFar = 1.2f, grow = 1.03f)),
        LyricPreset("Impacto", "Grande, directo", "Mayúsculas, por frase", Color(0xFFFFD23F), Color(0xFF3A2A00),
            LyricStyle(preset = 7, bg = BgMode.BLACK, size = 40, weight = 900, caps = true, accent = 0xFFFFD23F, dim = 0.30f, hl = Hl.LINE, blurFar = 1.0f, grow = 1.0f, lineGap = 1.1f))
    )
    val default get() = all[0].style
}

/** Persistencia del estilo elegido (se aplica en todas las canciones). */
object LyricStyles {
    private var prefs: SharedPreferences? = null
    var current by mutableStateOf(LyricPresets.default); private set

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("onda_lyric_style", 0)
        prefs = p
        p.getString("style", null)?.let { current = decode(it) ?: LyricPresets.default }
    }

    fun apply(s: LyricStyle) { current = s; prefs?.edit()?.putString("style", encode(s))?.apply() }
    fun reset() = apply(LyricPresets.default)

    private fun encode(s: LyricStyle) = JSONObject()
        .put("preset", s.preset).put("bg", s.bg.name).put("bgBlur", s.bgBlur).put("bgDim", s.bgDim.toDouble())
        .put("bgColor", s.bgColor).put("size", s.size).put("weight", s.weight).put("fam", s.fam.name)
        .put("align", s.align.name).put("lineGap", s.lineGap.toDouble()).put("spacing", s.spacing).put("caps", s.caps)
        .put("accent", s.accent).put("dim", s.dim.toDouble()).put("hl", s.hl.name).put("blurFar", s.blurFar.toDouble())
        .put("grow", s.grow.toDouble()).put("offsetMs", s.offsetMs).put("follow", s.follow).put("template", s.template).toString()

    private fun decode(j: String): LyricStyle? = try {
        val o = JSONObject(j); val d = LyricPresets.default
        LyricStyle(
            preset = o.optInt("preset", d.preset),
            bg = runCatching { BgMode.valueOf(o.getString("bg")) }.getOrDefault(d.bg),
            bgBlur = o.optInt("bgBlur", d.bgBlur), bgDim = o.optDouble("bgDim", d.bgDim.toDouble()).toFloat(),
            bgColor = o.optLong("bgColor", d.bgColor), size = o.optInt("size", d.size), weight = o.optInt("weight", d.weight),
            fam = runCatching { Fam.valueOf(o.getString("fam")) }.getOrDefault(d.fam),
            align = runCatching { Align.valueOf(o.getString("align")) }.getOrDefault(d.align),
            lineGap = o.optDouble("lineGap", d.lineGap.toDouble()).toFloat(), spacing = o.optInt("spacing", d.spacing),
            caps = o.optBoolean("caps", d.caps), accent = o.optLong("accent", d.accent),
            dim = o.optDouble("dim", d.dim.toDouble()).toFloat(),
            hl = runCatching { Hl.valueOf(o.getString("hl")) }.getOrDefault(d.hl),
            blurFar = o.optDouble("blurFar", d.blurFar.toDouble()).toFloat(), grow = o.optDouble("grow", d.grow.toDouble()).toFloat(),
            offsetMs = o.optInt("offsetMs", d.offsetMs), follow = o.optBoolean("follow", d.follow),
            template = o.optInt("template", 0).takeIf { KineticTemplates.byId(it) != null } ?: 0
        )
    } catch (e: Exception) { null }
}
