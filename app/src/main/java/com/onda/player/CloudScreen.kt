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

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.onda.player

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Danger = Color(0xFFFF5A52)

private fun Context.activity(): Activity? { var c = this; while (c is android.content.ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

/**
 * Inicio de sesión en dos pasos: (1) Credential Manager identifica la cuenta, (2) AuthorizationClient pide el permiso
 * de Drive (`drive.file`) y entrega el accessToken. `onResult(null)` = éxito; si no, el texto del error.
 */
@Composable
fun rememberCloudSignIn(onResult: (String?) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var who by remember { mutableStateOf("" to "") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            when (val o = CloudAuth.finishConsent(ctx, r.data)) {
                is CloudAuth.Outcome.Granted -> { CloudAuth.onGranted(ctx, o, who.first, who.second); onResult(null) }
                is CloudAuth.Outcome.Failed -> onResult(o.error.message)
                is CloudAuth.Outcome.NeedsConsent -> onResult("Google pide un permiso más. Inténtalo otra vez.")
            }
        } else onResult("Cancelaste el permiso de Drive.")
    }
    return remember(ctx) {
        {
            scope.launch {
                val act = ctx.activity()
                if (act == null) { onResult("No se pudo abrir Google desde aquí."); return@launch }
                val id = CloudAuth.signInWithGoogle(act)
                id.onFailure { onResult((it as? CloudException)?.error?.message ?: it.message); return@launch }
                who = id.getOrThrow()
                when (val o = CloudAuth.authorize(ctx)) {
                    is CloudAuth.Outcome.Granted -> { CloudAuth.onGranted(ctx, o, who.first, who.second); onResult(null) }
                    is CloudAuth.Outcome.NeedsConsent -> launcher.launch(IntentSenderRequest.Builder(o.sender).build())
                    is CloudAuth.Outcome.Failed -> onResult(o.error.message)
                }
            }
            Unit
        }
    }
}

/** Sube las canciones dadas si hay sesión; si no, avisa. Devuelve true si se encolaron. */
fun uploadToCloud(ctx: Context, tracks: List<Track>): Boolean {
    if (!CloudAuth.signedIn) {
        Toast.makeText(ctx, "Inicia sesión en Ajustes > Cuenta y nube para subir canciones.", Toast.LENGTH_LONG).show()
        return false
    }
    val n = CloudQueue.enqueue(ctx, tracks)
    if (n == 0) Toast.makeText(ctx, if (tracks.size == 1) "Esa canción ya está en la nube." else "Esas canciones ya están en la nube.", Toast.LENGTH_SHORT).show()
    else {
        CloudUploader.schedule(ctx)
        Toast.makeText(ctx, if (n == 1) "Subiendo 1 canción a tu Drive…" else "Subiendo $n canciones a tu Drive…", Toast.LENGTH_SHORT).show()
    }
    return n > 0
}

/** Estado de una descarga desde la nube. */
private data class Down(val done: Long = 0, val total: Long = 0, val finished: Boolean = false, val error: String? = null)

@Composable
fun CloudScreen(vm: PlayerVM, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmOut by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }                       // 0 subidas, 1 mi nube
    var remote by remember { mutableStateOf<List<CloudFile>?>(null) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var loadingRemote by remember { mutableStateOf(false) }
    val downloads = remember { mutableStateMapOf<String, Down>() }
    val signIn = rememberCloudSignIn { err -> busy = false; message = err }
    val items = CloudQueue.items
    val pending = items.count { it.state == CloudItem.QUEUED || it.state == CloudItem.UPLOADING }
    val done = items.count { it.state == CloudItem.DONE }
    val failed = items.count { it.state == CloudItem.FAILED }

    // ── respaldo de datos en la nube ──
    var backupBusy by remember { mutableStateOf(false) }
    var backupMsg by remember { mutableStateOf<String?>(null) }
    var backupOk by remember { mutableStateOf(true) }
    var backupAt by remember { mutableStateOf<Long?>(null) }
    var confirmImport by remember { mutableStateOf(false) }
    fun errText(t: Throwable) = (t as? CloudException)?.error?.message ?: t.message ?: "Error inesperado"

    fun loadBackupInfo() {
        if (!CloudAuth.signedIn) return
        scope.launch { CloudUploader.api(ctx).backupInfo().onSuccess { backupAt = it?.takeIf { t -> t > 0 } } }
    }

    fun exportToCloud() {
        if (backupBusy) return
        backupBusy = true; backupMsg = null
        scope.launch {
            val r = runCatching { DataBackup.toJson(ctx) }.fold({ CloudUploader.api(ctx).uploadBackup(it) }, { Result.failure(it) })
            r.onSuccess { t -> backupOk = true; backupMsg = "Respaldo guardado en tu Drive."; backupAt = if (t > 0) t else System.currentTimeMillis() }
                .onFailure { backupOk = false; backupMsg = errText(it) }
            backupBusy = false
        }
    }

    fun importFromCloud() {
        if (backupBusy) return
        backupBusy = true; backupMsg = null
        scope.launch {
            CloudUploader.api(ctx).downloadBackup()
                .mapCatching { DataBackup.restoreFromJson(ctx, it) }
                .onSuccess { backupOk = true; backupMsg = "Respaldo restaurado desde tu Drive."; vm.refreshAll() }
                .onFailure {
                    backupOk = false
                    backupMsg = if ((it as? CloudException)?.error is CloudError.NotFound) "Todavía no hay ningún respaldo en tu nube. Primero usa \"Exportar a la nube\"." else errText(it)
                }
            backupBusy = false
        }
    }

    fun loadRemote() {
        if (!CloudAuth.signedIn || loadingRemote) return
        loadingRemote = true; remoteError = null
        scope.launch {
            CloudUploader.api(ctx).list()
                .onSuccess { remote = it }
                .onFailure { remoteError = (it as? CloudException)?.error?.message ?: it.message }
            loadingRemote = false
        }
    }

    fun download(f: CloudFile) {
        if (downloads[f.id]?.let { !it.finished && it.error == null } == true) return
        downloads[f.id] = Down(0, f.size)
        scope.launch {
            val api = CloudUploader.api(ctx)
            api.download(f) { d, t -> downloads[f.id] = Down(d, t) }
                .mapCatching { file -> api.importToLibrary(file).getOrThrow() }
                .onSuccess { downloads[f.id] = Down(f.size, f.size, finished = true); vm.refreshAll(); Toast.makeText(ctx, "\"${f.name}\" ya está en tu biblioteca.", Toast.LENGTH_SHORT).show() }
                .onFailure { downloads[f.id] = Down(error = (it as? CloudException)?.error?.message ?: it.message ?: "Falló la descarga") }
        }
    }

    // ── compartir toda mi nube por enlace ──
    var shareBusy by remember { mutableStateOf(false) }
    var shareMsg by remember { mutableStateOf<String?>(null) }
    var shareOk by remember { mutableStateOf(true) }
    var confirmShare by remember { mutableStateOf(false) }

    fun shareAllCloud() {
        if (shareBusy) return
        shareBusy = true; shareMsg = null
        scope.launch {
            CloudUploader.api(ctx).shareAll { d, t -> shareMsg = "Preparando enlace… $d de $t"; shareOk = true }
                .onSuccess { id ->
                    shareOk = true; shareMsg = "Listo. Elige con quién compartirlo."
                    val link = PublicDrive.linkFor(id)
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, "Te comparto mis canciones de RMusic. Abre RMusic > Ajustes > Cuenta y nube > Descargar de un enlace y pega esto:\n$link")
                    }
                    runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Compartir mi nube").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                .onFailure { shareOk = false; shareMsg = errText(it) }
            shareBusy = false
        }
    }

    // ── recibir una nube que otro compartió (no pide sesión) ──
    var linkText by remember { mutableStateOf("") }
    var recvBusy by remember { mutableStateOf(false) }
    var recvMsg by remember { mutableStateOf<String?>(null) }
    var recvSongs by remember { mutableStateOf<List<SharedSong>?>(null) }
    val recvDown = remember { mutableStateMapOf<String, Down>() }
    var recvAllBusy by remember { mutableStateOf(false) }

    fun readLink() {
        if (recvBusy) return
        recvBusy = true; recvMsg = null; recvSongs = null; recvDown.clear()
        scope.launch {
            PublicDrive(ctx).readIndex(linkText)
                .onSuccess { recvSongs = it; recvMsg = if (it.isEmpty()) "Esa nube compartida no tiene canciones." else null }
                .onFailure { recvMsg = errText(it) }
            recvBusy = false
        }
    }

    suspend fun receiveOne(song: SharedSong) {
        recvDown[song.id] = Down(0, song.size)
        val pub = PublicDrive(ctx); val api = CloudUploader.api(ctx)
        pub.download(song) { d, t -> recvDown[song.id] = Down(d, t) }
            .mapCatching { f -> api.importToLibrary(f).getOrThrow() }
            .onSuccess { recvDown[song.id] = Down(song.size, song.size, finished = true) }
            .onFailure { recvDown[song.id] = Down(error = errText(it)) }
    }

    fun receiveAll() {
        val list = recvSongs ?: return
        if (recvAllBusy) return
        recvAllBusy = true
        scope.launch {
            for (song in list) { if (recvDown[song.id]?.finished == true) continue; receiveOne(song) }
            vm.refreshAll()
            val ok = list.count { recvDown[it.id]?.finished == true }
            Toast.makeText(ctx, if (ok == list.size) "Listo: $ok canciones en tu biblioteca." else "$ok de ${list.size} descargadas. Reintenta las que fallaron.", Toast.LENGTH_LONG).show()
            recvAllBusy = false
        }
    }

    LaunchedEffect(CloudAuth.signedIn) { loadBackupInfo() }
    LaunchedEffect(Unit) { CloudQueue.load(ctx); if (CloudAuth.signedIn && CloudQueue.pending > 0) CloudUploader.schedule(ctx) }
    LaunchedEffect(tab, CloudAuth.signedIn) { if (tab == 1 && remote == null) loadRemote() }
    LaunchedEffect(done) { if (done > 0 && remote != null) remote = null.also { if (tab == 1) loadRemote() } }

    if (confirmImport) OAlertDialog(
        onDismissRequest = { confirmImport = false },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.CloudDownload, null) },
        title = { Text("¿Importar de la nube?") },
        text = { Text("Se reemplazarán tus listas, favoritos, historial, marcadores y ajustes de este teléfono por los del respaldo guardado en tu Drive. Tus canciones no se tocan.") },
        confirmButton = { TextButton({ confirmImport = false; importFromCloud() }) { Text("Importar", color = Danger) } },
        dismissButton = { TextButton({ confirmImport = false }) { Text("Cancelar", color = Fg) } },
    )

    if (confirmShare) OAlertDialog(
        onDismissRequest = { confirmShare = false },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.Share, null) },
        title = { Text("¿Compartir toda tu nube?") },
        text = { Text("Todas las canciones de \"${DriveApi.FOLDER_NAME}\" quedarán accesibles para cualquiera que tenga el enlace. No se comparte el resto de tu Drive. Puedes dejar de compartir borrando las canciones de tu Drive.") },
        confirmButton = { TextButton({ confirmShare = false; shareAllCloud() }) { Text("Compartir", color = Danger) } },
        dismissButton = { TextButton({ confirmShare = false }) { Text("Cancelar", color = Fg) } },
    )

    if (confirmOut) OAlertDialog(
        onDismissRequest = { confirmOut = false },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.Logout, null) },
        title = { Text("¿Cerrar sesión?") },
        text = { Text("Se vacía la cola de subida de este teléfono. Lo que ya está en tu Drive se queda ahí.") },
        confirmButton = { TextButton({ confirmOut = false; CloudUploader.cancel(ctx); remote = null; scope.launch { CloudAuth.signOut(ctx) } }) { Text("Cerrar sesión", color = Danger) } },
        dismissButton = { TextButton({ confirmOut = false }) { Text("Cancelar", color = Fg) } },
    )

    Column(Modifier.fillMaxSize()) {
        TopBar("Cuenta y nube", leading = { BackBtn(onBack) })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (CloudAuth.signedIn) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff, null, Modifier.size(30.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (CloudAuth.signedIn) CloudAuth.name.ifBlank { "Sesión iniciada" } else "Sin sesión", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Text(
                                if (CloudAuth.signedIn) CloudAuth.email else "Puedes usar RMusic sin cuenta. Inicia sesión solo para guardar canciones en tu Google Drive.",
                                color = Tx2, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (CloudAuth.signedIn) {
                        OButton({ confirmOut = true }, Modifier.fillMaxWidth().height(48.dp)) { Icon(Icons.Rounded.Logout, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Cerrar sesión") }
                    } else {
                        OButton({ busy = true; message = null; signIn() }, Modifier.fillMaxWidth().height(48.dp), accent = true, enabled = !busy) {
                            Icon(Icons.Rounded.AccountCircle, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (busy) "Abriendo Google…" else "Iniciar sesión con Google")
                        }
                    }
                    message?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Danger, fontSize = 13.sp) }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Link, null, Modifier.size(26.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Descargar de un enlace", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text("Para canciones que alguien compartió contigo. No necesitas iniciar sesión.", color = Tx2, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = linkText, onValueChange = { linkText = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Pega aquí el enlace de Drive") },
                        trailingIcon = { if (linkText.isNotBlank()) IconButton({ linkText = ""; recvSongs = null; recvMsg = null }) { Icon(Icons.Rounded.Close, "Borrar") } },
                    )
                    Spacer(Modifier.height(10.dp))
                    OButton({ readLink() }, Modifier.fillMaxWidth().height(48.dp), accent = true, enabled = !recvBusy && linkText.isNotBlank()) {
                        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (recvBusy) "Buscando…" else "Ver canciones")
                    }
                    recvMsg?.let { Spacer(Modifier.height(10.dp)); Text(it, color = Danger, fontSize = 13.sp) }
                    recvSongs?.takeIf { it.isNotEmpty() }?.let { list ->
                        Spacer(Modifier.height(12.dp))
                        val okN = list.count { recvDown[it.id]?.finished == true }
                        Text("${list.size} canciones" + if (okN > 0) " · $okN en tu biblioteca" else "", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        OButton({ receiveAll() }, Modifier.fillMaxWidth().height(48.dp), accent = true, enabled = !recvAllBusy) {
                            Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (recvAllBusy) "Descargando…" else "Descargar todas")
                        }
                        Spacer(Modifier.height(8.dp))
                        list.forEach { sg ->
                            val d = recvDown[sg.id]
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (d?.finished == true) Icons.Rounded.CheckCircle else Icons.Rounded.MusicNote, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(sg.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val active = d != null && !d.finished && d.error == null
                                    Text(
                                        when { d?.error != null -> d.error; d?.finished == true -> "En tu biblioteca"; active -> "Descargando… ${if (d!!.total > 0) (d.done * 100 / d.total).toInt() else 0}%"; else -> mb(sg.size) },
                                        color = if (d?.error != null) Danger else Tx2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (d?.finished != true && (d == null || d.error != null)) OIconButton({ scope.launch { receiveOne(sg); vm.refreshAll() } }) { Icon(Icons.Rounded.CloudDownload, "Descargar", Modifier.size(20.dp)) }
                            }
                        }
                    }
                }
            }
            if (!CloudAuth.signedIn) {
                item {
                    Text(
                        "Tus canciones se guardan en la carpeta \"${DriveApi.FOLDER_NAME}\" de tu propio Google Drive y cuentan en tu espacio gratuito de Google. " +
                            "RMusic solo puede ver los archivos que él mismo crea, nunca el resto de tu Drive.",
                        color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            } else {
                item {
                    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CloudSync, null, Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Respaldo en la nube", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(
                                    backupAt?.let { "Último respaldo: " + android.text.format.DateFormat.format("d MMM yyyy, HH:mm", it) } ?: "Aún no hay respaldo en tu Drive.",
                                    color = Tx2, fontSize = 12.sp
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Guarda tus listas, favoritos, historial, marcadores, ecualizador y ajustes en tu Drive para llevarlos a otro teléfono. No incluye las canciones.", color = Tx2, fontSize = 12.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OButton({ exportToCloud() }, Modifier.weight(1f).height(48.dp), accent = true, enabled = !backupBusy) {
                                Icon(Icons.Rounded.CloudUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (backupBusy) "Trabajando…" else "Exportar")
                            }
                            OButton({ confirmImport = true }, Modifier.weight(1f).height(48.dp), enabled = !backupBusy) {
                                Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Importar")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OButton({ confirmShare = true }, Modifier.fillMaxWidth().height(48.dp), enabled = !shareBusy) {
                            Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (shareBusy) "Preparando…" else "Compartir toda mi nube")
                        }
                        shareMsg?.let { Spacer(Modifier.height(10.dp)); Text(it, color = if (shareOk) Tx2 else Danger, fontSize = 13.sp) }
                        backupMsg?.let { Spacer(Modifier.height(10.dp)); Text(it, color = if (backupOk) Tx2 else Danger, fontSize = 13.sp) }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(tab == 0, { tab = 0 }, { Text("Subidas" + if (pending > 0) " ($pending)" else "") }, Modifier.weight(1f))
                        FilterChip(tab == 1, { tab = 1 }, { Text("Mi nube" + (remote?.let { " (${it.size})" } ?: "")) }, Modifier.weight(1f))
                    }
                }
                if (tab == 0) {
                    item {
                        Text("Para subir: abre el menú de una canción o selecciona varias y elige \"Subir a la nube\".", color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                    if (items.isNotEmpty()) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    buildString { append("Cola"); if (pending > 0) append(" · $pending pendientes"); if (done > 0) append(" · $done subidas"); if (failed > 0) append(" · $failed con error") },
                                    color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
                                )
                                if (failed > 0) TextButton({ CloudQueue.retryFailed(ctx); CloudUploader.schedule(ctx) }) { Text("Reintentar", color = Fg) }
                                if (done > 0) TextButton({ CloudQueue.clearFinished(ctx) }) { Text("Limpiar", color = Fg) }
                            }
                        }
                        items(items, key = { "u${it.trackId}" }) { it -> CloudRow(it, onRemove = { if (it.state != CloudItem.UPLOADING) CloudQueue.remove(ctx, it.trackId) }) }
                    }
                } else {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Carpeta \"${DriveApi.FOLDER_NAME}\" en tu Drive", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton({ loadRemote() }, enabled = !loadingRemote) { Text(if (loadingRemote) "Cargando…" else "Actualizar", color = Fg) }
                        }
                    }
                    remoteError?.let { e -> item { Text(e, color = Danger, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp)) } }
                    val list = remote
                    if (list != null && list.isEmpty() && remoteError == null) item { Text("Todavía no hay canciones en tu nube. Sube alguna desde su menú.", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
                    if (list != null) items(list, key = { "r${it.id}" }) { f -> RemoteRow(f, downloads[f.id]) { download(f) } }
                }
            }
        }
    }
}

