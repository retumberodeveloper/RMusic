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

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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

private val Blue = Color(0xFF3B9BFF)
private val Danger = Color(0xFFFF5A52)
private val Green = Color(0xFF5BD68A)

/** Comparte el archivo de audio con otras apps. */
fun shareTrack(ctx: android.content.Context, t: Track) {
    try {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, t.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "Compartir ${t.title}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) { }
}

/** Una de las cinco acciones principales de la hoja: icono arriba, texto abajo. */
@Composable
private fun QuickAction(icon: ImageVector, label: String, tint: Color = Blue, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.softClick(RoundedCornerShape(20.dp), onClick = onClick).padding(vertical = 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, Modifier.size(30.dp), tint = tint)
        Spacer(Modifier.height(8.dp))
        Text(label, fontSize = 13.sp, color = Tx2, textAlign = TextAlign.Center, lineHeight = 16.sp, maxLines = 2)
    }
}

/**
 * Hoja de opciones de una canción (al mantener pulsada o con ⋮):
 * fila de 5 acciones (Agregar a, Reproducir a continuación, Compartir, Ocultar, Borrar) y debajo las demás.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackSheet(t: Track, vm: PlayerVM, plId: String?, onDismiss: () -> Unit) {
    val a = LocalActions.current
    val ctx = LocalContext.current
    val fav = t.id in vm.favs
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        DeleteDialog(listOf(t), onCancel = { confirmDelete = false }) { confirmDelete = false; onDismiss(); vm.deleteTracks(listOf(t)) }
    }
    OBottomSheet(onDismiss) {
        Column(Modifier.padding(bottom = 20.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(t, Modifier.size(56.dp), RoundedCornerShape(18.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = Tx2, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                QuickAction(Icons.Rounded.PlaylistAdd, "Agregar a", modifier = Modifier.weight(1f)) { a.addToList(listOf(t)); onDismiss() }
                QuickAction(Icons.Rounded.PlaylistPlay, "Reproducir a continuación", modifier = Modifier.weight(1.25f)) { vm.playNext(t); onDismiss() }
                QuickAction(Icons.Rounded.Share, "Compartir", modifier = Modifier.weight(1f)) { shareTrack(ctx, t); onDismiss() }
                QuickAction(Icons.Rounded.VisibilityOff, "Ocultar", modifier = Modifier.weight(1f)) { vm.hideTracks(listOf(t)); onDismiss() }
                QuickAction(Icons.Rounded.Delete, "Borrar", modifier = Modifier.weight(1f)) { confirmDelete = true }
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Fg.copy(0.08f))
            SheetAction(Icons.Rounded.Add, "Añadir a la cola") { vm.addToQueue(t); onDismiss() }
            SheetAction(if (CloudQueue.isUploaded(t.id)) Icons.Rounded.CloudDone else Icons.Rounded.CloudUpload,
                if (!CloudAuth.signedIn) "Subir a la nube (requiere iniciar sesión)" else if (CloudQueue.isUploaded(t.id)) "Ya está en tu nube" else "Subir a la nube") {
                if (!CloudAuth.signedIn) { onDismiss(); a.push(Route.Cloud) } else { uploadToCloud(ctx, listOf(t)); onDismiss() }
            }
            SheetAction(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) "Quitar de favoritos" else "Añadir a favoritos") { vm.toggleFav(t.id); onDismiss() }
            SheetAction(Icons.Rounded.Album, "Ir al álbum") { onDismiss(); a.push(Route.Detail("album", t.albumName, t.albumName)) }
            SheetAction(Icons.Rounded.Person, "Ir al artista") { onDismiss(); a.push(Route.Detail("artist", t.artist, t.artist)) }
            SheetAction(Icons.Rounded.Info, "Información del archivo") { onDismiss(); a.info(t) }
            if (plId != null) SheetAction(Icons.Rounded.Close, "Quitar de esta lista") { vm.removeFromPlaylist(plId, t.id); onDismiss() }
        }
    }
}

/** Confirmación antes de borrar del teléfono: el sistema pedirá además su propio permiso. */
@Composable
fun DeleteDialog(list: List<Track>, onCancel: () -> Unit, onConfirm: () -> Unit) {
    OAlertDialog(
        onDismissRequest = onCancel,
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.Delete, null, tint = Danger) },
        title = { Text(if (list.size == 1) "¿Borrar esta canción?" else "¿Borrar ${list.size} canciones?") },
        text = {
            Text(
                (if (list.size == 1) "«${list.first().title}» se eliminará " else "Se eliminarán ") +
                    "del teléfono para siempre. Android te pedirá permiso para confirmarlo. Esta acción no se puede deshacer."
            )
        },
        confirmButton = { DialogAction(onConfirm) { Text("Borrar", color = Danger, fontWeight = FontWeight.Bold) } },
        dismissButton = { DialogAction(onCancel) { Text("Cancelar", color = Fg) } }
    )
}

