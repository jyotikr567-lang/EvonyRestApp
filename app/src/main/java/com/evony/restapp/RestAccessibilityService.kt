package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    companion object {
        var instance: RestAccessibilityService? = null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var dimOverlay: View
    private lateinit var controlPanel: LinearLayout
    private lateinit var btnBotToggle: Button
    private lateinit var btnModeToggle: Button
    private lateinit var btnDimToggle: Button
    private lateinit var statusText: TextView

    private var isBotOn = false
    private var isDimmed = false
    private var rallyMode = 0 // 0 = MONSTER, 1 = WAR, 2 = BOTH
    private val modes = listOf("MODE: MONSTER", "MODE: WAR", "MODE: BOTH")
    private var isOverlayAdded = false

    private val handler = Handler(Looper.getMainLooper())
    private var stepIndex = 0

    private var screenW = 1080f
    private var screenH = 2400f

    private val botLoopRunnable = object : Runnable {
        override fun run() {
            if (!isBotOn) return
            try {
                runSmartTapCycle()
            } catch (t: Throwable) {
                statusText.text = "Safe: ${t.javaClass.simpleName}"
            }
            val delay = Random.nextLong(1600, 2300)
            handler.postDelayed(this, delay)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureOverlayVisible()
        return Service.START_STICKY
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        keepServiceAliveWithNotification()

        val dm = Resources.getSystem().displayMetrics
        screenW = dm.widthPixels.toFloat()
        screenH = dm.heightPixels.toFloat()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        ensureOverlayVisible()
    }

    fun ensureOverlayVisible() {
        if (!::windowManager.isInitialized) return
        if (isOverlayAdded) {
            try {
                controlPanel.visibility = View.VISIBLE
            } catch (_: Throwable) {}
            return
        }

        try {
            dimOverlay = View(this).apply {
                setBackgroundColor(Color.argb(205, 0, 0, 0))
                visibility = View.GONE
                setOnClickListener {
                    toggleDimScreen(false)
                }
            }
            val dimParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            )
            windowManager.addView(dimOverlay, dimParams)

            setupControlPanel()
            isOverlayAdded = true
        } catch (_: Throwable) {
        }
    }

    private fun keepServiceAliveWithNotification() {
        try {
            val channelId = "evony_copilot_channel"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Evony Co-Pilot Protection",
                    NotificationManager.IMPORTANCE_LOW
                )
                val manager = getSystemService(NotificationManager::class.java)
                manager?.createNotificationChannel(channel)
            }

            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, channelId)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

            val notification = builder
                .setContentTitle("Evony Co-Pilot Active")
                .setContentText("Running safely")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(101, notification)
            }
        } catch (_: Throwable) {
        }
    }

    private fun setupControlPanel() {
        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            background = GradientDrawable().apply {
                setColor(Color.argb(225, 20, 24, 32))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
        }

        statusText = TextView(this).apply {
            text = "Co-Pilot Ready"
            setTextColor(Color.CYAN)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 10)
        }

        btnBotToggle = createStyledButton("BOT: OFF", "#D32F2F").apply {
            setOnClickListener {
                isBotOn = !isBotOn
                if (isBotOn) {
                    text = "BOT: ON"
                    background = createRoundedBg("#2E7D32")
                    stepIndex = 0
                    statusText.text = "Active! Starting..."
                    handler.postDelayed(botLoopRunnable, 1000)
                } else {
                    text = "BOT: OFF"
                    background = createRoundedBg("#D32F2F")
                    statusText.text = "Paused"
                    handler.removeCallbacks(botLoopRunnable)
                }
            }
        }

        btnModeToggle = createStyledButton(modes[rallyMode], "#1565C0").apply {
            setOnClickListener {
                rallyMode = (rallyMode + 1) % modes.size
                text = modes[rallyMode]
            }
        }

        btnDimToggle = createStyledButton("DIM SCREEN", "#455A64").apply {
            setOnClickListener {
                toggleDimScreen(!isDimmed)
            }
        }

        controlPanel.addView(statusText)
        controlPanel.addView(btnBotToggle)
        controlPanel.addView(btnModeToggle)
        controlPanel.addView(btnDimToggle)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 260
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        statusText.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = initialX + (event.rawX - initialTouchX).toInt()
                    panelParams.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(controlPanel, panelParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(controlPanel, panelParams)
    }

    private fun createStyledButton(label: String, hexColor: String): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 1
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg(hexColor)
            layoutParams = LinearLayout.LayoutParams(360, 105).apply {
                setMargins(0, 6, 0, 6)
            }
        }
    }

    private fun createRoundedBg(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = 20f
        }
    }

    private fun toggleDimScreen(dim: Boolean) {
        isDimmed = dim
        dimOverlay.visibility = if (dim) View.VISIBLE else View.GONE
        btnDimToggle.text = if (dim) "BRIGHTEN" else "DIM SCREEN"
    }

    private fun runSmartTapCycle() {
        when (stepIndex) {
            0 -> {
                statusText.text = "1. Joining Rally"
                performHumanTap(screenW * 0.855f, screenH * 0.425f)
            }
            1 -> {
                statusText.text = "2. Preset 1"
                performHumanTap(screenW * 0.14f, screenH * 0.265f)
            }
            2 -> {
                statusText.text = "3. March!"
                performHumanTap(screenW * 0.78f, screenH * 0.935f)
            }
            3 -> {
                statusText.text = "4. Stamina Check"
                performHumanTap(screenW * 0.76f, screenH * 0.56f)
            }
            4 -> {
                statusText.text = "5. Confirm March"
                performHumanTap(screenW * 0.78f, screenH * 0.935f)
            }
        }
        stepIndex = (stepIndex + 1) % 5
    }

    private fun performHumanTap(x: Float, y: Float) {
        try {
            val jitterX = (x + Random.nextInt(-6, 7)).coerceIn(5f, screenW - 5f)
            val jitterY = (y + Random.nextInt(-6, 7)).coerceIn(5f, screenH - 5f)

            val path = Path().apply {
                moveTo(jitterX, jitterY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80L))
                .build()

            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    handler.post { statusText.text = "Tap Blocked" }
                }
            }, null)
        } catch (t: Throwable) {
            statusText.text = "TapErr: ${t.javaClass.simpleName}"
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isBotOn = false
        handler.removeCallbacks(botLoopRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        isBotOn = false
        isOverlayAdded = false
        handler.removeCallbacks(botLoopRunnable)
        if (::windowManager.isInitialized) {
            try {
                if (::dimOverlay.isInitialized) windowManager.removeView(dimOverlay)
                if (::controlPanel.isInitialized) windowManager.removeView(controlPanel)
            } catch (_: Throwable) {}
        }
    }
}
