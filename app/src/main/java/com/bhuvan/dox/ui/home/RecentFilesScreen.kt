package com.bhuvan.dox.ui.home

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.DoxFile
import com.bhuvan.dox.ui.components.DoxScaffold

/** Every recent file (up to 50), same row design and long-press dialog as Home. */
@Composable
fun RecentFilesScreen(
    viewModel: FilesViewModel,
    onBackClick: () -> Unit,
    onOpenReader: (uri: String, writeMode: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val recents by viewModel.recents.collectAsStateWithLifecycle()
    var dialogFile by remember { mutableStateOf<DoxFile?>(null) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    DoxScaffold(title = "Recent files", onBackClick = onBackClick) {
        if (recents.isEmpty()) {
            EmptyHint("Files you open will show up here.")
        } else {
            recents.forEach { file ->
                FileListItem(
                    file = file,
                    onClick = {
                        viewModel.openExisting(file) { uri ->
                            if (uri == null) toast("Can't open this file. It may have been moved or deleted.")
                            else onOpenReader(uri, false)
                        }
                    },
                    onLongClick = { dialogFile = file },
                    trailing = { RemoveFromRecentsButton { viewModel.removeFromRecents(file) } },
                )
            }
        }
    }

    dialogFile?.let { file ->
        FileInfoDialog(
            file = file,
            showRemoveFromRecents = true,
            onSetFavourite = { viewModel.setFavourite(file, it) },
            onRemoveFromRecents = { viewModel.removeFromRecents(file); dialogFile = null },
            onSave = { newBase ->
                viewModel.rename(file, "$newBase.${file.extension}") { ok ->
                    if (!ok) toast("Couldn't rename. This location doesn't allow it.")
                }
                dialogFile = null
            },
            onDismiss = { dialogFile = null },
        )
    }
}
