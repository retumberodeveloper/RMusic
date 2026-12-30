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

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ───────────────────────── Utilidades de carpetas ─────────────────────────

fun rootOf(dir: String): String =
    Regex("^/storage/emulated/\\d+|^/storage/[^/]+|^/[^/]*").find(dir)?.value ?: dir

fun parentPath(p: String): String? = if (p == rootOf(p)) null else p.substringBeforeLast('/')

private fun rootName(r: String) =
    if (r == External.ROOT) "Carpetas añadidas"
    else if (r.startsWith("/storage/emulated")) "Almacenamiento interno" else "Almacenamiento · ${r.substringAfterLast('/')}"

private fun totalMs(list: List<Track>) = list.sumOf { it.durationMs }

// ───────────────────────── Biblioteca ─────────────────────────

private val libTabs = listOf(
    "Canciones", "Álbumes", "Artistas", "Géneros", "Carpetas",
    "Favoritos", "Listas", "Añadidas", "Más reproducidas", "Historial"
)

@Composable
fun LibraryScreen(
    vm: PlayerVM, tab: Int, onTab: (Int) -> Unit,
    folderPath: String?, onFolder: (String?) -> Unit, onSearch: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopBar("Biblioteca") {
            OIconButton(onSearch) { Icon(Icons.Rounded.Search, "Buscar") }
            Box {
                OIconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Más") }
                OMenu(menu, { menu = false }) {
                    OMenuItem({ Text("Actualizar biblioteca") }, {
                        vm.refreshAll(); menu = false
                        Toast.makeText(ctx, "Biblioteca actualizada", Toast.LENGTH_SHORT).show()
                    })
                    listOf("Ordenar por título", "Ordenar por artista", "Ordenar por fecha de adición").forEachIndexed { i, l ->
                        OMenuItem(
                            { Text(l, fontWeight = if (AppSettings.sort == i) FontWeight.Bold else FontWeight.Normal) },
                            { AppSettings.setSort(i); vm.resort(); menu = false }
                        )
                    }
                    OMenuItem({ Text("Reproducir todo en aleatorio") }, { vm.shuffleList(vm.tracks); menu = false })
                }
            }
        }
        // Pestañas con barra elástica, pestaña activa que crece y fila que se centra sola (ver Tabs.kt).
        ExpressiveTabs(libTabs, tab, onTab)
        Box(Modifier.weight(1f)) {
            AnimatedContent(
                tab,
                transitionSpec = {
                    if (!AppSettings.motion) EnterTransition.None togetherWith ExitTransition.None
                    else {
                        // Pestañas de la biblioteca: se deslizan en el sentido de la selección; la que sale se retira rápido
                        // (así no hay dos listas enormes vivas a la vez, que era lo que hacía "tardar" el toque).
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(slideSpec()) { dir * it / 3 } + fadeIn(Motion.effects())) togetherWith
                            (slideOutHorizontally(slideSpec()) { -dir * it / 6 } + quickExit())
                    }
                },
                label = "pestañas"
            ) { t ->
                when (t) {
                    0 -> SongsTab(vm)
                    1 -> AlbumsTab(vm)
                    2 -> ArtistsTab(vm)
                    3 -> GenresTab(vm)
                    4 -> FolderBrowser(vm, folderPath, onFolder)
                    5 -> FavoritesContent(vm)
                    6 -> PlaylistsContent(vm)
                    7 -> { val l = remember(vm.tracks) { vm.addedTracks() }; ListTab(vm, l, "Aún no hay canciones.") }
                    8 -> {
                        val l = remember(vm.plays, vm.tracks) { vm.topTracks() }
                        ListTab(vm, l, "Todavía no has reproducido canciones.") { plural(vm.plays[it.id] ?: 0, "reproducción", "reproducciones") }
                    }
                    else -> HistoryTab(vm)
                }
            }
        }
    }
}

