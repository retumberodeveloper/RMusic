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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * RMusic Share: pasar canciones a otro RMusic por la misma Wi-Fi. Dos pestañas:
 *  - Enviar: se eligen canciones (en la biblioteca, con selección múltiple) y se obtiene un código de 6 caracteres.
 *  - Recibir: se escribe el código del otro equipo, se ve lo que ofrece y se elige qué descargar.
 */
@Composable
fun ShareScreen(onBack: () -> Unit, vm: PlayerVM) {
    val ctx = LocalContext.current
    var pestana by rememberSaveable { mutableStateOf(if (ShareState.modo == ShareState.Modo.ENVIANDO) 0 else 1) }
    var codigoEscrito by rememberSaveable { mutableStateOf("") }
    val enMarcha = ShareState.modo == ShareState.Modo.ENVIANDO || ShareState.modo == ShareState.Modo.BUSCANDO || ShareState.modo == ShareState.Modo.RECIBIENDO

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("RMusic Share", leading = { BackBtn(onBack) })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, null, tint = Tx2)
                Spacer(Modifier.width(8.dp))
                Text("Pasa canciones a otro RMusic sin internet. Los dos equipos tienen que estar en la misma red Wi-Fi.", color = Tx2, fontSize = 12.sp)
            }
            if (!enMarcha) ChipRow(listOf("Enviar", "Recibir"), pestana) { pestana = it; ShareState.error = null }

            ShareState.error?.let {
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(18.dp), strong = true).padding(14.dp)) {
                    Text(it, fontSize = 13.sp)
                }
            }

            if (ShareState.modo == ShareState.Modo.ENVIANDO || (pestana == 0 && ShareState.modo == ShareState.Modo.TERMINADO && ShareState.enviando.isNotEmpty())) {
                PanelEnviando(ctx)
            } else if (ShareState.modo == ShareState.Modo.BUSCANDO || ShareState.modo == ShareState.Modo.RECIBIENDO ||
                (ShareState.modo == ShareState.Modo.TERMINADO && ShareState.ofrecidas.isNotEmpty())) {
                PanelRecibiendo(ctx)
            } else if (pestana == 0) {
                PanelElegir(ctx, vm, onBack)
            } else {
                PanelCodigo(ctx, codigoEscrito) { codigoEscrito = it }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ enviar

@Composable
private fun PanelElegir(ctx: android.content.Context, vm: PlayerVM, volver: () -> Unit) {
    val elegidas = vm.selected
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Elige qué compartir", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(
            "Ve a tu biblioteca, mantén pulsada una canción para seleccionar varias y toca «Compartir». También puedes elegir todas las que quieras desde aquí.",
            color = Tx2, fontSize = 12.sp
        )
        if (elegidas.isNotEmpty()) {
            val peso = elegidas.sumOf { it.size } / 1_048_576
            Text("${elegidas.size} canciones seleccionadas · ≈ $peso MB", fontWeight = FontWeight.Medium)
            Button(onClick = { val l = elegidas.toList(); vm.clearSelect(); ShareService.enviar(ctx, l) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Send, null); Spacer(Modifier.width(8.dp)); Text("Compartir ${elegidas.size} canciones")
            }
            TextButton({ vm.clearSelect() }) { Text("Quitar selección") }
        } else {
            Button(onClick = volver, modifier = Modifier.fillMaxWidth()) { Text("Ir a mi biblioteca") }
        }
    }
}

