package com.bhuvan.dox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import com.bhuvan.dox.ui.theme.surfaceRowColor

/* -------------------------------------------------------------------------- */
/*  Screen frame                                                              */
/* -------------------------------------------------------------------------- */

/** Settings pages use the shared [DoxScaffold] with a back arrow. */
@Composable
fun SettingsScaffold(
    title: String,
    onBackClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DoxScaffold(title = title, onBackClick = onBackClick, content = content)
}

/* -------------------------------------------------------------------------- */
/*  Grouping                                                                  */
/* -------------------------------------------------------------------------- */

/** Colored label above a group, e.g. "Theme". */
@Composable
fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp),
    )
}

/** Big outer corners, small inner corners: this is what makes the rows read as one connected group. */
private fun groupShape(index: Int, count: Int): Shape {
    val outer = 28.dp
    val inner = 6.dp
    val first = index == 0
    val last = index == count - 1
    return RoundedCornerShape(
        topStart = if (first) outer else inner,
        topEnd = if (first) outer else inner,
        bottomStart = if (last) outer else inner,
        bottomEnd = if (last) outer else inner,
    )
}

class SettingsGroupScope {
    internal val items = mutableListOf<@Composable (Shape) -> Unit>()

    /** Add one row. The [Shape] it receives already has the right corners for its position. */
    fun item(content: @Composable (Shape) -> Unit) {
        items += content
    }
}

@Composable
fun SettingsGroup(content: SettingsGroupScope.() -> Unit) {
    val items = SettingsGroupScope().apply(content).items
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        items.forEachIndexed { index, row -> row(groupShape(index, items.size)) }
    }
}

/* -------------------------------------------------------------------------- */
/*  Rows                                                                      */
/* -------------------------------------------------------------------------- */

@Composable
private fun PreferenceCard(
    shape: Shape,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            content = content,
        )
    }
}

@Composable
private fun TitleAndSubtitle(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Title, optional subtitle and a switch with a check mark in the thumb. */
@Composable
fun SwitchPreference(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shape: Shape,
    subtitle: String? = null,
) {
    PreferenceCard(shape = shape, onClick = { onCheckedChange(!checked) }) {
        TitleAndSubtitle(title, subtitle, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            thumbContent = if (checked) {
                {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(SwitchDefaults.IconSize),
                    )
                }
            } else {
                null
            },
        )
    }
}

/** Title on the left, current value (in the primary color) plus an expressive popup chooser. */
@Composable
fun <T> DropdownPreference(
    title: String,
    selected: T,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    shape: Shape,
    subtitle: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorOffset by remember { mutableStateOf(IntOffset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .trackPressPosition { anchorOffset = it.round() },
    ) {
        PreferenceCard(shape = shape, onClick = { expanded = true }) {
            TitleAndSubtitle(title, subtitle, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = optionLabel(selected),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
        }
        ExpressiveSelectionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            anchorOffset = anchorOffset,
            options = options,
            selectedOption = selected,
            optionLabel = { optionLabel(it) },
            onOptionSelected = onSelect,
        )
    }
}

/** Row that opens another screen. */
@Composable
fun NavigationPreference(
    title: String,
    onClick: () -> Unit,
    shape: Shape,
    subtitle: String? = null,
) {
    PreferenceCard(shape = shape, onClick = onClick) {
        TitleAndSubtitle(title, subtitle, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

/** A plain rounded card in the same style as the rows, for custom content (changelogs, creator...). */
@Composable
fun SettingsCard(
    shape: Shape,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceRowColor(),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            content = content,
        )
    }
}

/** A row that does something when tapped (check for updates, share...), with an optional leading icon. */
@Composable
fun ActionPreference(
    title: String,
    onClick: () -> Unit,
    shape: Shape,
    subtitle: String? = null,
    icon: ImageVector? = null,
) {
    PreferenceCard(shape = shape, onClick = onClick) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(16.dp))
        }
        TitleAndSubtitle(title, subtitle, Modifier.weight(1f))
    }
}

/** A row that shows a color swatch on the right (Theme color). */
@Composable
fun ColorPreference(
    title: String,
    color: Color,
    onClick: () -> Unit,
    shape: Shape,
    subtitle: String? = null,
) {
    PreferenceCard(shape = shape, onClick = onClick) {
        TitleAndSubtitle(title, subtitle, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}
