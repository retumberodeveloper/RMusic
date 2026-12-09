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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Marcadores de posición para audiolibros, podcasts y sesiones musicales largas. */
@Composable
fun BookmarksScreen(vm: PlayerVM, onBack: () -> Unit) {
    val context = LocalContext.current
    val dao = remember(context) { OndaDb.get(context).dao() }
    val scope = rememberCoroutineScope()
    val libraryReady = vm.loaded
    var rows by remember { mutableStateOf<List<BookmarkEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        loading = true
        runCatching { withContext(Dispatchers.IO) { dao.bookmarks() } }
            .onSuccess { rows = it; error = null }
            .onFailure { error = "No se pudieron leer los marcadores guardados." }
        loading = false
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize()) {
        TopBar("Marcadores de escucha", leading = { BackBtn(onBack) }, actions = {
            if (rows.isNotEmpty()) TextButton(onClick = {
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { dao.clearBookmarks() } }
                        .onSuccess { rows = emptyList() }
                        .onFailure { error = "No se pudieron borrar los marcadores." }
                }
            }) { Text("Borrar todos", color = Fg) }
        })
        when {
            loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            error != null -> Text(error!!, color = Tx2, modifier = Modifier.padding(24.dp))
            rows.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(30.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.Bookmark, null, Modifier.size(48.dp), tint = Tx2)
                Text("Todavía no tienes marcadores", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text("Mientras escuchas, abre el menú del reproductor y toca «Guardar marcador aquí». Después podrás volver a este punto.", color = Tx2, fontSize = 13.sp)
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(rows, key = { it.id }) { bookmark ->
                    val track = if (libraryReady) vm.track(bookmark.trackId) else null
                    Row(
                        Modifier.fillMaxWidth().animateItem().cardSurface(RoundedCornerShape(20.dp), strong = true)
                            .softClick(RoundedCornerShape(20.dp), enabled = track != null) { vm.playBookmark(bookmark) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Bookmark, null, tint = Tx2, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(track?.title ?: if (libraryReady) "Archivo no disponible" else "Leyendo biblioteca…", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(track?.artist ?: if (libraryReady) "Vuelve a añadir el archivo a la biblioteca" else "", color = Tx2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${bookmark.label} · ${bookmarkDate(bookmark.createdAt)}", color = Tx2, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(enabled = track != null, onClick = { vm.playBookmark(bookmark) }) {
                            Icon(Icons.Rounded.PlayArrow, "Reanudar", tint = Fg)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { dao.deleteBookmark(bookmark.id) } }
                                    .onSuccess { rows = rows.filterNot { it.id == bookmark.id } }
                                    .onFailure { error = "No se pudo eliminar el marcador." }
                            }
                        }) { Icon(Icons.Rounded.DeleteOutline, "Eliminar marcador", tint = Tx2) }
                    }
                }
            }
        }
    }
}

private fun bookmarkDate(timestamp: Long): String = runCatching {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))
}.getOrDefault("")
