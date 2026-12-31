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
    private var dimOverlayView: View? = null
    private lateinit var capsuleBtn: TextView

    @Volatile
    private var isRunning = false

    @Volatile
    private var isProcessing = false

    // हमेशा 1 -> 2 -> 3 -> 4 -> 5 -> 6 के क्रम में चेक करने के लिए
    private var checkingPresetIndex = 1
    private var tappedPresetOnCurrentMarch = false

    // Auto-Scroll Tracking (20-25s slow interval)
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
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        Toast.makeText(this, "Evony Capsule Ready!", Toast.LENGTH_SHORT).show()
        createDimOverlay()
        createFloatingCapsule()
    }

    // 60% Dark Dimmer ताकि बैटरी भी बचे और OCR को सभी अक्षर बिल्कुल साफ दिखें
    private fun createDimOverlay() {
        if (dimOverlayView != null) return

        val blackScreen = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
        }

        val dimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        dimOverlayView = blackScreen
        windowManager.addView(dimOverlayView, dimParams)
    }

    private fun setScreenDimmed(dimmed: Boolean) {
        handler.post {
            dimOverlayView?.visibility = if (dimmed) View.VISIBLE else View.GONE
        }
    }

    private fun updateCapsuleAppearance() {
        handler.post {
            if (!::capsuleBtn.isInitialized) return@post
            val bg = capsuleBtn.background as? GradientDrawable
            if (isRunning) {
                capsuleBtn.text = "⏸ STOP"
                bg?.setColor(0xBB16A34A.toInt()) // Semi-transparent Green
                bg?.setStroke(3, 0xFF4ADE80.toInt())
            } else {
                capsuleBtn.text = "▶ ON"
                bg?.setColor(0xBBDC2626.toInt()) // Semi-transparent Red
                bg?.setStroke(3, 0xFFF87171.toInt())
            }
        }
    }

    private fun createFloatingCapsule() {
        if (floatingView != null) return

        val capsuleBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 100f
            setColor(0xBBDC2626.toInt()) // Semi-transparent Red
            setStroke(3, 0xFFF87171.toInt())
        }

        capsuleBtn = TextView(this).apply {
            text = "▶ ON"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = capsuleBg
            setPadding(44, 22, 44, 22)
            isClickable = true
            isFocusable = false
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 240
        }

        capsuleBtn.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var hasMoved = false

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        hasMoved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 30 || abs(dy) > 30) {
                            hasMoved = true
                        }
                        if (hasMoved) {
                            params.x = initialX + dx
                            params.y = initialY + dy
                            try {
                                windowManager.updateViewLayout(floatingView, params)
                            } catch (_: Exception) {}
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!hasMoved) {
                            v?.performClick()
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
        handler.removeCallbacksAndMessages(null)
        updateCapsuleAppearance()
        setScreenDimmed(isRunning)

        if (isRunning) {
            scrollStep = 0
            scrollingDown = true
            stuckCount = 0
            checkingPresetIndex = 1
            tappedPresetOnCurrentMarch = false
            isProcessing = false
            startLoop()
        } else {
            isProcessing = false
            checkingPresetIndex = 1
            tappedPresetOnCurrentMarch = false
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
        if (!isRunning) {
            isProcessing = false
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return
        }

        isProcessing = true

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hardwareBitmap: Bitmap? = null
                    var fullBitmap: Bitmap? = null
                    try {
                        hardwareBitmap = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        fullBitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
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

                    if (!isRunning) {
                        try { fullBitmap?.recycle() } catch (_: Exception) {}
                        isProcessing = false
                        return
                    }

                    if (fullBitmap != null) {
                        processScreenVision(fullBitmap)
                    } else {
                        scheduleNextScan(2500)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    scheduleNextScan(2500)
                }
            }
        )
    }

    private fun processScreenVision(bitmap: Bitmap) {
        if (!isRunning) {
            try { if (!bitmap.isRecycled) bitmap.recycle() } catch (_: Exception) {}
            isProcessing = false
            return
        }

        val screenWidth = bitmap.width
        val screenHeight = bitmap.height

        val image = InputImage.fromBitmap(bitmap, 0)

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                try {
                    if (!isRunning) return@addOnSuccessListener

                    val validJoinBoxes = mutableListOf<Rect>()
                    val skipBossBoxes = mutableListOf<Rect>()
                    val monsterBadgeBoxes = mutableListOf<Rect>()
                    val pvpCityBadgeBoxes = mutableListOf<Rect>()
                    var marchBox: Rect? = null
                    var selectPresetBox: Rect? = null
                    var joinAllianceWarDetailBox: Rect? = null
                    var isAllianceWarMainList = false
                    var isOutsideMapOrCity = false

                    // General & Troop Strict Verification Flags
                    var isMarchQueueFull = false
                    var hasWarningOrEmpty = false
                    var hasEmptyGeneralSlot = false
                    var detectedTroops: Long = -1L

                    var hasMainGeneralInBox = false
                    var hasAssistantGeneralInBox = false

                    var allianceWordBox: Rect? = null
                    var mailWordBox: Rect? = null
                    var warIconTimerBox: Rect? = null

                    val joinRegex = Regex("^join(\\s.*)?$", RegexOption.IGNORE_CASE)
                    val troopSlashRegex = Regex("([0-9,]+)\\s*/\\s*([0-9,]+)")

                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val text = line.text.trim()
                            val box = line.boundingBox ?: continue

                            if (text.contains("queue is full", ignoreCase = true) ||
                                text.contains("Marching queue", ignoreCase = true) ||
                                text.contains("Max marches", ignoreCase = true) ||
                                text.contains("march limit", ignoreCase = true) ||
                                text.contains("no available march", ignoreCase = true)) {
                                isMarchQueueFull = true
                            }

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

                            if (text.equals("World Map", ignoreCase = true) ||
                                text.equals("Quests", ignoreCase = true) ||
                                text.equals("Bookmarks", ignoreCase = true) ||
                                text.equals("Mail", ignoreCase = true)) {
                                isOutsideMapOrCity = true
                            }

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

                            if (joinRegex.matches(text) &&
                                !text.contains("Joined", ignoreCase = true) &&
                                !text.contains("Auto", ignoreCase = true) &&
                                box.centerX() > screenWidth * 0.60 &&
                                box.centerY() in (screenHeight * 0.12).toInt()..(screenHeight * 0.915).toInt()) {
                                validJoinBoxes.add(box)
                            }

                            if (text.equals("March", ignoreCase = true) &&
                                box.centerY() > screenHeight * 0.85) {
                                marchBox = box
                            }

                            if (text.contains("Select a Preset", ignoreCase = true)) {
                                selectPresetBox = box
                            }

                            // खाली जनरल स्लॉट की पहचान ("Select a Main General.", "Assistant General", आदि)
                            if (text.contains("Select a Main General", ignoreCase = true) ||
                                text.contains("Select a General", ignoreCase = true) ||
                                text.contains("Select General", ignoreCase = true) ||
                                text.contains("Select an Assistant", ignoreCase = true) ||
                                text.contains("Select Assistant", ignoreCase = true) ||
                                text.equals("Assistant General", ignoreCase = true) ||
                                text.contains("No General", ignoreCase = true)) {
                                hasEmptyGeneralSlot = true
                            }

                            // General Box (Y = 0.41 से 0.56) में Main और Assistant दोनों Generals की उपस्थिति जांचें
                            if (box.centerY() in (screenHeight * 0.41).toInt()..(screenHeight * 0.56).toInt()) {
                                val isPlaceholder = text.contains("Select", ignoreCase = true) ||
                                        text.contains("Main General", ignoreCase = true) ||
                                        text.contains("Assistant General", ignoreCase = true) ||
                                        text == "+"

                                if (!isPlaceholder && text.length >= 2) {
                                    if (box.centerX() < screenWidth * 0.52) {
                                        hasMainGeneralInBox = true
                                    } else {
                                        hasAssistantGeneralInBox = true
                                    }
                                }
                            }

                            // Evony चेतावनी संदेश
                            if (text.contains("marching", ignoreCase = true) ||
                                text.contains("not enough", ignoreCase = true) ||
                                text.contains("No troops", ignoreCase = true) ||
                                text.contains("dispatched", ignoreCase = true) ||
                                text.contains("unavailable", ignoreCase = true)) {
                                hasWarningOrEmpty = true
                            }

                            // नीचे वाले मार्च बार में सटीक ट्रूप संख्या पढ़ें
                            if (box.centerY() > screenHeight * 0.82) {
                                val match = troopSlashRegex.find(text)
                                if (match != null) {
                                    val count = match.groupValues[1].replace(",", "").toLongOrNull()
                                    if (count != null) {
                                        detectedTroops = count
                                    }
                                }
                            }
                        }
                    }

                    // अगर March स्लॉट फुल है तो 10-12 सेकंड रुकें
                    if (isMarchQueueFull) {
                        stuckCount = 0
                        checkingPresetIndex = 1
                        tappedPresetOnCurrentMarch = false
                        scheduleNextScan(Random.nextLong(10000L, 12000L))
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 1: मार्च स्क्रीन खुली है -> हमेशा 1 -> 2 -> 3 -> 4 -> 5 -> 6 के क्रम में चेक करें
                    if (marchBox != null) {
                        stuckCount = 0

                        if (tappedPresetOnCurrentMarch) {
                            // जाँचें कि अभी टैप किए गए Preset (1..6) में दोनों Generals और Troops मौजूद हैं या नहीं
                            val hasBothGenerals = hasMainGeneralInBox && hasAssistantGeneralInBox
                            val isValidPresetReady = !hasEmptyGeneralSlot &&
                                    !hasWarningOrEmpty &&
                                    hasBothGenerals &&
                                    detectedTroops in 1L..10L

                            if (isValidPresetReady) {
                                // यह Preset उपलब्ध है -> सुरक्षित March दबाएं और अगले मार्च के लिए फिर से 1 से रीसेट करें
                                tapAt(marchBox.centerX().toFloat(), marchBox.centerY().toFloat())
                                checkingPresetIndex = 1
                                tappedPresetOnCurrentMarch = false
                                scheduleNextScan(Random.nextLong(5500, 7200))
                                return@addOnSuccessListener
                            } else {
                                // यह Preset उपलब्ध नहीं है (जनरल नहीं दिख रहा) -> इसे न भेजें, अगला Preset (1->2->3->4->5->6) चेक करें
                                tappedPresetOnCurrentMarch = false
                                checkingPresetIndex++

                                if (checkingPresetIndex > 6) {
                                    // 1 से 6 तक सभी चेक हो गए और कोई भी उपलब्ध नहीं मिला -> Back दबाएं और 12-15 सेकंड रुकें
                                    checkingPresetIndex = 1
                                    tapBackButton(screenWidth, screenHeight)
                                    scheduleNextScan(Random.nextLong(12000L, 15000L))
                                    return@addOnSuccessListener
                                }
                            }
                        }

                        // अब checkingPresetIndex (1 से 6) पर टैप करें और 1.2 सेकंड बाद जाँचें
                        val presetXPositions = floatArrayOf(
                            screenWidth * 0.095f, // 1 (I)
                            screenWidth * 0.210f, // 2 (II)
                            screenWidth * 0.325f, // 3 (III)
                            screenWidth * 0.440f, // 4 (IV)
                            screenWidth * 0.555f, // 5 (V)
                            screenWidth * 0.670f  // 6 (VI)
                        )
                        val presetX = presetXPositions[(checkingPresetIndex - 1).coerceIn(0, 5)]
                        val presetY = if (selectPresetBox != null) {
                            selectPresetBox.top - (selectPresetBox.height() * 1.3f)
                        } else {
                            screenHeight * 0.125f
                        }

                        tappedPresetOnCurrentMarch = true
                        tapAt(presetX, presetY)
                        scheduleNextScan(1200L)
                        return@addOnSuccessListener
                    } else {
                        // मार्च स्क्रीन से बाहर आने पर हमेशा 1 से शुरू होने के लिए रीसेट करें
                        checkingPresetIndex = 1
                        tappedPresetOnCurrentMarch = false
                    }

                    // प्राथमिकता 2: रैली डिटेल स्क्रीन ("Join Alliance War")
                    if (joinAllianceWarDetailBox != null) {
                        stuckCount = 0
                        if (skipBossBoxes.isNotEmpty() || pvpCityBadgeBoxes.isNotEmpty()) {
                            tapBackButton(screenWidth, screenHeight)
                            scheduleNextScan(1800)
                            return@addOnSuccessListener
                        } else {
                            tapAt(joinAllianceWarDetailBox.centerX().toFloat(), joinAllianceWarDetailBox.centerY().toFloat())
                            scheduleNextScan(1800)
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
                            scheduleNextScan(Random.nextLong(1800, 2400))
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

                        scheduleNextScan(2200)
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 5: मेन Alliance War लिस्ट में आराम से (हर 20-25 सेकंड में) Scroll Down / Scroll Up करें
                    if (isAllianceWarMainList) {
                        stuckCount = 0
                        performSmartListScroll(screenWidth, screenHeight)
                        scheduleNextScan(Random.nextLong(20000L, 25000L))
                        return@addOnSuccessListener
                    }

                    // प्राथमिकता 6: किसी अनजान स्क्रीन या पॉपअप पर अटकने पर Back दबाना
                    stuckCount++
                    if (stuckCount >= 2) {
                        stuckCount = 0
                        tapBackButton(screenWidth, screenHeight)
                        scheduleNextScan(2200)
                    } else {
                        scheduleNextScan(2200)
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
                scheduleNextScan(2500)
            }
    }

    private fun tapBackButton(screenWidth: Int, screenHeight: Int) {
        if (!isRunning) return
        val backX = screenWidth * 0.08f
        val backY = screenHeight * 0.055f
        tapAt(backX, backY)
    }

    private fun performSmartListScroll(screenWidth: Int, screenHeight: Int) {
        if (!isRunning) return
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
        if (!isRunning) return
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 520))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun tapAt(x: Float, y: Float) {
        if (!isRunning) return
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
        setScreenDimmed(false)
        updateCapsuleAppearance()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        isProcessing = false
        handler.removeCallbacksAndMessages(null)
        dimOverlayView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        floatingView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
    }
}
