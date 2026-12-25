package com.phonedeck.app.ui.deck

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.phonedeck.app.data.transport.DeckTransportManager
import com.phonedeck.app.data.update.AppUpdateManager
import com.phonedeck.app.system.HapticEngine

/**
 * Survives configuration changes (portrait/landscape rotation) so the WebSocket stays live.
 */
class DeckViewModel(application: Application) : AndroidViewModel(application) {
    val transport = DeckTransportManager(application.applicationContext)
    val haptics = HapticEngine(application.applicationContext)
    val updater = AppUpdateManager(application.applicationContext).also {
        it.checkForUpdateSilently()
    }

    override fun onCleared() {
        super.onCleared()
        transport.shutdown()
        updater.shutdown()
    }
}
