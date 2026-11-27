package com.pavel.pocketslice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pavel.pocketslice.ui.theme.BambuColors

@Composable
fun Panel(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Surface(color = BambuColors.Panel, shape = RoundedCornerShape(8.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 3.dp, height = 14.dp).background(BambuColors.Green))
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                trailing()
            }
            Spacer(Modifier.padding(top = 8.dp))
            content()
        }
    }
}

/** Bambu-style preset combo box. */
@Composable
fun <T> PresetDropdown(
    label: String,
    selected: T?,
    items: List<T>,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    leading: (@Composable (T) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = BambuColors.TextDim, fontSize = 12.sp)
        Box {
            Row(
                Modifier.fillMaxWidth()
                    .background(BambuColors.PanelRaised, RoundedCornerShape(6.dp))
                    .border(1.dp, BambuColors.Divider, RoundedCornerShape(6.dp))
                    .clickable { open = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected != null && leading != null) { leading(selected); Spacer(Modifier.width(8.dp)) }
                Text(selected?.let(itemLabel) ?: "—", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f), fontSize = 14.sp)
                Icon(Icons.Default.ArrowDropDown, null, tint = BambuColors.TextDim)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                items.forEach { item ->
                    if (leading != null) {
                        DropdownMenuItem(
                            text = { Text(itemLabel(item), fontSize = 14.sp) },
                            leadingIcon = { leading(item) },
                            onClick = { open = false; onSelect(item) },
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(itemLabel(item), fontSize = 14.sp) },
                            onClick = { open = false; onSelect(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ColorDot(hex: String, size: Int = 16, onClick: (() -> Unit)? = null, selected: Boolean = false) {
    val c = parseColor(hex)
    Box(
        Modifier.size(size.dp)
            .background(c, CircleShape)
            .border(if (selected) 2.dp else 1.dp, if (selected) Color.White else BambuColors.Divider, CircleShape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    )
}

fun parseColor(hex: String): Color = try {
    val h = hex.removePrefix("#")
    when (h.length) {
        6 -> Color(("FF$h").toLong(16))
        8 -> Color((h.substring(6) + h.substring(0, 6)).toLong(16)) // RRGGBBAA → AARRGGBB
        else -> Color.Gray
    }
} catch (_: Exception) { Color.Gray }

fun colorToInt(hex: String): Int = try {
    val h = hex.removePrefix("#").take(6)
    (0xFF000000.toInt()) or h.toInt(16)
} catch (_: Exception) { 0xFF00AE42.toInt() }

@Composable
fun SettingRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        content()
    }
}

@Composable
fun SmallField(value: String, onChange: (String) -> Unit, suffix: String = "", width: Int = 96) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        suffix = { if (suffix.isNotEmpty()) Text(suffix, fontSize = 12.sp) },
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = Modifier.width(width.dp),
    )
}

/**
 * Number input that keeps what you type (e.g. "104." on the way to "104.14") instead of being
 * reformatted after every key, accepts both "." and "," and shows the decimal keyboard.
 * [value] changes from outside (slider, buttons) update the text.
 */
@Composable
fun NumberField(value: Float, onValue: (Float) -> Unit, suffix: String = "", width: Int = 96, decimals: Int = 2,
                valid: (Float) -> Boolean = { true }) {
    fun fmt(v: Float): String {
        val s = String.format(java.util.Locale.US, "%.${decimals}f", v)
        return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
    }
    var text by remember { mutableStateOf(fmt(value)) }
    // follow outside changes (slider, preset buttons), but keep the text while it already means this value
    androidx.compose.runtime.LaunchedEffect(value) {
        val p = text.replace(',', '.').toFloatOrNull()
        if (p == null || kotlin.math.abs(p - value) > 0.0001f * maxOf(1f, kotlin.math.abs(value))) text = fmt(value)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            val clean = t.filter { it.isDigit() || it == '.' || it == ',' || it == '-' }
            text = clean
            clean.replace(',', '.').toFloatOrNull()?.let { if (valid(it)) onValue(it) }
        },
        singleLine = true,
        suffix = { if (suffix.isNotEmpty()) Text(suffix, fontSize = 12.sp) },
        textStyle = MaterialTheme.typography.bodySmall,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
        modifier = Modifier.width(width.dp),
    )
}

@Composable
fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(label) {
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = BambuColors.Green))
    }
}
