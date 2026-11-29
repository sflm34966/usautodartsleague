package com.usautodarts.league

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

object PeerAlertOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var overlayView: View? = null

    fun show(context: Context, duration: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !Settings.canDrawOverlays(context)) return
        mainHandler.post {
            if (overlayView != null) return@post
            val appContext = context.applicationContext
            val manager = appContext.getSystemService(WindowManager::class.java)
            val view = PeerAlertUi.create(appContext, duration, {
                appContext.startService(Intent(appContext, PeerAlertService::class.java).setAction(PeerAlertService.ACTION_DISMISS))
            }, {
                appContext.startService(Intent(appContext, PeerAlertService::class.java).setAction(PeerAlertService.ACTION_PAUSE))
            })
            val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            try {
                manager.addView(view, params)
                overlayView = view
            } catch (_: RuntimeException) {
                overlayView = null
            }
        }
    }

    fun dismiss(context: Context) {
        mainHandler.post {
            val view = overlayView ?: return@post
            try {
                context.applicationContext.getSystemService(WindowManager::class.java).removeView(view)
            } catch (_: RuntimeException) {
                // The system can remove an overlay while the phone is changing windows.
            } finally {
                overlayView = null
            }
        }
    }
}

object PeerAlertUi {
    fun create(context: Context, duration: String, onDismiss: () -> Unit, onPause: () -> Unit): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 28), dp(context, 30), dp(context, 28), dp(context, 30))
            setBackgroundColor(Color.rgb(13, 22, 34))
            isClickable = true
            isFocusable = true
            systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
        root.addView(text(context, "US AUTODARTS LEAGUE SERVER", 15, Color.rgb(185, 201, 218), false))
        val title = text(context, "SECONDARY IS DOWN", 34, Color.rgb(255, 96, 82), true)
        title.setPadding(0, dp(context, 16), 0, dp(context, 14))
        root.addView(title)
        root.addView(text(context, "Last heartbeat was $duration ago.", 22, Color.WHITE, false))
        val detail = text(context, "Monitoring continues in the background.", 16, Color.rgb(185, 201, 218), false)
        detail.setPadding(0, dp(context, 14), 0, dp(context, 30))
        root.addView(detail)
        root.addView(button(context, "DISMISS", Color.rgb(203, 48, 48), onDismiss))
        val pause = button(context, "PAUSE REPEATING ALERTS", Color.rgb(52, 70, 89), onPause)
        pause.setPadding(0, dp(context, 8), 0, 0)
        root.addView(pause)
        return root
    }

    private fun text(context: Context, value: String, size: Int, color: Int, bold: Boolean) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(context: Context, value: String, background: Int, action: () -> Unit) = Button(context).apply {
        text = value
        setTextColor(Color.WHITE)
        setBackgroundColor(background)
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(context, 10) }
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()
}
