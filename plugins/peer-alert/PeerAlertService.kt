package com.usautodarts.league

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.AtomicFile
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PeerAlertService : Service() {
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private var polling = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        startForeground(MONITOR_ID, monitorNotification().build())
        if (readToken(this) == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_PAUSE -> pauseAlerts()
            ACTION_RESUME -> resumeAlerts()
            ACTION_DISMISS -> {
                PeerAlertOverlay.dismiss(this)
                NotificationManagerCompat.from(this).cancel(ALERT_ID)
                NotificationManagerCompat.from(this).cancel(MONITOR_ERROR_ID)
            }
        }

        if (!polling) {
            polling = true
            executor.scheduleWithFixedDelay({
                try {
                    checkHeartbeat()
                } catch (error: Exception) {
                    Log.w("USADL", "Peer alert check could not complete")
                }
            }, 0, POLL_SECONDS, TimeUnit.SECONDS)
        }
        return START_STICKY
    }

    private fun createChannels() {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(MONITOR_CHANNEL, "Server monitor", NotificationManager.IMPORTANCE_LOW)
        )
        val alerts = NotificationChannel(ALERT_CHANNEL, "Server alerts", NotificationManager.IMPORTANCE_HIGH)
        alerts.enableVibration(true)
        alerts.setSound(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
        )
        notifications.createNotificationChannel(alerts)
    }

    private fun serviceAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PeerAlertService::class.java).setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun monitorNotification(): NotificationCompat.Builder {
        val paused = preferences(this).getBoolean(KEY_PAUSED, false)
        val title = if (paused) "Monitoring; phone alerts paused" else "Watching the secondary server"
        val body = if (paused) "Monitoring continues. Tap Resume alerts to be notified." else "Dart League server alerts are enabled."
        return NotificationCompat.Builder(this, MONITOR_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (paused) "Resume alerts" else "Pause alerts",
                serviceAction(if (paused) ACTION_RESUME else ACTION_PAUSE, ACTION_REQUEST_CODE)
            )
    }

    private fun updateMonitorNotification() {
        getSystemService(NotificationManager::class.java).notify(MONITOR_ID, monitorNotification().build())
    }

    private fun pauseAlerts() {
        preferences(this).edit().putBoolean(KEY_PAUSED, true).apply()
        PeerAlertOverlay.dismiss(this)
        NotificationManagerCompat.from(this).cancel(ALERT_ID)
        NotificationManagerCompat.from(this).cancel(MONITOR_ERROR_ID)
        updateMonitorNotification()
    }

    private fun resumeAlerts() {
        preferences(this).edit().putBoolean(KEY_PAUSED, false).putBoolean(KEY_RESUME_IMMEDIATELY, true).apply()
        updateMonitorNotification()
        if (polling) executor.execute { checkHeartbeat() }
    }

    private fun checkHeartbeat() {
        val token = readToken(this) ?: return
        val response = fetchStatus(token)
        if (Thread.currentThread().isInterrupted || readToken(this) != token) return

        if (response == null) {
            handleMonitorUnavailable()
            return
        }
        clearMonitorUnavailable()

        val prefs = preferences(this)
        val now = System.currentTimeMillis()
        // Some deployed versions of the heartbeat endpoint return only { state }.
        // Accept that valid response; preserve the last observed heartbeat on down,
        // and use the current check time while the state is up.
        val seenAt = response.heartbeatSeenAtMs.takeIf { it > 0 }
            ?: if (response.state == "down") {
                prefs.getLong(KEY_LAST_HEARTBEAT, 0).takeIf { it > 0 }
                    ?: (now - DEFAULT_DOWN_HEARTBEAT_AGE_MILLIS)
            } else {
                now
            }
        val status = response.copy(heartbeatSeenAtMs = seenAt)
        val previous = prefs.getString(KEY_LAST_STATE, null)
        val paused = prefs.getBoolean(KEY_PAUSED, false)
        val notificationAllowed = alertNotificationsAllowed()

        if (status.state == "down") {
            val newOutage = previous != "down"
            if (newOutage) {
                prefs.edit()
                    .putString(KEY_LAST_STATE, "down")
                    .putLong(KEY_LAST_HEARTBEAT, status.heartbeatSeenAtMs)
                    .putLong(KEY_LAST_REPEAT_AT, now)
                    .putBoolean(KEY_FIRST_ALERT_SENT, paused)
                    .putBoolean(KEY_RECOVERY_PENDING, false)
                    .putBoolean(KEY_RESUME_IMMEDIATELY, false)
                    .apply()
            } else {
                prefs.edit().putLong(KEY_LAST_HEARTBEAT, status.heartbeatSeenAtMs).apply()
            }

            if (paused) {
                if (newOutage) updateMonitorNotification()
                return
            }
            if (!notificationAllowed) return

            val firstAlertSent = prefs.getBoolean(KEY_FIRST_ALERT_SENT, previous == "down")
            if (!firstAlertSent) {
                showFirstOutageAlert(status.heartbeatSeenAtMs)
                prefs.edit().putBoolean(KEY_FIRST_ALERT_SENT, true).putLong(KEY_LAST_REPEAT_AT, now).apply()
                return
            }

            val resumeImmediately = prefs.getBoolean(KEY_RESUME_IMMEDIATELY, false)
            val lastRepeatAt = prefs.getLong(KEY_LAST_REPEAT_AT, now)
            if (resumeImmediately || now - lastRepeatAt >= REPEAT_MILLIS) {
                showRepeatedOutageNotification(status.heartbeatSeenAtMs)
                prefs.edit().putLong(KEY_LAST_REPEAT_AT, now).putBoolean(KEY_RESUME_IMMEDIATELY, false).apply()
            }
            return
        }

        val wasDown = previous == "down"
        prefs.edit()
            .putString(KEY_LAST_STATE, "up")
            .putLong(KEY_LAST_HEARTBEAT, status.heartbeatSeenAtMs)
            .putBoolean(KEY_FIRST_ALERT_SENT, false)
            .putLong(KEY_LAST_REPEAT_AT, 0)
            .putBoolean(KEY_RESUME_IMMEDIATELY, false)
            .apply()
        if (wasDown) {
            PeerAlertOverlay.dismiss(this)
            NotificationManagerCompat.from(this).cancel(ALERT_ID)
            if (paused) {
                prefs.edit().putBoolean(KEY_RECOVERY_PENDING, true).apply()
            } else if (notificationAllowed) {
                showRecoveryNotification()
                prefs.edit().putBoolean(KEY_RECOVERY_PENDING, false).apply()
            }
        } else if (!paused && notificationAllowed && prefs.getBoolean(KEY_RECOVERY_PENDING, false)) {
            showRecoveryNotification()
            prefs.edit().putBoolean(KEY_RECOVERY_PENDING, false).apply()
        }
    }

    private fun handleMonitorUnavailable() {
        val prefs = preferences(this)
        val now = System.currentTimeMillis()
        val previousFailures = prefs.getInt(KEY_MONITOR_FAILURE_COUNT, 0)
        val failureStartedAt = if (previousFailures == 0) now else prefs.getLong(KEY_MONITOR_FAILURE_STARTED_AT, now)
        val failures = previousFailures + 1
        prefs.edit()
            .putInt(KEY_MONITOR_FAILURE_COUNT, failures)
            .putLong(KEY_MONITOR_FAILURE_STARTED_AT, failureStartedAt)
            .apply()

        if (failures < MONITOR_FAILURES_BEFORE_ALERT || prefs.getBoolean(KEY_PAUSED, false) || !alertNotificationsAllowed()) return

        val alreadyAlerted = prefs.getBoolean(KEY_MONITOR_UNAVAILABLE_ALERTED, false)
        val lastAlertAt = prefs.getLong(KEY_MONITOR_FAILURE_LAST_ALERT_AT, 0)
        if (!alreadyAlerted || now - lastAlertAt >= REPEAT_MILLIS) {
            showMonitorUnavailableNotification(failureStartedAt)
            prefs.edit()
                .putBoolean(KEY_MONITOR_UNAVAILABLE_ALERTED, true)
                .putLong(KEY_MONITOR_FAILURE_LAST_ALERT_AT, now)
                .apply()
        }
    }

    private fun clearMonitorUnavailable() {
        val prefs = preferences(this)
        val hadAlerted = prefs.getBoolean(KEY_MONITOR_UNAVAILABLE_ALERTED, false)
        val wasFailing = prefs.getInt(KEY_MONITOR_FAILURE_COUNT, 0) > 0
        if (!wasFailing && !hadAlerted) return

        prefs.edit()
            .putInt(KEY_MONITOR_FAILURE_COUNT, 0)
            .putLong(KEY_MONITOR_FAILURE_STARTED_AT, 0)
            .putLong(KEY_MONITOR_FAILURE_LAST_ALERT_AT, 0)
            .putBoolean(KEY_MONITOR_UNAVAILABLE_ALERTED, false)
            .apply()
        NotificationManagerCompat.from(this).cancel(MONITOR_ERROR_ID)
        if (hadAlerted && !prefs.getBoolean(KEY_PAUSED, false) && alertNotificationsAllowed()) {
            showMonitorRestoredNotification()
        }
    }

    private fun alertNotificationsAllowed(): Boolean {
        return canPostNotifications(this)
    }

    private fun showFirstOutageAlert(lastHeartbeatAt: Long) {
        val duration = durationText(lastHeartbeatAt)
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val builder = alertNotification(
            "SECONDARY IS DOWN",
            "The last heartbeat was $duration ago."
        ).setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Dismiss",
                serviceAction(ACTION_DISMISS, ACTION_REQUEST_CODE + 1)
            )
            .addAction(
                android.R.drawable.ic_media_pause,
                "Pause alerts",
                serviceAction(ACTION_PAUSE, ACTION_REQUEST_CODE + 2)
            )

        if (locked || !screenOn) {
            val fullScreenIntent = PendingIntent.getActivity(
                this,
                FULL_SCREEN_REQUEST_CODE,
                Intent(this, PeerAlertActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.setFullScreenIntent(fullScreenIntent, true)
        }
        getSystemService(NotificationManager::class.java).notify(ALERT_ID, builder.build())

        if (!locked && screenOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(this)) {
            PeerAlertOverlay.show(this, duration)
        }
    }

    private fun showRepeatedOutageNotification(lastHeartbeatAt: Long) {
        val duration = durationText(lastHeartbeatAt)
        getSystemService(NotificationManager::class.java).notify(
            ALERT_ID,
            alertNotification("SECONDARY STILL DOWN • $duration", "The last heartbeat was $duration ago.")
                .setOngoing(true)
                .setOnlyAlertOnce(false)
                .addAction(
                    android.R.drawable.ic_media_pause,
                    "Pause alerts",
                    serviceAction(ACTION_PAUSE, ACTION_REQUEST_CODE + 2)
                )
                .build()
        )
    }

    private fun showRecoveryNotification() {
        getSystemService(NotificationManager::class.java).notify(
            ALERT_ID,
            alertNotification("SECONDARY IS BACK", "The secondary heartbeat has been restored.")
                .setAutoCancel(true)
                .build()
        )
    }

    private fun showMonitorUnavailableNotification(failureStartedAt: Long) {
        val duration = durationText(failureStartedAt)
        getSystemService(NotificationManager::class.java).notify(
            MONITOR_ERROR_ID,
            alertNotification("SERVER MONITOR UNREACHABLE", "Can't confirm the secondary status. No response for $duration.")
                .setOngoing(true)
                .setOnlyAlertOnce(false)
                .addAction(
                    android.R.drawable.ic_media_pause,
                    "Pause alerts",
                    serviceAction(ACTION_PAUSE, ACTION_REQUEST_CODE + 2)
                )
                .build()
        )
    }

    private fun showMonitorRestoredNotification() {
        getSystemService(NotificationManager::class.java).notify(
            MONITOR_ERROR_ID,
            alertNotification("SERVER MONITOR RESTORED", "The app can confirm the secondary server status again.")
                .setAutoCancel(true)
                .build()
        )
    }

    private fun alertNotification(title: String, body: String): NotificationCompat.Builder {
        val contentIntent = PendingIntent.getActivity(
            this, FULL_SCREEN_REQUEST_CODE, Intent(this, PeerAlertActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(false)
            .setAutoCancel(false)
    }

    override fun onDestroy() {
        PeerAlertOverlay.dismiss(this)
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PAUSE = "com.usautodarts.league.PEER_ALERT_PAUSE"
        const val ACTION_RESUME = "com.usautodarts.league.PEER_ALERT_RESUME"
        const val ACTION_DISMISS = "com.usautodarts.league.PEER_ALERT_DISMISS"
        private const val ENDPOINT = "https://api.usautodartsleague.com/api/ops/secondary-heartbeat"
        private const val MONITOR_CHANNEL = "usadl_peer_monitor"
        private const val ALERT_CHANNEL = "usadl_peer_alerts"
        private const val MONITOR_ID = 7091
        const val ALERT_ID = 7092
        const val MONITOR_ERROR_ID = 7093
        const val TEST_ALERT_ID = 7094
        private const val POLL_SECONDS = 30L
        private const val REPEAT_MILLIS = 60_000L
        private const val DEFAULT_DOWN_HEARTBEAT_AGE_MILLIS = 45_000L
        private const val MONITOR_FAILURES_BEFORE_ALERT = 2
        private const val ACTION_REQUEST_CODE = 7093
        private const val FULL_SCREEN_REQUEST_CODE = 7094
        private const val KEY_LAST_STATE = "last_state"
        private const val KEY_LAST_HEARTBEAT = "last_heartbeat_seen_at_ms"
        private const val KEY_LAST_REPEAT_AT = "last_repeat_at_ms"
        private const val KEY_FIRST_ALERT_SENT = "first_alert_sent"
        private const val KEY_PAUSED = "alerts_paused"
        private const val KEY_RECOVERY_PENDING = "recovery_notification_pending"
        private const val KEY_RESUME_IMMEDIATELY = "resume_alert_immediately"
        private const val KEY_MONITOR_FAILURE_COUNT = "monitor_failure_count"
        private const val KEY_MONITOR_FAILURE_STARTED_AT = "monitor_failure_started_at_ms"
        private const val KEY_MONITOR_FAILURE_LAST_ALERT_AT = "monitor_failure_last_alert_at_ms"
        private const val KEY_MONITOR_UNAVAILABLE_ALERTED = "monitor_unavailable_alerted"

        fun preferences(context: Context) = context.getSharedPreferences("usadl_peer_alert", MODE_PRIVATE)
        private fun tokenFile(context: Context) = AtomicFile(File(context.noBackupFilesDir, "usadl-peer-alert"))

        fun canPostNotifications(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
            return context.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(ALERT_CHANNEL)?.importance?.let { it != NotificationManager.IMPORTANCE_NONE } ?: true
        }

        fun postTestNotification(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(ALERT_CHANNEL) == null) {
                val channel = NotificationChannel(ALERT_CHANNEL, "Server alerts", NotificationManager.IMPORTANCE_HIGH)
                channel.enableVibration(true)
                channel.setSound(
                    Settings.System.DEFAULT_NOTIFICATION_URI,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
                )
                manager.createNotificationChannel(channel)
            }
            manager.notify(
                TEST_ALERT_ID,
                NotificationCompat.Builder(context, ALERT_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("TEST ALERT — DELIVERY WORKS")
                    .setContentText("USADL Manager can post phone alerts.")
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .build()
            )
        }

        fun readToken(context: Context): String? = try {
            tokenFile(context).readFully().toString(Charsets.UTF_8).ifEmpty { null }
        } catch (error: FileNotFoundException) {
            null
        } catch (error: IOException) {
            null
        }

        fun writeToken(context: Context, token: String?) {
            val file = tokenFile(context)
            val stream = file.startWrite()
            try {
                stream.write(token.orEmpty().toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
            } catch (error: IOException) {
                file.failWrite(stream)
                throw error
            }
        }

        fun fetchState(token: String): String? = fetchStatus(token)?.state

        private fun fetchStatus(token: String): PeerStatus? {
            val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer " + token)
            }
            return try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                val payload = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(payload)
                val state = json.optString("state")
                val seen = json.optLong("heartbeat_seen_at_ms", 0)
                if (state == "up" || state == "down") PeerStatus(state, seen) else null
            } catch (error: IOException) {
                null
            } catch (error: org.json.JSONException) {
                null
            } finally {
                connection.disconnect()
            }
        }

        private fun durationText(heartbeatSeenAtMs: Long): String {
            val totalSeconds = ((System.currentTimeMillis() - heartbeatSeenAtMs).coerceAtLeast(0) / 1000)
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60
            return when {
                hours > 0 -> "$hours hour${if (hours == 1L) "" else "s"}, $minutes minute${if (minutes == 1L) "" else "s"}"
                minutes > 0 -> "$minutes minute${if (minutes == 1L) "" else "s"}, $seconds second${if (seconds == 1L) "" else "s"}"
                else -> "$seconds second${if (seconds == 1L) "" else "s"}"
            }
        }

        private data class PeerStatus(val state: String, val heartbeatSeenAtMs: Long)
    }
}
