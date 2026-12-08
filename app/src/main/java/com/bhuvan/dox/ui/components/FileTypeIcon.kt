package com.bhuvan.dox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.data.DocType
import com.bhuvan.dox.ui.theme.surfaceRowColor

val DocType.icon: ImageVector
    get() = when (this) {
        DocType.DOCX -> Icons.Filled.Description
        DocType.XLSX -> Icons.Filled.TableChart
        DocType.PPTX -> Icons.Filled.Slideshow
        DocType.PDF -> Icons.Filled.PictureAsPdf
        DocType.TXT -> Icons.AutoMirrored.Filled.Notes
    }

/**
 * Monochrome glyph for a file type, sitting on a tonal tile. Colours come from the theme
 * (so it follows Material You / the user's seed colour) instead of Office/Acrobat brand colours.
 */
@Composable
fun FileTypeIcon(type: DocType, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (type) {
        DocType.DOCX -> scheme.primaryContainer to scheme.onPrimaryContainer
        DocType.XLSX -> scheme.secondaryContainer to scheme.onSecondaryContainer
        DocType.PPTX -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        DocType.PDF -> scheme.errorContainer to scheme.onErrorContainer
        DocType.TXT -> scheme.surfaceRowColor(pressed = true) to scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = type.icon,
            contentDescription = type.label,
            tint = content,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}
