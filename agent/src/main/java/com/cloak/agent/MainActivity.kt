package com.cloak.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cloak.agent.ui.navigation.CloakAgentApp
import com.cloak.agent.ui.theme.CloakAgentTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AgentApplication).container
        setContent {
            CloakAgentTheme {
                CloakAgentApp(container = container)
            }
        }
    }
}
