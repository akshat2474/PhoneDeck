package com.phonedeck.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.system.HapticEngine
import com.phonedeck.app.ui.deck.DeckRoute
import com.phonedeck.app.ui.theme.PhoneDeckTheme

class MainActivity : ComponentActivity() {
    private lateinit var transport: DeckTransportManager
    private lateinit var haptics: HapticEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        transport = DeckTransportManager(applicationContext)
        haptics = HapticEngine(applicationContext)
        handleShareIntent(intent)

        setContent {
            PhoneDeckTheme {
                DeckRoute(
                    transport = transport,
                    haptics = haptics
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
        if (sharedText.isNotEmpty()) {
            transport.openSharedUrlOnMac(sharedText)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        transport.shutdown()
    }
}
