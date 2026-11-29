package com.usautodarts.league

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager

class PeerAlertActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        setFinishOnTouchOutside(false)

        val lastHeartbeat = PeerAlertService.preferences(this)
            .getLong("last_heartbeat_seen_at_ms", System.currentTimeMillis())
        setContentView(PeerAlertUi.create(this, durationText(lastHeartbeat), {
            startService(Intent(this, PeerAlertService::class.java).setAction(PeerAlertService.ACTION_DISMISS))
            finish()
        }, {
            startService(Intent(this, PeerAlertService::class.java).setAction(PeerAlertService.ACTION_PAUSE))
            finish()
        }))
    }

    override fun onBackPressed() {
        // Keep the first outage screen up until the user chooses Dismiss or Pause.
    }

    private fun durationText(lastHeartbeatAt: Long): String {
        val seconds = ((System.currentTimeMillis() - lastHeartbeatAt).coerceAtLeast(0) / 1000)
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainder = seconds % 60
        return when {
            hours > 0 -> "$hours hour${if (hours == 1L) "" else "s"}, $minutes minute${if (minutes == 1L) "" else "s"}"
            minutes > 0 -> "$minutes minute${if (minutes == 1L) "" else "s"}, $remainder second${if (remainder == 1L) "" else "s"}"
            else -> "$remainder second${if (remainder == 1L) "" else "s"}"
        }
    }
}
