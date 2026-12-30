package com.onda.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Componentes Material 3 Expressive: bloques de color, botones en píldora y listas segmentadas. */

/** Fondo y contenido de los tres contenedores tonales (0 primario, 1 secundario, 2 terciario). */
@Composable
fun tone(i: Int): Pair<Color, Color> {
    val s = Palettes.darkScheme
    if (s != null && LocalDark.current) return when (i % 3) {
        0 -> s.primaryContainer to s.onPrimaryContainer
        1 -> s.secondaryContainer to s.onSecondaryContainer
        else -> s.tertiaryContainer to s.onTertiaryContainer
    }
    val strength = floatArrayOf(0.38f, 0.22f, 0.30f)[i % 3]
    val accent = if (AppSettings.palette == 0) Color(0xFF8E8E99) else Accent
    return accent.copy(alpha = strength).compositeOver(CardBg.copy(alpha = 1f)) to Fg
}

/** Esquinas de un elemento dentro de un grupo: grandes en los extremos, pequeñas entre elementos. */
fun segment(index: Int, count: Int, big: Dp = 28.dp, small: Dp = 6.dp): Shape {
    val top = if (index == 0) big else small
    val bottom = if (index == count - 1) big else small
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
fun PillButton(icon: ImageVector, label: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(60.dp).clip(CircleShape).background(bg).softClick(CircleShape, scale = 0.94f, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = fg)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

/** Bloque de color con icono grande: accesos de Inicio y categorías de Buscar. */
@Composable
fun ColorTile(icon: ImageVector, label: String, toneIndex: Int, shape: Shape, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (bg, fg) = tone(toneIndex)
    Column(
        modifier.clip(shape).background(bg).softClick(shape, scale = 0.94f, onClick = onClick).padding(18.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(icon, null, Modifier.size(34.dp), tint = fg)
        Text(label, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Cabecera de Inicio: saludo, buscador y reproducción aleatoria en un solo bloque de color. */
@Composable
fun HomeHero(greeting: String, count: Int, onSearch: () -> Unit, onShuffle: () -> Unit, onPlay: () -> Unit) {
    val (bg, fg) = tone(0)
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(44.dp)).background(bg).padding(22.dp)
    ) {
        Text("RMusic", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = fg.copy(alpha = 0.8f))
        Spacer(Modifier.height(18.dp))
        Text(greeting, fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, color = fg)
        Text(plural(count, "canción lista para sonar", "canciones listas para sonar"), fontSize = 15.sp, color = fg.copy(alpha = 0.8f))
        Spacer(Modifier.height(20.dp))
        Row(
            Modifier.fillMaxWidth().height(58.dp).clip(CircleShape).background(BgSolid.copy(alpha = 0.65f))
                .softClick(CircleShape, scale = 0.98f, onClick = onSearch).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, null, tint = Fg)
            Spacer(Modifier.width(12.dp))
            Text("Buscar en tu música", fontSize = 15.sp, color = Fg)
        }
        if (count > 0) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(Icons.Rounded.Shuffle, "Aleatorio", AccentBtn, OnAccentBtn, Modifier.weight(1.4f), onShuffle)
                PillButton(Icons.Rounded.PlayArrow, "Reproducir", BgSolid.copy(alpha = 0.65f), Fg, Modifier.weight(1f), onPlay)
            }
        }
    }
}

/** Rejilla 2×3 de categorías, cada una con su color y su forma. */
@Composable
fun CategoryGrid(onFavs: () -> Unit, onLists: () -> Unit, onLib: (Int) -> Unit) {
    val a = RoundedCornerShape(topStart = 40.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 40.dp)
    val b = RoundedCornerShape(28.dp)
    val c = RoundedCornerShape(topStart = 16.dp, topEnd = 40.dp, bottomStart = 40.dp, bottomEnd = 16.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Favorite, "Favoritos", 2, a, Modifier.weight(1f).height(116.dp), onFavs)
            ColorTile(Icons.Rounded.LibraryMusic, "Listas", 1, c, Modifier.weight(1f).height(116.dp), onLists)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Album, "Álbumes", 0, b, Modifier.weight(1f).height(116.dp)) { onLib(1) }
            ColorTile(Icons.Rounded.Person, "Artistas", 2, b, Modifier.weight(1f).height(116.dp)) { onLib(2) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Sell, "Géneros", 1, c, Modifier.weight(1f).height(116.dp)) { onLib(3) }
            ColorTile(Icons.Rounded.Folder, "Carpetas", 0, a, Modifier.weight(1f).height(116.dp)) { onLib(4) }
        }
    }
}