@Composable
private fun PanelEnviando(ctx: android.content.Context) {
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ShareState.modo == ShareState.Modo.ENVIANDO) {
            Text("Tu código", color = Tx2, fontSize = 12.sp)
            Text(
                ShareState.codigo.chunked(3).joinToString(" "),
                fontSize = 44.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp,
            )
            Text(ShareState.mensaje, color = Tx2, fontSize = 12.sp)
            val total = ShareState.bytesTotales.coerceAtLeast(1L)
            Text(
                if (ShareState.equiposConectados == 0) "Esperando al otro equipo…" else "${ShareState.equiposConectados} equipo(s) conectado(s)",
                fontWeight = FontWeight.Medium
            )
            LinearProgressIndicator(progress = { (ShareState.bytesEntregados.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${ShareState.bytesEntregados / 1_048_576} de ${ShareState.bytesTotales / 1_048_576} MB entregados", color = Tx2, fontSize = 12.sp)
        } else {
            Text("La sesión terminó.", fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(2.dp))
        Text("Compartiendo (${ShareState.enviando.size})", fontWeight = FontWeight.SemiBold)
        ShareState.enviando.forEach { o ->
            Text("${o.artista} — ${o.titulo}", fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        TextButton({ ShareService.parar(ctx); if (ShareState.modo != ShareState.Modo.ENVIANDO) ShareState.reiniciar() }) {
            Text(if (ShareState.modo == ShareState.Modo.ENVIANDO) "Dejar de compartir" else "Cerrar")
        }
    }
}

// ------------------------------------------------------------------------------------------------ recibir

@Composable
private fun PanelCodigo(ctx: android.content.Context, escrito: String, cambia: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Código del otro equipo", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text("En el otro teléfono abre RMusic › RMusic Share › Enviar y elige canciones. Te mostrará un código de 6 caracteres.", color = Tx2, fontSize = 12.sp)
        OutlinedTextField(
            value = escrito, onValueChange = { cambia(CodigoShare.normalizar(it)) },
            label = { Text("Código") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        )
        Button(onClick = { ShareService.recibir(ctx, escrito) }, enabled = CodigoShare.valido(escrito), modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp)); Text("Buscar")
        }
    }
}

@Composable
private fun PanelRecibiendo(ctx: android.content.Context) {
    val bajando = ShareState.hechas + ShareState.fallidas > 0 || ShareState.progresoCancion.any { it > 0f }
    val terminado = ShareState.modo == ShareState.Modo.TERMINADO
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(22.dp), strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ShareState.modo == ShareState.Modo.BUSCANDO) {
            Text("Buscando ${ShareState.codigo}…", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(ShareState.mensaje, color = Tx2, fontSize = 12.sp)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text(ShareState.equipoOrigen.ifBlank { "Otro equipo" }, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text(ShareState.mensaje, color = Tx2, fontSize = 12.sp)
            if (!bajando && !terminado) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ ShareState.elegidas.clear(); ShareState.elegidas.addAll(ShareState.ofrecidas.map { it.id }) }) { Text("Todas") }
                    TextButton({ ShareState.elegidas.clear() }) { Text("Ninguna") }
                }
            }
            ShareState.ofrecidas.forEachIndexed { i, o ->
                val marcada = o.id in ShareState.elegidas
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !bajando && !terminado) {
                            if (marcada) ShareState.elegidas.remove(o.id) else ShareState.elegidas.add(o.id)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!bajando && !terminado) Checkbox(checked = marcada, onCheckedChange = { if (it) ShareState.elegidas.add(o.id) else ShareState.elegidas.remove(o.id) })
                        else if (ShareState.progresoCancion.getOrNull(i) == 1f) Icon(Icons.Rounded.CheckCircle, null, tint = Tx2, modifier = Modifier.padding(end = 8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(o.titulo, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text("${o.artista} · ${o.bytes / 1_048_576} MB" + if (o.tieneLetra) " · con letra" else "", color = Tx2, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    val p = ShareState.progresoCancion.getOrNull(i) ?: 0f
                    if (marcada && p > 0f && p < 1f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                }
            }
            if (!bajando && !terminado) {
                Button(
                    onClick = { ShareService.descargar() },
                    enabled = ShareState.elegidas.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                ) { Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp)); Text("Descargar ${ShareState.elegidas.size}") }
            }
            if (terminado) Text("Las canciones están en Música › ${ShareService.CARPETA} y ya aparecen en tu biblioteca.", color = Tx2, fontSize = 12.sp)
        }
        TextButton({ ShareService.parar(ctx); ShareState.reiniciar() }) { Text(if (terminado) "Cerrar" else "Cancelar") }
    }
}
