package com.bhuvan.dox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bhuvan.dox.data.settings.SettingsViewModel
import com.bhuvan.dox.ui.theme.DoxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel()
            val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

            DoxTheme(
                themeMode = settings.themeMode,
                materialYou = settings.materialYou,
                paletteStyle = settings.paletteStyle,
                appFont = settings.appFont,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DoxHome()
                }
            }
        }
    }
}

@Composable
private fun DoxHome(modifier: Modifier = Modifier) {
    var switchChecked by remember { mutableStateOf(false) }
    val sliderState = rememberSliderState(value = 0.5f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Dox",
            style = MaterialTheme.typography.displaySmall,
        )
        Button(onClick = {}) {
            Text(text = "Button")
        }
        Switch(
            checked = switchChecked,
            onCheckedChange = { switchChecked = it },
        )
        Slider(
            state = sliderState,
            onValueChange = { sliderState.value = it },
        )
        FilledTonalButton(onClick = {}) {
            Text(text = "Filled tonal button")
        }
    }
}