@Composable
private fun ListTab(vm: PlayerVM, list: List<Track>, empty: String, subtitle: ((Track) -> String)? = null) {
    if (list.isEmpty()) { Hint(empty); return }
    val st1 = rememberLazyListState(); ReportScroll(st1)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 920.dp) {
            val gridState = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(2), state = gridState, modifier = Modifier,
                contentPadding = PaddingValues(18.dp, 10.dp, 18.dp, 18.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                gridItemsIndexed(list, key = { _, t -> t.id }, contentType = { _, _ -> "song" }) { i, t ->
                    TrackRow(t, vm, Modifier.rowEnter(i, t.id), subtitle = subtitle?.invoke(t), showDuration = true) { vm.play(list, list.indexOf(t)) }
                }
            }
        } else {
            LazyColumn(modifier = Modifier, state = st1, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
                itemsIndexed(list, key = { _, t -> t.id }, contentType = { _, _ -> "song" }) { i, t ->
                    TrackRow(t, vm, Modifier.rowEnter(i, t.id), subtitle = subtitle?.invoke(t), showDuration = true) { vm.play(list, list.indexOf(t)) }
                }
            }
        }
    }
}

@Composable
private fun SongsTab(vm: PlayerVM) {
    if (vm.tracks.isEmpty()) { Hint(if (vm.loaded) "No hay canciones en tu teléfono." else "Leyendo tu música…"); return }
    // Diseño Reloj (burbujas): otra vista de las mismas canciones; el diseño Lista queda intacto debajo.
    if (AppSettings.libraryLayout == 1) { WatchLibrary(vm, vm.tracks); return }
    val state = rememberLazyListState()
    // "Deslizando" = la lista se mueve. Mientras, no se abren archivos para portadas ni Hi-Res: se hace al parar.
    val scrollingState = remember(state) { derivedStateOf { state.isScrollInProgress } }
    // Mientras se desliza: el sistema sube la CPU y el trabajo de fondo (portadas, Hi-Res) espera a que pare.
    LaunchedEffect(state) { snapshotFlow { state.isScrollInProgress }.collect { Perf.setScrolling(it) } }
    DisposableEffect(Unit) { onDispose { Perf.setScrolling(false) } }
    val total = remember(vm.tracks) { "${plural(vm.tracks.size, "canción", "canciones")} · ${fmtTotal(totalMs(vm.tracks))}" }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 920.dp) {
            val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            val gridScrolling = remember(gridState) { derivedStateOf { gridState.isScrollInProgress } }
            LaunchedEffect(gridState) { snapshotFlow { gridState.isScrollInProgress }.collect { Perf.setScrolling(it) } }
            CompositionLocalProvider(LocalScrolling provides gridScrolling) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2), state = gridState, modifier = Modifier,
                    contentPadding = PaddingValues(18.dp, 10.dp, 18.dp, 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "total", span = { GridItemSpan(maxLineSpan) }, contentType = "total") {
                        Text(total, color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    }
                    gridItemsIndexed(vm.tracks, key = { _, t -> t.id }, contentType = { _, _ -> "song" }) { i, t ->
                        TrackRow(t, vm, Modifier.rowEnter(i, t.id), showDuration = true) { vm.play(vm.tracks, i) }
                    }
                }
            }
        } else {
            CompositionLocalProvider(LocalScrolling provides scrollingState) {
                LazyColumn(modifier = Modifier, state = state, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp)) {
                    item(key = "total", contentType = "total") {
                        val (bg, fg) = tone(1)
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(Icons.Rounded.Shuffle, "Aleatorio", AccentBtn, OnAccentBtn, Modifier.weight(1f)) { vm.shuffleList(vm.tracks) }
                                PillButton(Icons.Rounded.PlayArrow, "Reproducir", bg, fg, Modifier.weight(1f)) { vm.play(vm.tracks, 0) }
                            }
                            Text(total, color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp, top = 12.dp))
                        }
                    }
                    itemsIndexed(vm.tracks, key = { _, t -> t.id }, contentType = { _, _ -> "song" }) { i, t ->
                        TrackRow(t, vm, Modifier, showDuration = true, shape = segment(i, vm.tracks.size)) { vm.play(vm.tracks, i) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumsTab(vm: PlayerVM) {
    val a = LocalActions.current
    val groups = vm.albums ?: run { Hint("Preparando álbumes…"); return }
    if (groups.isEmpty()) { Hint("Aquí aparecerán tus álbumes."); return }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), modifier = Modifier, contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(groups, key = { it.first }, contentType = { "album" }) { (name, list) ->
            val year = list.maxOf { it.year }
            CoverCard(
                list.first(), name, list.first().artist + if (year > 0) " · $year" else "",
                sub2 = "${plural(list.size, "canción", "canciones")} · ${fmtTotal(totalMs(list))}",
                onClick = { a.push(Route.Detail("album", name, name)) }
            )
        }
    }
}

