package com.usautodarts.league

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class PeerAlertBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || PeerAlertService.readToken(context) == null) return
        try {
            context.startForegroundService(Intent(context, PeerAlertService::class.java))
        } catch (error: IllegalStateException) {
            Log.w("USADL", "Android did not allow peer monitoring to start at boot")
        } catch (error: SecurityException) {
            Log.w("USADL", "Android denied permission to start peer monitoring at boot")
        }
    }
}
