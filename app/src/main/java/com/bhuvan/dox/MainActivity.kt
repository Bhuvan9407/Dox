package com.bhuvan.dox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.bhuvan.dox.navigation.DoxApp
import com.bhuvan.dox.ui.theme.SettingsAwareDoxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SettingsAwareDoxTheme {
                DoxApp()
            }
        }
    }
}
