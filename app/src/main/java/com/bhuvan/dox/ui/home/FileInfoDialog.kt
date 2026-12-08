@file:OptIn(ExperimentalMaterial3Api::class)

package com.bhuvan.dox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.data.DoxFile
import com.bhuvan.dox.ui.components.FileTypeIcon
import com.bhuvan.dox.ui.theme.surfaceRowColor
import com.bhuvan.dox.util.formatDateTime
import com.bhuvan.dox.util.formatFileSize

/**
 * Long-press dialog. [file] is a snapshot, so the dialog stays put even if un-favouriting
 * makes the file disappear from the lists behind it.
 */
@Composable
fun FileInfoDialog(
    file: DoxFile,
    showRemoveFromRecents: Boolean,
    onSetFavourite: (Boolean) -> Unit,
    onRemoveFromRecents: () -> Unit,
    onSave: (newBaseName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var favourite by remember(file.uri) { mutableStateOf(file.isFavourite) }
    var name by remember(file.uri) { mutableStateOf(file.baseName) }
    val trimmed = name.trim()
    val changed = trimmed.isNotEmpty() && trimmed != file.baseName

    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // icon "card" with the heart in its top-right corner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceRowColor(pressed = true)),
                    contentAlignment = Alignment.Center,
                ) {
                    FileTypeIcon(file.type, size = 72.dp)
                    IconToggleButton(
                        checked = favourite,
                        onCheckedChange = { favourite = it; onSetFavourite(it) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                    ) {
                        Icon(
                            if (favourite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (favourite) "Remove from favourites" else "Add to favourites",
                            tint = if (favourite) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace("/", "") },
                    label = { Text("File name") },
                    suffix = { Text(".${file.extension}") }, // extension stays fixed so it can't be broken
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    InfoRow("Last modified", formatDateTime(file.lastModified))
                    InfoRow("File type", "${file.extension.uppercase()} · ${file.type.label}")
                    InfoRow("Size", formatFileSize(context, file.size))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (showRemoveFromRecents) {
                        OutlinedButton(onClick = onRemoveFromRecents, modifier = Modifier.weight(1f)) {
                            Text("Remove from recents", textAlign = TextAlign.Center, maxLines = 2)
                        }
                    }
                    Button(
                        onClick = { if (changed) onSave(trimmed) else onDismiss() },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (changed) "Save" else "Close") }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
