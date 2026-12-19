package com.bhuvan.dox

import android.content.Intent
import android.net.Uri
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
        val externalUri: Uri? = if (intent?.action == Intent.ACTION_VIEW) intent.data else null
        val externalMime: String? = if (externalUri != null) intent?.type else null
        setContent {
            SettingsAwareDoxTheme {
                DoxApp(
                    externalUri = externalUri,
                    externalMime = externalMime,
                    onExitApp = { finish() },
                )
            }
        }
    }
}