private fun mb(b: Long) = if (b <= 0) "" else if (b >= 1_048_576) "%.1f MB".format(b / 1_048_576.0) else "${b / 1024} KB"

@Composable
private fun RemoteRow(f: CloudFile, d: Down?, onDownload: () -> Unit) {
    val active = d != null && !d.finished && d.error == null
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (d?.finished == true) Icons.Rounded.CheckCircle else Icons.Rounded.MusicNote, null, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        d?.error != null -> d.error
                        d?.finished == true -> "En tu biblioteca"
                        active -> "Descargando… ${if (d!!.total > 0) (d.done * 100 / d.total).toInt() else 0}%"
                        else -> mb(f.size)
                    },
                    color = if (d?.error != null) Danger else Tx2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            if (!active && d?.finished != true) OIconButton(onDownload) { Icon(Icons.Rounded.CloudDownload, "Descargar a mi biblioteca", Modifier.size(22.dp)) }
        }
        if (active) {
            Spacer(Modifier.height(8.dp))
            val p = if (d!!.total > 0) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().height(4.dp), color = Fg, trackColor = Fg.copy(0.15f))
        }
    }
}

@Composable
private fun CloudRow(it: CloudItem, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (it.state) { CloudItem.DONE -> Icons.Rounded.CloudDone; CloudItem.FAILED -> Icons.Rounded.ErrorOutline; CloudItem.UPLOADING -> Icons.Rounded.CloudUpload; else -> Icons.Rounded.Schedule },
                null, Modifier.size(22.dp), tint = if (it.state == CloudItem.FAILED) Danger else Fg
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(it.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when (it.state) {
                        CloudItem.DONE -> "Subida a tu Drive"
                        CloudItem.FAILED -> it.error.ifBlank { "No se pudo subir" }
                        CloudItem.UPLOADING -> "Subiendo… ${(it.progress * 100).toInt()}%"
                        else -> it.error.ifBlank { "En cola (se sube con conexión)" }
                    },
                    color = if (it.state == CloudItem.FAILED) Danger else Tx2, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            if (it.state != CloudItem.UPLOADING) OIconButton(onRemove) { Icon(Icons.Rounded.Close, "Quitar de la cola", Modifier.size(20.dp)) }
        }
        if (it.state == CloudItem.UPLOADING) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { it.progress }, Modifier.fillMaxWidth().height(4.dp), color = Fg, trackColor = Fg.copy(0.15f))
        }
    }
}
