package com.onda.player

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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

/** Categoría compacta: icono en círculo de color y nombre, en una sola línea. */
@Composable
fun ColorTile(icon: ImageVector, label: String, toneIndex: Int, shape: Shape, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (bg, fg) = tone(toneIndex)
    Row(
        modifier.clip(shape).background(CardBg).softClick(shape, scale = 0.96f, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(bg), Alignment.Center) { Icon(icon, null, Modifier.size(19.dp), tint = fg) }
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Cabecera de Inicio: saludo discreto, marca y acceso a Ajustes. */
@Composable
fun HomeHeader(greeting: String, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(greeting, fontSize = 13.sp, color = Tx2)
            Text("RMusic", fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, color = Fg)
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(CardBg).softClick(CircleShape, onClick = onSettings), Alignment.Center) {
            Icon(Icons.Rounded.Settings, "Abrir ajustes", Modifier.size(22.dp), tint = Fg)
        }
    }
}

/** Filtros desplazables para ir a cada parte de la biblioteca. */
@Composable
fun HomeChips(onFavs: () -> Unit, onLists: () -> Unit, onLib: (Int) -> Unit) {
    val chips = listOf<Triple<ImageVector, String, () -> Unit>>(
        Triple(Icons.Rounded.Favorite, "Favoritos", onFavs),
        Triple(Icons.Rounded.LibraryMusic, "Listas", onLists),
        Triple(Icons.Rounded.Album, "Álbumes", { onLib(1) }),
        Triple(Icons.Rounded.Person, "Artistas", { onLib(2) }),
        Triple(Icons.Rounded.Sell, "Géneros", { onLib(3) }),
        Triple(Icons.Rounded.Folder, "Carpetas", { onLib(4) }),
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { (icon, label, click) ->
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.height(38.dp).clip(shape).background(CardBg).softClick(shape, scale = 0.95f, onClick = click).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, Modifier.size(17.dp), tint = AccentBtn)
                Spacer(Modifier.width(7.dp))
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Fg)
            }
        }
    }
}

/** Acceso rápido: rejilla de dos columnas con las canciones más a mano. */
@Composable
fun SpeedDial(tracks: List<Track>, currentId: Long?, onPlay: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tracks.chunked(2).forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { col, t ->
                    val on = t.id == currentId
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier.weight(1f).height(56.dp).clip(shape)
                            .background(if (on) AccentBtn.copy(alpha = 0.26f) else CardBg)
                            .softClick(shape, scale = 0.96f) { onPlay(row * 2 + col) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Cover(t, Modifier.size(56.dp), RoundedCornerShape(0.dp))
                        Text(t.title, Modifier.weight(1f).padding(horizontal = 9.dp), fontSize = 13.sp, lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Fg)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Tarjeta destacada: la portada ocupa todo y el texto va sobre un degradado. */
@Composable
fun MixCard(cover: Track, artists: String, onPlay: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(Modifier.fillMaxWidth().height(188.dp).clip(shape).softClick(shape, scale = 0.98f, onClick = onPlay)) {
        Cover(cover, Modifier.fillMaxSize(), shape)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.82f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 18.dp, end = 92.dp)) {
            Text("Mix para ti", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(artists, fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).clip(RoundedCornerShape(18.dp)).background(AccentBtn), Alignment.Center) {
            Icon(Icons.Rounded.Shuffle, "Reproducir músicas aleatorias", Modifier.size(26.dp), tint = OnAccentBtn)
        }
    }
}

/** Selección rápida: lista compacta agrupada. */
@Composable
fun QuickPicks(tracks: List<Track>, onPlay: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        tracks.forEachIndexed { i, t ->
            val shape = segment(i, tracks.size, 20.dp, 4.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape).background(CardBg).softClick(shape, scale = 0.98f) { onPlay(i) }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Cover(t, Modifier.size(46.dp), RoundedCornerShape(12.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Fg)
                    Text(t.artist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Tx2)
                }
                Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(end = 6.dp).size(22.dp), tint = Tx2)
            }
        }
    }
}

/** Rejilla 2×3 de categorías (Buscar). */
@Composable
fun CategoryGrid(onFavs: () -> Unit, onLists: () -> Unit, onLib: (Int) -> Unit) {
    val s = RoundedCornerShape(16.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Favorite, "Favoritos", 2, s, Modifier.weight(1f).height(56.dp), onFavs)
            ColorTile(Icons.Rounded.LibraryMusic, "Listas", 1, s, Modifier.weight(1f).height(56.dp), onLists)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Album, "Álbumes", 0, s, Modifier.weight(1f).height(56.dp)) { onLib(1) }
            ColorTile(Icons.Rounded.Person, "Artistas", 2, s, Modifier.weight(1f).height(56.dp)) { onLib(2) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ColorTile(Icons.Rounded.Sell, "Géneros", 1, s, Modifier.weight(1f).height(56.dp)) { onLib(3) }
            ColorTile(Icons.Rounded.Folder, "Carpetas", 0, s, Modifier.weight(1f).height(56.dp)) { onLib(4) }
        }
    }
}
