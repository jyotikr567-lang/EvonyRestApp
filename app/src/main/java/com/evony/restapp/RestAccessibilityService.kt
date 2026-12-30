package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private lateinit var toggleButton: TextView
    private lateinit var marchesText: TextView
    private lateinit var statusText: TextView
    private val presetButtons = mutableListOf<TextView>()

    private var isRestOn = false
    private var marchCount = 0
    private var selectedPreset = "AUTO"
    private var autoPresetIndex = 0
    private val presetList = listOf("I", "II", "III", "IV", "V", "VI")

    private var isScanning = false
    private var lastMarchTime = 0L
    private var stuckCounter = 0
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var screenWidth = 1080
    private var screenHeight = 2400

    private val blockedKeywords = listOf(
        "world boss",
        "alliance boss",
        "join alliance war",
        "alliance war",
        "behemoth king",
        "bird of hurricane",
        "thunder scorpion",
        "lord of lava",
        "silver lionheart knight",
        "lionheart knight",
        "obsidian",
        "mica",
        "cinnabar"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        updateScreenMetrics()
        createFloatingPanel()
        startHumanLoop()
    }

    private fun updateScreenMetrics() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
    }

    private fun createRoundedBg(fillColorHex: String, radiusPx: Float, strokeColorHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillColorHex))
            if (strokeColorHex != null) {
                setStroke(2, Color.parseColor(strokeColorHex))
            }
        }
    }

    private fun createFloatingPanel() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createRoundedBg("#88121812", 36f, "#55FFFFFF")
            setPadding(24, 16, 24, 16)
        }

        toggleButton = TextView(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = createRoundedBg("#CCB71C1C", 24f)
            setPadding(28, 10, 28, 10)
            setOnClickListener {
                isRestOn = !isRestOn
                stuckCounter = 0
                updatePanelUI()
            }
        }

        marchesText = TextView(this).apply {
            text = "Marches: 0"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 2)
        }

        statusText = TextView(this).apply {
            text = "Offline Ready"
            setTextColor(Color.parseColor("#E0E0E0"))
            textSize = 10f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        }

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val options = listOf("A", "I", "II", "III", "IV", "V", "VI")
        for (opt in options) {
            val btn = TextView(this).apply {
                text = opt
                textSize = 10f
                setTextColor(Color.WHITE)
                setPadding(12, 6, 12, 6)
                background = createRoundedBg(if (opt == "A") "#CC2E7D32" else "#6637474F", 16f)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(3, 0, 3, 0)
                }
                layoutParams = lp
                setOnClickListener {
                    selectedPreset = if (opt == "A") "AUTO" else opt
                    refreshPresetColors()
                }
            }
            presetButtons.add(btn)
            presetRow.addView(btn)
        }

        layout.addView(toggleButton)
        layout.addView(marchesText)
        layout.addView(statusText)
        layout.addView(presetRow)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(this)) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 110
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        layout.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(layout, params)
                    true
                }
                else -> false
            }
        }

        floatingView = layout
        windowManager.addView(layout, params)
    }

    private fun refreshPresetColors() {
        for (btn in presetButtons) {
            val label = btn.text.toString()
            val isSelected = (label == "A" && selectedPreset == "AUTO") || (label == selectedPreset)
            btn.background = createRoundedBg(if (isSelected) "#CC2E7D32" else "#6637474F", 16f)
        }
    }

    private fun updatePanelUI() {
        handler.post {
            if (isRestOn) {
                toggleButton.text = "REST: ON"
                toggleButton.background = createRoundedBg("#CC2E7D32", 24f)
                statusText.text = "Scanning..."
            } else {
                toggleButton.text = "REST: OFF"
                toggleButton.background = createRoundedBg("#CCB71C1C", 24f)
                statusText.text = "Paused"
            }
            marchesText.text = "Marches: $marchCount"
        }
    }

    private fun updateStatus(msg: String) {
        handler.post { statusText.text = msg }
    }

    private fun startHumanLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isRestOn && !isScanning) {
                    val now = System.currentTimeMillis()
                    if (now - lastMarchTime < Random.nextLong(7000, 12000)) {
                        updateStatus("Resting...")
                    } else {
                        scanScreenSafe()
                    }
                }
                handler.postDelayed(this, Random.nextLong(1600, 2600))
            }
        }, 1200)
    }

    private fun collectAllNodes(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        list.add(node)
        for (i in 0 until node.childCount) {
            collectAllNodes(node.getChild(i), list)
        }
    }

    private fun isBlockedBossNearY(nodes: List<AccessibilityNodeInfo>, targetY: Int): Boolean {
        val cardTop = targetY - (screenHeight * 0.18f).toInt()
        val cardBottom = targetY + (screenHeight * 0.05f).toInt()
        val rect = Rect()

        for (n in nodes) {
            val txt = n.text?.toString()?.trim()?.lowercase() ?: ""
            val desc = n.contentDescription?.toString()?.trim()?.lowercase() ?: ""
            val combined = " $txt $desc "
            if (combined.isBlank()) continue

            if (blockedKeywords.any { combined.contains(it) }) {
                n.getBoundsInScreen(rect)
                if (!rect.isEmpty && rect.centerY() in cardTop..cardBottom) {
                    return true
                }
            }
        }
        return false
    }

    private fun scanScreenSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            updateStatus("Android 11+ required")
            return
        }

        isScanning = true
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        rootInActiveWindow?.let { collectAllNodes(it, nodes) }

        for (n in nodes) {
            val txt = n.text?.toString()?.trim()?.lowercase() ?: ""
            if (txt.contains("join alliance war")) {
                updateStatus("Exiting War Detail...")
                handler.postDelayed({
                    performHumanClick(screenWidth * 0.06f, screenHeight * 0.065f)
                    isScanning = false
                }, Random.nextLong(350, 750))
                return
            }
        }

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hb = screenshot.hardwareBuffer
                        val cs = screenshot.colorSpace
                        val bitmap = Bitmap.wrapHardwareBuffer(hb, cs)?.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()

                        if (bitmap != null) {
                            analyzeBitmapWithFilters(bitmap, nodes)
                            bitmap.recycle()
                        } else {
                            isScanning = false
                        }
                    } catch (e: Exception) {
                        Log.e("EvonySafe", "Error: ${e.message}")
                        isScanning = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    isScanning = false
                }
            }
        )
    }

    private fun isEvonyGreenButton(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (g > 95 && g > r + 25 && g > b + 35)
    }

    private fun isEvonyGoldMarchButton(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        // Golden/Yellow March button (Red high, Green medium-high, Blue very low)
        return (r > 130 && g in 80..185 && b < 80 && r > b + 75)
    }

    private fun isEvonyBlueButton(pixel: Int): Boolean {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (b > 110 && b > r + 35)
    }

    private fun isWorldOrAllianceBossBannerColor(bmp: Bitmap, w: Int, h: Int, joinY: Int): Boolean {
        val tagY = (joinY - (h * 0.055f)).toInt().coerceIn(1, h - 1)
        val tagX = (w * 0.45f).toInt()
        val px = bmp.getPixel(tagX, tagY)
        val r = Color.red(px)
        val g = Color.green(px)
        val b = Color.blue(px)
        if (b > g + 25 && r > g + 15) return true
        return false
    }

    private fun analyzeBitmapWithFilters(bmp: Bitmap, nodes: List<AccessibilityNodeInfo>) {
        val w = bmp.width
        val h = bmp.height

        // 1. MARCH SETUP SCREEN (Bottom right GOLDEN "March" button at x ~ 76%, y ~ 95%)
        val marchX = (w * 0.76f).toInt()
        val marchY = (h * 0.952f).toInt()
        val marchLeftX = (w * 0.62f).toInt()
        if (isEvonyGoldMarchButton(bmp.getPixel(marchX, marchY)) &&
            isEvonyGoldMarchButton(bmp.getPixel(marchLeftX, marchY)) &&
            !isEvonyGreenButton(bmp.getPixel((w * 0.25f).toInt(), marchY))
        ) {
            stuckCounter = 0
            selectPresetAndMarchHuman(w, h, marchX.toFloat(), marchY.toFloat())
            return
        }

        // 2. STAMINA POP-UP (Bag 'Use' green button only, NEVER blue Gem buttons)
        val staminaX = (w * 0.76f).toInt()
        val staminaRows = listOf(0.42f, 0.53f, 0.64f)
        var foundBlueGemOnly = false
        for (rowRatio in staminaRows) {
            val sy = (h * rowRatio).toInt()
            val px = bmp.getPixel(staminaX, sy)
            if (isEvonyGreenButton(px)) {
                val popUpCardPx = bmp.getPixel((w * 0.25f).toInt(), sy)
                if (Color.red(popUpCardPx) in 35..120 && Color.green(popUpCardPx) in 30..110) {
                    stuckCounter = 0
                    updateStatus("Refilling Stamina...")
                    handler.postDelayed({
                        performHumanClick(staminaX.toFloat(), sy.toFloat())
                        isScanning = false
                    }, Random.nextLong(450, 900))
                    return
                }
            } else if (isEvonyBlueButton(px)) {
                foundBlueGemOnly = true
            }
        }
        if (foundBlueGemOnly) {
            isRestOn = false
            updatePanelUI()
            updateStatus("No Bag Stamina!")
            isScanning = false
            return
        }

        // 3. ALLIANCE WAR RALLY LIST (Green "Join" buttons at x ~ 84%, y from 26% to 83%)
        val joinX = (w * 0.84f).toInt()
        val startY = (h * 0.26f).toInt()
        val endY = (h * 0.83f).toInt()
        val stepY = (h * 0.015f).toInt().coerceAtLeast(10)

        var y = startY
        while (y <= endY) {
            val px = bmp.getPixel(joinX, y)
            if (isEvonyGreenButton(px) &&
                isEvonyGreenButton(bmp.getPixel((w * 0.78f).toInt(), y)) &&
                isEvonyGreenButton(bmp.getPixel((w * 0.90f).toInt(), y))
            ) {
                val blockedByText = isBlockedBossNearY(nodes, y)
                val blockedByTag = isWorldOrAllianceBossBannerColor(bmp, w, h, y)

                if (blockedByText || blockedByTag) {
                    updateStatus("Skipped Boss...")
                    y += (h * 0.14f).toInt()
                    continue
                }

                stuckCounter = 0
                updateStatus("Joining Rally...")
                val clickY = y.toFloat()
                handler.postDelayed({
                    performHumanClick(joinX.toFloat(), clickY)
                    isScanning = false
                }, Random.nextLong(400, 950))
                return
            }
            y += stepY
        }

        // 4. POP-UP / STUCK HANDLER
        stuckCounter++
        if (stuckCounter >= 5) {
            stuckCounter = 0
            updateStatus("Closing popup...")
            handler.postDelayed({
                performHumanClick(w * 0.06f, h * 0.065f)
                isScanning = false
            }, Random.nextLong(400, 850))
        } else {
            updateStatus("Watching...")
            isScanning = false
        }
    }

    private fun selectPresetAndMarchHuman(w: Int, h: Int, marchX: Float, marchY: Float) {
        val target = if (selectedPreset == "AUTO") {
            presetList[autoPresetIndex % presetList.size]
        } else {
            selectedPreset
        }

        // Exact X positions of preset icons I to VI from screenshot
        val presetXRatio = when (target) {
            "I" -> 0.105f
            "II" -> 0.215f
            "III" -> 0.325f
            "IV" -> 0.435f
            "V" -> 0.545f
            "VI" -> 0.655f
            else -> 0.105f
        }
        val presetY = h * 0.142f

        updateStatus("Preset $target...")
        handler.postDelayed({
            performHumanClick(w * presetXRatio, presetY)

            handler.postDelayed({
                performHumanClick(marchX, marchY)
                marchCount++
                lastMarchTime = System.currentTimeMillis()
                if (selectedPreset == "AUTO") autoPresetIndex++
                updatePanelUI()
                updateStatus("March Sent!")
                isScanning = false
            }, Random.nextLong(550, 1050))
        }, Random.nextLong(450, 850))
    }

    private fun performHumanClick(x: Float, y: Float) {
        val startX = (x + Random.nextInt(-6, 7)).coerceIn(1f, screenWidth - 1f)
        val startY = (y + Random.nextInt(-6, 7)).coerceIn(1f, screenHeight - 1f)
        val endX = (startX + Random.nextInt(-2, 3)).coerceIn(1f, screenWidth - 1f)
        val endY = (startY + Random.nextInt(-2, 3)).coerceIn(1f, screenHeight - 1f)

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val pressDuration = Random.nextLong(55, 135)
        val stroke = GestureDescription.StrokeDescription(path, 0, pressDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 100% Offline Human Engine
    }

    override fun onInterrupt() {
        isRestOn = false
        updatePanelUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        floatingView?.let { windowManager.removeView(it) }
    }
}
