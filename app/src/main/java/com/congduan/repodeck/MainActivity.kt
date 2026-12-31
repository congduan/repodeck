package com.congduan.repodeck

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.congduan.repodeck.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RepoDeckTheme {
                val vm: DeckViewModel = viewModel(factory = DeckViewModel.factory(application))
                RepoDeckApp(vm)
            }
        }
    }
}
