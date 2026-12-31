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
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var capsuleView: LinearLayout? = null
    private lateinit var statusText: TextView

    private var isRunning = false
    private var isScanning = false

    // 6 March Presets (I, II, III, IV, V, VI) ki screen width ke hisab se exact X-position
    private val presetXRatios = listOf(0.105f, 0.215f, 0.325f, 0.435f, 0.550f, 0.660f)
    private var presetTryIndex = 0
    private var waitingForPresetLoad = false
    private var nextLoopDelayMs = 2300L

    // Scroll aur Busy Cooldown timers
    private var lastScrollTimeMs = 0L
    private var nextScrollIntervalMs = 22000L
    private var scrollDownNext = true
    private var marchBusyUntilMs = 0L

    // Google ML Kit Text Recognizer
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // Jin rallies ko join nahi karna hai (Alliance Boss, World Boss, aur PvP / Sub City)
    private val blockedTargets = listOf(
        "Alliance Boss",
        "Silver Lionheart",
        "Lionheart",
        "Obsidian",
        "Mica",
        "Cinnabar",
        "World Boss",
        "Behemoth King",
        "Bird of Hurricane",
        "Thunder Scorpion",
        "Scorpion King",
        "Subordinate City",
        "Sub City",
        "Throne",
        "Temple"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val loopRunnable = object : Runnable {
        override fun run() {
            nextLoopDelayMs = Random.nextLong(2200L, 2900L)
            if (isRunning && !isScanning) {
                captureScreenAndAct()
            }
            handler.postDelayed(this, nextLoopDelayMs)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.post {
            showFloatingCapsule()
        }
        handler.post(loopRunnable)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        updateCapsuleUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(loopRunnable)
        textRecognizer.close()
        capsuleView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {}
        }
    }

    private fun showFloatingCapsule() {
        if (capsuleView != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0.80f
            minimumWidth = dpToPx(56)
            minimumHeight = dpToPx(28)
            setPadding(dpToPx(14), dpToPx(6), dpToPx(14), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(50).toFloat()
                setColor(Color.parseColor("#DD1E1E1E"))
                setStroke(dpToPx(1), Color.parseColor("#AAFFFFFF"))
            }
        }

        statusText = TextView(this).apply {
            text = "OFF"
            setTextColor(Color.parseColor("#FF5252"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
        }

        container.addView(statusText)

        val canDrawOverlays = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val overlayType = if (canDrawOverlays && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 400
        }

        setupDragAndClick(container, params)
        try {
            windowManager?.addView(container, params)
            capsuleView = container
        } catch (_: Exception) {
            params.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            try {
                windowManager?.addView(container, params)
                capsuleView = container
            } catch (_: Exception) {}
        }
    }

    private fun setupDragAndClick(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { _, event ->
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
                    windowManager?.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = abs(event.rawX - initialTouchX)
                    val dy = abs(event.rawY - initialTouchY)
                    if (dx < 15 && dy < 15) {
                        isRunning = !isRunning
                        presetTryIndex = 0
                        waitingForPresetLoad = false
                        marchBusyUntilMs = 0L
                        updateCapsuleUI()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateCapsuleUI() {
        handler.post {
            if (!::statusText.isInitialized) return@post
            if (isRunning) {
                statusText.text = "ON"
                statusText.setTextColor(Color.parseColor("#69F0AE"))
            } else {
                statusText.text = "OFF"
                statusText.setTextColor(Color.parseColor("#FF5252"))
            }
        }
    }

    private fun captureScreenAndAct() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        isScanning = true

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val colorSpace = screenshot.colorSpace
                    val rawBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                    hardwareBuffer.close()

                    if (rawBitmap == null) {
                        isScanning = false
                        return
                    }

                    val softwareBitmap = rawBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    rawBitmap.recycle()

                    val image = InputImage.fromBitmap(softwareBitmap, 0)
                    textRecognizer.process(image)
                        .addOnSuccessListener { visionText ->
                            softwareBitmap.recycle()
                            isScanning = false
                            if (isRunning) {
                                processScreenTextWithMLKit(visionText)
                            }
                        }
                        .addOnFailureListener {
                            softwareBitmap.recycle()
                            isScanning = false
                        }
                }

                override fun onFailure(errorCode: Int) {
                    isScanning = false
                }
            }
        )
    }

    private data class OcrItem(val text: String, val rect: Rect)

    private fun processScreenTextWithMLKit(visionText: Text) {
        val items = mutableListOf<OcrItem>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val rect = line.boundingBox ?: continue
                items.add(OcrItem(line.text.trim(), rect))
                for (element in line.elements) {
                    val elRect = element.boundingBox ?: continue
                    items.add(OcrItem(element.text.trim(), elRect))
                }
            }
        }

        val now = System.currentTimeMillis()

        // 1. Stamina Check
        val hasStamina = items.any {
            it.text.contains("Stamina", ignoreCase = true) || it.text.contains("Replenish", ignoreCase = true)
        }
        if (hasStamina) {
            val useBtn = items.firstOrNull {
                it.text.equals("Use", ignoreCase = true) || it.text.equals("Confirm", ignoreCase = true)
            }
            if (useBtn != null) {
                tapAt(useBtn.rect.centerX().toFloat(), useBtn.rect.centerY().toFloat())
                return
            }
        }

        // 2. March Screen Check
        val isMarchScreen = items.any {
            it.text.equals("March", ignoreCase = true) || it.text.contains("Select a Preset", ignoreCase = true)
        }
        if (isMarchScreen) {
            val marchBtn = items.firstOrNull { it.text.equals("March", ignoreCase = true) }
            handleMarchWithAvailableGeneral(items, marchBtn)
            return
        } else {
            presetTryIndex = 0
            waitingForPresetLoad = false
        }

        // Busy cooldown check (10-15s rest)
        if (now < marchBusyUntilMs) {
            return
        }

        // 3. Rally Join Check (Alliance Boss, World Boss, aur PvP ko chhodkar)
        val joinCandidates = items.filter {
            it.text.equals("Join", ignoreCase = true) && !it.text.contains("Auto", ignoreCase = true)
        }.distinctBy { it.rect.centerY() / 30 }

        for (joinBtn in joinCandidates) {
            if (isAllowedMonsterRally(joinBtn, items)) {
                presetTryIndex = 0
                waitingForPresetLoad = false
                tapAt(joinBtn.rect.centerX().toFloat(), joinBtn.rect.centerY().toFloat())
                return
            }
        }

        // 4. Smart Scroll (20-25s mein ek baar)
        val isAllianceWarList = items.any {
            it.text.equals("Alliance War", ignoreCase = true) || it.text.contains("Rallying", ignoreCase = true)
        }
        if (isAllianceWarList) {
            if (now - lastScrollTimeMs >= nextScrollIntervalMs) {
                performRallyListScroll(scrollDownNext)
                scrollDownNext = !scrollDownNext
                lastScrollTimeMs = now
                nextScrollIntervalMs = Random.nextLong(20000L, 25000L)
            }
            return
        }

        // 5. Bahar se Alliance War mein entry
        tryEnterAllianceWar(items)
    }

    private fun handleMarchWithAvailableGeneral(items: List<OcrItem>, marchBtn: OcrItem?) {
        if (waitingForPresetLoad) {
            if (isPresetSuccessfullyApplied(items)) {
                if (marchBtn != null) {
                    tapAt(marchBtn.rect.centerX().toFloat(), marchBtn.rect.centerY().toFloat())
                } else {
                    val metrics = resources.displayMetrics
                    tapAt(metrics.widthPixels * 0.78f, metrics.heightPixels * 0.96f)
                }
                presetTryIndex = 0
                waitingForPresetLoad = false
                return
            } else {
                presetTryIndex++
                waitingForPresetLoad = false
            }
        }

        if (presetTryIndex >= presetXRatios.size) {
            presetTryIndex = 0
            waitingForPresetLoad = false
            marchBusyUntilMs = System.currentTimeMillis() + Random.nextLong(10000L, 15000L)
            performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        val metrics = resources.displayMetrics
        val tapX = metrics.widthPixels * presetXRatios[presetTryIndex]

        val anchor = items.firstOrNull {
            it.text.contains("Select a Preset", ignoreCase = true) || it.text.contains("Preset", ignoreCase = true)
        }

        val tapY = if (anchor != null) {
            (anchor.rect.top - dpToPx(42)).toFloat()
        } else {
            metrics.heightPixels * 0.132f
        }

        tapAt(tapX, tapY)
        waitingForPresetLoad = true
        nextLoopDelayMs = 1300L
    }

    private fun isPresetSuccessfullyApplied(items: List<OcrItem>): Boolean {
        var hasEmptyGeneralText = false
        var hasSelectedTroops = false
        val troopCountRegex = Regex("([1-9][0-9,]*)\\s*/\\s*([0-9,]+)")

        for (item in items) {
            val t = item.text
            if (t.contains("Select a Main General", ignoreCase = true) ||
                t.contains("Main General", ignoreCase = true) ||
                t.contains("Select General", ignoreCase = true) ||
                t.contains("not available", ignoreCase = true) ||
                t.contains("No troops", ignoreCase = true)
            ) {
                hasEmptyGeneralText = true
            }

            if (troopCountRegex.containsMatchIn(t)) {
                hasSelectedTroops = true
            }
        }

        return !hasEmptyGeneralText && hasSelectedTroops
    }

    private fun isAllowedMonsterRally(joinBtn: OcrItem, items: List<OcrItem>): Boolean {
        val rowTop = joinBtn.rect.top - dpToPx(90)
        val rowBottom = joinBtn.rect.bottom + dpToPx(90)

        val rowTexts = items.filter { it.rect.centerY() in rowTop..rowBottom }.map { it.text }
        val combinedRowText = rowTexts.joinToString(" ")

        for (blocked in blockedTargets) {
            if (combinedRowText.contains(blocked, ignoreCase = true)) {
                return false
            }
        }

        val hasMonsterLevel = rowTexts.any {
            it.contains("Lv.", ignoreCase = true) ||
            it.contains("Lv ", ignoreCase = true) ||
            Regex("Lv\\s*\\d+", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }

        return hasMonsterLevel
    }

    private fun tryEnterAllianceWar(items: List<OcrItem>) {
        val allianceWarBtn = items.firstOrNull {
            it.text.equals("Alliance War", ignoreCase = true) || it.text.equals("War", ignoreCase = true)
        }
        if (allianceWarBtn != null) {
            tapAt(allianceWarBtn.rect.centerX().toFloat(), allianceWarBtn.rect.centerY().toFloat())
            return
        }

        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels

        val rallyBadge = items.firstOrNull { item ->
            val num = item.text.toIntOrNull()
            num != null && num in 1..99 &&
            item.rect.centerX() in (screenW * 0.55).toInt()..(screenW * 0.95).toInt() &&
            item.rect.centerY() in (screenH * 0.65).toInt()..(screenH * 0.92).toInt()
        }
        if (rallyBadge != null) {
            tapAt(rallyBadge.rect.centerX().toFloat(), rallyBadge.rect.centerY().toFloat())
            return
        }

        val allianceBtn = items.firstOrNull { it.text.equals("Alliance", ignoreCase = true) }
        if (allianceBtn != null) {
            tapAt(allianceBtn.rect.centerX().toFloat(), allianceBtn.rect.centerY().toFloat())
        }
    }

    private fun performRallyListScroll(scrollDown: Boolean) {
        val metrics = resources.displayMetrics
        val centerX = metrics.widthPixels * 0.5f
        val startY = if (scrollDown) metrics.heightPixels * 0.72f else metrics.heightPixels * 0.35f
        val endY = if (scrollDown) metrics.heightPixels * 0.35f else metrics.heightPixels * 0.72f

        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 420L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