@Composable
private fun ArtistsTab(vm: PlayerVM) {
    val a = LocalActions.current
    val groups = vm.artists ?: run { Hint("Preparando artistas…"); return }
    if (groups.isEmpty()) { Hint("Aquí aparecerán tus artistas."); return }
    val st2 = rememberLazyListState(); ReportScroll(st2)
    LazyColumn(modifier = Modifier, state = st2, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
        items(groups, key = { it.first }, contentType = { "artist" }) { (name, list) ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(40.dp)).background(CardBg).then(
                    Modifier.softClick(RoundedCornerShape(40.dp)) { a.push(Route.Detail("artist", name, name)) }
                ).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Cover(list.first(), Modifier.size(64.dp), CircleShape)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(
                        "${plural(list.map { it.albumName }.distinct().size, "álbum", "álbumes")} · ${plural(list.size, "canción", "canciones")}",
                        color = Tx2, fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun GenresTab(vm: PlayerVM) {
    val a = LocalActions.current
    val groups = vm.genres ?: run { Hint("Preparando géneros…"); return }
    if (groups.isEmpty()) { Hint("Tus archivos no incluyen metadatos de género, así que no hay géneros que mostrar."); return }
    val st3 = rememberLazyListState(); ReportScroll(st3)
    LazyColumn(modifier = Modifier, state = st3, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
        items(groups, key = { it.first }, contentType = { "genre" }) { (name, list) ->
            InfoRow(Icons.Rounded.Sell, name, plural(list.size, "canción", "canciones")) { a.push(Route.Detail("genre", name, name)) }
        }
    }
}

@Composable
fun InfoRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(28.dp)).background(CardBg).then(
            Modifier.softClick(RoundedCornerShape(28.dp), onClick = onClick)
        ).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(58.dp).clip(RoundedCornerShape(22.dp))
                .background(tone(2).first),
            Alignment.Center
        ) { Icon(icon, null, Modifier.size(28.dp), tint = tone(2).second) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Tx2, fontSize = 12.sp)
        }
    }
}

@Composable
private fun HistoryTab(vm: PlayerVM) {
    val rows = remember(vm.history, vm.tracks) { vm.history.mapNotNull { (id, ts) -> vm.track(id)?.let { it to ts } } }
    if (rows.isEmpty()) { Hint("Tu historial está vacío. Reproduce una canción para empezar."); return }
    val list = rows.map { it.first }
    val st4 = rememberLazyListState(); ReportScroll(st4)
    LazyColumn(modifier = Modifier, state = st4, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp)) {
        item {
            TextButton({ vm.clearHistory() }) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Borrar historial") }
        }
        itemsIndexed(rows, key = { i, r -> "${r.first.id}-${r.second}-$i" }) { i, (t, ts) ->
            val ago = DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            TrackRow(t, vm, Modifier.rowEnter(i, t.id), subtitle = "${t.artist} · $ago") { vm.play(list, i) }
        }
    }
}

// ───────────────────────── Explorador de carpetas ─────────────────────────

