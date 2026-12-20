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

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Texto de la app.
 *
 * Todas las pantallas escriben en español dentro del código. Este [Text] es el mismo de Material 3,
 * pero pasa el texto por [Traductor] antes de pintarlo, así que al cambiar el idioma la app entera
 * cambia sin tocar una sola pantalla. Si el texto no está en el diccionario (un título de canción,
 * un nombre de artista, un número) se pinta tal cual.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
) {
    androidx.compose.material3.Text(
        text = Traductor.t(text),
        modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle,
        fontWeight = fontWeight, fontFamily = fontFamily, letterSpacing = letterSpacing,
        textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
        overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
        onTextLayout = onTextLayout, style = style
    )
}

/** Igual que el anterior para textos con formato (negritas, colores dentro del texto). */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    androidx.compose.material3.Text(
        text = text, modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle,
        fontWeight = fontWeight, fontFamily = fontFamily, letterSpacing = letterSpacing,
        textDecoration = textDecoration, textAlign = textAlign, lineHeight = lineHeight,
        overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
        inlineContent = inlineContent, onTextLayout = onTextLayout, style = style
    )
}

/**
 * Diccionario de la interfaz: español → inglés. Solo se usa cuando el idioma es inglés; en español
 * todo pasa sin tocar. Las claves son los textos tal como están escritos en las pantallas.
 */
object Traductor {
    /** Traduce un texto de la interfaz. Si no está en el diccionario, devuelve el mismo texto. */
    fun t(texto: String): String {
        if (!Idioma.ingles) return texto
        INGLES[texto]?.let { return it }
        // Textos con números o nombres en medio: se traduce la parte fija y se dejan los datos.
        return porPartes(texto)
    }

    /** Traduce las frases fijas que van dentro de un texto con datos, p. ej. "3 canciones". */
    private fun porPartes(texto: String): String {
        for ((es, en) in PIEZAS) if (texto.contains(es)) return texto.replace(es, en)
        return texto
    }

    /** Frases sueltas que aparecen dentro de textos más largos. */
    private val PIEZAS: List<Pair<String, String>> = listOf(
        " canciones" to " songs",
        " canción" to " song",
        " canciones ocultas" to " hidden songs",
        " canción oculta" to " hidden song",
        "Sin álbum" to "No album",
        "álbum" to "album",
    )

    private val INGLES: Map<String, String> = buildMap {
        putAll(TRADUCCION_INGLES)
        putAll(TRADUCCION_INGLES_2)
        putAll(TRADUCCION_INGLES_3)
        putAll(TRADUCCION_INGLES_4)
        // --- navegación y secciones
        put("Configuración", "Settings")
        put("Ajustes", "Settings")
        put("Biblioteca", "Library")
        put("Reproducción", "Playback")
        put("Letras", "Lyrics")
        put("Interfaz", "Interface")
        put("Otros", "More")
        put("Transmitir", "Stream")
        put("Buscar", "Search")
        put("Atrás", "Back")
        put("Volver", "Back")
        put("Cerrar", "Close")
        put("Cancelar", "Cancel")
        put("Aceptar", "OK")
        put("Guardar", "Save")
        put("Listo", "Done")
        put("Hecho", "Done")
        put("Sí", "Yes")
        put("No", "No")
        put("Todo", "All")
        put("Nada", "Nothing")
        put("Más", "More")
        put("Menos", "Less")
        put("Quitar", "Remove")
        put("Borrar", "Delete")
        put("Editar", "Edit")
        put("Añadir", "Add")
        put("Compartir", "Share")
        put("Reproducir", "Play")
        put("Pausar", "Pause")
        put("Siguiente", "Next")
        put("Anterior", "Previous")
        put("Aleatorio", "Shuffle")
        put("Repetir", "Repeat")
        put("Silencio", "Mute")
        put("Volumen", "Volume")
    }

    /** Para las pruebas: cuántos textos hay traducidos. */
    val cantidad: Int get() = INGLES.size
}
