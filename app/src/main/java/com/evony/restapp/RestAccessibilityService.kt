package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private lateinit var capsuleBtn: TextView

    private var isRunning = false
    private var isProcessing = false

    // 6 March Presets (I se VI auto-rotate)
    private var selectedPreset = 1
    private val romanPresets = listOf("I", "II", "III", "IV", "V", "VI")

    // Auto-Scroll Tracking (3 steps taaki 1 se 6 tak sabhi rallies cover hon aur list refresh ho)
    private var scrollStep = 0
    private var scrollingDown = true
    private var stuckCount = 0

    // World Bosses & Alliance Bosses जिन्हें हमेशा Skip करना है
    private val skipBossKeywords = listOf(
        "Behemoth King",
        "Thunder Scorpion",
        "Scorpion King",
        "Bird of Hurricane",
        "Lord of Lava",
        "Silver Lionheart",
        "Lionheart Knight",
        "Obsidian",
        "Mica",
        "Cinnabar",
        "Alliance Boss"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun onServiceConnected() {
        super.onServiceConnected()
        Toast.makeText(this, "Evony Capsule Ready!", Toast.LENGTH_SHORT).show()
        createFloatingCapsule()
    }

    private fun updateCapsuleAppearance() {
        handler.post {
            if (!::capsuleBtn.isInitialized) return@post
            val bg = capsuleBtn.background as? GradientDrawable
            if (isRunning) {
                capsuleBtn.text = "⏸ STOP"
                bg?.setColor(0x8816A34A.toInt()) // Semi-transparent Green
                bg?.setStroke(2, 0xCC4ADE80.toInt())
            } else {
                capsuleBtn.text = "▶ ON"
                bg?.setColor(0x88DC2626.toInt()) // Semi-transparent Red
                bg?.setStroke(2, 0xCCF87171.toInt())
            }
        }
    }

    private fun createFloatingCapsule() {
        if (floatingView != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val capsuleBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 100f
            setColor(0x88DC2626.toInt()) // Semi-transparent Red
            setStroke(2, 0xCCF87171.toInt())
        }

        capsuleBtn = TextView(this).apply {
            text = "▶ ON"
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = capsuleBg
            setPadding(34, 16, 34, 16)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 220
        }

        // Drag + Tap handling (साइड में खिसकाने और ON/STOP करने के लिए)
        capsuleBtn.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDragging = false

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 8 || abs(dy) > 8) {
                            isDragging = true
                        }
                        if (isDragging) {
                            params.x = initialX + dx
                            params.y = initialY + dy
                            windowManager.updateViewLayout(floatingView, params)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDragging) {
                            toggleBot()
                        }
                        return true
                    }
                }
                return false
            }
        })

        floatingView = capsuleBtn
        windowManager.addView(floatingView, params)
    }

    private fun toggleBot() {
        isRunning = !isRunning
        updateCapsuleAppearance()
        if (isRunning) {
            scrollStep = 0
            scrollingDown = true
            stuckCount = 0
            isProcessing = false
            Toast.makeText(this, "Bot Started (Presets I-VI)", Toast.LENGTH_SHORT).show()
            startLoop()
        } else {
            isProcessing = false
            handler.removeCallbacksAndMessages(null)
            Toast.makeText(this, "Bot Stopped", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startLoop() {
        if (!isRunning || isProcessing) return
        captureAndAnalyzeScreen()
    }

    private fun scheduleNextScan(delayMs: Long) {
        isProcessing = false
        if (!isRunning) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ startLoop() }, delayMs)
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(this, "Android 11+ Required", Toast.LENGTH_SHORT).show()
            return
        }

        isProcessing = true

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hardwareBitmap: Bitmap? = null
                    var bitmap: Bitmap? = null
                    try {
                        hardwareBitmap = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        try {
                            screenshot.hardwareBuffer.close()
                        } catch (_: Exception) {}
                        try {
                            hardwareBitmap?.recycle()
                        } catch (_: Exception) {}
                    }

                    if (bitmap != null) {
                        processScreenVision(bitmap)
                    } else {
                        scheduleNextScan(2200)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    scheduleNextScan(2500)
                }
            }
        )
    }

    private fun processScreenVision(bitmap: Bitmap) {
        val screenWidth = bitmap.width
        val screenHeight = bitmap.height

        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                try {
                    val validJoinBoxes = mutableListOf<Rect>()
                    val skipBossBoxes = mutableListOf<Rect>()
                    val monsterBadgeBoxes = mutableListOf<Rect>()
                    val pvpCityBadgeBoxes = mutableListOf<Rect>()
                    var marchBox: Rect? = null
                    var selectPresetBox: Rect? = null
                    var joinAllianceWarDetailBox: Rect? = null
                    var isAllianceWarMainList = false
                    var isOutsideMapOrCity = false

                    var allianceWordBox: Rect? = null
                    var mailWordBox: Rect? = null
                    var warIconTimerBox: Rect? = null

                    val joinRegex = Regex("^join(\\s.*)?$", RegexOption.IGNORE_CASE)

                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val text = line.text.trim()
                            val box = line.boundingBox ?: continue

                            // नीचे के Auto-Join और Battle Logs से लिस्ट की पहचान करें और उन्हें क्लिक से बाहर रखें
                            if (text.contains("Auto-Join", ignoreCase = true) ||
                                text.contains("Auto Join", ignoreCase = true) ||
                                text.contains("Battle Logs", ignoreCase = true)) {
                                isAllianceWarMainList = true
                                continue
                            }

                            if (text.contains("Monster War", ignoreCase = true) ||
                                text.contains("PvP War", ignoreCase = true) ||
                                text.contains("Alliance War", ignoreCase = true)) {
                                isAllianceWarMainList = true
                            }

                            // बाहर मैप या सिटी स्क्रीन की पहचान
                            if (text.equals("World Map", ignoreCase = true) ||
                                text.equals("Quests", ignoreCase = true) ||
                                text.equals("Bookmarks", ignoreCase = true) ||
                                text.equals("Mail", ignoreCase = true)) {
                                isOutsideMapOrCity = true
                            }

                            // बाहर से Alliance War खोलने के लिए यूनिवर्सल एंकर
                            if (box.centerX() > screenWidth * 0.78) {
                                if (text.equals("Alliance", ignoreCase = true)) {
                                    allianceWordBox = box
                                } else if (text.equals("Mail", ignoreCase = true)) {
                                    mailWordBox = box
                                } else if (text.contains(":") &&
                                    box.centerY() in (screenHeight * 0.40).toInt()..(screenHeight * 0.68).toInt()) {
                                    warIconTimerBox = box
                                }
                            }

                            // रैली डिटेल पेज का नीचे वाला "Join Alliance War" बटन
                            if (text.contains("Join Alliance War", ignoreCase = true)) {
                                joinAllianceWarDetailBox = box
                            }

                            if (text.contains("Boss Monster", ignoreCase = true) ||
                                text.equals("Monster", ignoreCase = true)) {
                                monsterBadgeBoxes.add(box)
                            }

                            if (text.equals("City", ignoreCase = true) ||
                                text.contains("Subordinate", ignoreCase = true) ||
                                text.contains("Throne", ignoreCase = true)) {
                                pvpCityBadgeBoxes.add(box)
                            }

                            if (skipBossKeywords.any { text.contains(it, ignoreCase = true) }) {
                                skipBossBoxes.add(box)
                            }

                            // 1 से 6 तक सभी रैलियों का हरा Join बटन ("Join" या "Join 00:00:11")
                            if (joinRegex.matches(text) &&
                                !text.contains("Joined", ignoreCase = true) &&
                                !text.contains("Auto", ignoreCase = true) &&
                                box.centerX() > screenWidth * 0.60 &&
                                box.centerY() in (screenHeight * 0.12).toInt()..(screenHeight * 0.915).toInt()) {
                                validJoinBoxes.add(box)
                            }

                            // असली March बटन (स्क्रीन के निचले हिस्से में)
                            if (text.equals("March", ignoreCase = true) &&
                                box.centerY() > screenHeight * 0.55) {
                                marchBox = box
                            }

                            if (text.contains("Select a Preset", ignoreCase = true) ||
                                text.contains("Select a", ignoreCase = true)) {
                                selectPresetBox = box
                            }
                        }
                    }

                    // प्राथमिकता 1: मार्च स्क्रीन खुली है -> प्रीसेट (I से VI) चुनें और March दबाएं
                    if (marchBox != null) {
                        stuckCount = 0

                        val slotWidth = screenWidth / 8.0f
                        val presetX = (slotWidth * (selectedPreset + 0.5f))
                        val presetY = if (selectPresetBox != null) {
                            selectPresetBox.top - (selectPresetBox.height() * 1.4f)
                        } else {
                            screenHeight * 0.165f
                        }

                        tapAt(presetX, presetY)

                        handler.postDelayed({
                            tapAt(marchBox.centerX().toFloat(), marchBox.centerY().toFloat())
                            selectedPreset = if (selectedPreset >= 6) 1 else selectedPreset + 1
                            scheduleNextScan(Random.nextLong(5000, 6800))
                        }, 1050)
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 2: रैली डिटेल स्क्रीन ("Join Alliance War") पर अटकने का पक्का इलाज
                    if (joinAllianceWarDetailBox != null) {
                        stuckCount = 0
                        if (skipBossBoxes.isNotEmpty() || pvpCityBadgeBoxes.isNotEmpty()) {
                            tapBackButton(screenWidth, screenHeight)
                            scheduleNextScan(1700)
                            return@addOnSuccessListener
                        } else {
                            tapAt(joinAllianceWarDetailBox.centerX().toFloat(), joinAllianceWarDetailBox.centerY().toFloat())
                            scheduleNextScan(1700)
                            return@addOnSuccessListener
                        }
                    }

                    // प्राथमिकता 3: मेन Alliance War लिस्ट में सभी 1 से 6 Boss Monster रैलियां जॉइन करें
                    if (validJoinBoxes.isNotEmpty()) {
                        stuckCount = 0
                        val sortedJoins = validJoinBoxes.sortedBy { it.top }

                        for (joinBox in sortedJoins) {
                            val isCityPvp = pvpCityBadgeBoxes.any { cityBox ->
                                val verticalDistance = joinBox.centerY() - cityBox.centerY()
                                verticalDistance in 0..(screenHeight * 0.25).toInt()
                            }
                            if (isCityPvp) continue

                            val isSkippedBoss = skipBossBoxes.any { bossBox ->
                                val verticalDistance = joinBox.centerY() - bossBox.centerY()
                                verticalDistance in 0..(screenHeight * 0.26).toInt()
                            }
                            if (isSkippedBoss) continue

                            val isMonsterRally = monsterBadgeBoxes.any { badgeBox ->
                                val verticalDistance = joinBox.centerY() - badgeBox.centerY()
                                verticalDistance in 0..(screenHeight * 0.26).toInt()
                            }
                            val isEdgeRally = joinBox.centerY() > screenHeight * 0.78 || joinBox.centerY() < screenHeight * 0.28

                            if (!isMonsterRally && !isEdgeRally) continue

                            tapAt(joinBox.centerX().toFloat(), joinBox.centerY().toFloat())
                            scheduleNextScan(Random.nextLong(1500, 2100))
                            return@addOnSuccessListener
                        }
                    }

                    // प्राथमिकता 4: बाहर मैप या सिटी में होने पर खुद टच कर Alliance War आइकन खोलना
                    if (isOutsideMapOrCity && !isAllianceWarMainList) {
                        stuckCount = 0
                        when {
                            warIconTimerBox != null -> {
                                val iconY = warIconTimerBox.top - (warIconTimerBox.height() * 1.8f)
                                tapAt(warIconTimerBox.centerX().toFloat(), iconY)
                            }
                            allianceWordBox != null && mailWordBox != null -> {
                                val buttonSpacing = (mailWordBox.centerY() - allianceWordBox.centerY()).toFloat()
                                val warIconY = allianceWordBox.centerY() - (buttonSpacing * 1.85f)
                                tapAt(allianceWordBox.centerX().toFloat(), warIconY)
                            }
                            allianceWordBox != null -> {
                                val warIconY = allianceWordBox.centerY() - (screenHeight * 0.22f)
                                tapAt(allianceWordBox.centerX().toFloat(), warIconY)
                            }
                            else -> {
                                tapAt(screenWidth * 0.91f, screenHeight * 0.54f)
                            }
                        }

                        scheduleNextScan(2100)
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 5: मेन Alliance War लिस्ट में 3 स्टेप ऊपर-नीचे स्क्रॉल करके रिफ्रेश करना और सारी रैलियां देखना
                    if (isAllianceWarMainList) {
                        stuckCount = 0
                        performSmartListScroll(screenWidth, screenHeight)
                        scheduleNextScan(Random.nextLong(2100, 2800))
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 6: किसी अनजान स्क्रीन या पॉपअप पर अटकने पर Back दबाना
                    stuckCount++
                    if (stuckCount >= 2) {
                        stuckCount = 0
                        tapBackButton(screenWidth, screenHeight)
                        scheduleNextScan(1900)
                    } else {
                        scheduleNextScan(1900)
                    }
                } finally {
                    try {
                        if (!bitmap.isRecycled) {
                            bitmap.recycle()
                        }
                    } catch (_: Exception) {}
                }
            }
            .addOnFailureListener {
                try {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                } catch (_: Exception) {}
                scheduleNextScan(2200)
            }
    }

    private fun tapBackButton(screenWidth: Int, screenHeight: Int) {
        val backX = screenWidth * 0.08f
        val backY = screenHeight * 0.055f
        tapAt(backX, backY)
    }

    private fun performSmartListScroll(screenWidth: Int, screenHeight: Int) {
        val midX = screenWidth * 0.50f
        val bottomY = screenHeight * 0.74f
        val topY = screenHeight * 0.34f

        if (scrollingDown) {
            swipeScreen(midX, bottomY, midX, topY)
            scrollStep++
            if (scrollStep >= 3) {
                scrollingDown = false
            }
        } else {
            swipeScreen(midX, topY, midX, bottomY)
            scrollStep--
            if (scrollStep <= 0) {
                scrollingDown = true
            }
        }
    }

    private fun swipeScreen(startX: Float, startY: Float, endX: Float, endY: Float) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 480))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 130))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        isProcessing = false
        updateCapsuleAppearance()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        isProcessing = false
        handler.removeCallbacksAndMessages(null)
        floatingView?.let { windowManager.removeView(it) }
    }
}
