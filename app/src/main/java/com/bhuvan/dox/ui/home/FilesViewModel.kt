package com.bhuvan.dox.ui.home

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bhuvan.dox.data.DoxFile
import com.bhuvan.dox.data.FileRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One instance for the whole app (created in DoxApp) so Home and "Recent files" stay in sync. */
class FilesViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = FileRepository(app)

    val files: StateFlow<List<DoxFile>> =
        repo.files.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val recents: StateFlow<List<DoxFile>> = files
        .map { list -> list.filter { it.isRecent }.sortedByDescending { it.lastOpened } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val favourites: StateFlow<List<DoxFile>> = files
        .map { list -> list.filter { it.isFavourite }.sortedByDescending { it.favouritedAt } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Registers a picked/created file as a recent. [onResult] gets the file's uri, or null on failure. */
    fun open(uri: Uri, onResult: (String?) -> Unit) {
        viewModelScope.launch { onResult(repo.markOpened(uri)?.uri) }
    }

    fun openExisting(file: DoxFile, onResult: (String?) -> Unit) = open(Uri.parse(file.uri), onResult)

    fun setFavourite(file: DoxFile, favourite: Boolean) {
        viewModelScope.launch { repo.setFavourite(file, favourite) }
    }

    fun removeFromRecents(file: DoxFile) {
        viewModelScope.launch { repo.removeFromRecents(file.uri) }
    }

    fun rename(file: DoxFile, newFullName: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch { onResult(repo.rename(file.uri, newFullName)) }
    }

    fun refreshMetadata(uri: String) {
        viewModelScope.launch { repo.refreshMetadata(Uri.parse(uri)) }
    }
}
