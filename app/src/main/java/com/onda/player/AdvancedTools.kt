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

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class TrackTags(
    val title: String,
    val artist: String,
    val album: String,
    val year: String,
)

private object TrackTagWriter {
    fun isEditableInMediaStore(track: Track): Boolean =
        track.uri.scheme == "content" && track.uri.authority == "media"

    suspend fun write(context: Context, track: Track, tags: TrackTags): Boolean = withContext(Dispatchers.IO) {
        if (!isEditableInMediaStore(track)) return@withContext false
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.TITLE, tags.title.trim())
            put(MediaStore.Audio.Media.ARTIST, tags.artist.trim())
            put(MediaStore.Audio.Media.ALBUM, tags.album.trim())
            put(MediaStore.Audio.Media.YEAR, tags.year.toIntOrNull()?.coerceIn(0, 9999) ?: 0)
        }
        try { context.contentResolver.update(track.uri, values, null, null) > 0 }
        catch (_: SecurityException) { false }
        catch (_: Exception) { false }
    }
}

@Composable
fun AdvancedToolsScreen(vm: PlayerVM, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var exportTarget by remember { mutableStateOf<Playlist?>(null) }
    var selectedTrack by remember { mutableStateOf<Track?>(null) }
    var pendingTags by remember { mutableStateOf<Pair<Track, TrackTags>?>(null) }
    var filterText by remember { mutableStateOf("") }
    var folderRules by remember { mutableStateOf(AppSettings.excludedFolderNames) }

    val exportM3u = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        val playlist = exportTarget
        exportTarget = null
        if (uri != null && playlist != null) scope.launch {
            val result = runCatching { PlaylistInterchange.export(context, uri, playlist, playlist.ids.mapNotNull(vm::track).associateBy { it.id }) }
            message = if (result.isSuccess) "Lista exportada: ${playlist.name}" else "No se pudo exportar la lista: ${result.exceptionOrNull()?.message ?: "error de escritura"}"
        }
    }
    val importM3u = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { PlaylistInterchange.import(context, uri, vm.allLibraryTracks()) }
            result.onSuccess { parsed ->
                if (parsed.ids.isEmpty()) message = "No se encontraron canciones reconocibles en esa lista."
                else {
                    val baseName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Lista importada"
                    vm.createPlaylist(baseName, parsed.ids)
                    message = "Importadas ${parsed.ids.size} canciones. ${parsed.unmatched} entradas no coincidieron con tu biblioteca."
                }
            }.onFailure { message = "No se pudo importar: ${it.message ?: "archivo inválido"}" }
        }
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { DataBackup.export(context, uri) }
            message = if (result.isSuccess) "Respaldo guardado correctamente." else "Error al guardar el respaldo: ${result.exceptionOrNull()?.message}"
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // La restauración reemplaza los datos guardados de RMusic; siempre se confirma antes.
        pendingRestoreUri = uri
    }
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingTags
        pendingTags = null
        if (result.resultCode == Activity.RESULT_OK && pending != null) scope.launch {
            val saved = TrackTagWriter.write(context, pending.first, pending.second)
            if (saved) {
                vm.refreshAll()
                message = "Etiquetas actualizadas."
            } else message = "Android no permitió guardar las etiquetas de este archivo."
        } else if (pending != null) message = "No se concedió permiso para editar el archivo."
    }

    selectedTrack?.let { track ->
        EditTagsDialog(track, onDismiss = { selectedTrack = null }) { tags ->
            selectedTrack = null
            if (!TrackTagWriter.isEditableInMediaStore(track)) {
                message = "Este archivo viene de una carpeta SAF. La edición directa de etiquetas no está disponible para ese proveedor."
            } else if (Build.VERSION.SDK_INT >= 30) {
                try {
                    pendingTags = track to tags
                    val request = MediaStore.createWriteRequest(context.contentResolver, listOf(track.uri))
                    writePermission.launch(IntentSenderRequest.Builder(request.intentSender).build())
                } catch (e: Exception) {
                    pendingTags = null
                    message = "No se pudo solicitar permiso de edición: ${e.message}"
                }
            } else {
                scope.launch {
                    val saved = TrackTagWriter.write(context, track, tags)
                    if (saved) { vm.refreshAll(); message = "Etiquetas actualizadas." }
                    else message = "Android no permitió editar este archivo en esta versión."
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Herramientas avanzadas", leading = { BackBtn(onBack) })
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AdvancedGroup("Listas de reproducción")
            Text("Importa y exporta listas M3U/M3U8. Al importar, RMusic intenta vincular cada entrada con toda la biblioteca, incluso las canciones ocultas.", color = Tx2, fontSize = 13.sp)
            Button(onClick = { importM3u.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain")) }, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(Icons.Rounded.ImportExport, null); Spacer(Modifier.size(8.dp)); Text("Importar lista M3U")
            }
            vm.playlists.forEach { playlist ->
                Row(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(Icons.Rounded.LibraryMusic, null, tint = Tx2)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(playlist.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${playlist.ids.size} canciones", color = Tx2, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        exportTarget = playlist
                        exportM3u.launch("${playlist.name.replace(Regex("[^A-Za-z0-9 _-]"), "_")}.m3u8")
                    }) { Text("Exportar") }
                }
            }

            AdvancedGroup("Editor de etiquetas")
            Text("Actualiza título, artista, álbum y año en el catálogo de Android para archivos MediaStore. Android marca el género como solo lectura en ese catálogo; tampoco se incrustan portadas ni se reescriben directamente todos los formatos de etiqueta.", color = Tx2, fontSize = 13.sp)
            OutlinedTextField(
                value = filterText, onValueChange = { filterText = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, leadingIcon = { androidx.compose.material3.Icon(Icons.Rounded.Search, null) },
                label = { Text("Buscar canción para editar") }
            )
            val matches = remember(vm.tracks, filterText) {
                val q = filterText.trim().lowercase()
                if (q.isBlank()) vm.tracks.take(12) else vm.tracks.filter {
                    it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
                }.take(30)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                matches.forEach { track ->
                    Row(
                        Modifier.fillMaxWidth().softClick(RoundedCornerShape(16.dp)) { selectedTrack = track }
                            .padding(vertical = 8.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Icon(Icons.Rounded.MusicNote, null, tint = Tx2)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(track.artist, color = Tx2, fontSize = 12.sp, maxLines = 1)
                        }
                        androidx.compose.material3.Icon(Icons.Rounded.Edit, "Editar", tint = Tx2)
                    }
                }
            }

            AdvancedGroup("Respaldo y restauración")
            Text("Guarda favoritos, listas, historial, estadísticas, preajustes del ecualizador y preferencias. Las canciones de audio no se copian.", color = Tx2, fontSize = 13.sp)
            Button(onClick = { exportBackup.launch("RMusic-respaldo.json") }, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(Icons.Rounded.Backup, null); Spacer(Modifier.size(8.dp)); Text("Crear respaldo")
            }
            TextButton(onClick = { importBackup.launch(arrayOf("application/json", "text/json", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(Icons.Rounded.SettingsBackupRestore, null); Spacer(Modifier.size(8.dp)); Text("Restaurar respaldo")
            }

            AdvancedGroup("Perfiles de audio por dispositivo")
            Text("RMusic guarda ajustes separados para Bluetooth, auriculares con cable, USB, HDMI y el altavoz del teléfono. Al cambiar la salida, carga el perfil correspondiente.", color = Tx2, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(Icons.Rounded.Bluetooth, null)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Cambio automático", fontWeight = FontWeight.Medium)
                    Text("Salida actual: ${Fx.profileName}", color = Tx2, fontSize = 12.sp)
                }
                androidx.compose.material3.Switch(checked = Fx.deviceProfilesEnabled, onCheckedChange = Fx::setDeviceProfilesEnabled)
            }

            AdvancedGroup("Normalización ReplayGain")
            Text("Lee ReplayGain de MP3 (ID3 TXXX) y FLAC (Vorbis Comments). Usa LoudnessEnhancer cuando está disponible; si no, solo atenúa. Se omite mientras el crossfade está activo porque ambos reproductores comparten la sesión de efectos.", color = Tx2, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(Icons.Rounded.Tune, null)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("ReplayGain", fontWeight = FontWeight.Medium)
                    Text("Puede no estar disponible en algunos dispositivos de audio.", color = Tx2, fontSize = 12.sp)
                }
                androidx.compose.material3.Switch(checked = AppSettings.replayGainEnabled, onCheckedChange = AppSettings::setReplayGainEnabled)
            }

            AdvancedGroup("Excluir carpetas")
            Text("Escribe una ruta o fragmento del nombre de carpeta por línea. Las coincidencias se ocultarán de la biblioteca; no se borran archivos.", color = Tx2, fontSize = 13.sp)
            OutlinedTextField(
                value = folderRules, onValueChange = { folderRules = it }, modifier = Modifier.fillMaxWidth(),
                minLines = 2, maxLines = 5, label = { Text("Ejemplo: /Ringtones/ o WhatsApp Audio") }
            )
            Button(onClick = {
                AppSettings.setExcludedFolderNames(folderRules)
                vm.refilter()
                message = "Filtros de carpetas guardados."
            }, modifier = Modifier.fillMaxWidth()) { Text("Guardar filtros") }

            AdvancedGroup("Android Auto")
            Text("El servicio de biblioteca expone canciones y categorías locales al navegador multimedia del vehículo. Android Auto debe estar instalado y aceptar la app; la disponibilidad depende del equipo y de sus reglas de compatibilidad.", color = Tx2, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
        }
    }

    pendingRestoreUri?.let { uri ->
        OAlertDialog(
            onDismissRequest = { pendingRestoreUri = null },
            title = { Text("Restaurar respaldo") },
            text = { Text("Esta acción reemplazará tus favoritos, listas, historial, estadísticas, ajustes y filtros actuales por los datos del respaldo. Los archivos de música no se borrarán. ¿Continuar?") },
            confirmButton = {
                DialogAction(onClick = {
                    pendingRestoreUri = null
                    scope.launch {
                        val result = runCatching { DataBackup.restore(context, uri) }
                        result.onSuccess {
                            AppSettings.reload(context)
                            Fx.reload(context)
                            vm.reloadUserData()
                            message = it
                        }.onFailure { message = "No se pudo restaurar: ${it.message ?: "archivo inválido"}" }
                    }
                }) { Text("Restaurar") }
            },
            dismissButton = { DialogAction(onClick = { pendingRestoreUri = null }) { Text("Cancelar") } }
        )
    }

    message?.let { text ->
        OAlertDialog(
            onDismissRequest = { message = null },
            title = { Text("RMusic") },
            text = { Text(text) },
            confirmButton = { DialogAction(onClick = { message = null }) { Text("Aceptar") } }
        )
    }
}

@Composable
private fun AdvancedGroup(title: String) {
    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun EditTagsDialog(track: Track, onDismiss: () -> Unit, onSave: (TrackTags) -> Unit) {
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var album by remember(track.id) { mutableStateOf(track.album) }
    var year by remember(track.id) { mutableStateOf(if (track.year > 0) track.year.toString() else "") }
    OAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editar etiquetas") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                OutlinedTextField(artist, { artist = it }, label = { Text("Artista") }, singleLine = true)
                OutlinedTextField(album, { album = it }, label = { Text("Álbum") }, singleLine = true)
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("Año") }, singleLine = true)
            }
        },
        confirmButton = {
            DialogAction(onClick = {
                onSave(TrackTags(title.ifBlank { track.title }, artist, album, year))
            }) { Text("Guardar") }
        },
        dismissButton = { DialogAction(onClick = onDismiss) { Text("Cancelar") } }
    )
}
