package com.bhuvan.dox.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bhuvan.dox.ui.components.ActionPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsCard
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.util.appVersionName
import com.bhuvan.dox.util.openUrl

private const val REPO_URL = "https://github.com/Bhuvan9407/Dox"
private const val CREATOR_URL = "https://github.com/Bhuvan9407"

@Composable
fun AboutScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.appVersionName() }

    SettingsScaffold(title = "About Dox", onBackClick = onBackClick) {
        // App header: icon, name, version
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(96.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(text = "Dox", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = "v$version",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Open and read your documents with a Material 3 Expressive design.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        SectionHeader("Socials")
        SettingsGroup {
            item { shape ->
                ActionPreference(
                    title = "GitHub",
                    subtitle = "github.com/Bhuvan9407/Dox",
                    icon = Icons.Filled.Code,
                    onClick = { context.openUrl(REPO_URL) },
                    shape = shape,
                )
            }
        }

        SectionHeader("Creator")
        SettingsGroup {
            item { shape ->
                SettingsCard(shape = shape, onClick = { context.openUrl(CREATOR_URL) }) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Start,
                    ) {
                        // Simple initial avatar. (Load github.com/Bhuvan9407.png with Coil if you want the real photo.)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "B",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(text = "Bhuvan", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "github.com/Bhuvan9407",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
