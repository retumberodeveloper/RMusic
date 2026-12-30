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

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.getValue
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp


/** Rectángulo del pulgar dentro de la pista (todo en px). [pos] 0 apagado a 1 encendido (puede pasarse un poco por el rebote); [grow] 0 a 1 al pulsar. */
internal class ThumbRect(val left: Float, val right: Float, val top: Float, val bottom: Float)

internal fun switchThumbRect(trackW: Float, trackH: Float, pos: Float, grow: Float, dp: Float): ThumbRect {
    val p = pos.coerceIn(0f, 1f)           // el rebote del resorte no puede sacar el pulgar de la pista
    val d = (16f + 8f * p + 4f * grow.coerceIn(0f, 1f)) * dp
    val pad = ((trackH - d) / 2f).coerceAtLeast(0f)
    val stretch = 6f * dp * (1f - kotlin.math.abs(2f * p - 1f))
    val right = pad + d + (trackW - 2f * pad - d) * p
    val left = (right - d - stretch).coerceAtLeast(pad)
    return ThumbRect(left, right.coerceAtMost(trackW - pad), pad, pad + d)
}

/**
 * Interruptor propio (estilo Material 3 Expressive / Android 17). La pista cambia de color con un resorte de efectos (sin rebote);
 * el pulgar viaja con un resorte espacial (con el rebote del perfil de movimiento elegido), crece al pulsarlo y se ESTIRA mientras viaja.
 * Mantiene el rol de accesibilidad Switch, el estado marcado/desmarcado para lectores de pantalla y un área táctil de 48 dp.
 */
@Composable
fun OSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    track: Color = AccentBtn,
    thumb: Color = OnAccentBtn,
    forceDark: Boolean = false
) {
    val src = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val on = Motion.on
    val fx = if (on) Motion.effects<Color>() else androidx.compose.animation.core.snap()
    val offTrack = Tx2.copy(alpha = 0.28f)
    val trackColor by androidx.compose.animation.animateColorAsState(if (checked) track else offTrack, fx, label = "pistaSwitch")
    val thumbColor by androidx.compose.animation.animateColorAsState(if (checked) thumb else Tx2, fx, label = "pulgarSwitch")
    // Posición 0 (apagado) a 1 (encendido) con resorte espacial.
    val pos by androidx.compose.animation.core.animateFloatAsState(
        if (checked) 1f else 0f, if (on) Motion.tune(0.62f, 520f) else androidx.compose.animation.core.snap(), label = "posSwitch"
    )
    val grow by androidx.compose.animation.core.animateFloatAsState(
        if (pressed && enabled) 1f else 0f, if (on) Motion.tune(0.9f, 900f) else androidx.compose.animation.core.snap(), label = "creceSwitch"
    )
    val w = 52.dp; val h = 32.dp
    Box(
        modifier
            .size(width = 52.dp, height = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .toggleable(
                value = checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch,
                interactionSource = src, indication = null, onValueChange = onChange
            ),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(w, h)) {
            val r = size.height / 2f
            drawRoundRect(trackColor, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
            // Pulgar: 16 dp apagado, 24 dp encendido, +4 dp al pulsar. Mientras viaja se estira hasta 6 dp (máximo a mitad del recorrido).
            // El borde derecho del pulgar sigue la posición y el izquierdo se rezaga: así se estira en el sentido del viaje y nunca sale de la pista.
            val t = switchThumbRect(size.width, size.height, pos, grow, density)
            drawRoundRect(
                thumbColor, androidx.compose.ui.geometry.Offset(t.left, t.top),
                androidx.compose.ui.geometry.Size(t.right - t.left, t.bottom - t.top),
                androidx.compose.ui.geometry.CornerRadius((t.bottom - t.top) / 2f, (t.bottom - t.top) / 2f)
            )
        }
    }
}

@Composable
fun ORadio(selected: Boolean, onClick: () -> Unit) {
    RadioButton(
        selected = selected,
        onClick = onClick,
        colors = RadioButtonDefaults.colors(selectedColor = AccentBtn, unselectedColor = Tx2)
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun OSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    forceDark: Boolean = false,
    steps: Int = 0,
    fill: Color = Color.Unspecified,
    showThumb: Boolean = true
) {
    if (showThumb) {
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onFinished,
            colors = colors
        )
    } else {
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = modifier,
            enabled = enabled,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onFinished,
            colors = colors,
            thumb = { Spacer(Modifier.size(1.dp)) }
        )
    }
}

@Composable
fun OButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = if (accent) ButtonDefaults.buttonColors(containerColor = AccentBtn, contentColor = OnAccentBtn)
        else ButtonDefaults.buttonColors(containerColor = Card2, contentColor = Fg),
        content = content
    )
}

/**
 * Botón de icono de toda la app (sustituye al IconButton de Material, que dibuja un ripple cuadrado/redondo y no se mueve).
 * Mismo tamaño táctil (48 dp) y mismas firmas; al pulsarlo se encoge con resorte y se ilumina una pastilla circular suave.
 * Declarado en este paquete: tiene prioridad sobre el IconButton importado con comodín de material3.
 */
