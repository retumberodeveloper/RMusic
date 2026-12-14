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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable

/**
 * Lo unico que la pantalla principal necesita: la burbuja de arriba y el aviso. Se pone una vez, encima de todo, y se ocupa de
 * buscar actualizaciones al abrir la app.
 */
@Composable
internal fun UpdateOverlay(autoCheck: Boolean = true) {
    val context = LocalContext.current
    // La comprobacion al abrir la app se desactiva en las pruebas de interfaz: una prueba de pantalla no debe tocar la red.
    if (autoCheck) LaunchedEffect(Unit) { UpdateManager.check(context) }
    Box(Modifier.fillMaxWidth()) {
        if (UpdateManager.hasBubble) UpdateBubble(Modifier.align(Alignment.TopEnd))
        if (UpdateManager.promptVisible) UpdateDialog()
    }
}

/** Burbuja con el simbolo de actualizacion, arriba a la derecha. Con la descarga en marcha muestra el progreso como un anillo. */
@Composable
private fun UpdateBubble(modifier: Modifier) {
    val state = UpdateManager.state
    val label = when (state) {
        is UpdateState.Downloading -> "Descargando actualización ${(state.progress * 100).toInt()} %"
        is UpdateState.Failed -> "Error en la actualización"
        else -> "Actualización disponible"
    }
    Box(
        modifier.statusBarsPadding().padding(top = 8.dp, end = 12.dp).size(44.dp)
            .cardSurface(CircleShape, strong = true)
            .clickable { UpdateManager.showPrompt() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        if (state is UpdateState.Downloading) {
            CircularProgressIndicator(progress = { state.progress }, modifier = Modifier.size(34.dp), color = AccentBtn, strokeWidth = 3.dp)
        }
        Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(if (state is UpdateState.Downloading) 16.dp else 22.dp), tint = if (state is UpdateState.Failed) Tx2 else AccentBtn)
    }
}

/** Aviso de actualizacion: version, lo nuevo, y abajo "Descargar" y "Descargar más tarde". */
@Composable
private fun UpdateDialog() {
    val context = LocalContext.current
    val state = UpdateManager.state
    val update = when (state) {
        is UpdateState.Available -> state.update; is UpdateState.Downloading -> state.update; is UpdateState.Ready -> state.update
        is UpdateState.Installing -> state.update; is UpdateState.Failed -> state.update; else -> null
    }
    var needsPermission by remember { mutableStateOf(false) }
    // Al volver de la pantalla de permisos, si ya se concedio se limpia el aviso y se sigue con la instalacion sin pedir otro toque.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle, needsPermission) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && needsPermission && UpdateInstaller.canInstall(context)) {
                needsPermission = false
                UpdateManager.install(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    OAlertDialog(
        onDismissRequest = { UpdateManager.postpone(context) },
        containerColor = PopBg, titleContentColor = Fg, textContentColor = Tx2,
        icon = { Icon(Icons.Rounded.SystemUpdate, null) },
        title = { Text(if (update != null) "Hay una actualización disponible" else "Actualización") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (update != null) {
                    Text("RMusic ${update.version}", color = Fg, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text("Tamaño: ${formatMb(update.apkSizeBytes)}", fontSize = 12.sp)
                    Text("Lo nuevo", color = Fg, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    // Las notas son las del release de GitHub. Si el autor no escribio ninguna, se dice asi, no se inventa nada.
                    Text(update.notes.ifBlank { "Esta versión no incluye notas." }, fontSize = 13.sp)
                }
                when (state) {
                    is UpdateState.Downloading -> {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        Text("Descargando… ${(state.progress * 100).toInt()} %", fontSize = 12.sp)
                    }
                    is UpdateState.Ready -> Text("Descarga lista y verificada. Android te pedirá confirmar la instalación.", fontSize = 12.sp)
                    is UpdateState.Installing -> Text("Esperando la confirmación de Android…", fontSize = 12.sp)
                    is UpdateState.Failed -> Text(state.message, color = Fg, fontSize = 12.sp)
                    else -> {}
                }
                if (needsPermission) Text("Para instalar desde la app, permite «Instalar aplicaciones desconocidas» a RMusic en la pantalla que se abre y vuelve aquí.", color = Fg, fontSize = 12.sp)
            }
        },
        confirmButton = {
            val (text, enabled) = when (state) {
                is UpdateState.Available -> "Descargar" to true
                is UpdateState.Downloading -> "Descargando…" to false
                is UpdateState.Ready -> "Instalar" to true
                is UpdateState.Installing -> "Instalando…" to false
                is UpdateState.Failed -> (if (state.update != null) "Reintentar" else "Cerrar") to true
                else -> "Cerrar" to true
            }
            TextButton(enabled = enabled, onClick = {
                when (state) {
                    is UpdateState.Available, is UpdateState.Failed -> if (state is UpdateState.Failed && state.update == null) UpdateManager.dismissFailure() else UpdateManager.download(context)
                    is UpdateState.Ready -> if (!UpdateManager.install(context)) { needsPermission = true; context.startActivity(UpdateInstaller.permissionIntent(context)) }
                    else -> UpdateManager.postpone(context)
                }
            }) { Text(text, color = Fg) }
        },
        dismissButton = {
            if (state is UpdateState.Downloading) TextButton({ UpdateManager.cancelDownload() }) { Text("Cancelar descarga", color = Fg) }
            else if (state !is UpdateState.Installing) TextButton({ UpdateManager.postpone(context) }) { Text("Descargar más tarde", color = Fg) }
        },
    )
}

/** Siempre con coma decimal, como el resto de textos de la app, sin depender de la configuracion regional del telefono. */
internal fun formatMb(bytes: Long): String = "%.1f MB".format(java.util.Locale("es"), bytes / 1_048_576.0)