@Composable
fun FolderBrowser(vm: PlayerVM, path: String?, onPath: (String?) -> Unit) {
    val ctx = LocalContext.current
    val a = LocalActions.current
    var creating by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    if (path == null) {
        val roots = remember(vm.tracks) { vm.tracks.groupBy { rootOf(it.dir) }.toList().sortedBy { it.first } }
        if (roots.isEmpty()) { Hint(if (vm.loaded) "No hay carpetas con música." else "Leyendo tu música…"); return }
        LazyColumn(modifier = Modifier, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            item { Text("Solo se muestran carpetas con archivos de audio.", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)) }
            items(roots, key = { it.first }) { (r, list) ->
                InfoRow(Icons.Rounded.Storage, rootName(r), "$r · ${plural(list.size, "canción", "canciones")}") { onPath(r) }
            }
        }
        return
    }

    val under = remember(path, vm.tracks) {
        vm.tracks.filter { it.dir == path || it.dir.startsWith("$path/") }.sortedBy { it.path.lowercase() }
    }
    val direct = remember(under) { under.filter { it.dir == path } }
    val subs = remember(under) {
        under.filter { it.dir != path }.groupBy { it.dir.removePrefix("$path/").substringBefore('/') }
            .toList().sortedBy { it.first.lowercase() }
    }
    if (creating) NameDialog("Crear lista desde la carpeta", path.substringAfterLast('/'), { vm.createPlaylist(it, under.map { t -> t.id }); creating = false }, { creating = false })

    val st5 = rememberLazyListState(); ReportScroll(st5)
    LazyColumn(modifier = Modifier, state = st5, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OIconButton({ onPath(parentPath(path)) }) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir un nivel") }
                Column(Modifier.weight(1f)) {
                    Text(path.substringAfterLast('/'), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(path, color = Tx2, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    OIconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Más") }
                    OMenu(menu, { menu = false }) {
                        OMenuItem({ Text("Añadir todo a favoritos") }, {
                            vm.addFavs(under); menu = false
                            Toast.makeText(ctx, "${plural(under.size, "canción añadida", "canciones añadidas")} a favoritos", Toast.LENGTH_SHORT).show()
                        })
                        OMenuItem({ Text("Añadir a una lista") }, { a.addToList(under); menu = false })
                        OMenuItem({ Text("Crear lista desde esta carpeta") }, { creating = true; menu = false })
                        OMenuItem({ Text("Actualizar contenido") }, {
                            vm.refreshAll(); menu = false
                            Toast.makeText(ctx, "Carpeta actualizada", Toast.LENGTH_SHORT).show()
                        })
                    }
                }
            }
            Text(
                "${plural(under.size, "canción", "canciones")} · ${fmtTotal(totalMs(under))}",
                color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                OButton({ vm.play(under, 0) }, accent = true) {
                    Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Reproducir carpeta", fontWeight = FontWeight.Bold)
                }
                OButton({ vm.shuffleList(under) }) {
                    Icon(Icons.Rounded.Shuffle, null)
                }
            }
        }
        items(subs, key = { "d" + it.first }) { (name, list) ->
            InfoRow(Icons.Rounded.Folder, name, "${plural(list.size, "canción", "canciones")} · $path/$name") { onPath("$path/$name") }
        }
        itemsIndexed(direct, key = { _, t -> t.id }, contentType = { _, _ -> "song" }) { i, t -> TrackRow(t, vm, Modifier.rowEnter(i, t.id), showDuration = true) { vm.play(direct, i) } }
    }
}

// ───────────────────────── Favoritos ─────────────────────────

@Composable
fun FavoritesScreen(vm: PlayerVM, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Favoritos", leading = { BackBtn(onBack) })
        FavoritesContent(vm)
    }
}

