package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.example.extractor.data.AppDatabase
import com.example.extractor.data.CaptureRepository
import com.example.extractor.data.PreferencesManager
import com.example.extractor.ui.MainScreen
import com.example.extractor.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val preferencesManager = PreferencesManager(applicationContext)
        val db = AppDatabase.getDatabase(applicationContext)
        val captureRepository = CaptureRepository(applicationContext, db.captureDao())

        val factory = MainViewModel.provideFactory(
            application = application,
            preferencesManager = preferencesManager,
            captureRepository = captureRepository
        )
        val viewModel = ViewModelProvider(this, factory)[MainViewModel::class.java]

        setContent {
            MyApplicationTheme {
                MainScreen(viewModel = viewModel)
            }
        }
    }
}
