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

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ───────────────────────── Ecualizador y efectos ─────────────────────────

@Composable
internal fun sliderColors() = SliderDefaults.colors(thumbColor = AccentBtn, activeTrackColor = AccentBtn, inactiveTrackColor = AccentBtn.copy(0.25f))

@Composable
fun AudioScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val deviceEffectsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Ecualizador y efectos", leading = { BackBtn(onBack) })
        if (!Fx.ready) {
            Text(
                "El procesamiento de audio se activa cuando empieza a sonar una canción. Tus ajustes se guardan y se aplican entonces.",
                color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
        }
        // ───── Ecualizador ─────
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ecualizador", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            OSwitch(Fx.eqOn, { Fx.setEqOn(it) }, enabled = Fx.eqAvail)
        }
        Text("Ecualizador DSP de RMusic · 10 bandas PCM · no depende del ecualizador del fabricante.", color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
        val allPresets = (Fx.presetNames + Fx.customPresets.keys.sorted()).distinct()
        val selectedPresetIndex = allPresets.indexOf(Fx.presetName).coerceAtLeast(0)
        var saving by remember { mutableStateOf(false) }
        if (saving) NameDialog("Guardar preajuste", "", { Fx.saveCustomPreset(it); saving = false }, { saving = false })
        Box(Modifier.padding(horizontal = 16.dp)) {
            ChipRow(allPresets, selectedPresetIndex) { index -> allPresets.getOrNull(index)?.let(Fx::setPreset) }
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ saving = true }, enabled = Fx.eqAvail) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Guardar como preajuste")
            }
            if (Fx.presetName in Fx.customPresets) {
                TextButton({ Fx.deleteCustomPreset(Fx.presetName) }) {
                    Icon(Icons.Rounded.Close, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Eliminar")
                }
            }
        }
        val range = (Fx.maxL - Fx.minL).coerceAtLeast(1)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Fx.levels.take(10).forEachIndexed { i, l ->
                Column(Modifier.width(31.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("%+.1f".format(l / 100f), fontSize = 10.sp, color = Tx2)
                    Spacer(Modifier.height(6.dp))
                    VSlider(
                        (l - Fx.minL).toFloat() / range,
                        { Fx.setLevel(i, Fx.minL + (it * range).toInt()) },
                        Modifier.height(200.dp).fillMaxWidth(), Fx.eqAvail
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(freqLabel(Fx.freqs.getOrElse(i) { 0 }), fontSize = 11.sp, color = Tx2)
                }
            }
        }
        Text(
            "Rango ${Fx.minL / 100} a ${Fx.maxL / 100} dB · 10 bandas de 31 Hz a 16 kHz",
            color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp)
        )
        TextButton({ Fx.resetEq() }, Modifier.padding(horizontal = 8.dp)) {
            Icon(Icons.Rounded.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Restablecer ecualizador")
        }

        // ───── Limitador ─────
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Limitador de picos", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("Siempre activo", fontSize = 12.sp, color = Tx2)
        }
        Text(
            "Evita que la música distorsione cuando el ecualizador, los graves o el volumen empujan la señal más de la cuenta. " +
                "Se ajusta solo en tiempo real y va lo último, justo en la salida de audio: no hay nada que configurar.",
            color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )
        LimitadorCard()
        Text(
            "Techo fijo ${"%+.1f".format(-1.0f)} dBFS · nada pasa de ahí",
            color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )

        // ───── Efectos ─────
        Text("Efectos", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp))
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FxBlock("Dolby Atmos · del dispositivo", Icons.Rounded.Headphones, Fx.sessionId > 0) {
                Text(
                    if (Fx.dolbyAtmosDetected)
                        "Se detectó un efecto Dolby/DAX en el sistema. La activación y sus modos dependen del panel del fabricante."
                    else
                        "No se detectó un efecto Dolby en esta sesión. RMusic puede abrir el panel del fabricante, pero no puede instalar ni simular una licencia Dolby Atmos.",
                    color = Tx2, fontSize = 12.sp
                )
                OButton({
                    val panel = Fx.deviceEffectControlIntent()
                    if (panel == null) {
                        Toast.makeText(context, "Inicia una canción para conectar el audio del dispositivo.", Toast.LENGTH_SHORT).show()
                    } else {
                        try {
                            deviceEffectsLauncher.launch(panel)
                        } catch (_: Exception) {
                            Toast.makeText(context, "Este dispositivo no ofrece un panel de efectos de audio.", Toast.LENGTH_LONG).show()
                        }
                    }
                }, Modifier.fillMaxWidth().height(44.dp), enabled = Fx.sessionId > 0) {
                    Text("Abrir panel de audio del dispositivo")
                }
            }
            FxBlock("Bass Boost · DSP RMusic", Icons.Rounded.Speaker, Fx.bassAvail) {
                Text("Realce de graves en PCM, centrado en 90 Hz. No utiliza el Bass Boost del sistema.", color = Tx2, fontSize = 12.sp)
                FxSlider("Intensidad", "${Fx.bassStr / 10}%", Fx.bassStr / 1000f, 0f..1f, Fx.bassAvail) { Fx.setBass((it * 1000).toInt()) }
            }
            FxBlock("Virtualizador", Icons.Rounded.Headphones, Fx.virtAvail) {
                FxSlider("Intensidad", "${Fx.virtStr / 10}%", Fx.virtStr / 1000f, 0f..1f, Fx.virtAvail && !Fx.hrtfActive) { Fx.setVirt((it * 1000).toInt()) }
                if (Fx.hrtfActive) Text("El virtualizador del sistema se pausa mientras HRTF está activo para evitar doble espacialización.", color = Tx2, fontSize = 11.sp)
            }
            FxBlock("HRTF binaural", Icons.Rounded.SurroundSound, Fx.hrtfAvailable) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activar HRTF medido", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    OSwitch(Fx.hrtfEnabled, { Fx.setHrtfEnabled(it) }, enabled = Fx.hrtfAvailable)
                }
                FxSlider("Intensidad", "${Fx.hrtfIntensity}%", Fx.hrtfIntensity / 100f, 0f..1f, Fx.hrtfAvailable && !Fx.audio8dEnabled) {
                    Fx.setHrtfIntensity((it * 100).toInt())
                }
                FxSlider("Ángulo virtual", "${Fx.hrtfWidthDegrees}°", (Fx.hrtfWidthDegrees - 30) / 90f, 0f..1f, Fx.hrtfAvailable && !Fx.audio8dEnabled) {
                    Fx.setHrtfWidthDegrees(30 + (it * 90).toInt())
                }
                Text(
                    if (Fx.hrtfAvailable && Fx.audio8dEnabled)
                        "Audio 8D está usando este mismo motor HRTF. La intensidad y el movimiento se controlan en el bloque Audio 8D; estos ajustes fijos quedan temporalmente en pausa y se restauran al apagarlo."
                    else if (Fx.hrtfAvailable)
                        "Usa respuestas de impulso medidas para simular dos altavoces virtuales delante de ti. Recomendado para auriculares estéreo. No requiere conexión ni seguimiento de cabeza y no es una HRTF personalizada. Solo procesa audio estéreo a 32, 44,1, 48, 88,2 o 96 kHz; en mono o en otras frecuencias queda en bypass. Al activarlo, se pausa la expansión M/S y el virtualizador del sistema para evitar procesar el espacio dos veces."
                    else "No se pudo cargar el banco de respuestas HRTF. El efecto permanece desactivado para no alterar el audio.",
                    color = Tx2, fontSize = 12.sp
                )
            }
            FxBlock("Audio 8D · HRTF binaural", Icons.Rounded.SurroundSound, Fx.hrtfAvailable) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Activar Audio 8D", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    OSwitch(Fx.audio8dEnabled, { Fx.setAudio8dEnabled(it) }, enabled = Fx.hrtfAvailable)
                }
                FxSlider("Intensidad", "${Fx.audio8dIntensity}%", Fx.audio8dIntensity / 100f, 0f..1f, Fx.hrtfAvailable && Fx.audio8dEnabled) {
                    Fx.setAudio8dIntensity((it * 100).toInt())
                }
                Text(
                    if (Fx.hrtfAvailable)
                        "Audio 8D utiliza el mismo motor HRTF medido. La música se mueve suavemente entre izquierda y derecha mediante los filtros binaurales reales; no añade un segundo paneo ni otro procesador. Recomendado para auriculares estéreo. El banco disponible cubre un arco frontal de ±60°, no posiciones traseras ni seguimiento de cabeza. Al apagarlo, se restaura el HRTF fijo si estaba activado."
                    else "El banco HRTF no está disponible; Audio 8D permanece desactivado para no sustituirlo por un efecto diferente.",
                    color = Tx2, fontSize = 12.sp
                )
            }
            FxBlock("Expansión estéreo", Icons.Rounded.SurroundSound, true) {
                FxSlider("Anchura", "${Fx.stereoWidth}%", Fx.stereoWidth / 100f, 0f..1f, !Fx.hrtfActive) { Fx.setStereoWidth((it * 100).toInt()) }
                Text(
                    if (Fx.hrtfActive) "La expansión M/S se pausa mientras HRTF está activo para conservar las pistas binaurales. Tu nivel de expansión se mantiene guardado."
                    else "Amplía hasta 2,4× la información lateral en medios y agudos, manteniendo los graves más centrados. En archivos mono no crea estéreo real.",
                    color = Tx2, fontSize = 12.sp
                )
            }
            FxBlock("Quitar voz en vivo", Icons.Rounded.Mic, true) {
                FxSlider("Intensidad", if (Fx.vocalRemove == 0) "Apagado" else "${Fx.vocalRemove}%", Fx.vocalRemove / 100f, 0f..1f, true) { Fx.setVocalRemove((it * 100).toInt()) }
                Text(
                    "Quita la voz mientras suena, en cualquier teléfono y siguiendo la velocidad que elijas. Funciona con voces centradas en la mezcla estéreo; en canciones mono o con la voz a un lado queda parte de ella. Añade unos 46 ms de retraso fijo. Para un resultado más limpio, separa la canción completa desde el menú del reproductor.",
                    color = Tx2, fontSize = 12.sp
                )
            }
            FxBlock("Ambiente · tamaño de sala", Icons.Rounded.GraphicEq, Fx.revAvail) {
                ChipRow(Fx.revNames, Fx.revIdx) { Fx.setReverb(it) }
                FxSlider("Intensidad", "${Fx.reverbIntensity}%", Fx.reverbIntensity / 100f, 0f..1f, true) { Fx.setReverbIntensity((it * 100).toInt()) }
                Text("Procesamiento DSP con reflexiones, cola y difusión. La sala grande y el auditorio tienen una cola más larga; ajusta la intensidad para controlar cuánto ambiente se mezcla con la música.", color = Tx2, fontSize = 12.sp)
            }
            FxBlock("Amplificador de sonido", Icons.Rounded.VolumeUp, Fx.loudAvail) {
                FxSlider("Ganancia", "+%.1f dB".format(Fx.loudGain / 100f), Fx.loudGain / 1500f, 0f..1f, Fx.loudAvail) { Fx.setLoud((it * 1500).toInt()) }
            }
            FxBlock("Control de graves y agudos", Icons.Rounded.Tune, Fx.eqAvail) {
                FxSlider("Graves", "%+d dB".format(Fx.toneBass), (Fx.toneBass + 10) / 20f, 0f..1f, Fx.eqAvail) { Fx.setToneBass(Math.round(it * 20) - 10) }
                FxSlider("Agudos", "%+d dB".format(Fx.toneTreble), (Fx.toneTreble + 10) / 20f, 0f..1f, Fx.eqAvail) { Fx.setToneTreble(Math.round(it * 20) - 10) }
            }
            FxBlock("Balance izquierda / derecha", Icons.Rounded.SwapHoriz, true) {
                val b = Fx.balance
                val label = when {
                    Math.abs(b) < 0.02f -> "Centro"
                    b < 0 -> "Izquierda ${(-b * 100).toInt()}%"
                    else -> "Derecha ${(b * 100).toInt()}%"
                }
                FxSlider("Balance", label, (b + 1f) / 2f, 0f..1f, true) { Fx.setBalance(((it * 2f - 1f) * 20).let { v -> Math.round(v) / 20f }) }
            }
            OButton({ Fx.resetAll() }, Modifier.fillMaxWidth().height(50.dp)) { Text("Restablecer todos los efectos", fontWeight = FontWeight.SemiBold) }
        }
        Spacer(Modifier.height(24.dp))
        Spacer(Modifier.navigationBarsPadding())
    }
}

