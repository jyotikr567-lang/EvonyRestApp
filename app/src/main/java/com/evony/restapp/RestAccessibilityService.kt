package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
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
    private lateinit var btnTimerToggle: Button
    private lateinit var btnDimToggle: Button
    private lateinit var statusText: TextView
    private lateinit var counterText: TextView

    private var isBotOn = false
    private var isDimmed = false
    private var rallyMode = 0 // 0 = MONSTER, 1 = WAR, 2 = BOTH
    private val modes = listOf("MODE: MONSTER", "MODE: WAR", "MODE: BOTH")

    // Auto-Stop Rest Timer options (0 = Unlimited, 30 min, 60 min)
    private var timerMode = 0
    private val timerLabels = listOf("TIMER: INFINITE", "TIMER: 30 MIN", "TIMER: 60 MIN")
    private var botStartTimeMs = 0L

    // Live Stats & Self-Recovery Memory
    private var joinedCount = 0
    private var lastFrameHash = 0
    private var stuckTicks = 0
    private var isOverlayAdded = false

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var screenW = 1080f
    private var screenH = 2400f
    private var isScanning = false

    private val aiVisionLoop = object : Runnable {
        override fun run() {
            if (!isBotOn) return

            val limitMinutes = when (timerMode) {
                1 -> 30L
                2 -> 60L
                else -> 0L
            }
            if (limitMinutes > 0 && (System.currentTimeMillis() - botStartTimeMs) >= limitMinutes * 60_000L) {
                stopBotSafely("Timer Done! Resting")
                return
            }

            if (!isScanning) {
                scanScreenWithVisionAI()
            }
            val nextScan = Random.nextLong(1800, 2500)
            handler.postDelayed(this, nextScan)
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
                    vibratePulse()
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
                    "Evony Vision AI",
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
                .setContentTitle("Evony Vision AI Active")
                .setContentText("Co-Pilot running safely")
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
            setPadding(18, 16, 18, 16)
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 18, 22, 30))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
        }

        statusText = TextView(this).apply {
            text = "Vision AI Ready"
            setTextColor(Color.CYAN)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 2)
        }

        counterText = TextView(this).apply {
            text = "Joined: 0"
            setTextColor(Color.parseColor("#A5D6A7"))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 8)
        }

        btnBotToggle = createStyledButton("BOT: OFF", "#D32F2F").apply {
            setOnClickListener {
                vibratePulse()
                if (!isBotOn) {
                    isBotOn = true
                    botStartTimeMs = System.currentTimeMillis()
                    stuckTicks = 0
                    text = "BOT: ON"
                    background = createRoundedBg("#2E7D32")
                    statusText.text = "AI Scanning..."
                    handler.postDelayed(aiVisionLoop, 700)
                } else {
                    stopBotSafely("AI Paused")
                }
            }
        }

        btnModeToggle = createStyledButton(modes[rallyMode], "#1565C0").apply {
            setOnClickListener {
                vibratePulse()
                rallyMode = (rallyMode + 1) % modes.size
                text = modes[rallyMode]
            }
        }

        btnTimerToggle = createStyledButton(timerLabels[timerMode], "#6A1B9A").apply {
            setOnClickListener {
                vibratePulse()
                timerMode = (timerMode + 1) % timerLabels.size
                text = timerLabels[timerMode]
                if (isBotOn) botStartTimeMs = System.currentTimeMillis()
            }
        }

        btnDimToggle = createStyledButton("DIM SCREEN", "#455A64").apply {
            setOnClickListener {
                vibratePulse()
                toggleDimScreen(!isDimmed)
            }
        }

        controlPanel.addView(statusText)
        controlPanel.addView(counterText)
        controlPanel.addView(btnBotToggle)
        controlPanel.addView(btnModeToggle)
        controlPanel.addView(btnTimerToggle)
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
            y = 560
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        val dragListener = View.OnTouchListener { _, event ->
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
        statusText.setOnTouchListener(dragListener)
        counterText.setOnTouchListener(dragListener)

        windowManager.addView(controlPanel, panelParams)
    }

    private fun stopBotSafely(reason: String) {
        isBotOn = false
        handler.removeCallbacks(aiVisionLoop)
        btnBotToggle.text = "BOT: OFF"
        btnBotToggle.background = createRoundedBg("#D32F2F")
        statusText.text = reason
        if (isDimmed) toggleDimScreen(false)
    }

    private fun vibratePulse() {
        try {
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(25)
            }
        } catch (_: Throwable) {}
    }

    private fun createStyledButton(label: String, hexColor: String): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 1
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg(hexColor)
            layoutParams = LinearLayout.LayoutParams(360, 96).apply {
                setMargins(0, 5, 0, 5)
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

    private fun scanScreenWithVisionAI() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            statusText.text = "Needs Android 11+"
            return
        }

        isScanning = true
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var smallBmp: Bitmap? = null
                        try {
                            val buffer = screenshot.hardwareBuffer
                            try {
                                val hwBmp = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                if (hwBmp != null) {
                                    val swBmp = hwBmp.copy(Bitmap.Config.RGB_565, false)
                                    hwBmp.recycle()
                                    if (swBmp != null) {
                                        smallBmp = Bitmap.createScaledBitmap(
                                            swBmp,
                                            swBmp.width / 4,
                                            swBmp.height / 4,
                                            false
                                        )
                                        swBmp.recycle()
                                    }
                                }
                            } finally {
                                buffer.close()
                            }

                            if (smallBmp != null) {
                                analyzePixelsAndAct(smallBmp)
                            }
                        } catch (_: Throwable) {
                            handler.post { statusText.text = "Scan safe skip" }
                        } finally {
                            smallBmp?.recycle()
                            isScanning = false
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        isScanning = false
                        handler.post { statusText.text = "Waiting screen..." }
                    }
                }
            )
        } catch (_: Throwable) {
            isScanning = false
            handler.post { statusText.text = "AI Safe Mode" }
        }
    }

    private fun analyzePixelsAndAct(bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height

        // Anti-Stuck Watchdog
        val frameHash = bmp.getPixel(w / 2, h / 3) xor bmp.getPixel(w / 2, h / 2)
        if (frameHash == lastFrameHash) {
            stuckTicks++
            if (stuckTicks >= 12) {
                stuckTicks = 0
                handler.post {
                    statusText.text = "AI Unsticking..."
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
                return
            }
        } else {
            lastFrameHash = frameHash
            stuckTicks = 0
        }

        // 1. Check Bottom-Right for "March" Button
        val marchY = findGreenButtonRow(bmp, (w * 0.65).toInt(), (w * 0.92).toInt(), (h * 0.89).toInt(), (h * 0.96).toInt())
        if (marchY != -1) {
            val leftBattleLogY = findGreenButtonRow(bmp, (w * 0.10).toInt(), (w * 0.40).toInt(), (h * 0.89).toInt(), (h * 0.96).toInt())
            if (leftBattleLogY == -1) {
                handler.post {
                    joinedCount++
                    counterText.text = "Joined: $joinedCount"
                    statusText.text = "AI: Preset 1 -> March!"
                    performHumanTap(screenW * 0.145f, screenH * 0.255f)
                    handler.postDelayed({
                        performHumanTap(screenW * 0.78f, (marchY * 4).toFloat())
                    }, 550)
                }
                return
            }
        }

        // 2. Check Center-Right for Stamina "Use" Popup Button
        val staminaUseY = findGreenButtonRow(bmp, (w * 0.65).toInt(), (w * 0.85).toInt(), (h * 0.48).toInt(), (h * 0.65).toInt())
        if (staminaUseY != -1) {
            val centerPixel = bmp.getPixel(w / 2, (h * 0.42).toInt())
            if (Color.red(centerPixel) < 60 && Color.green(centerPixel) < 60) {
                handler.post {
                    statusText.text = "AI: Refilling Stamina!"
                    performHumanTap(screenW * 0.76f, (staminaUseY * 4).toFloat())
                }
                return
            }
        }

        // 3. Scan Rally List on Right Side for ANY green "Join" button
        val joinFoundY = findGreenButtonRow(bmp, (w * 0.78).toInt(), (w * 0.93).toInt(), (h * 0.24).toInt(), (h * 0.85).toInt())
        if (joinFoundY != -1) {
            val realY = (joinFoundY * 4).toFloat()
            handler.post {
                statusText.text = "AI Found Join! Tapping..."
                performHumanTap(screenW * 0.855f, realY)
            }
            return
        }

        handler.post {
            statusText.text = "AI Watching Rallies..."
        }
    }

    private fun findGreenButtonRow(bmp: Bitmap, xStart: Int, xEnd: Int, yStart: Int, yEnd: Int): Int {
        val safeXStart = xStart.coerceIn(1, bmp.width - 2)
        val safeXEnd = xEnd.coerceIn(safeXStart + 1, bmp.width - 1)
        val safeYStart = yStart.coerceIn(1, bmp.height - 2)
        val safeYEnd = yEnd.coerceIn(safeYStart + 1, bmp.height - 1)

        var bestY = -1
        var maxGreenScore = 0

        for (y in safeYStart..safeYEnd) {
            var greenCount = 0
            for (x in safeXStart..safeXEnd) {
                val p = bmp.getPixel(x, y)
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)

                if (g > r + 10 && g > b + 25 && g in 65..195 && r in 35..150) {
                    greenCount++
                }
            }
            val widthChecked = (safeXEnd - safeXStart).coerceAtLeast(1)
            if (greenCount > widthChecked * 0.65 && greenCount > maxGreenScore) {
                maxGreenScore = greenCount
                bestY = y
            }
        }
        return bestY
    }

    private fun performHumanTap(x: Float, y: Float) {
        try {
            val jitterX = (x + Random.nextInt(-5, 6)).coerceIn(5f, screenW - 5f)
            val jitterY = (y + Random.nextInt(-5, 6)).coerceIn(5f, screenH - 5f)

            val path = Path().apply {
                moveTo(jitterX, jitterY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 95L))
                .build()

            dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    handler.post { statusText.text = "OS Blocked Tap" }
                }
            }, null)
        } catch (t: Throwable) {
            statusText.text = "TapErr: ${t.javaClass.simpleName}"
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopBotSafely("Interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        isBotOn = false
        isOverlayAdded = false
        handler.removeCallbacks(aiVisionLoop)
        if (::windowManager.isInitialized) {
            try {
                if (::dimOverlay.isInitialized) windowManager.removeView(dimOverlay)
                if (::controlPanel.isInitialized) windowManager.removeView(controlPanel)
            } catch (_: Throwable) {}
        }
    }
}
