package com.usautodarts.league

import android.content.Intent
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
    fun isEnabled(promise: Promise) = promise.resolve(PeerAlertService.readToken(context) != null)

    @ReactMethod
    fun enable(token: String, promise: Promise) {
        if (!token.matches(Regex("[A-Za-z0-9_-]{32,128}"))) {
            promise.reject("token", "Enter the server alert code.")
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            promise.reject("permission", "Allow Dart League notifications in Android settings, then try again.")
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
            PeerAlertService.preferences(context).edit().remove("last_state").apply()
            NotificationManagerCompat.from(context).cancel(PeerAlertService.ALERT_ID)
            promise.resolve(false)
        } catch (error: IOException) {
            promise.reject("disable_failed", "Android could not turn off server alerts.")
        }
    }
}