/**
 * Medidor del limitador: se ve su trabajo en tiempo real, justo debajo del ecualizador.
 * La barra crece con los dB que está bajando y la marca de la derecha es el techo elegido.
 */
@Composable
private fun LimitadorCard() {
    var reduction by remember { mutableFloatStateOf(0f) }
    var peakIn by remember { mutableFloatStateOf(-96f) }
    LaunchedEffect(Unit) {
        // Solo mientras la pantalla está abierta: cuando se sale, el bucle se cancela y no gasta nada.
        while (true) {
            reduction = LimiterMeter.reductionDb
            peakIn = LimiterMeter.inputPeakDb
            kotlinx.coroutines.delay(60)
        }
    }
    val activo = true
    val fraccion = (reduction / 12f).coerceIn(0f, 1f)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp)).background(Fg.copy(0.05f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Trabajo en tiempo real", fontSize = 12.sp, color = Tx2, modifier = Modifier.weight(1f))
            Text(
                when {
                    !activo -> "Apagado"
                    reduction < 0.1f -> "Sin recortes"
                    else -> "Bajando %.1f dB".format(reduction)
                },
                fontSize = 12.sp, fontWeight = FontWeight.Medium
            )
        }
        // Barra horizontal: lo que se rellena es la reducción de ganancia.
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(Fg.copy(0.10f))) {
            Box(
                Modifier.fillMaxWidth(fraccion).fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF7BE495), Color(0xFFFFC46B), Color(0xFFFF6B6B))))
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("0 dB", fontSize = 10.sp, color = Tx2)
            Spacer(Modifier.weight(1f))
            Text("6", fontSize = 10.sp, color = Tx2)
            Spacer(Modifier.weight(1f))
            Text("12 dB o más", fontSize = 10.sp, color = Tx2)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.GraphicEq, null, Modifier.size(15.dp), tint = Tx2)
            Spacer(Modifier.width(6.dp))
            Text(
                if (peakIn <= -95f) "Entrada: silencio" else "Entrada: %.1f dBFS".format(peakIn),
                fontSize = 11.sp, color = Tx2
            )
        }
    }
}

@Composable
private fun FxBlock(title: String, icon: ImageVector, available: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (!available) Text("No disponible", color = Tx2, fontSize = 12.sp)
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}

@Composable
private fun FxSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Tx2, modifier = Modifier.width(64.dp))
        OSlider(value.coerceIn(range), onChange, Modifier.weight(1f), enabled = enabled, valueRange = range, colors = sliderColors())
        Text(valueText, fontSize = 12.sp, modifier = Modifier.width(88.dp), textAlign = TextAlign.End)
    }
}

private fun freqLabel(f: Int): String =
    if (f >= 1000) (if (f % 1000 == 0) "${f / 1000}K" else "%.1fK".format(f / 1000.0)) else "$f"

@Composable
private fun VSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier, enabled: Boolean) {
    var h by remember { mutableFloatStateOf(1f) }
    val cb by rememberUpdatedState(onChange)
    val fg = Fg
    Box(
        modifier.onSizeChanged { h = it.height.toFloat().coerceAtLeast(1f) }
            // Un solo reconocedor para toque y arrastre: evita competir entre dos
            // pointerInput independientes y siempre envía el último valor al soltar.
            .pointerInput(enabled, h) {
                if (enabled) awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    cb(1f - (down.position.y / h).coerceIn(0f, 1f))
                    var pressed = true
                    while (pressed) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        cb(1f - (change.position.y / h).coerceIn(0f, 1f))
                        pressed = change.pressed
                        change.consume()
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2
            val y = size.height * (1f - value.coerceIn(0f, 1f))
            drawLine(fg.copy(0.22f), Offset(cx, 0f), Offset(cx, size.height), 4.dp.toPx(), StrokeCap.Round)
            drawLine(fg, Offset(cx, y), Offset(cx, size.height / 2), 4.dp.toPx(), StrokeCap.Round)
            drawCircle(fg.copy(if (enabled) 1f else 0.4f), 9.dp.toPx(), Offset(cx, y))
        }
    }
}

