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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import java.io.File

/**
 * Panel de actualizaciones: consulta la última versión publicada, la descarga y abre el instalador del teléfono.
 *
 * Antes no existía este panel y, además, cada construcción de GitHub Actions firmaba con una clave distinta,
 * así que Android rechazaba la actualización ("Aplicación no instalada"). Ahora la app avisa de lo que pasa
 * y las construcciones comparten una firma fija.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(currentVersion: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ciclo = LocalLifecycleOwner.current

    var checking by remember { mutableStateOf(true) }
    var release by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progreso by remember { mutableStateOf<Float?>(null) }
    var descargado by remember { mutableStateOf<File?>(null) }
    var permisoOk by remember { mutableStateOf(UpdateChecker.canInstall(ctx)) }

    // Al volver de los ajustes del sistema se vuelve a mirar si ya se puede instalar.
    LaunchedEffect(ciclo) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) permisoOk = UpdateChecker.canInstall(ctx) }
        ciclo.lifecycle.addObserver(obs)
    }

    LaunchedEffect(Unit) {
        val r = UpdateChecker.latest()
        release = r
        checking = false
        if (r == null) error = "No se pudo consultar la última versión. Revisa tu conexión a internet."
    }

    OBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            Text("Actualizaciones", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("Instalada: $currentVersion", color = Tx2, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            when {
                checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = Fg)
                    Spacer(Modifier.width(10.dp))
                    Text("Buscando la última versión…", color = Tx2, fontSize = 13.sp)
                }
                error != null -> Text(error!!, color = Color(0xFFFF8A80), fontSize = 13.sp)
                release != null && !UpdateChecker.isNewer(release!!.version, currentVersion) -> Column {
                    Text("Ya tienes la última versión (${release!!.version}).", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Cuando haya una nueva aparecerá aquí y podrás instalarla sin salir de la app.", color = Tx2, fontSize = 13.sp)
                }
                release != null -> Column {
                    Text("Nueva versión ${release!!.version}", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                    if (release!!.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            release!!.notes.take(1200), color = Tx2, fontSize = 13.sp,
                            modifier = Modifier.height(180.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    if (!permisoOk) {
                        Text("Para instalarla, Android pide permiso: activa \"Instalar apps desconocidas\" para RMusic.", color = Tx2, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { UpdateChecker.requestInstallPermission(ctx) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
                        ) { Text("Dar permiso") }
                    } else if (descargado == null) {
                        Button(
                            onClick = {
                                scope.launch {
                                    error = null
                                    progreso = 0f
                                    val f = UpdateChecker.download(ctx, release!!.apkUrl) { progreso = it }
                                    progreso = null
                                    if (f == null) error = "No se pudo descargar la actualización. Inténtalo de nuevo con internet."
                                    else descargado = f
                                }
                            },
                            enabled = progreso == null,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
                        ) { Text("Descargar e instalar") }
                    } else {
                        Button(
                            onClick = { if (!UpdateChecker.install(ctx, descargado!!)) error = "No se pudo abrir el instalador del teléfono." },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
                        ) { Text("Abrir instalador") }
                    }
                    progreso?.let { p ->
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text("Descargando… ${(p * 100).toInt()}%", color = Tx2, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Si Android dice \"Aplicación no instalada\", la versión instalada se firmó con otra clave: " +
                    "desinstala RMusic una vez e instala esta. A partir de ahí las actualizaciones se instalan solas.",
                color = Tx2, fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onDismiss) { Text("Cerrar") }
        }
    }
}

/** Ayuda para las pruebas: el panel no depende de nada más que de [UpdateChecker]. */
internal fun contextoParaPruebas(ctx: Context): Context = ctx.applicationContext