@Composable
fun FavoritesContent(vm: PlayerVM) {
    val a = LocalActions.current
    var sort by remember { mutableIntStateOf(0) }
    val list = remember(vm.tracks, vm.favs, sort, vm.plays) {
        val f = vm.tracks.filter { it.id in vm.favs }
        when (sort) {
            1 -> f.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
            2 -> f.sortedByDescending { vm.plays[it.id] ?: 0 }
            else -> f.sortedBy { it.title.lowercase() }
        }
    }
    if (list.isEmpty()) { Hint("Toca el corazón de una canción para guardarla aquí."); return }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), modifier = Modifier, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text("${plural(list.size, "canción", "canciones")} · ${fmtTotal(totalMs(list))}", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Título", "Artista", "Más escuchadas"), sort) { sort = it }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OButton({ vm.play(list, 0) }, accent = true) {
                        Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Reproducir", fontWeight = FontWeight.Bold)
                    }
                    OButton({ vm.shuffleList(list) }) {
                        Icon(Icons.Rounded.Shuffle, null); Spacer(Modifier.width(4.dp)); Text("Aleatorio")
                    }
                    OButton({ a.addToList(list) }) {
                        Icon(Icons.Rounded.Add, "Añadir a una lista")
                    }
                }
            }
        }
        items(list, key = { it.id }, contentType = { "song-cover" }) { t ->
            CoverCard(t, t.title, t.artist, modifier = Modifier.animateItem(), onClick = { vm.play(list, list.indexOf(t)) }) {
                IconButton({ vm.toggleFav(t.id) }, Modifier.align(Alignment.TopEnd).pressScale(0.8f)) {
                    Icon(Icons.Rounded.Star, "Quitar de favoritos", tint = Color.White)
                }
            }
        }
    }
}

// ───────────────────────── Listas de reproducción ─────────────────────────

@Composable
fun PlaylistsScreen(vm: PlayerVM, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Listas de reproducción", leading = { BackBtn(onBack) })
        PlaylistsContent(vm)
    }
}

@Composable
fun PlaylistsContent(vm: PlayerVM) {
    val a = LocalActions.current
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Playlist?>(null) }
    if (creating) NameDialog("Nueva lista", "", { vm.createPlaylist(it); creating = false }, { creating = false })
    renaming?.let { p -> NameDialog("Renombrar lista", p.name, { vm.renamePlaylist(p.id, it); renaming = null }, { renaming = null }) }
    val top = remember(vm.plays, vm.tracks) { vm.topTracks() }
    val recent = remember(vm.history, vm.tracks) { vm.recentTracks() }
    val added = remember(vm.tracks) { vm.addedTracks() }
    val never = remember(vm.plays, vm.tracks) { vm.neverPlayed() }

    val st6 = rememberLazyListState(); ReportScroll(st6)
    LazyColumn(modifier = Modifier, state = st6, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp)) {
        item { InfoRow(Icons.Rounded.Add, "Crear lista", "Nueva lista de reproducción") { creating = true } }
        item { Text("Listas inteligentes", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp)) }
        item { InfoRow(Icons.Rounded.TrendingUp, "Más escuchadas", plural(top.size, "canción", "canciones")) { a.push(Route.Detail("top", "", "Más escuchadas")) } }
        item { InfoRow(Icons.Rounded.History, "Reproducidas recientemente", plural(recent.size, "canción", "canciones")) { a.push(Route.Detail("recent", "", "Reproducidas recientemente")) } }
        item { InfoRow(Icons.Rounded.NewReleases, "Añadidas recientemente", plural(added.size, "canción", "canciones")) { a.push(Route.Detail("added", "", "Añadidas recientemente")) } }
        item { InfoRow(Icons.Rounded.MusicOff, "Nunca reproducidas", plural(never.size, "canción", "canciones")) { a.push(Route.Detail("never", "", "Nunca reproducidas")) } }
        item { Text("Tus listas", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp)) }
        item {
            val n = vm.tracks.count { it.id in vm.favs }
            InfoRow(Icons.Rounded.Favorite, "Mis favoritas", plural(n, "canción", "canciones")) { a.push(Route.Favs) }
        }
        items(vm.playlists, key = { it.id }, contentType = { "playlist" }) { p ->
            var menu by remember { mutableStateOf(false) }
            val ts = p.ids.mapNotNull { vm.track(it) }
            Row(
                Modifier.fillMaxWidth().then(
                    Modifier.softClick(RoundedCornerShape(20.dp)) { a.push(Route.Detail("pl", p.id, p.name)) }
                ).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Mosaic(ts, Modifier.size(52.dp), RoundedCornerShape(16.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text("${plural(ts.size, "canción", "canciones")} · ${fmtTotal(totalMs(ts))}", color = Tx2, fontSize = 12.sp)
                }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Más", tint = Tx2) }
                    OMenu(menu, { menu = false }) {
                        OMenuItem({ Text("Reproducir") }, { vm.play(ts, 0); menu = false })
                        OMenuItem({ Text("Aleatorio") }, { vm.shuffleList(ts); menu = false })
                        OMenuItem({ Text("Renombrar") }, { renaming = p; menu = false })
                        OMenuItem({ Text("Eliminar") }, { vm.deletePlaylist(p.id); menu = false })
                    }
                }
            }
        }
    }
}