// ───────────────────────── Temporizador ─────────────────────────

@Composable
fun TimerScreen(onBack: () -> Unit) {
    val options = listOf("15 minutos" to 15, "30 minutos" to 30, "1 hora" to 60)
    var sel by rememberSaveable { mutableIntStateOf(0) }
    var custom by rememberSaveable { mutableIntStateOf(45) }
    var dialog by remember { mutableStateOf(false) }
    var fade by rememberSaveable { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<String?>(null) }
    val end = SleepTimer.endAt
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(end) {
        while (end > 0L && SleepTimer.endAt == end) {
            now = System.currentTimeMillis()
            delay(500)
        }
    }
    if (dialog) NumberDialog("Minutos", custom, { custom = it.coerceIn(1, 1440); sel = 3; dialog = false }, { dialog = false })

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Temporizador", leading = { BackBtn(onBack) })
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Pausar después de", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            options.forEachIndexed { i, (label, _) -> TimerRow(label, sel == i) { sel = i } }
            TimerRow(if (sel == 3) "Personalizado · $custom min" else "Personalizado", sel == 3) { dialog = true }

            Spacer(Modifier.height(8.dp))
            Text("Fundido de salida", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Text("Reduce gradualmente el volumen antes de pausar. No modifica el volumen del teléfono.", color = Tx2, fontSize = 12.sp)
            ChipRow(listOf("Sin fundido", "15 s", "30 s"), listOf(0, 15, 30).indexOf(fade)) { fade = listOf(0, 15, 30)[it] }

            if (end > 0L) {
                val seconds = ((end - now) / 1000).coerceAtLeast(0)
                Column(Modifier.fillMaxWidth().padding(top = 14.dp).cardSurface(RoundedCornerShape(22.dp), strong = true).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(SleepTimer.modeLabel.ifBlank { "Temporizador activo" }, fontWeight = FontWeight.SemiBold)
                    Text("%d:%02d restantes".format(seconds / 60, seconds % 60), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text(if (SleepTimer.fadeOutSeconds > 0) "Fundido de ${SleepTimer.fadeOutSeconds} segundos activado" else "La reproducción se pausará al terminar el temporizador.", color = Tx2, fontSize = 12.sp)
                    TextButton(onClick = { SleepTimer.cancel(); info = "Temporizador detenido." }) { Text("Detener temporizador") }
                }
            } else {
                Button(
                    onClick = {
                        val minutes = if (sel == 3) custom else options[sel].second
                        SleepTimer.start(minutes, fade)
                        info = null
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                ) { Text("Iniciar · ${if (sel == 3) custom else options[sel].second} min") }

                OutlinedButton(
                    onClick = {
                        val ok = SleepTimer.startAtCurrentTrackEnd(fade)
                        info = if (ok) null else "No se pudo calcular el final de la canción actual. Comprueba que haya una pista reproduciéndose."
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Al terminar la canción actual") }
            }
            info?.let { Text(it, color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(20.dp))
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun TimerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(20.dp), strong = selected)
            .softClick(RoundedCornerShape(50), onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Schedule, null, tint = Tx2)
        Spacer(Modifier.width(14.dp))
        Text(label, Modifier.weight(1f), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        ORadio(selected, onClick)
    }
}

// ───────────────────────── Estadísticas ─────────────────────────

@Composable
fun StatsScreen(vm: PlayerVM, onBack: () -> Unit) {
    val total = vm.plays.values.sum()
    val heard = vm.plays.keys.mapNotNull { vm.track(it) }
    val listenedMs = heard.sumOf { it.durationMs * (vm.plays[it.id] ?: 0) }
    val topArtist = heard.groupBy { it.artist }.mapValues { e -> e.value.sumOf { vm.plays[it.id] ?: 0 } }.maxByOrNull { it.value }
    val topAlbum = heard.groupBy { it.albumName }.mapValues { e -> e.value.sumOf { vm.plays[it.id] ?: 0 } }.maxByOrNull { it.value }
    val top = vm.topTracks().take(10)
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp)) {
        item { TopBar("Estadísticas", leading = { BackBtn(onBack) }) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatRow("Reproducciones totales", total.toString())
                StatRow("Canciones distintas escuchadas", "${heard.size} de ${vm.tracks.size}")
                StatRow("Tiempo estimado de escucha", fmtTotal(listenedMs))
                StatRow("Artista más escuchado", topArtist?.let { "${it.key} (${it.value})" } ?: "—")
                StatRow("Álbum más escuchado", topAlbum?.let { "${it.key} (${it.value})" } ?: "—")
                StatRow("Biblioteca", "${vm.tracks.size} canciones · ${vm.tracks.map { it.albumName }.distinct().size} álbumes · ${vm.tracks.map { it.artist }.distinct().size} artistas")
                StatRow("Duración total de la biblioteca", fmtTotal(vm.tracks.sumOf { it.durationMs }))
            }
        }
        if (top.isNotEmpty()) {
            item { SectionHeader("Top canciones") }
            items(top, key = { it.id }) { t ->
                TrackRow(t, vm, subtitle = plural(vm.plays[t.id] ?: 0, "reproducción", "reproducciones")) { vm.play(top, top.indexOf(t)) }
            }
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(20.dp)).padding(14.dp)) {
        Text(label, color = Tx2, fontSize = 12.sp)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

// ───────────────────────── Configuración ─────────────────────────

/** Ventana de pliegue de la pantalla de Ajustes; las filas que la ven se pliegan al salir/entrar por los bordes. */
private val LocalFold = androidx.compose.runtime.staticCompositionLocalOf<FoldViewport?> { null }
/** Cuenta el orden en que se componen las filas de Ajustes para escalonar la entrada de las primeras. */
private class StagCounter { var n = 0 }
private val LocalStag = androidx.compose.runtime.staticCompositionLocalOf<StagCounter?> { null }
@Composable private fun Modifier.fold(): Modifier {
    val v = LocalFold.current
    val st = LocalStag.current
    // Cada fila toma su número UNA vez (la primera composición); solo las primeras entran escalonadas, el resto aparece sin animar.
    val idx = remember { st?.let { c -> c.n++ } ?: 99 }
    val m = if (v != null) this.scrollFoldPlain(v) else this
    return if (idx < 9) m.enterStagger(idx) else m
}


/** Lista de secciones de Ajustes: una tarjeta con filas de icono, título y flecha, separadas por una línea fina. */
@Composable
fun SettingsScreen(vm: PlayerVM, onExit: () -> Unit) {
    val a = LocalActions.current
    val fold = rememberFoldViewport()
    val stag = remember { StagCounter() }
    val items = listOf(
        Triple("biblioteca", Icons.Rounded.LibraryMusic, "Canciones, carpetas, orden y filtros"),
        Triple("reproduccion", Icons.Rounded.PlayCircle, "Sesión, crossfade, temporizador y portadas animadas"),
        Triple("audio", Icons.Rounded.GraphicEq, "Ecualizador, perfiles, ReplayGain y herramientas"),
        Triple("red", Icons.Rounded.Wifi, t("Transmitir la música a otros equipos por Wi-Fi", "Stream the music to other devices over Wi-Fi")),
        Triple("letras", Icons.Rounded.Subtitles, "Servicios de letras sincronizadas"),
        Triple("interfaz", Icons.Rounded.Palette, "Apariencia, tamaño, fluidez y animaciones"),
        Triple("otros", Icons.Rounded.MoreHoriz, "Estadísticas, notificaciones, registros y acerca de")
    )
    Column(Modifier.fillMaxSize()) {
      TopBar("Configuración")
      androidx.compose.runtime.CompositionLocalProvider(LocalFold provides fold, LocalStag provides stag) {
       val scroll = rememberScrollState()
       fold.scroll = scroll
       Column(Modifier.weight(1f).fillMaxWidth().foldViewport(fold).verticalScroll(scroll).padding(horizontal = 16.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items.forEachIndexed { i, (id, icon, sub) ->
                val shape = segment(i, items.size, big = 32.dp, small = 8.dp)
                val (bg, fg) = tone(i)
                Row(
                    Modifier.fillMaxWidth().clip(shape).background(CardBg).softClick(shape, scale = 0.97f) { a.push(Route.SettingsSection(id)) }
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(if (i % 2 == 0) 20.dp else 28.dp)).background(bg), Alignment.Center) {
                        Icon(icon, null, Modifier.size(30.dp), tint = fg)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(SettingsSections.title(id), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                        Text(sub, color = Tx2, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
       }
      }
    }
}


/** Identificadores de las secciones de Ajustes (las mismas que se muestran en la lista). */
internal object SettingsSections {
    val all: List<String> = listOf("biblioteca", "reproduccion", "audio", "red", "letras", "interfaz", "otros")
    fun title(id: String): String = when (id) {
        "biblioteca" -> t("Biblioteca", "Library"); "reproduccion" -> t("Reproducción", "Playback")
        "audio" -> t("Audio", "Audio"); "red" -> t("Transmitir", "Stream")
        "letras" -> t("Letras", "Lyrics"); "interfaz" -> t("Interfaz", "Interface"); else -> t("Otros", "More")
    }
}

/** Página de una sección de Ajustes: barra superior con volver y el contenido que ya existía en esa sección. */
@Composable
fun SettingsSectionScreen(vm: PlayerVM, section: String, onBack: () -> Unit, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val a = LocalActions.current
    var speed by remember { mutableStateOf(false) }
    if (speed) SpeedSheet(vm) { speed = false }
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.1" }
    var actualizar by remember { mutableStateOf(false) }
    if (actualizar) UpdateSheet(version) { actualizar = false }
    val sizeMb = vm.tracks.sumOf { it.size } / 1048576f
    val fold = rememberFoldViewport()
    val stag = remember { StagCounter() }
    Column(Modifier.fillMaxSize()) {
      TopBar(SettingsSections.title(section), leading = { BackBtn(onBack) })
      androidx.compose.runtime.CompositionLocalProvider(LocalFold provides fold, LocalStag provides stag) {
       val scroll = rememberScrollState()
       fold.scroll = scroll
       Column(Modifier.weight(1f).fillMaxWidth().foldViewport(fold).verticalScroll(scroll)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (section) {
                "biblioteca" -> {
            Group("Biblioteca")
            SettingRow(
                Icons.Rounded.Refresh, "Actualizar biblioteca",
                if (vm.scanning) "Escaneando carpetas añadidas… ${vm.scanDone} de ${vm.scanTotal}"
                else "Escanear de nuevo · ${plural(vm.tracks.size, "canción", "canciones")}"
            ) {
                vm.refreshAll(); Toast.makeText(ctx, "Biblioteca actualizada", Toast.LENGTH_SHORT).show()
            }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Ordenamiento de canciones", fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Título", "Artista", "Añadidas"), AppSettings.sort) { AppSettings.setSort(it); vm.resort() }
            }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, null, Modifier.size(26.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Carpetas incluidas", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Text("Siempre: todo lo que Android indexa (almacenamiento interno y tarjetas SD)", color = Tx2, fontSize = 13.sp)
                    }
                }
                vm.extFolders.forEach { f ->
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(20.dp), tint = Tx2)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontSize = 14.sp, maxLines = 1)
                            Text(
                                plural(vm.tracks.count { it.path.startsWith("${External.ROOT}/${f.name}/") }, "canción", "canciones"),
                                color = Tx2, fontSize = 12.sp
                            )
                        }
                        IconButton({ vm.removeExternalFolder(f) }) { Icon(Icons.Rounded.Close, "Quitar carpeta") }
                    }
                }
                TextButton({ a.addFolder() }, Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Añadir carpeta")
                }
            }
            Group("Filtro de música")
            SwitchRow(Icons.Rounded.MusicOff, "Ocultar sin nombre real", "Esconde archivos sin título o con nombres genéricos como «Audio 12» o «Track 01»", AppSettings.hideNoTitle) { AppSettings.setHideNoTitle(it); vm.refilter() }
            SwitchRow(Icons.Rounded.Person, "Ocultar sin artista", "Esconde canciones cuyo artista es desconocido", AppSettings.hideNoArtist) { AppSettings.setHideNoArtist(it); vm.refilter() }
            SwitchRow(Icons.Rounded.Timer, "Ocultar menores de 1 minuto", "Tonos, notas de voz y sonidos cortos", AppSettings.hideShort) { AppSettings.setHideShort(it); vm.refilter() }
            SettingRow(
                Icons.Rounded.VisibilityOff, "Canciones ocultas",
                if (vm.manualHidden.isEmpty()) "Las que ocultes aparecerán aquí" else plural(vm.hiddenTracks.size, "canción oculta", "canciones ocultas") + " · restaurar o borrar"
            ) { a.push(Route.Hidden) }
            if (vm.hiddenCount > 0) {
                Text("${vm.hiddenCount} archivos ocultos ahora mismo (filtro automático y manual)", color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
            }
                }
                "reproduccion" -> {
            Group("Reproducción")
            SwitchRow(Icons.Rounded.History, "Reanudar la última sesión", "Recupera la cola y la posición al abrir la app", AppSettings.resume) { AppSettings.setResume(it) }
            SwitchRow(Icons.Rounded.Visibility, "Mantener pantalla encendida", "Evita que la pantalla se apague mientras RMusic está en primer plano. Puede consumir más batería.", AppSettings.keepScreenOn) { AppSettings.setKeepScreenOn(it) }
            SettingRow(Icons.Rounded.Speed, "Velocidad y tono", "%.2f× · tono %.2f×".format(vm.speed, vm.pitch)) { speed = true }
            SettingRow(Icons.Rounded.Timer, "Temporizador", "Pausar al terminar el tiempo o la canción, con fundido opcional") { a.push(Route.Timer) }
            SettingRow(Icons.Rounded.Share, "RMusic Share", "Pasa canciones a otro RMusic por la misma Wi-Fi, sin internet") { a.push(Route.Share) }
            SettingRow(Icons.Rounded.Bookmark, "Marcadores de escucha", "Reanuda audiolibros y sesiones largas desde un punto guardado") { a.push(Route.Bookmarks) }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Crossfade", fontWeight = FontWeight.Medium)
                Text("Mezcla el final de una canción con el principio de la siguiente (usa un segundo motor de audio)", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                val xs = listOf(0, 2, 4, 6, 8, 12)
                ChipRow(xs.map { if (it == 0) "Desactivado" else "$it s" }, xs.indexOf(AppSettings.crossfadeSec).coerceAtLeast(0)) { AppSettings.setCrossfade(xs[it]) }
            }
            SettingRow(Icons.Rounded.SkipNext, "Reproducción sin pausas", "Gapless siempre activo (si el archivo lo permite)", null)
            Group("Portadas animadas")
            SwitchRow(
                Icons.Rounded.VideoLibrary,
                "Portadas animadas",
                "Busca portadas animadas por artista y álbum. Los vídeos manuales conservan prioridad; el audio y los DSP siguen en el motor principal.",
                AppSettings.appleMotionArtworkEnabled
            ) { AppSettings.setAppleMotionArtworkEnabled(it) }
                }
                "audio" -> {
            SettingRow(Icons.Rounded.GraphicEq, "Ecualizador y efectos", "Preajuste: ${Fx.presetName}${if (Fx.eqOn) " · activado" else ""}") { a.push(Route.Audio) }
            SwitchRow(Icons.Rounded.Bluetooth, "Perfiles automáticos de audio", "Perfil actual: ${Fx.profileName}. Ajustes separados según la salida conectada.", Fx.deviceProfilesEnabled) { Fx.setDeviceProfilesEnabled(it) }
            SwitchRow(Icons.Rounded.Equalizer, "Normalización ReplayGain", "Lee etiquetas de ganancia MP3/FLAC para igualar volumen cuando existen.", AppSettings.replayGainEnabled) { AppSettings.setReplayGainEnabled(it) }
            SettingRow(Icons.Rounded.Build, "Herramientas avanzadas", "Listas M3U, respaldos, editor de etiquetas y filtros de carpetas") { a.push(Route.Advanced) }
            SettingRow(Icons.Rounded.GraphicEq, "RMusic Lab", "Audio Inspector, forma de onda, BPM estimado, Library Doctor y Music DNA") { a.push(Route.Lab) }
                }
                "red" -> {
            Group(t("Transmitir a la red", "Stream over the network"))
            SwitchRow(
                Icons.Rounded.Wifi,
                t("Modo transmitir audio", "Stream audio mode"),
                t("El teléfono abre una página en la misma Wi-Fi: desde la compu, la tele o la tablet escuchas esta música en el navegador o en VLC",
                  "The phone opens a page on the same Wi-Fi: listen to this music from a computer, TV or tablet in the browser or in VLC"),
                Transmision.activo
            ) { encender ->
                if (encender) {
                    val d = Transmision.iniciar(ctx, vm.tracks)
                    if (d == null) Toast.makeText(ctx, t("No se pudo abrir la página. Prueba otro puerto.", "Could not open the page. Try another port."), Toast.LENGTH_LONG).show()
                } else Transmision.detener()
            }
            if (Transmision.activo) {
                Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
                    Text(t("Abre esta dirección en el otro equipo", "Open this address on the other device"), color = Tx2, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(Transmision.direccion, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("RMusic", Transmision.direccion))
                            Toast.makeText(ctx, t("Dirección copiada", "Address copied"), Toast.LENGTH_SHORT).show()
                        }) { Text(t("Copiar dirección", "Copy address")) }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            t("Misma red Wi-Fi y la app abierta", "Same Wi-Fi network, app open"),
                            color = Tx2, fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                EquiposConectados()
            }
            Group(t("Puerto", "Port"))
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text(t("Puerto de la página", "Page port"), fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                val puertos = listOf(8080, 8090, 9000)
                ChipRow(puertos.map { it.toString() }, puertos.indexOf(AppSettings.transmitirPuerto).coerceAtLeast(0)) { i ->
                    AppSettings.setPuertoTransmitir(puertos[i])
                    if (Transmision.activo) Transmision.iniciar(ctx, vm.tracks)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    t("Si el 8080 está ocupado, elige otro. La dirección cambia y hay que abrirla de nuevo en el otro equipo.",
                      "If 8080 is taken, pick another. The address changes and you must open it again on the other device."),
                    color = Tx2, fontSize = 12.sp
                )
            }
            Group(t("Escuchar juntos", "Listen together"))
            EscucharJuntosPanel(vm)
            Group(t("Cómo usarlo", "How to use"))
            Text(
                t("1. Enciende el modo transmitir. 2. En la compu o la tele, escribe la dirección que aparece arriba. 3. Elige la canción: se reproduce en ese equipo, no en el teléfono.",
                  "1. Turn on stream mode. 2. On the computer or TV, type the address shown above. 3. Pick a song: it plays on that device, not on the phone."),
                color = Tx2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp)
            )
            Group("")
        }
                "letras" -> {
            SwitchRow(
                Icons.Rounded.Subtitles, "Buscar letras en internet",
                "Si hay conexión, busca la letra sincronizada de cada canción. Sin internet usa el archivo .lrc o la letra incrustada.",
                AppSettings.lyricsOnline
            ) { AppSettings.setLyricsOnline(it) }
            if (AppSettings.lyricsOnline) {
                Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                    Text("Servicios de letras", fontWeight = FontWeight.Medium)
                    Text(
                        "${LyricsProvider.values().size} servicios disponibles · se prueban de arriba hacia abajo; si uno no tiene la canción, se usa el siguiente.",
                        color = Tx2, fontSize = 13.sp
                    )
                    val all = remember(AppSettings.lyricsOrder) {
                        val byId = LyricsProvider.values().associateBy { it.id }
                        val ordered = AppSettings.lyricsOrder.split(",").mapNotNull { byId[it] }
                        ordered + LyricsProvider.values().filter { it !in ordered }
                    }
                    val off = AppSettings.lyricsDisabled.split(",").toSet()
                    all.forEachIndexed { idx, p ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${idx + 1}. ${p.label}", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(p.description, color = Tx2, fontSize = 12.sp)
                            }
                            IconButton({
                                val ids = all.map { it.id }.toMutableList()
                                if (idx > 0) { ids.removeAt(idx); ids.add(idx - 1, p.id); AppSettings.setLyricsOrder(ids) }
                            }, enabled = idx > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir") }
                            IconButton({
                                val ids = all.map { it.id }.toMutableList()
                                if (idx < ids.lastIndex) { ids.removeAt(idx); ids.add(idx + 1, p.id); AppSettings.setLyricsOrder(ids) }
                            }, enabled = idx < all.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Bajar") }
                            OSwitch(p.id !in off, { AppSettings.setLyricsEnabled(p.id, it) })
                        }
                    }
                }
                SettingRow(Icons.Rounded.DeleteSweep, "Borrar letras guardadas", "Libera el caché de letras descargadas") {
                    Lyrics.clearCache(ctx); Toast.makeText(ctx, "Letras borradas", Toast.LENGTH_SHORT).show()
                }
            }
                }
                "interfaz" -> {
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Language, null, Modifier.size(25.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t("Idioma de la app", "App language"), fontWeight = FontWeight.Medium)
                        Text(t("Toda la app cambia al idioma elegido", "The whole app switches to the chosen language"), color = Tx2, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                ChipRow(Idioma.disponibles.map { it.second }, Idioma.disponibles.indexOfFirst { it.first == Idioma.actual }.coerceAtLeast(0)) { i ->
                    Idioma.set(Idioma.disponibles[i].first)
                }
            }
            SettingRow(Icons.Rounded.Tune, "Personalización", "Diseño de la biblioteca, reproductor, inicio y fondo") { a.push(Route.Personalize) }
            SettingRow(Icons.Rounded.Palette, "Apariencia", "${Palettes.current().name} · ${listOf("Sistema", "Oscuro", "Claro")[AppSettings.theme]} · " + (if (hasBackdrop) "con fondo propio" else "sin fondo")) { a.push(Route.Appearance) }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Tamaño de los elementos", fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Compacto", "Normal", "Grande"), AppSettings.density) { AppSettings.setDensity(it) }
            }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                val window = androidx.compose.ui.platform.LocalConfiguration.current
                val isLandscape = window.screenWidthDp > window.screenHeightDp
                val widthLabel = "${window.screenWidthDp} × ${window.screenHeightDp} dp"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AspectRatio, null, Modifier.size(25.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Ajuste de pantalla", fontWeight = FontWeight.Medium)
                        Text("Área detectada: $widthLabel · ${if (isLandscape) "Horizontal" else "Vertical"}", color = Tx2, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                ChipRow(listOf("Automático", "Manual"), AppSettings.playerScaleMode) { AppSettings.setPlayerScaleMode(it) }
                if (AppSettings.playerScaleMode == 1) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Escala", color = Tx2, fontSize = 13.sp, modifier = Modifier.width(68.dp))
                        Slider(
                            value = AppSettings.playerUiScale,
                            onValueChange = { AppSettings.setPlayerUiScale(it) },
                            valueRange = 0.85f..1.15f,
                            steps = 5,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = AccentBtn, activeTrackColor = AccentBtn, inactiveTrackColor = AccentBtn.copy(0.25f))
                        )
                        Text("${(AppSettings.playerUiScale * 100).toInt()}%", fontSize = 12.sp, modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
                    }
                    Text("Aumenta o reduce el tamaño de textos, botones y espacios del reproductor horizontal.", color = Tx2, fontSize = 12.sp)
                } else {
                    Text("RMusic mide el espacio disponible y adapta automáticamente la distribución y el tamaño del reproductor al girar la pantalla.", color = Tx2, fontSize = 12.sp)
                }
            }
            SwitchRow(Icons.Rounded.Image, "Mostrar portadas", "Si lo desactivas se muestra un marcador", AppSettings.showCovers) { AppSettings.setShowCovers(it) }
            Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                var hzNow by remember { mutableStateOf(RefreshRate.current(ctx)) }
                // Se vuelve a leer cada segundo: Android puede bajar la tasa por su cuenta y así se ve en vivo.
                LaunchedEffect(AppSettings.refreshHz) { while (true) { hzNow = RefreshRate.current(ctx); delay(1000) } }
                val rates = RefreshRate.supported
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Speed, null, Modifier.size(26.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Fluidez de la pantalla", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Text(
                            "Tu pantalla soporta hasta ${RefreshRate.max} Hz" +
                                (if (rates.size > 1) " (${rates.joinToString(" · ") { "$it" }})" else "") +
                                ". Ahora mismo: $hzNow Hz",
                            color = Tx2, fontSize = 13.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                // Opciones: Automático + solo las tasas que el teléfono realmente soporta
                // 0 = Auto (decide Android), -1 = Máximo (pide siempre la tasa más alta), o una tasa fija soportada.
                val opts = listOf(0, -1) + rates
                val names = opts.map { when (it) { 0 -> "Auto"; -1 -> "Máximo (${RefreshRate.max})"; else -> "$it Hz" } }
                ChipRow(names, opts.indexOf(AppSettings.refreshHz).coerceAtLeast(0)) { AppSettings.setRefreshHz(opts[it]) }
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        rates.size <= 1 -> "Este teléfono solo ofrece ${RefreshRate.max} Hz."
                        AppSettings.refreshHz == 0 -> "Auto: Android sube la frecuencia al deslizar y la baja en reposo para ahorrar batería."
                        AppSettings.refreshHz < 0 -> "Máximo: la app pide siempre ${RefreshRate.max} Hz y evita que Android la baje. Gasta más batería."
                        else -> "Fija en ${AppSettings.refreshHz} Hz. Android puede bajarla por calor o ahorro de batería."
                    },
                    color = Tx2, fontSize = 12.sp
                )
            }
            SwitchRow(Icons.Rounded.Animation, "Animaciones", "También se respetan los ajustes de accesibilidad del sistema", AppSettings.animations) { AppSettings.setAnimations(it) }
                }
                "otros" -> {
            Group("Otros")
            SettingRow(Icons.Rounded.Cloud, "Cuenta y nube", if (CloudAuth.signedIn) CloudAuth.email.ifBlank { "Sesión iniciada" } else "Opcional · inicia sesión para subir canciones a tu Drive") { a.push(Route.Cloud) }
            SettingRow(Icons.Rounded.BarChart, "Estadísticas de reproducción", "Reproducciones, artistas y canciones más escuchadas") { a.push(Route.Stats) }
            SettingRow(Icons.Rounded.Notifications, "Notificaciones", "Controles de reproducción y avisos") {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            SettingRow(Icons.Rounded.Storage, "Almacenamiento", "${plural(vm.tracks.size, "canción", "canciones")} · %.0f MB de música".format(sizeMb), null)
            SettingRow(Icons.Rounded.SystemUpdate, "Buscar actualizaciones", "Instala la última versión sin salir de la app") { actualizar = true }
            SettingRow(Icons.Rounded.Info, "Acerca de", "RMusic · versión $version", null)
            Group("Registros")
            SettingRow(Icons.Rounded.Lock, "Registros de la app", "Carpeta cifrada con contraseña · errores y eventos") { a.push(Route.Logs) }
                    Spacer(Modifier.height(4.dp))
                    OButton(onExit, Modifier.fillMaxWidth().height(52.dp)) { Text("Salir", fontWeight = FontWeight.SemiBold) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
       }
      }
    }
}


