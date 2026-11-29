package com.usautodarts.league

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.IBinder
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
        startForeground(
            MONITOR_ID,
            notification(MONITOR_CHANNEL, "Watching the secondary server", "Dart League server alerts are enabled.")
                .setOngoing(true).setOnlyAlertOnce(true).build()
        )
        if (readToken(this) == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!polling) {
            polling = true
            executor.scheduleWithFixedDelay({
                try {
                    checkHeartbeat()
                } catch (error: Exception) {
                    Log.w("USADL", "Peer alert check could not complete")
                }
            }, 0, 30, TimeUnit.SECONDS)
        }
        return START_STICKY
    }

    private fun notification(channel: String, title: String, body: String): NotificationCompat.Builder {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openApp)
    }

    private fun checkHeartbeat() {
        val token = readToken(this) ?: return
        val state = fetchState(token) ?: return
        if (Thread.currentThread().isInterrupted || readToken(this) != token) return
        val preferences = preferences(this)
        val previous = preferences.getString("last_state", null)
        if (state == previous || !NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        if (state == "down" || previous == "down") {
            val title = if (state == "down") "SECONDARY IS DOWN" else "SECONDARY IS BACK"
            val body = if (state == "down") "The secondary server stopped sending heartbeats." else "The secondary heartbeat was restored."
            getSystemService(NotificationManager::class.java).notify(
                ALERT_ID, notification(ALERT_CHANNEL, title, body)
                    .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
            )
        }
        preferences.edit().putString("last_state", state).apply()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val ENDPOINT = "https://api.usautodartsleague.com/api/ops/secondary-heartbeat"
        private const val MONITOR_CHANNEL = "usadl_peer_monitor"
        private const val ALERT_CHANNEL = "usadl_peer_alerts"
        private const val MONITOR_ID = 7091
        const val ALERT_ID = 7092

        fun preferences(context: Context) = context.getSharedPreferences("usadl_peer_alert", MODE_PRIVATE)
        private fun tokenFile(context: Context) = AtomicFile(File(context.noBackupFilesDir, "usadl-peer-alert"))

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

        fun fetchState(token: String): String? {
            val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer " + token)
            }
            return try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
                val line = connection.inputStream.bufferedReader().use { it.readText() }
                JSONObject(line).optString("state").takeIf { it == "up" || it == "down" }
            } catch (error: IOException) {
                null
            } finally {
                connection.disconnect()
            }
        }
    }
}
