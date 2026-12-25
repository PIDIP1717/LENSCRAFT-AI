package com.lenscraft.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.lenscraft.ai.ui.LenscraftApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val colors = darkColorScheme(primary = Color(0xFFE8B45A), background = Color.Black, surface = Color.Black)
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(color = Color.Black) { LenscraftApp() }
            }
        }
    }
}