@Composable
private fun Group(title: String) {
    Text(title, color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.fold().padding(start = 4.dp, top = 12.dp))
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, sub: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp))
            .then(if (onClick != null) Modifier.softClick(RoundedCornerShape(24.dp), scale = 0.98f, onClick = onClick) else Modifier).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp).background(AccentBtn, androidx.compose.foundation.shape.CircleShape), Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = OnAccentBtn)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(sub, color = Tx2, fontSize = 13.sp)
        }
        if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = Tx2)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).softClick(RoundedCornerShape(24.dp), scale = 0.98f) { onChange(!checked) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp).background(AccentBtn, androidx.compose.foundation.shape.CircleShape), Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = OnAccentBtn)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(sub, color = Tx2, fontSize = 13.sp)
        }
        OSwitch(checked, onChange)
    }
}

@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val r = withContext(Dispatchers.IO) { BackdropStore.import(ctx, uri) }
                busy = false
                r.onSuccess { (mode, name) ->
                    AppSettings.setBackground(mode, name)
                    val extra = when {
                        mode == BackdropStore.ANIMATED && Build.VERSION.SDK_INT < 28 -> " (tu Android no anima GIF; se muestra fija)"
                        else -> ""
                    }
                    Toast.makeText(ctx, "Fondo aplicado$extra", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(ctx, it.message ?: "No se pudo usar ese archivo", Toast.LENGTH_LONG).show() }
            }
        }
    }
    val p = Palettes.current()
    val has = hasBackdrop
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Apariencia", leading = { BackBtn(onBack) })
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {

            // Vista previa en vivo
            Box(Modifier.fillMaxWidth().height(120.dp).cardSurface(RoundedCornerShape(28.dp), strong = true)) {
                Column(Modifier.align(Alignment.CenterStart).padding(18.dp)) {
                    Text("Así se ve", fontSize = 13.sp, color = Tx2)
                    Text("${p.name} · ${listOf("Sistema", "Oscuro", "Claro")[AppSettings.theme]}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Acento", color = if (Accent.luminance() > 0.5f) Color(0xFF0B0B0C) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Text("Modo", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                ChipRow(listOf("Sistema", "Oscuro", "Claro"), AppSettings.theme) { AppSettings.setTheme(it) }
            }

            Text("Tema de color", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                val dark = LocalDark.current
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Palettes.all.forEachIndexed { i, pal ->
                        val on = AppSettings.palette == i
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.softClick(RoundedCornerShape(20.dp)) { AppSettings.setPalette(i) }.padding(6.dp)) {
                            Box(
                                Modifier.size(54.dp).clip(CircleShape).background(if (dark) pal.darkCard else pal.lightCard2)
                                    .border(if (on) 3.dp else 1.dp, if (on) pal.accent else Fg.copy(0.15f), CircleShape),
                                Alignment.Center
                            ) { Box(Modifier.size(26.dp).clip(CircleShape).background(pal.accent)) }
                            Spacer(Modifier.height(6.dp))
                            Text(pal.name, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) Fg else Tx2)
                        }
                    }
                }
            }

            Text("Fondo de pantalla", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                val label = when (AppSettings.bgMode) {
                    BackdropStore.IMAGE -> "Foto"; BackdropStore.ANIMATED -> "Imagen animada (en bucle)"; BackdropStore.VIDEO -> "Video (en bucle, sin sonido)"; else -> "Ninguno"
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Wallpaper, null, Modifier.size(26.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Actual: $label", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                        Text("Foto, GIF, WebP animado o video corto de tu galería", color = Tx2, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OButton(
                        { pick.launch(arrayOf("image/*", "video/*")) }, Modifier.weight(1f).height(48.dp), accent = true, enabled = !busy
                    ) { Text(if (busy) "Copiando…" else if (has) "Cambiar fondo" else "Elegir fondo", fontWeight = FontWeight.SemiBold) }
                    if (has) OButton({ BackdropStore.clear(ctx); AppSettings.setBackground(0, "") }, Modifier.height(48.dp)) { Text("Quitar", color = Fg) }
                }
                if (Build.VERSION.SDK_INT < 28) Text("Tu Android (${Build.VERSION.RELEASE}) no puede animar GIF/WebP; sí funcionan fotos y videos.", color = Tx2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }

            if (has) {
                Text("Intensidad", color = Tx2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
                Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LabeledSlider("Visibilidad del fondo", AppSettings.bgOpacity, 0.2f..1f) { AppSettings.setBgOpacity(it) }
                    LabeledSlider("Oscurecer (para leer mejor)", AppSettings.bgDim, 0f..0.85f) { AppSettings.setBgDim(it) }
                    if (Build.VERSION.SDK_INT >= 31 && AppSettings.bgMode != BackdropStore.VIDEO) LabeledSlider("Desenfoque", AppSettings.bgBlur, 0f..1f) { AppSettings.setBgBlur(it) }
                    LabeledSlider("Opacidad de las tarjetas", AppSettings.cardAlpha, 0.3f..1f) { AppSettings.setCardAlpha(it) }
                }
                if (AppSettings.bgMode == BackdropStore.ANIMATED || AppSettings.bgMode == BackdropStore.VIDEO)
                    SwitchRow(Icons.Rounded.PlayCircle, "Animar con el reproductor abierto", "Gasta más batería. Si lo apagas, se pausa en el reproductor completo.", AppSettings.bgPlayWhenFull) { AppSettings.setBgPlayWhenFull(it) }
            }

            TextButton({ AppSettings.resetAppearance(); BackdropStore.clear(ctx) }, Modifier.align(Alignment.CenterHorizontally)) { Text("Restablecer apariencia", color = Tx2) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LabeledSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("${(value * 100).toInt()}%", fontSize = 13.sp, color = Tx2)
        }
        OSlider(value, onChange, valueRange = range, colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Fg.copy(0.15f)))
    }
}


