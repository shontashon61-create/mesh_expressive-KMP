package ru.mesh.expressive.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// Keep the welcome screen's original spacing, but never clip login actions on SE or at large type.
@Composable
internal fun WelcomeColumn(content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
            content = content
        )
    }
}

@Composable
internal fun SeasonPicker(welcome: Boolean = false) {
    val state = LocalSeason.current ?: return
    val reduced = LocalSeasonReduceMotion.current
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("Дизайн", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth.value < 245f * androidx.compose.ui.platform.LocalDensity.current.fontScale
            val container = Modifier.fillMaxWidth().selectableGroup().clip(RoundedCornerShape(20.dp))
                .background(colors.surfaceContainerHighest).padding(4.dp)
            @Composable
            fun Option(winter: Boolean, size: Modifier) {
                val selected = state.winter == winter
                val fraction by animateFloatAsState(
                    if (selected) 1f else 0f,
                    tween(if (reduced || !state.motion) 0 else 145),
                    label = "Design selection"
                )
                // Keep foreground and fill paired; interpolate only the small indicator.
                Row(
                    size.clip(RoundedCornerShape(16.dp))
                        .background(if (selected) colors.primary else colors.surfaceContainerHighest)
                        .selectable(selected, role = Role.RadioButton, onClick = { state.choose(winter) })
                        .heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check, null, modifier = Modifier.size(16.dp),
                            tint = lerp(colors.primary, colors.onPrimary, fraction)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (winter) "Новогодний" else "Обычный",
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        color = if (selected) colors.onPrimary else colors.onSurface
                    )
                }
            }
            if (compact) {
                Column(container, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Option(false, Modifier.fillMaxWidth())
                    Option(true, Modifier.fillMaxWidth())
                }
            } else {
                Row(container, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Option(false, Modifier.weight(1f))
                    Option(true, Modifier.weight(1f))
                }
            }
        }
        if (state.winter) {
            if (!welcome) {
                WinterScene(Modifier.fillMaxWidth().height(78.dp))
                Text(
                    "Свои цвета, обои и эффекты вернутся при выборе обычного дизайна.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                )
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .toggleable(state.animateWelcome(reduced), enabled = !reduced, role = Role.Switch, onValueChange = state::allowMotion)
                    .heightIn(min = 44.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (reduced) "Анимация отключена в системе" else "Анимация снега при входе",
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurface
                )
                val on = state.animateWelcome(reduced)
                Box(
                    Modifier.size(44.dp, 26.dp).clip(CircleShape)
                        .background(if (on) colors.primary else colors.outline).padding(3.dp),
                    contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Box(Modifier.size(20.dp).background(if (on) colors.onPrimary else colors.surface, CircleShape))
                }
            }
        }
    }
}
