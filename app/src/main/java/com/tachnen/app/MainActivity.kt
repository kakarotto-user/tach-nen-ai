package com.tachnen.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tachnen.app.ui.MainViewModel
import com.tachnen.app.ui.TachNenScreen
import com.tachnen.app.ui.theme.TachNenTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TachNenTheme {
                val mainViewModel: MainViewModel = viewModel()
                TachNenScreen(viewModel = mainViewModel)
            }
        }
    }
}