// ───────────────────────── Registros (protegidos con contraseña) ─────────────────────────

@Composable
fun LogsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pass by rememberSaveable { mutableStateOf("") }
    var unlocked by remember { mutableStateOf(false) }      // no se guarda: al salir de la pantalla vuelve a pedir la contraseña
    var error by remember { mutableStateOf<String?>(null) }
    var fails by remember { mutableIntStateOf(0) }
    var lockedUntil by remember { mutableLongStateOf(0L) }
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar("Registros", leading = { BackBtn(onBack) })
        if (!unlocked) {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Carpeta protegida", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Text("Los registros de la app están cifrados. Escribe la contraseña para verlos.", color = Tx2, fontSize = 14.sp)
                OutlinedTextField(
                    pass, { pass = it; error = null }, label = { Text("Contraseña") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    isError = error != null, modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = Color(0xFFFF6B6B), fontSize = 13.sp) }
                Button(
                    onClick = {
                        val now = System.currentTimeMillis()
                        if (now < lockedUntil) { error = "Demasiados intentos. Espera ${(lockedUntil - now) / 1000 + 1} s."; return@Button }
                        if (AppLog.checkPassword(pass)) {
                            unlocked = true; pass = ""; loading = true
                            scope.launch { text = withContext(Dispatchers.IO) { AppLog.read() }; loading = false }
                        } else {
                            fails++
                            // Cada fallo espera más: 2 s, 4 s, 8 s... hasta 60 s. Frena el probar contraseñas a mano.
                            lockedUntil = now + minOf(60_000L, 1000L shl minOf(fails, 6))
                            error = "Contraseña incorrecta"
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
                ) { Text("Desbloquear", fontWeight = FontWeight.SemiBold) }
                Text("Carpeta: ${AppLog.folderPath()}", color = Tx2, fontSize = 12.sp)
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                        ctx.startActivity(Intent.createChooser(i, "Compartir registros"))
                    }, shape = RoundedCornerShape(18.dp)) { Text("Compartir", color = Fg) }
                    OutlinedButton({
                        AppLog.clear(); text = "Registros borrados."; Toast.makeText(ctx, "Registros borrados", Toast.LENGTH_SHORT).show()
                    }, shape = RoundedCornerShape(18.dp)) { Text("Borrar", color = Fg) }
                    OutlinedButton({ unlocked = false }, shape = RoundedCornerShape(18.dp)) { Text("Bloquear", color = Fg) }
                }
                Spacer(Modifier.height(8.dp))
                if (loading) Text("Descifrando…", color = Tx2)
                else Box(Modifier.weight(1f).fillMaxWidth().cardSurface(RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState(), reverseScrolling = true).padding(12.dp)) {
                    Text(text, fontSize = 11.sp, lineHeight = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}


// ───────────────────────── Personalización ─────────────────────────

@Composable
fun PersonalizeScreen(onBack: () -> Unit, openAppearance: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Personalización", leading = { BackBtn(onBack) })
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Group("Fondo y colores")
            SettingRow(Icons.Rounded.Palette, "Fondo de pantalla y temas", "Imagen, GIF o video de fondo, colores, intensidad") { openAppearance() }

            Group("Diseño de la biblioteca")
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Cómo se ven las canciones", fontWeight = FontWeight.Medium)
                Text("Lista: la de siempre. Reloj: burbujas con portadas que arrastras en cualquier dirección; la del centro se agranda y muestra su nombre abajo.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Lista", "Reloj"), AppSettings.libraryLayout) { AppSettings.setLibraryLayout(it) }
            }
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Estilo de la lista", fontWeight = FontWeight.Medium)
                Text("Cómo se ven las filas: portada, tamaños y separadores. Completo es el de siempre; Compacto aprieta las filas y deja la portada casi cuadrada; Detallado las deja más altas, con el álbum en el subtítulo y una línea de separación; Solo texto quita la portada. El motor de audio no cambia.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(LibraryStyle.all().map { it.label }, AppSettings.libraryStyle) { AppSettings.setLibraryStyle(it) }
            }
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Separación entre canciones", fontWeight = FontWeight.Medium)
                Text("Muy juntas reduce el espacio vertical entre filas (modo Lista).", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Normal", "Muy juntas"), AppSettings.rowGap) { AppSettings.setRowGap(it) }
            }

            Group("Diseño del reproductor")
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Estilo del reproductor", fontWeight = FontWeight.Medium)
                Text("RMusic 1 es el diseño principal: portada cuadrada centrada y controles limpios. RMusic 2 conserva el diseño anterior; también puedes elegir Tocadiscos o Simple. El motor de audio local no cambia.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                val selectedPlayerStyle = when (AppSettings.playerArtworkLayout) {
                    3 -> 0 // RMusic 1
                    0 -> 3 // RMusic 2: diseño original de RMusic
                    else -> AppSettings.playerArtworkLayout
                }
                ChipRow(listOf("RMusic 1", "Tocadiscos", "Simple", "RMusic 2"), selectedPlayerStyle) { selected ->
                    val storedStyle = when (selected) {
                        0 -> 3
                        1 -> 1
                        2 -> 2
                        else -> 0
                    }
                    AppSettings.setPlayerArtworkLayout(storedStyle)
                }
                Spacer(Modifier.height(14.dp))
                Text("Ambiente animado (opcional)", fontWeight = FontWeight.Medium)
                Text("Temas visuales ligeros. No cambian el audio.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(
                    listOf("Neutro", "Humo", "Nieve", "Sakura", "Aurora", "Lluvia", "Neón", "Estrellas"),
                    AppSettings.playerAtmosphere
                ) { AppSettings.setPlayerAtmosphere(it) }
                Spacer(Modifier.height(14.dp))
                Text("Mantener presionado el reproductor", fontWeight = FontWeight.Medium)
                Text("Abre un selector con los estilos del reproductor (vibra de suave a fuerte). No se activa sobre los botones ni la barra de progreso.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                ChipRow(listOf("Activado", "Desactivado"), if (AppSettings.playerHoldPicker) 0 else 1) { AppSettings.setPlayerHoldPicker(it == 0) }
                Spacer(Modifier.height(14.dp))
                Text("Posición de los controles", fontWeight = FontWeight.Medium)
                Text("Abre el reproductor, mantén presionados la barra de progreso y los controles, y arrástralos hacia arriba o abajo. La portada se ajusta sola.", color = Tx2, fontSize = 13.sp)
                if (!PlayerLayoutTweaks.isDefault(AppSettings.playerControlsShift)) {
                    Spacer(Modifier.height(8.dp))
                    OButton({ AppSettings.setPlayerControlsShift(0f) }, Modifier.fillMaxWidth().height(44.dp)) {
                        Icon(Icons.Rounded.RestartAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Restablecer posición")
                    }
                }
            }

            Group("Movimiento y animaciones")
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Velocidad", fontWeight = FontWeight.Medium)
                Text("Cambia la rapidez de todas las animaciones: abrir y cerrar el reproductor, pantallas, botones y portadas.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Suave", "Estándar", "Ágil"), AppSettings.motionSpeed) { AppSettings.setMotionSpeed(it) }
                Spacer(Modifier.height(14.dp))
                Text("Rebote", fontWeight = FontWeight.Medium)
                Text("Cuánto rebotan los elementos al detenerse. Sin rebote: movimientos limpios y sobrios.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Sin rebote", "Ligero", "Elástico"), AppSettings.motionBounce) { AppSettings.setMotionBounce(it) }
                Spacer(Modifier.height(14.dp))
                Text("Entrada y salida del reproductor", fontWeight = FontWeight.Medium)
                Text("Expandir: la portada y la hoja crecen desde el mini reproductor y vuelven a él. Deslizar: sube desde abajo. Zoom: aparece con un fundido.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Expandir", "Deslizar", "Zoom"), AppSettings.playerEntry) { AppSettings.setPlayerEntry(it) }
                if (!AppSettings.motion) {
                    Spacer(Modifier.height(10.dp))
                    Text("Las animaciones están desactivadas (en RMusic o en los ajustes de accesibilidad del sistema), por eso estos cambios no se notan.", color = Tx2, fontSize = 12.sp)
                }
            }
            SwitchRow(Icons.Rounded.Animation, "Contenido escalonado", "Al abrir el reproductor, portada, título, barra y botones entran uno tras otro", AppSettings.playerStagger) { AppSettings.setPlayerStagger(it) }
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Restablecer movimiento", fontWeight = FontWeight.Medium)
                Text("Velocidad Estándar, rebote Ligero, entrada Expandir y contenido escalonado.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Restablecer"), -1) { AppSettings.resetMotion() }
            }

            Group("Diseño de la pantalla de inicio")
            Column(Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(24.dp)).padding(14.dp)) {
                Text("Estilo de la pantalla de inicio", fontWeight = FontWeight.Medium)
                Text("Clásico: el banner grande con tus accesos. Rueda: los accesos giran alrededor del foco y deslizas para rotar. Cuadrícula: ocho portadas en dos columnas arriba, como en las apps de música grandes, y debajo el resto del inicio.", color = Tx2, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf("Clásico", "Rueda", "Cuadrícula"), AppSettings.homeLayout) { AppSettings.setHomeLayout(it) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * Quién está escuchando la página en este momento: el equipo, desde dónde y qué canción suena.
 * Se refresca solo cada dos segundos mientras la pantalla está abierta.
 */
@Composable
private fun EquiposConectados() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val equipos = remember(tick) { Transmision.sesiones() }
    Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Devices, null, Modifier.size(18.dp), tint = Tx2)
            Spacer(Modifier.width(8.dp))
            Text(
                if (equipos.isEmpty()) t("Ningún equipo conectado todavía", "No devices connected yet")
                else t("Escuchando ahora (${equipos.size})", "Listening now (${equipos.size})"),
                fontWeight = FontWeight.Medium
            )
        }
        if (equipos.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                t("Cuando alguien abra la dirección, aparece aquí con la canción que esté oyendo.",
                  "When someone opens the address, they show up here with the song they are hearing."),
                color = Tx2, fontSize = 12.sp
            )
        }
        equipos.forEach { e ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(99.dp)).background(if (e.sonando) Color(0xFF4ADE80) else Color.White.copy(0.35f)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.nombre, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        when {
                            e.titulo.isBlank() -> t("Conectado, sin canción", "Connected, no song")
                            e.sonando -> "${e.titulo}${if (e.artista.isNotBlank()) " · ${e.artista}" else ""} · ${fmt(e.ms)}"
                            else -> t("En pausa", "Paused") + " · ${e.titulo}"
                        },
                        color = Tx2, fontSize = 12.sp, maxLines = 1
                    )
                }
                if (e.ip.isNotBlank()) Text(e.ip, color = Tx2, fontSize = 11.sp)
            }
        }
    }
}