// ───────────────────────── Detalle (álbum, artista, género, listas) ─────────────────────────

@Composable
fun DetailScreen(vm: PlayerVM, r: Route.Detail, onBack: () -> Unit) {
    val a = LocalActions.current
    val list = remember(vm.tracks, vm.playlists, vm.plays, vm.favs, vm.history, r) {
        when (r.kind) {
            "album" -> vm.tracks.filter { it.albumName == r.key }.sortedBy { it.path.lowercase() }
            "artist" -> vm.tracks.filter { it.artist == r.key }
            "genre" -> vm.tracks.filter { it.genre == r.key }
            "rec" -> vm.recommendations(50)
            "recent" -> vm.recentTracks()
            "added" -> vm.addedTracks()
            "top" -> vm.topTracks()
            "never" -> vm.neverPlayed()
            else -> vm.playlists.firstOrNull { it.id == r.key }?.ids?.mapNotNull { vm.track(it) } ?: emptyList()
        }
    }
    val pl = if (r.kind == "pl") vm.playlists.firstOrNull { it.id == r.key } else null
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    if (renaming && pl != null) NameDialog("Renombrar lista", pl.name, { vm.renamePlaylist(pl.id, it); renaming = false }, { renaming = false })
    val albumsOfArtist = remember(list, r) {
        if (r.kind == "artist") list.groupBy { it.albumName }.toList() else emptyList()
    }
    val topOfArtist = remember(list, vm.plays, r) {
        if (r.kind == "artist") list.filter { (vm.plays[it.id] ?: 0) > 0 }.sortedByDescending { vm.plays[it.id] ?: 0 }.take(5) else emptyList()
    }

    val st7 = rememberLazyListState(); ReportScroll(st7)
    LazyColumn(modifier = Modifier, state = st7, contentPadding = PaddingValues(0.dp, 0.dp, 0.dp, 16.dp)) {
        item {
            TopBar(r.title, leading = { BackBtn(onBack) }) {
                if (pl != null) Box {
                    OIconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Más") }
                    OMenu(menu, { menu = false }) {
                        OMenuItem({ Text("Renombrar") }, { renaming = true; menu = false })
                        OMenuItem({ Text("Eliminar lista") }, { vm.deletePlaylist(pl.id); menu = false; onBack() })
                    }
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (r.kind) {
                    "album" -> if (list.isNotEmpty()) {
                        Cover(list.first(), Modifier.fillMaxWidth(0.62f).aspectRatio(1f), RoundedCornerShape(26.dp), large = true)
                        Spacer(Modifier.height(14.dp))
                        Text(r.title, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                        Text(list.first().artist, color = Tx2)
                        val year = list.maxOf { it.year }
                        Text(
                            (if (year > 0) "$year · " else "") + "${plural(list.size, "canción", "canciones")} · ${fmtTotal(totalMs(list))}",
                            color = Tx2, fontSize = 13.sp
                        )
                    }
                    "artist" -> if (list.isNotEmpty()) {
                        Mosaic(list, Modifier.size(140.dp), CircleShape)
                        Spacer(Modifier.height(14.dp))
                        Text(r.title, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                        Text("${plural(albumsOfArtist.size, "álbum", "álbumes")} · ${plural(list.size, "canción", "canciones")}", color = Tx2, fontSize = 13.sp)
                    }
                    "pl" -> {
                        Mosaic(list, Modifier.fillMaxWidth(0.55f).aspectRatio(1f), RoundedCornerShape(26.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(r.title, fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                        Text("${plural(list.size, "canción", "canciones")} · ${fmtTotal(totalMs(list))}", color = Tx2, fontSize = 13.sp)
                    }
                    else -> Text("${plural(list.size, "canción", "canciones")} · ${fmtTotal(totalMs(list))}", color = Tx2, fontSize = 13.sp)
                }
                if (list.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PillButton(Icons.Rounded.PlayArrow, "Reproducir", AccentBtn, OnAccentBtn, Modifier.weight(1.3f)) { vm.play(list, 0) }
                        PillButton(Icons.Rounded.Shuffle, "Aleatorio", tone(1).first, tone(1).second, Modifier.weight(1f)) { vm.shuffleList(list) }
                        Box(Modifier.size(60.dp).clip(RoundedCornerShape(22.dp)).background(tone(2).first).softClick(RoundedCornerShape(22.dp)) { a.addToList(list) }, Alignment.Center) {
                            Icon(Icons.Rounded.Add, "Añadir a una lista", tint = tone(2).second)
                        }
                    }
                }
            }
        }
        if (list.isEmpty()) item { Hint(if (r.kind == "pl") "Esta lista está vacía. Usa ⋮ en una canción para añadirla." else "No hay canciones aquí.") }
        if (topOfArtist.isNotEmpty()) {
            item { Text("Más escuchadas", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = AccentBtn, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp)) }
            items(topOfArtist, key = { "t" + it.id }) { t ->
                TrackRow(t, vm, Modifier.padding(horizontal = 8.dp), subtitle = plural(vm.plays[t.id] ?: 0, "reproducción", "reproducciones")) { vm.play(topOfArtist, topOfArtist.indexOf(t)) }
            }
        }
        if (albumsOfArtist.isNotEmpty()) {
            item {
                Text("Álbumes", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = AccentBtn, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(albumsOfArtist, key = { it.first }) { (name, ts) ->
                        CoverCard(ts.first(), name, plural(ts.size, "canción", "canciones"), Modifier.width(132.dp), onClick = { a.push(Route.Detail("album", name, name)) })
                    }
                }
                Text("Canciones", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = AccentBtn, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
            }
        }
        if (pl != null) {
            itemsIndexed(list, key = { _, t -> t.id }) { _, t ->
                val idx = pl.ids.indexOf(t.id)
                TrackRow(
                    t, vm, Modifier.padding(horizontal = 8.dp).animateItem(), plId = pl.id, showDuration = true,
                    trailing = {
                        IconButton({ vm.moveInPlaylist(pl.id, idx, idx - 1) }, enabled = idx > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir") }
                        IconButton({ vm.moveInPlaylist(pl.id, idx, idx + 1) }, enabled = idx < pl.ids.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Bajar") }
                    }
                ) { vm.play(list, list.indexOf(t)) }
            }
        } else {
            items(list, key = { it.id }) { t ->
                TrackRow(
                    t, vm, Modifier.padding(horizontal = 8.dp), showDuration = r.kind == "album",
                    subtitle = if (r.kind == "top") plural(vm.plays[t.id] ?: 0, "reproducción", "reproducciones") else null
                ) { vm.play(list, list.indexOf(t)) }
            }
        }
    }
}

/** Pestañas estilo Material 3 Expressive: la activa es una píldora rellena y las demás botones tonales. */
@Composable
private fun ExpressiveTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val state = rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(selected) { state.animateScrollToItem((selected - 1).coerceAtLeast(0)) }
    LazyRow(
        state = state, modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(tabs.size) { i ->
            val on = i == selected
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(if (on) 24.dp else 12.dp)
            Text(
                tabs[i], fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                color = if (on) OnAccentBtn else Fg,
                modifier = Modifier.clip(shape).background(if (on) AccentBtn else CardBg)
                    .softClick(shape, scale = 0.92f) { onSelect(i) }
                    .padding(horizontal = if (on) 24.dp else 18.dp, vertical = 13.dp)
            )
        }
    }
}
