package com.galbrena.fluxdownbridge

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.galbrena.fluxdownbridge.ui.BridgeApp
import androidx.compose.runtime.*
import com.galbrena.fluxdownbridge.ui.FluxBridgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        if (BridgePrefs.enabled(this)) BridgeService.start(this)
        setContent {
            var dynamic by remember { mutableStateOf(BridgePrefs.dynamicColors(this)) }
            FluxBridgeTheme(dynamic) {
                BridgeApp(dynamic) {
                    dynamic = it
                    BridgePrefs.setDynamicColors(this, it)
                }
            }
        }
    }
}
