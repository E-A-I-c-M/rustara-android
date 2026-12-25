package com.tara.browser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.tara.browser.ui.TaraApp
import com.tara.browser.ui.TaraTheme

class MainActivity : ComponentActivity() {

    private val viewModel: TaraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TaraTheme {
                TaraApp(viewModel)
            }
        }
    }
}
