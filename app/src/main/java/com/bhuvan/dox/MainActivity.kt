package com.bhuvan.dox

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.bhuvan.dox.ui.theme.DoxTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Intent
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DoxTheme {
                DoxScreen()
            }
        }
    }
}

@Composable
fun Home(name: String, modifier: Modifier = Modifier) {
    Text(
        text = name,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DoxScreen() {
    val context = LocalContext.current
    Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "Dox - Home",
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },

                    expandedHeight = 80.dp,

                    actions = {
                        IconButton(
                            onClick = {
                                context.startActivity(
                                    Intent(context, SettingsActivity::class.java)
                                )
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = "Settings"
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->

            Home(
                name = "Home Content",
                modifier = Modifier.padding(innerPadding)
            )
        }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun DoxPreview() {
    DoxTheme {
        DoxScreen()
    }
}