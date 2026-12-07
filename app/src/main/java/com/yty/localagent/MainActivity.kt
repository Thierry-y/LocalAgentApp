package com.yty.localagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.yty.localagent.ui.probe.ProbeScreen
import com.yty.localagent.ui.theme.LocalAgentTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LocalAgentTheme {
                ProbeScreen()
            }
        }
    }
}