/**
 * «Escuchar juntos»: una sala con código para oír la misma música en dos casas.
 * El que crea la sala manda; el otro se pega a su reloj y RMusic corrige el desfase solo.
 */
@Composable
private fun EscucharJuntosPanel(vm: PlayerVM) {
    var pidiendoCodigo by remember { mutableStateOf(false) }
    var codigo by remember { mutableStateOf("") }
    val ctx = LocalContext.current

    if (pidiendoCodigo) {
        AlertDialog(
            onDismissRequest = { pidiendoCodigo = false },
            title = { Text(t("Unirme a una sala", "Join a room")) },
            text = {
                Column {
                    Text(t("Escribe el código de seis letras que te pasó la otra persona.", "Type the six-letter code the other person sent you."), color = Tx2, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = codigo,
                        onValueChange = { codigo = it.uppercase().take(8) },
                        singleLine = true,
                        label = { Text(t("Código", "Code")) }
                    )
                }
            },
            confirmButton = {
                TextButton({
                    if (Juntos.unirse(codigo)) { pidiendoCodigo = false; codigo = "" }
                }) { Text(t("Entrar", "Join")) }
            },
            dismissButton = { TextButton({ pidiendoCodigo = false }) { Text(t("Cancelar", "Cancel")) } }
        )
    }

    Column(Modifier.fillMaxWidth().fold().cardSurface(RoundedCornerShape(24.dp)).padding(16.dp)) {
        if (!Juntos.activo) {
            Text(
                t("Pon la misma música en dos teléfonos a la vez, aunque estén en casas distintas. Uno crea la sala y le pasa el código al otro. Si el otro no tiene la canción, la oye por la página del que manda cuando están en la misma Wi-Fi.",
                  "Play the same music on two phones at once, even in different houses. One creates the room and passes the code to the other. If the other one does not have the song, it hears it from the leader's page when both are on the same Wi-Fi."),
                color = Tx2, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button({
                    // Al crear la sala se enciende el modo transmitir: así el otro teléfono puede oír la
                    // canción desde aquí aunque no tenga el archivo.
                    if (!Transmision.activo) Transmision.iniciar(ctx, vm.tracks)
                    Juntos.crear(vm.estadoSala())
                }) { Text(t("Crear sala", "Create room")) }
                Spacer(Modifier.width(8.dp))
                TextButton({ pidiendoCodigo = true }) { Text(t("Unirme con un código", "Join with a code")) }
            }
        } else {
            Text(
                if (Juntos.anfitrion) t("Tu sala: manda este teléfono", "Your room: this phone leads")
                else t("Te estás pegando a la sala de otra persona", "You are following the other person's room"),
                color = Tx2, fontSize = 12.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(Juntos.sala, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("RMusic", Juntos.sala))
                    Toast.makeText(ctx, t("Código copiado", "Code copied"), Toast.LENGTH_SHORT).show()
                }) { Text(t("Copiar código", "Copy code")) }
                Spacer(Modifier.width(4.dp))
                TextButton({ Juntos.salir() }) { Text(t("Salir de la sala", "Leave room")) }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(99.dp)).background(if (Juntos.conectado) Color(0xFF4ADE80) else Color(0xFFF59E0B)))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        !Juntos.conectado -> t("Conectando…", "Connecting…")
                        Juntos.gente.isEmpty() -> t("Esperando a la otra persona", "Waiting for the other person")
                        else -> t("También está: ", "Also here: ") + Juntos.gente.joinToString(", ")
                    },
                    fontSize = 13.sp
                )
            }
            if (Juntos.conectado && Juntos.servidorUsado.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    t("Por ${Juntos.servidorUsado}", "Via ${Juntos.servidorUsado}"),
                    color = Tx2, fontSize = 11.sp
                )
            }
            // El desfase se ve en los dos teléfonos y cambia en vivo: el invitado lo recalcula cada medio
            // segundo y el que manda cada vez que llega el eco del otro.
            Spacer(Modifier.height(6.dp))
            val desfase = Juntos.desfaseMs
            val alineado = kotlin.math.abs(desfase) <= 120
            Text(
                when {
                    Juntos.anfitrion && Juntos.gente.isEmpty() ->
                        t("Cuando entre la otra persona verás aquí su desfase", "When the other person joins you will see their offset here")
                    Juntos.anfitrion && alineado -> t("La otra persona va alineada", "The other person is in line")
                    Juntos.anfitrion -> t("La otra persona va $desfase ms desalineada", "The other person is off by $desfase ms")
                    alineado -> t("Alineado con la sala", "In line with the room")
                    else -> t("Desfase: $desfase ms. ${Juntos.ultimaCorreccion}", "Off by $desfase ms. ${Juntos.ultimaCorreccion}")
                },
                color = if (alineado) Color(0xFF4ADE80) else Color(0xFFF59E0B), fontSize = 12.sp
            )
            if (!Juntos.anfitrion && Juntos.latenciaMs > 0) {
                Text(
                    t("Mensajes: ${Juntos.latenciaMs} ms de ida", "Messages: ${Juntos.latenciaMs} ms each way"),
                    color = Tx2, fontSize = 11.sp
                )
            }
            Juntos.aviso?.let { a ->
                Spacer(Modifier.height(6.dp))
                Text(a, color = Color(0xFFF59E0B), fontSize = 12.sp)
            }
        }
    }
}
