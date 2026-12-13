package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.StudioScreen
import com.example.ui.StudioViewModel
import com.example.ui.theme.RigForgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        setContent {
            RigForgeTheme {
                val studioViewModel: StudioViewModel = viewModel()
                StudioScreen(viewModel = studioViewModel)
            }
        }
    }
}