@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .softClick(androidx.compose.foundation.shape.CircleShape, enabled = enabled, scale = 0.86f, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides androidx.compose.material3.LocalContentColor.current.copy(
                alpha = androidx.compose.material3.LocalContentColor.current.alpha
            ),
            content = content
        )
    }
}

@Composable
fun OIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
}

/**
 * Cierre animado del diálogo actual. Los botones de un diálogo lo usan (vía [DialogAction]) para que pulsarlos también anime la salida:
 * primero se reproduce la salida y después se ejecuta la acción real del botón.
 */
internal val LocalDialogClose = androidx.compose.runtime.staticCompositionLocalOf<((() -> Unit) -> Unit)?> { null }

/**
 * Botón de texto para diálogos: muestra el texto y, al pulsarlo, anima la salida del diálogo y después ejecuta [onClick].
 * Fuera de un diálogo propio se comporta como un TextButton normal.
 */
@Composable
fun DialogAction(onClick: () -> Unit, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val close = LocalDialogClose.current
    androidx.compose.material3.TextButton(onClick = { if (close != null) close(onClick) else onClick() }, enabled = enabled, content = content)
}

/**
 * Diálogo propio (estilo Material 3 Expressive). Entra creciendo desde el 88 % con un resorte (con el rebote del perfil elegido) y un fundido
 * de efectos; al cerrar se encoge y se desvanece antes de desmontarse. Se cierra al tocar fuera y con atrás, igual que el de Material.
 * El fondo atenuado se funde a la vez.
 */
@Composable
fun OAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    forceDark: Boolean = false
) {
    val p = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(if (Motion.on) 0f else 1f) }
    var closing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) { if (Motion.on) p.animateTo(1f, Motion.spatial()) }
    // Pide cerrar: anima la salida y después ejecuta [after] (la acción real del botón) o, si no hay, avisa del cierre. No se repite.
    val closeThen: ((() -> Unit)) -> Unit = { after ->
        if (!closing) {
            closing = true
            scope.launch {
                if (Motion.on) p.animateTo(0f, Motion.effects())
                after()
            }
        }
    }
    val requestClose: () -> Unit = { closeThen { onDismissRequest() } }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = requestClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            val k = p.value.coerceIn(0f, 1.2f)
            androidx.compose.material3.Surface(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 560.dp)
                    .graphicsLayer {
                        val sc = 0.88f + 0.12f * k
                        scaleX = sc; scaleY = sc
                        alpha = p.value.coerceIn(0f, 1f)
                    },
                shape = RoundedCornerShape(28.dp),
                color = if (containerColor == Color.Unspecified) PopBg else containerColor,
                contentColor = if (textContentColor == Color.Unspecified) Fg else textContentColor,
                tonalElevation = 0.dp
            ) {
                androidx.compose.runtime.CompositionLocalProvider(LocalDialogClose provides closeThen) {
                Column(Modifier.padding(24.dp)) {
                    if (icon != null) Box(Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally).padding(bottom = 16.dp)) { icon() }
                    if (title != null) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.compose.material3.LocalContentColor provides (if (titleContentColor == Color.Unspecified) Fg else titleContentColor)
                        ) { androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.headlineSmall) { title() } }
                        Spacer(Modifier.height(16.dp))
                    }
                    if (text != null) {
                        androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.bodyMedium) { text() }
                        Spacer(Modifier.height(24.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                        if (dismissButton != null) { dismissButton(); Spacer(Modifier.width(8.dp)) }
                        confirmButton()
                    }
                }
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun OBottomSheet(
    onDismiss: () -> Unit,
    containerColor: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    forceDark: Boolean = false,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = if (containerColor == Color.Unspecified) PopBg else containerColor,
        contentColor = if (contentColor == Color.Unspecified) Fg else contentColor,
        tonalElevation = 0.dp,
        content = content
    )
}

/**
 * Opción de un menú desplegable. Igual que DropdownMenuItem pero sin el ripple rectangular de Material: al pulsarla se encoge un poco
 * con resorte y se ilumina una pastilla suave (el mismo toque que el resto de la app).
 */
@Composable
fun OMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true
) {
    // Fila propia (sin DropdownMenuItem): el item de Material consume el toque con su propio clickable y el nuestro nunca se ejecutaría.
    // Mismas medidas que Material: alto mínimo 48 dp y margen horizontal de 12 dp.
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .softClick(RoundedCornerShape(16.dp), enabled = enabled, scale = 0.97f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else 0.38f),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        if (leadingIcon != null) { leadingIcon(); Spacer(Modifier.width(12.dp)) }
        androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.MaterialTheme.typography.bodyLarge) { text() }
    }
}

@Composable
fun OMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    forceDark: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        offset = offset,
        content = content
    )
}
