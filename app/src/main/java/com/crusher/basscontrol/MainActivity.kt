package com.crusher.basscontrol

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.crusher.basscontrol.ui.CrusherMainScreen
import com.crusher.basscontrol.ui.MainViewModel
import com.crusher.basscontrol.ui.theme.CrusherBassTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            CrusherBassTheme {
                val viewModel: MainViewModel = viewModel()
                CrusherMainScreen(viewModel = viewModel)
            }
        }
    }
}
