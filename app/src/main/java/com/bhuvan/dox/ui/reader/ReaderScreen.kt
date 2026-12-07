package com.bhuvan.dox.ui.reader

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.ui.components.DoxScaffold
import com.bhuvan.dox.ui.home.FilesViewModel

/** Placeholder: the real viewer (and writing mode) comes next. */
@Composable
fun ReaderScreen(
    uri: String,
    writeMode: Boolean,
    viewModel: FilesViewModel,
    onBackClick: () -> Unit,
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    val file = files.firstOrNull { it.uri == uri }
    DoxScaffold(title = file?.name ?: "Document", onBackClick = onBackClick, collapsing = false) {
        Text(
            if (writeMode) "Writing mode (coming soon)" else "Reading mode (coming soon)",
            modifier = Modifier.padding(16.dp),
        )
    }
}
