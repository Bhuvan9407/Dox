package com.bhuvan.dox.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bhuvan.dox.data.ReleaseInfo
import com.bhuvan.dox.data.shareApk
import com.bhuvan.dox.ui.components.ActionPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsCard
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.components.SwitchPreference
import com.bhuvan.dox.util.openUrl
import kotlinx.coroutines.launch

@Composable
fun UpdatesScreen(
    onBackClick: () -> Unit,
    viewModel: UpdatesViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val autoCheck by viewModel.autoCheck.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.loadChangelogs() }

    val check = state.check
    val status = when (check) {
        CheckState.Idle -> "Current version ${viewModel.currentVersion}"
        CheckState.Checking -> "Checking…"
        CheckState.UpToDate -> "You're on the latest version (${viewModel.currentVersion})"
        is CheckState.Available -> "Version ${check.release.tag} is available"
        is CheckState.Failed -> check.message
    }

    SettingsScaffold(title = "Updates", onBackClick = onBackClick) {
        Spacer(Modifier.height(8.dp))
        SettingsGroup {
            item { shape ->
                SwitchPreference(
                    title = "Automatically check for updates",
                    subtitle = "Look for a new version when Dox starts",
                    checked = autoCheck,
                    onCheckedChange = viewModel::setAutoCheck,
                    shape = shape,
                )
            }
            item { shape ->
                ActionPreference(
                    title = "Check for updates",
                    subtitle = status,
                    icon = Icons.Filled.Refresh,
                    onClick = viewModel::checkForUpdates,
                    shape = shape,
                )
            }
            if (check is CheckState.Available) {
                item { shape ->
                    ActionPreference(
                        title = "Download ${check.release.tag}",
                        subtitle = "Opens the release page on GitHub",
                        icon = Icons.Filled.Download,
                        onClick = { context.openUrl(check.release.url) },
                        shape = shape,
                    )
                }
            }
            item { shape ->
                ActionPreference(
                    title = "Share app APK",
                    subtitle = "Send the installed version of Dox to someone else",
                    icon = Icons.Filled.Share,
                    onClick = { scope.launch { shareApk(context) } },
                    shape = shape,
                )
            }
        }

        SectionHeader("Changelogs")
        SettingsGroup {
            when {
                state.releasesLoading && state.releases.isEmpty() ->
                    item { shape -> MessageCard("Loading changelogs…", shape) }

                state.releases.isEmpty() ->
                    item { shape -> MessageCard(state.releasesError ?: "No releases published yet", shape) }

                else -> state.releases.take(10).forEach { release ->
                    item { shape -> ChangelogCard(release, shape) }
                }
            }
        }
    }
}

@Composable
private fun MessageCard(message: String, shape: Shape) {
    SettingsCard(shape = shape) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChangelogCard(release: ReleaseInfo, shape: Shape) {
    // GitHub release notes are Markdown; strip the most common symbols so they read as plain text.
    val notes = release.body
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace("**", "")
        .trim()

    SettingsCard(shape = shape) {
        Text(
            text = release.name.ifBlank { release.tag },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = listOf(release.tag, release.date).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = notes.ifBlank { "No release notes." },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
