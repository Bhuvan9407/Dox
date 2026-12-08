@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.bhuvan.dox.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemShapes
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

@Composable
fun groupedMenuItemShapes(
    index: Int,
    count: Int,
    groupIndex: Int = 0,
    groupCount: Int = 1,
): MenuItemShapes {
    val shapes = MenuDefaults.itemShape(index, count)
    val group = MenuDefaults.groupShape(groupIndex, groupCount).shape
    return shapes.copy(shape = matchMenuGroupCorners(shapes.shape, group, index, count))
}

private fun matchMenuGroupCorners(
    item: Shape,
    group: Shape,
    index: Int,
    count: Int,
): Shape {
    if (item !is CornerBasedShape || group !is CornerBasedShape) return item
    return item.copy(
        topStart = if (index == 0) group.topStart else item.topStart,
        topEnd = if (index == 0) group.topEnd else item.topEnd,
        bottomStart = if (index == count - 1) group.bottomStart else item.bottomStart,
        bottomEnd = if (index == count - 1) group.bottomEnd else item.bottomEnd,
    )
}

/**
 * Material 3 Expressive popup selection menu modeled directly after Metrolist's ExpressiveSelectionMenu.
 */
@Composable
fun <T> BoxScope.ExpressiveSelectionMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    options: List<T>,
    selectedOption: T?,
    onOptionSelected: (T) -> Unit,
    optionLabel: @Composable (T) -> String,
    anchorOffset: IntOffset = IntOffset.Zero,
    optionIcon: (@Composable (T) -> Unit)? = null,
    optionSupportingText: (@Composable (T) -> String?)? = null,
    optionEnabled: (T) -> Boolean = { true },
) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier
            .matchParentSize()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints())
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(anchorOffset.x, anchorOffset.y)
                }
            },
    ) {
        DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismissRequest) {
            val scrollState = rememberScrollState()
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(0, 1),
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(scrollState),
            ) {
                options.forEachIndexed { index, option ->
                    val shapes = groupedMenuItemShapes(index, options.size)
                    val onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOptionSelected(option)
                        onDismissRequest()
                    }
                    val text: @Composable () -> Unit = { Text(optionLabel(option)) }
                    val leadingIcon: (@Composable () -> Unit)? = optionIcon?.let { { it(option) } }
                    val supportingText: (@Composable () -> Unit)? =
                        optionSupportingText?.invoke(option)?.let { { Text(it) } }

                    if (selectedOption == null) {
                        DropdownMenuItem(
                            onClick = onClick,
                            text = text,
                            shape = shapes.shape,
                            leadingIcon = leadingIcon,
                            supportingText = supportingText,
                            enabled = optionEnabled(option),
                        )
                    } else {
                        SelectableDropdownMenuItem(
                            selected = option == selectedOption,
                            onClick = onClick,
                            text = text,
                            shapes = shapes,
                            leadingIcon = leadingIcon,
                            supportingText = supportingText,
                            enabled = optionEnabled(option),
                            selectedLeadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

fun Modifier.trackPressPosition(onPress: (Offset) -> Unit): Modifier = composed {
    val currentOnPress by rememberUpdatedState(onPress)
    pointerInput(Unit) {
        awaitEachGesture {
            currentOnPress(awaitFirstDown(requireUnconsumed = false).position)
        }
    }
}
