@file:OptIn(ExperimentalMaterial3Api::class)

package com.sharpscale.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * One UI inspired building blocks: soft glass surfaces, a light top edge and a gentle shadow for depth,
 * translucent fills, and an unmistakable outlined state for the selected option.
 */

@Composable
fun isDarkSurface(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Soft two-tone gradient with two blurred colour glows, so the translucent cards have something to pick up. */
@Composable
fun Modifier.appBackdrop(): Modifier {
    val primary = MaterialTheme.colorScheme.primary
    val dark = isDarkSurface()
    val top = if (dark) Color(0xFF0B0D14) else Color(0xFFEAF1FD)
    val bottom = if (dark) Color(0xFF05060A) else Color(0xFFF6F3FA)
    val violet = Color(0xFFB07CFF)
    return this
        .background(Brush.verticalGradient(listOf(top, bottom)))
        .drawBehind {
            val c1 = Offset(size.width * 0.15f, size.height * 0.08f)
            val r1 = size.width * 0.9f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(primary.copy(alpha = if (dark) 0.30f else 0.22f), Color.Transparent), center = c1, radius = r1,
                ),
                radius = r1, center = c1,
            )
            val c2 = Offset(size.width * 0.95f, size.height * 0.55f)
            val r2 = size.width * 0.8f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(violet.copy(alpha = if (dark) 0.22f else 0.16f), Color.Transparent), center = c2, radius = r2,
                ),
                radius = r2, center = c2,
            )
        }
}

@Composable
fun GlassCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkSurface()
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.18f))
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        cs.surface.copy(alpha = if (dark) 0.78f else 0.86f),
                        cs.surface.copy(alpha = if (dark) 0.62f else 0.66f),
                    ),
                ),
            )
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (dark) 0.22f else 0.95f),
                        Color.White.copy(alpha = if (dark) 0.04f else 0.25f),
                    ),
                ),
                shape,
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

/**
 * Selectable option. Selected = thick accent outline + tinted translucent fill + check mark + stronger glow.
 * Not selected = thin neutral outline with a light top edge, so the difference is obvious at a glance.
 */
@Composable
fun OptionChip(selected: Boolean, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkSurface()
    val shape = RoundedCornerShape(18.dp)
    val fill = if (selected) {
        Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.34f), cs.primary.copy(alpha = 0.16f)))
    } else {
        Brush.verticalGradient(
            listOf(cs.surface.copy(alpha = if (dark) 0.55f else 0.80f), cs.surface.copy(alpha = if (dark) 0.25f else 0.35f)),
        )
    }
    val edge = if (selected) {
        Brush.verticalGradient(listOf(cs.primary, cs.primary))
    } else {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = if (dark) 0.30f else 0.95f), cs.outline.copy(alpha = 0.45f)),
        )
    }
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .shadow(
                if (selected) 8.dp else 3.dp, shape,
                ambientColor = if (selected) cs.primary.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.08f),
                spotColor = if (selected) cs.primary.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.18f),
            )
            .clip(shape)
            .background(fill)
            .border(if (selected) 2.dp else 1.dp, edge, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Text("✓", color = cs.primary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            color = if (selected) cs.primary else cs.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * One UI style slider: a thin rounded track with an accent fill and a round, glossy thumb with an accent ring.
 * No tick dots and no thick bar.
 */
@Composable
fun OneSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val thumbSize = 28.dp
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .alpha(if (enabled) 1f else 0.45f),
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        thumb = {
            Box(
                Modifier
                    .size(thumbSize)
                    .shadow(6.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.30f))
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE3E8F1))))
                    .border(2.5.dp, cs.primary, CircleShape),
            )
        },
        track = { state ->
            val range = state.valueRange
            val span = range.endInclusive - range.start
            val fraction = if (span > 0f) ((state.value - range.start) / span).coerceIn(0f, 1f) else 0f
            BoxWithConstraints(Modifier.fillMaxWidth().height(thumbSize), contentAlignment = Alignment.CenterStart) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(cs.onSurface.copy(alpha = 0.14f)),
                )
                Box(
                    Modifier
                        .width(maxWidth * fraction)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(cs.primary.copy(alpha = 0.55f), cs.primary))),
                )
            }
        },
    )
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    val fill = if (enabled) {
        Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.95f), cs.primary.copy(alpha = 0.74f)))
    } else {
        Brush.verticalGradient(listOf(cs.onSurface.copy(alpha = 0.14f), cs.onSurface.copy(alpha = 0.08f)))
    }
    Box(
        modifier
            .height(56.dp)
            .shadow(
                if (enabled) 10.dp else 0.dp, shape,
                ambientColor = cs.primary.copy(alpha = 0.25f), spotColor = cs.primary.copy(alpha = 0.55f),
            )
            .clip(shape)
            .background(fill)
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.05f))), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) cs.onPrimary else cs.onSurface.copy(alpha = 0.4f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun SoftButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkSurface()
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .height(48.dp)
            .shadow(3.dp, shape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.18f))
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(cs.surface.copy(alpha = if (dark) 0.55f else 0.80f), cs.surface.copy(alpha = if (dark) 0.25f else 0.35f)),
                ),
            )
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.30f else 0.95f), cs.outline.copy(alpha = 0.45f))),
                shape,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = cs.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun GlassSwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.45f),
            )
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = cs.primary,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = cs.onSurface.copy(alpha = 0.25f),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}
