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

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Hoja para exportar la canción que suena como vídeo: elegir tramo, tamaño y fotogramas,
 * ver el avance y dejarlo en la galería. El vídeo se arma con [ExportadorVideo].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportVideoSheet(track: Track, vm: PlayerVM, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val alcance = rememberCoroutineScope()
    val hoja = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var modo by remember { mutableStateOf(DuracionExport.COMPLETA) }
    var desdeMs by remember { mutableFloatStateOf(0f) }
    var hastaMs by remember { mutableFloatStateOf(track.durationMs.toFloat()) }
    var alto by remember { mutableFloatStateOf(1080f) }
    var fps by remember { mutableFloatStateOf(30f) }

    var exportando by remember { mutableStateOf(false) }
    var avance by remember { mutableFloatStateOf(0f) }
    var resultado by remember { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var exportador by remember { mutableStateOf<ExportadorVideo?>(null) }

    val tramo = tramoExport(track.durationMs, modo, desdeMs.toLong(), hastaMs.toLong())
    val ajustes = remember(modo, desdeMs, hastaMs, alto, fps) {
        AjustesVideo(
            ancho = if (alto >= 1080f) 1920 else 1280,
            alto = alto.toInt(),
            fps = fps.toInt(),
            desdeMs = tramo.first,
            hastaMs = tramo.second,
        )
    }
    val pesoMb = (bitrateVideo(ajustes.ancho, ajustes.alto, ajustes.fps).toLong() * ajustes.duracionMs / 8L / 1_000_000L) + 6L

    ModalBottomSheet(onDismissRequest = { if (!exportando) onClose() }, sheetState = hoja) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Exportar vídeo", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Spacer(Modifier.height(4.dp))
            Text(
                "Sale la portada, la letra palabra por palabra, la barra de progreso y la calidad del archivo.",
                fontSize = 13.sp, color = Color.White.copy(0.66f)
            )
            Spacer(Modifier.height(16.dp))

            Text("Duración", fontSize = 12.sp, color = Color.White.copy(0.55f))
            Spacer(Modifier.height(6.dp))
            Fila(Modifier.fillMaxWidth()) {
                DuracionExport.values().forEach { m ->
                    Chip(m.texto, modo == m) { modo = m }
                }
            }

            if (modo == DuracionExport.PERSONALIZADA) {
                Spacer(Modifier.height(12.dp))
                Text("Desde ${reloj(desdeMs.toLong())} hasta ${reloj(hastaMs.toLong())}", fontSize = 12.sp, color = Color.White.copy(0.7f))
                Slider(
                    value = desdeMs,
                    onValueChange = { v -> desdeMs = v.coerceAtMost(hastaMs - 5_000f) },
                    valueRange = 0f..track.durationMs.toFloat().coerceAtLeast(10_000f)
                )
                Slider(
                    value = hastaMs,
                    onValueChange = { v -> hastaMs = v.coerceAtLeast(desdeMs + 5_000f) },
                    valueRange = 0f..track.durationMs.toFloat().coerceAtLeast(10_000f)
                )
            }

            Spacer(Modifier.height(14.dp))
            Text("Tamaño", fontSize = 12.sp, color = Color.White.copy(0.55f))
            Spacer(Modifier.height(6.dp))
            Fila(Modifier.fillMaxWidth()) {
                Chip("720P", alto == 720f) { alto = 720f }
                Chip("1080P", alto == 1080f) { alto = 1080f }
            }

            Spacer(Modifier.height(14.dp))
            Text("Fotogramas", fontSize = 12.sp, color = Color.White.copy(0.55f))
            Spacer(Modifier.height(6.dp))
            Fila(Modifier.fillMaxWidth()) {
                Chip("30 FPS", fps == 30f) { fps = 30f }
                Chip("60 FPS", fps == 60f) { fps = 60f }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "${ajustes.etiqueta} · ${reloj(ajustes.duracionMs)} · ≈ $pesoMb MB",
                fontSize = 13.sp, color = Color.White.copy(0.8f), fontWeight = FontWeight.Medium
            )

            Spacer(Modifier.height(18.dp))
            when {
                exportando -> {
                    Text("Exportando… ${(avance * 100).toInt()} %", fontSize = 14.sp, color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { avance },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton({ exportador?.cancelado = true }) { Text("Cancelar") }
                }
                resultado != null -> {
                    Text("Listo. Guardado en Galería › Movies › RMusic.", fontSize = 14.sp, color = Color(0xFF4ADE80))
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Button({ resultado?.let { compartir(ctx, it) } }) { Text("Compartir") }
                        Spacer(Modifier.fillMaxWidth(0.04f))
                        TextButton({ onClose() }) { Text("Cerrar") }
                    }
                }
                else -> {
                    Button(
                        onClick = {
                            exportando = true
                            error = null
                            alcance.launch {
                                val r = runCatching {
                                    val letras = withContext(Dispatchers.IO) {
                                        runCatching {
                                            Lyrics.resolve(ctx, track, AppSettings.lyricsOnline, AppSettings.lyricsProviders())?.lines
                                        }.getOrNull().orEmpty()
                                    }
                                    val spec = withContext(Dispatchers.IO) { runCatching { readTrackAudioSpec(ctx, track) }.getOrNull() }
                                    val temporal = File(ctx.cacheDir, "export_${System.currentTimeMillis()}.mp4")
                                    val ex = ExportadorVideo(ctx)
                                    exportador = ex
                                    withContext(Dispatchers.IO) {
                                        ex.exportar(track, letras, spec, ajustes, temporal) { p -> avance = p }
                                    }
                                    withContext(Dispatchers.IO) { guardarEnGaleria(ctx, temporal) }
                                }
                                exportando = false
                                r.onSuccess { uri ->
                                    if (uri != null) resultado = uri else error = "No se pudo guardar el vídeo"
                                }.onFailure { e ->
                                    error = e.message ?: "No se pudo exportar"
                                }
                            }
                        },
                        enabled = !exportando,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Exportar vídeo") }
                }
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, fontSize = 12.sp, color = Color(0xFFF59E0B))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "La letra palabra por palabra solo aparece si la fuente la trae sincronizada; si no, se resalta el verso completo.",
                fontSize = 11.sp, color = Color.White.copy(0.45f)
            )
        }
    }
}

@Composable
private fun Fila(modifier: Modifier = Modifier, contenido: @Composable () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { contenido() }
}

@Composable
private fun Chip(texto: String, activo: Boolean, onClick: () -> Unit) {
    val fondo = if (activo) Color.White else Color.White.copy(0.10f)
    val tinta = if (activo) Color.Black else Color.White.copy(0.85f)
    Text(
        texto,
        color = tinta,
        fontSize = 13.sp,
        fontWeight = if (activo) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .background(fondo, RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    )
}

/** Deja el MP4 en la galería (o en la carpeta de la app en Android viejo) y devuelve dónde quedó. */
private fun guardarEnGaleria(ctx: Context, origen: File): Uri? {
    val nombre = "RMusic ${System.currentTimeMillis()}.mp4"
    if (Build.VERSION.SDK_INT >= 29) {
        val valores = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, nombre)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RMusic")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, valores) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { salida ->
            origen.inputStream().use { it.copyTo(salida) }
        }
        origen.delete()
        return uri
    }
    val carpeta = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "RMusic").apply { mkdirs() }
    val destino = File(carpeta, nombre)
    origen.copyTo(destino, overwrite = true)
    origen.delete()
    return runCatching { Uri.fromFile(destino) }.getOrNull()
}

private fun compartir(ctx: Context, uri: Uri) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, "Compartir vídeo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
