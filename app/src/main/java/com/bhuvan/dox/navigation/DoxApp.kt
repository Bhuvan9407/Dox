package com.bhuvan.dox.navigation

import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.navArgument
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.bhuvan.dox.ui.home.FilesViewModel
import com.bhuvan.dox.ui.home.HomeScreen
import com.bhuvan.dox.ui.home.RecentFilesScreen
import com.bhuvan.dox.ui.reader.ReaderScreen
import com.bhuvan.dox.ui.settings.AboutScreen
import com.bhuvan.dox.ui.settings.FontsScreen
import com.bhuvan.dox.ui.settings.SettingsScreen
import com.bhuvan.dox.ui.settings.SettingsViewModel
import com.bhuvan.dox.ui.settings.UpdatesScreen
import com.bhuvan.dox.ui.settings.UpdatesViewModel
import com.bhuvan.dox.util.openUrl

/** Every screen in the app has one route (a name). Add new screens here. */
object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val FONTS = "settings/fonts"
    const val UPDATES = "settings/updates"
    const val ABOUT = "settings/about"
    const val RECENTS = "recents"
    const val READER = "reader/{uri}?write={write}"

    /** The file's uri is encoded because it contains slashes and colons. */
    fun reader(uri: String, write: Boolean) = "reader/${Uri.encode(uri)}?write=$write"
}

/**
 * The whole app: a single NavHost holding every screen, so the same transition plays everywhere.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DoxApp(
    externalUri: Uri? = null,
    externalMime: String? = null,
    onExitApp: () -> Unit = {},
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val startDestination = remember(externalUri) {
        if (externalUri != null) Routes.reader(externalUri.toString(), write = false) else Routes.HOME
    }

    // One shared instance for the whole app (the Activity owns it).
    val updatesViewModel: UpdatesViewModel = viewModel()
    val launchPrompt by updatesViewModel.launchPrompt.collectAsStateWithLifecycle()
    LaunchedEffect(externalUri) {
        if (externalUri == null) updatesViewModel.checkOnLaunch()
    }

    // Recent + favourite files, shared by Home, Recent files and the reader.
    val filesViewModel: FilesViewModel = viewModel()
    // Pre-warmed settings state so navigating to Settings, Fonts, or Readers never stalls on DataStore.
    val settingsViewModel: SettingsViewModel = viewModel()

    // Timing comes from the theme's Material motion scheme (the same one Metrolist uses).
    val motionScheme = MaterialTheme.motionScheme
    val spatialSpec = remember(motionScheme) { motionScheme.fastSpatialSpec<Float>() }
    val effectsSpec = remember(motionScheme) { motionScheme.fastEffectsSpec<Float>() }

    // The Surface paints the background behind the animating screens so nothing "shows through".
    Surface(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            // Exact transition from Metrolist's NavigationTransition: both entering and exiting
            // screens scale smoothly between 0.96f and 1.00f with fastSpatialSpec + fastEffectsSpec.
            enterTransition = { scaleIn(spatialSpec, initialScale = 0.96f) + fadeIn(effectsSpec) },
            exitTransition = { scaleOut(spatialSpec, targetScale = 0.96f) + fadeOut(effectsSpec) },
            popEnterTransition = { scaleIn(spatialSpec, initialScale = 0.96f) + fadeIn(effectsSpec) },
            popExitTransition = { scaleOut(spatialSpec, targetScale = 0.96f) + fadeOut(effectsSpec) },
            sizeTransform = null,
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    viewModel = filesViewModel,
                    onSettingsClick = { navController.navigate(Routes.SETTINGS) },
                    onOpenReader = { uri, write -> navController.navigate(Routes.reader(uri, write)) },
                    onSeeAllRecents = { navController.navigate(Routes.RECENTS) },
                )
            }
            composable(Routes.RECENTS) {
                RecentFilesScreen(
                    viewModel = filesViewModel,
                    onBackClick = { navController.popBackStack() },
                    onOpenReader = { uri, write -> navController.navigate(Routes.reader(uri, write)) },
                )
            }
            composable(
                route = Routes.READER,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("write") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                ReaderScreen(
                    uri = entry.arguments?.getString("uri").orEmpty(),
                    writeMode = entry.arguments?.getBoolean("write") ?: false,
                    mimeHint = externalMime,
                    viewModel = filesViewModel,
                    settingsViewModel = settingsViewModel,
                    onBackClick = {
                        if (externalUri != null || !navController.popBackStack()) {
                            onExitApp()
                        }
                    },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBackClick = { navController.popBackStack() },
                    onFontsClick = { navController.navigate(Routes.FONTS) },
                    onUpdatesClick = { navController.navigate(Routes.UPDATES) },
                    onAboutClick = { navController.navigate(Routes.ABOUT) },
                    viewModel = settingsViewModel,
                )
            }
            composable(Routes.FONTS) {
                FontsScreen(
                    onBackClick = { navController.popBackStack() },
                    viewModel = settingsViewModel,
                )
            }
            composable(Routes.UPDATES) {
                UpdatesScreen(
                    onBackClick = { navController.popBackStack() },
                    viewModel = updatesViewModel,
                )
            }
            composable(Routes.ABOUT) {
                AboutScreen(onBackClick = { navController.popBackStack() })
            }
        }
    }

    // Shown once at app start if "Automatically check for updates" is on and a newer version exists.
    launchPrompt?.let { release ->
        AlertDialog(
            onDismissRequest = updatesViewModel::dismissLaunchPrompt,
            title = { Text("Update available") },
            text = { Text("Dox ${release.tag} is available. You're on ${updatesViewModel.currentVersion}.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        context.openUrl(release.url)
                        updatesViewModel.dismissLaunchPrompt()
                    },
                ) { Text("View") }
            },
            dismissButton = {
                TextButton(onClick = updatesViewModel::dismissLaunchPrompt) { Text("Later") }
            },
        )
    }
}
