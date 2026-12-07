package com.bhuvan.dox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.bhuvan.dox.ui.components.NavigationPreference
import com.bhuvan.dox.ui.components.SectionHeader
import com.bhuvan.dox.ui.components.SettingsGroup
import com.bhuvan.dox.ui.components.SettingsScaffold
import com.bhuvan.dox.ui.theme.DoxTheme
import com.bhuvan.dox.ui.theme.SettingsAwareDoxTheme

private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_APPEARANCE = "settings/appearance"

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SettingsAwareDoxTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val navController = rememberNavController()
                    NavHost(navController = navController, startDestination = ROUTE_SETTINGS) {
                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                onBackClick = { finish() },
                                onAppearanceClick = { navController.navigate(ROUTE_APPEARANCE) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Settings home: one row per category. Add Viewer, Storage, About... here as you build them. */
@Composable
fun SettingsScreen(
    onBackClick: () -> Unit,
    onAppearanceClick: () -> Unit,
) {
    SettingsScaffold(title = "Settings", onBackClick = onBackClick) {
        SectionHeader("General")
        SettingsGroup {
            item { shape ->
                NavigationPreference(
                    title = "Appearance",
                    subtitle = "Theme, colors and dark mode",
                    onClick = onAppearanceClick,
                    shape = shape,
                )
            }
        }
    }
}

@Preview
@Composable
private fun SettingsPreview() {
    DoxTheme {
        SettingsScreen(onBackClick = {}, onAppearanceClick = {})
    }
}
