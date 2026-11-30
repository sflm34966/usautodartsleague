package com.usautodarts.league

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.uimanager.ViewManager
import java.io.IOException

class PeerAlertPackage : ReactPackage {
    override fun createNativeModules(context: ReactApplicationContext): List<NativeModule> =
        listOf(PeerAlertModule(context))

    override fun createViewManagers(context: ReactApplicationContext): List<ViewManager<*, *>> = emptyList()
}

class PeerAlertModule(private val context: ReactApplicationContext) : ReactContextBaseJavaModule(context) {
    override fun getName() = "USADLPeerAlerts"
    override fun getConstants(): Map<String, Any> =
        mapOf("version" to BuildConfig.VERSION_NAME, "versionCode" to BuildConfig.VERSION_CODE)

    @ReactMethod
    fun isEnabled(promise: Promise) {
        val configured = PeerAlertService.readToken(context) != null
        if (configured) {
            try {
                context.startForegroundService(Intent(context, PeerAlertService::class.java))
            } catch (error: Exception) {
                promise.reject("monitor_restart", "Android could not restart server monitoring.")
                return
            }
        }
        promise.resolve(configured)
    }

    @ReactMethod
    fun isPaused(promise: Promise) = promise.resolve(
        PeerAlertService.preferences(context).getBoolean("alerts_paused", false)
    )

    @ReactMethod
    fun canDrawOverlays(promise: Promise) = promise.resolve(
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Settings.canDrawOverlays(context)
    )

    @ReactMethod
    fun canPostNotifications(promise: Promise) = promise.resolve(PeerAlertService.canPostNotifications(context))

    @ReactMethod
    fun sendTestNotification(promise: Promise) {
        if (!PeerAlertService.canPostNotifications(context)) {
            promise.reject("notifications", "Turn on USADL Manager notifications and the Server alerts category in Android settings.")
            return
        }
        try {
            PeerAlertService.postTestNotification(context)
            promise.resolve(true)
        } catch (error: Exception) {
            promise.reject("test_notification", "Android could not post the test alert.")
        }
    }

    @ReactMethod
    fun canUseFullScreenIntent(promise: Promise) {
        val allowed = Build.VERSION.SDK_INT < 34 || getNotificationManager().canUseFullScreenIntent()
        promise.resolve(allowed)
    }

    @ReactMethod
    fun requestOverlayAccess(promise: Promise) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            promise.resolve(true)
        } catch (error: Exception) {
            promise.reject("overlay_settings", "Could not open Android's over-other-apps setting.")
        }
    }

    @ReactMethod
    fun requestFullScreenIntentAccess(promise: Promise) {
        try {
            if (Build.VERSION.SDK_INT >= 34 && !getNotificationManager().canUseFullScreenIntent()) {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            promise.resolve(true)
        } catch (error: Exception) {
            promise.reject("full_screen_settings", "Could not open Android's full-screen notification setting.")
        }
    }

    @ReactMethod
    fun setPaused(paused: Boolean, promise: Promise) {
        if (PeerAlertService.readToken(context) == null) {
            promise.reject("not_enabled", "Set up server monitoring first.")
            return
        }
        PeerAlertService.preferences(context).edit().putBoolean("alerts_paused", paused).apply()
        try {
            context.startService(
                Intent(context, PeerAlertService::class.java).setAction(
                    if (paused) PeerAlertService.ACTION_PAUSE else PeerAlertService.ACTION_RESUME
                )
            )
            promise.resolve(paused)
        } catch (error: Exception) {
            promise.reject("pause_failed", "Could not update the phone alert setting.")
        }
    }

    @ReactMethod
    fun isPaused(promise: Promise) = promise.resolve(
        PeerAlertService.preferences(context).getBoolean("alerts_paused", false)
    )

    @ReactMethod
    fun canDrawOverlays(promise: Promise) = promise.resolve(
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Settings.canDrawOverlays(context)
    )

    @ReactMethod
    fun canUseFullScreenIntent(promise: Promise) {
        val allowed = Build.VERSION.SDK_INT < 34 || getNotificationManager().canUseFullScreenIntent()
        promise.resolve(allowed)
    }

    @ReactMethod
    fun requestOverlayAccess(promise: Promise) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            promise.resolve(true)
        } catch (error: Exception) {
            promise.reject("overlay_settings", "Could not open Android's over-other-apps setting.")
        }
    }

    @ReactMethod
    fun requestFullScreenIntentAccess(promise: Promise) {
        try {
            if (Build.VERSION.SDK_INT >= 34 && !getNotificationManager().canUseFullScreenIntent()) {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            promise.resolve(true)
        } catch (error: Exception) {
            promise.reject("full_screen_settings", "Could not open Android's full-screen notification setting.")
        }
    }

    @ReactMethod
    fun setPaused(paused: Boolean, promise: Promise) {
        if (PeerAlertService.readToken(context) == null) {
            promise.reject("not_enabled", "Set up server monitoring first.")
            return
        }
        PeerAlertService.preferences(context).edit().putBoolean("alerts_paused", paused).apply()
        try {
            context.startService(
                Intent(context, PeerAlertService::class.java).setAction(
                    if (paused) PeerAlertService.ACTION_PAUSE else PeerAlertService.ACTION_RESUME
                )
            )
            promise.resolve(paused)
        } catch (error: Exception) {
            promise.reject("pause_failed", "Could not update the phone alert setting.")
        }
    }

    @ReactMethod
    fun enable(token: String, promise: Promise) {
        if (!token.matches(Regex("[A-Za-z0-9_-]{32,128}"))) {
            promise.reject("token", "Enter the server alert code.")
            return
        }
        if (!PeerAlertService.canPostNotifications(context)) {
            promise.reject("permission", "Allow Dart League notifications and the Server alerts category in Android settings, then try again.")
            return
        }
        Thread {
            try {
                if (PeerAlertService.fetchState(token) == null) {
                    promise.reject("endpoint", "Could not confirm the alert code with the server. Try again when connected.")
                    return@Thread
                }
                val previous = PeerAlertService.readToken(context)
                PeerAlertService.writeToken(context, token)
                try {
                    context.startForegroundService(Intent(context, PeerAlertService::class.java))
                } catch (error: RuntimeException) {
                    PeerAlertService.writeToken(context, previous)
                    throw error
                }
                promise.resolve(true)
            } catch (error: Exception) {
                promise.reject("enable_failed", "Android could not start server alerts. Keep the app open and try again.")
            }
        }.start()
    }

    @ReactMethod
    fun disable(promise: Promise) {
        try {
            PeerAlertService.writeToken(context, null)
            context.stopService(Intent(context, PeerAlertService::class.java))
            PeerAlertService.preferences(context).edit().clear().apply()
            NotificationManagerCompat.from(context).cancel(PeerAlertService.ALERT_ID)
            NotificationManagerCompat.from(context).cancel(PeerAlertService.MONITOR_ERROR_ID)
            NotificationManagerCompat.from(context).cancel(PeerAlertService.TEST_ALERT_ID)
            promise.resolve(false)
        } catch (error: IOException) {
            promise.reject("disable_failed", "Android could not turn off server alerts.")
        }
    }

    private fun getNotificationManager() = context.getSystemService(android.app.NotificationManager::class.java)
}
