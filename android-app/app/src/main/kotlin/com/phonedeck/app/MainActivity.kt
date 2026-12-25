package com.phonedeck.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.phonedeck.app.ui.deck.DeckRoute
import com.phonedeck.app.ui.deck.DeckViewModel
import com.phonedeck.app.ui.theme.PhoneDeckTheme

class MainActivity : ComponentActivity() {
    private val viewModel: DeckViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        handleIncomingIntent(intent)

        setContent {
            PhoneDeckTheme {
                DeckRoute(
                    transport = viewModel.transport,
                    haptics = viewModel.haptics,
                    updater = viewModel.updater
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.dataString ?: return
                viewModel.transport.connectFromPairingUri(uri)
            }
            Intent.ACTION_SEND -> {
                val streamUri = extractExtraStream(intent)
                if (streamUri != null) {
                    viewModel.transport.sendFileUrisToMac(listOf(streamUri))
                } else {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
                    if (sharedText.isNotEmpty()) {
                        viewModel.transport.openSharedUrlOnMac(sharedText)
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = extractExtraStreamList(intent)
                if (uris.isNotEmpty()) {
                    viewModel.transport.sendFileUrisToMac(uris)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractExtraStream(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    @Suppress("DEPRECATION")
    private fun extractExtraStreamList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
}
