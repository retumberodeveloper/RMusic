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
import androidx.compose.material3.IconButton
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
        colors = RadioButtonDefaults.colors(selectedColor = Fg, unselectedColor = Tx2)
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

@Composable
fun OIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
}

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
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = RoundedCornerShape(28.dp),
        containerColor = if (containerColor == Color.Unspecified) PopBg else containerColor,
        titleContentColor = if (titleContentColor == Color.Unspecified) Fg else titleContentColor,
        textContentColor = if (textContentColor == Color.Unspecified) Fg else textContentColor
    )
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
