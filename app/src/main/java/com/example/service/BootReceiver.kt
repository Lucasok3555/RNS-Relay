package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.RelayPreferences
import com.example.data.model.LogCategory
import com.example.data.model.LogLevel

/**
 * Starts the Reticulum Transport Node relay automatically when Android boots
 * (or after app update) whenever the user enables boot auto-start.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val prefs = RelayPreferences(context.applicationContext)
            if (prefs.getCurrent().autoStartOnBoot) {
                NodeLogBuffer.add(
                    LogCategory.SYSTEM,
                    LogLevel.INFO,
                    "Inicialização automática acionada ($action)"
                )
                try {
                    ReticulumNodeService.startService(context.applicationContext)
                } catch (_: Exception) {
                    // Android 14+ may restrict background start under strict OEM policies
                }
            }
        }
    }
}