/** Barra superior del modo selección: cuántas hay, seleccionar todo y cerrar. */
@Composable
fun SelectionBar(count: Int, total: Int, onAll: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Rounded.Close, "Salir de la selección") }
        Text(if (count == 0) "Elige canciones" else "$count seleccionadas", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onAll) { Text(if (count == total && total > 0) "Quitar todo" else "Todas", color = Fg) }
    }
}

/** Marca circular de selección que se pinta sobre cada fila. */
@Composable
fun SelectMark(on: Boolean) {
    Box(
        Modifier.size(24.dp).clip(CircleShape).background(if (on) Blue else Color.Transparent)
            .then(if (on) Modifier else Modifier.background(Fg.copy(0.12f))),
        Alignment.Center
    ) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = Color.White) }
}

/**
 * Pantalla "Canciones ocultas" (Ajustes). Lista todas las ocultas; abajo, "Restaurar canciones" y "Borrar".
 * Con "Elegir" se pasa a modo selección para actuar solo sobre algunas.
 */
@Composable
fun HiddenScreen(vm: PlayerVM, onBack: () -> Unit) {
    val list = vm.hiddenTracks.sortedBy { it.title.lowercase() }
    var picking by rememberSaveable { mutableStateOf(false) }
    var sel by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var confirm by remember { mutableStateOf(false) }
    // Si se restauran o borran todas, se sale del modo selección sin dejar ids huérfanos.
    LaunchedEffect(list.size) { sel = sel.filter { id -> list.any { it.id == id } }.toSet() }
    val chosen = list.filter { it.id in sel }
    val target = if (picking) chosen else list

    if (confirm) DeleteDialog(target, onCancel = { confirm = false }) { confirm = false; vm.deleteTracks(target); sel = emptySet(); picking = false }

    Column(Modifier.fillMaxSize()) {
        if (picking) SelectionBar(sel.size, list.size, onAll = { sel = if (sel.size == list.size) emptySet() else list.map { it.id }.toSet() }) { picking = false; sel = emptySet() }
        else TopBar("Canciones ocultas", leading = { BackBtn(onBack) }, actions = {
            if (list.isNotEmpty()) TextButton({ picking = true }) { Text("Elegir", color = Fg) }
        })
        if (list.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(48.dp), tint = Tx2)
                Spacer(Modifier.height(12.dp))
                Text("No tienes canciones ocultas", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("Mantén pulsada una canción y toca «Ocultar» para esconderla de tu biblioteca.", color = Tx2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
        } else {
            Text("${plural(list.size, "canción oculta", "canciones ocultas")}", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 20.dp, bottom = 4.dp))
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 12.dp)) {
                items(list, key = { it.id }) { t ->
                    val on = t.id in sel
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (on) Blue.copy(0.14f) else Color.Transparent)
                            .softClick(RoundedCornerShape(20.dp), enabled = picking) { sel = if (on) sel - t.id else sel + t.id }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (picking) { SelectMark(on); Spacer(Modifier.width(12.dp)) }
                        Cover(t, Modifier.size(50.dp), RoundedCornerShape(16.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Tx2, fontSize = 13.sp)
                        }
                        if (!picking) IconButton({ vm.restoreTracks(listOf(t)) }) { Icon(Icons.Rounded.Visibility, "Restaurar", tint = Tx2) }
                    }
                }
            }
            // Acciones abajo: restaurar y borrar (de todas, o solo de las elegidas).
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { vm.restoreTracks(target); sel = emptySet(); picking = false },
                    enabled = target.isNotEmpty(), modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Color.White)
                ) {
                    Icon(Icons.Rounded.Visibility, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (picking) "Restaurar (${chosen.size})" else "Restaurar canciones", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { confirm = true },
                    enabled = target.isNotEmpty(), modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White)
                ) {
                    Icon(Icons.Rounded.Delete, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (picking) "Borrar (${chosen.size})" else "Borrar", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Alerta de duplicados: se muestra al abrir la app si hay canciones repetidas.
 * "Omitir" no vuelve a avisar de esos grupos; "Borrar" elimina las copias sobrantes (pide permiso al sistema).
 */
@Composable
fun DuplicatesDialog(vm: PlayerVM) {
    val groups = vm.dupGroups
    if (groups.isEmpty()) return
    val extras = groups.flatMap { it.extras }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        DeleteDialog(extras, onCancel = { confirm = false }) { confirm = false; vm.deleteDuplicateExtras() }
        return
    }
    OAlertDialog(
        onDismissRequest = { },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.ContentCopy, null, tint = Blue) },
        title = { Text("Posibles duplicados", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    "Encontré ${plural(groups.size, "grupo", "grupos")} de archivos con el mismo título, artista, álbum y duración casi igual. " +
                        "Pueden ser la misma grabación repetida, pero no está verificado. Revisa la lista: de cada grupo se conserva el de " +
                        "mayor calidad medida y se borran ${plural(extras.size, "archivo", "archivos")} del teléfono.",
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(groups, key = { it.sig }) { g ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(g.keep.title, color = Fg, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Se conserva: ${dupInfo(g.keep)}", fontSize = 12.sp, color = Green, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            g.extras.forEach { e -> Text("Se borra: ${dupInfo(e)}", fontSize = 12.sp, color = Danger, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        },
        confirmButton = { DialogAction({ confirm = true }) { Text("Revisar y borrar", color = Danger, fontWeight = FontWeight.Bold) } },
        dismissButton = { DialogAction({ vm.skipDuplicates() }) { Text("Omitir", color = Fg) } }
    )
}

/** Descripción corta de un archivo: formato, calidad medida (si la hay), tamaño y carpeta. */
private fun dupInfo(t: Track): String {
    val ext = t.path.substringAfterLast('.', "").uppercase().ifEmpty { "?" }
    val q = HiRes.peek(t.id)
    val qs = when {
        q == null -> ""
        q.hiRes -> " · Hi-Res ${q.bits} bit/${q.sampleRate / 1000} kHz"
        q.lossless -> " · sin pérdida ${q.bits} bit/${q.sampleRate / 1000} kHz"
        else -> ""
    }
    val br = if (t.durationMs > 0) " · ${(t.size * 8 / (t.durationMs / 1000) / 1000)} kbps" else ""
    return "$ext$qs$br · ${"%.1f".format(t.size / 1048576f)} MB · ${t.folderName}"
}


/**
 * Barra de acciones que aparece abajo mientras hay canciones seleccionadas:
 * mismas cinco acciones que la hoja, aplicadas a todas las elegidas.
 */
@Composable
fun SelectionActions(vm: PlayerVM) {
    val sel = vm.selected
    if (sel.isEmpty()) return
    val a = LocalActions.current
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    if (confirm) DeleteDialog(sel, onCancel = { confirm = false }) { confirm = false; val l = sel; vm.clearSelect(); vm.deleteTracks(l) }
    androidx.activity.compose.BackHandler { vm.clearSelect() }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
            .background(Card2)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.clearSelect() }) { Icon(Icons.Rounded.Close, "Cancelar selección") }
            Text("${sel.size} seleccionadas", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            TextButton({ vm.selectAll(vm.tracks) }) { Text("Todas", color = Fg) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
            QuickAction(Icons.Rounded.PlaylistAdd, "Agregar a", modifier = Modifier.weight(1f)) { val l = sel; vm.clearSelect(); a.addToList(l) }
            QuickAction(Icons.Rounded.PlaylistPlay, "Reproducir a continuación", modifier = Modifier.weight(1.25f)) { sel.reversed().forEach { vm.playNext(it) }; vm.clearSelect() }
            QuickAction(Icons.Rounded.CloudUpload, "Subir a la nube", modifier = Modifier.weight(1f)) {
                val l = sel
                if (!CloudAuth.signedIn) a.push(Route.Cloud) else uploadToCloud(ctx, l)
                vm.clearSelect()
            }
            QuickAction(Icons.Rounded.Wifi, "RMusic Share", modifier = Modifier.weight(1.1f)) {
                val l = sel.toList(); vm.clearSelect()
                ShareService.enviar(ctx, l); a.push(Route.Share)
            }
            QuickAction(Icons.Rounded.VisibilityOff, "Ocultar", modifier = Modifier.weight(1f)) { val l = sel; vm.clearSelect(); vm.hideTracks(l) }
            QuickAction(Icons.Rounded.Delete, "Borrar", modifier = Modifier.weight(1f)) { confirm = true }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}
