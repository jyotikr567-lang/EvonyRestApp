package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipboardManager
import android.content.Context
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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.regex.Pattern
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var floatingView: View? = null
    private lateinit var startStopBtn: Button
    private lateinit var modeBtn: Button
    private lateinit var presetBtn: Button
    private lateinit var iscoutBtn: Button
    private lateinit var statusText: TextView

    private var isRunning = false
    private var currentMode = 0
    private val modes = listOf("MODE: JOIN + iSCOUT", "MODE: ONLY JOIN", "MODE: ONLY iSCOUT")

    private var selectedPreset = 1
    private var autoRotatePreset = true
    private val romanPresets = listOf("I", "II", "III", "IV", "V", "VI")

    // Auto-Scroll Tracking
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

    private var pendingIscoutX: String? = null
    private var pendingIscoutY: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun onServiceConnected() {
        super.onServiceConnected()
        Toast.makeText(this, "Rally Automation Ready!", Toast.LENGTH_SHORT).show()
        createFloatingDashboard()
    }

    private fun createFloatingDashboard() {
        if (floatingView != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val bgDrawable = GradientDrawable().apply {
            setColor(0xDD121629.toInt())
            cornerRadius = 24f
            setStroke(2, 0xFF3B82F6.toInt())
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bgDrawable
            setPadding(24, 18, 24, 18)
        }

        val titleText = TextView(this).apply {
            text = "⚔️ RALLY AUTOMATION"
            setTextColor(0xFF60A5FA.toInt())
            textSize = 11f
        }

        statusText = TextView(this).apply {
            text = "Status: Ready"
            setTextColor(0xFF34D399.toInt())
            textSize = 11f
            setPadding(0, 4, 0, 10)
        }

        startStopBtn = Button(this).apply {
            text = "▶ START BOT"
            textSize = 11f
            setBackgroundColor(0xFFDC2626.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                isRunning = !isRunning
                if (isRunning) {
                    text = "⏸ STOP BOT"
                    setBackgroundColor(0xFF16A34A.toInt())
                    statusText.text = "Status: Scanning..."
                    scrollStep = 0
                    scrollingDown = true
                    stuckCount = 0
                    startLoop()
                } else {
                    text = "▶ START BOT"
                    setBackgroundColor(0xFFDC2626.toInt())
                    statusText.text = "Status: Paused"
                    handler.removeCallbacksAndMessages(null)
                }
            }
        }

        modeBtn = Button(this).apply {
            text = modes[currentMode]
            textSize = 10f
            setOnClickListener {
                currentMode = (currentMode + 1) % modes.size
                text = modes[currentMode]
            }
        }

        presetBtn = Button(this).apply {
            text = "PRESET: AUTO (I-VI)"
            textSize = 10f
            setOnClickListener {
                if (autoRotatePreset) {
                    autoRotatePreset = false
                    selectedPreset = 1
                    text = "PRESET: FIXED I"
                } else if (selectedPreset < 6) {
                    selectedPreset++
                    text = "PRESET: FIXED ${romanPresets[selectedPreset - 1]}"
                } else {
                    autoRotatePreset = true
                    text = "PRESET: AUTO (I-VI)"
                }
            }
        }

        iscoutBtn = Button(this).apply {
            text = "📍 PASTE iSCOUT COORDS"
            textSize = 10f
            setBackgroundColor(0xFF2563EB.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener {
                readIscoutFromClipboard()
            }
        }

        layout.addView(titleText)
        layout.addView(statusText)
        layout.addView(startStopBtn)
        layout.addView(modeBtn)
        layout.addView(presetBtn)
        layout.addView(iscoutBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 30
            y = 200
        }

        layout.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = initialX + (event.rawX - initialTouchX).toInt()
                        params.y = initialY + (event.rawY - initialTouchY).toInt()
                        windowManager.updateViewLayout(floatingView, params)
                        return true
                    }
                }
                return false
            }
        })

        floatingView = layout
        windowManager.addView(floatingView, params)
    }

    private fun readIscoutFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: ""

        val matcher = Pattern.compile("(\\d{1,4})\\D+(\\d{1,4})").matcher(clipText)
        if (matcher.find()) {
            pendingIscoutX = matcher.group(1)
            pendingIscoutY = matcher.group(2)
            statusText.text = "iScout Target: X:$pendingIscoutX Y:$pendingIscoutY"
            Toast.makeText(this, "Loaded iScout X:$pendingIscoutX Y:$pendingIscoutY", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Copy iScout coords first!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startLoop() {
        if (!isRunning) return
        captureAndAnalyzeScreen()
    }

    private fun scheduleNextScan(delayMs: Long) {
        if (!isRunning) return
        handler.postDelayed({ startLoop() }, delayMs)
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            statusText.text = "Need Android 11+"
            return
        }

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(
                        screenshot.hardwareBuffer,
                        screenshot.colorSpace
                    )
                    val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    screenshot.hardwareBuffer.close()

                    if (bitmap != null) {
                        processScreenVision(bitmap)
                    } else {
                        scheduleNextScan(2500)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    handler.post { statusText.text = "Capture retry ($errorCode)" }
                    scheduleNextScan(3000)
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

                for (block in visionText.textBlocks) {
                    val blockText = block.text.trim()
                    if (blockText.contains("Auto-Join", ignoreCase = true) ||
                        blockText.contains("Auto Join", ignoreCase = true)) {
                        isAllianceWarMainList = true
                        continue
                    }

                    for (line in block.lines) {
                        val text = line.text.trim()
                        val box = line.boundingBox ?: continue

                        if (text.contains("Monster War", ignoreCase = true) ||
                            text.contains("PvP War", ignoreCase = true)) {
                            isAllianceWarMainList = true
                        }

                        // बाहर मैप या सिटी स्क्रीन की पहचान
                        if (text.equals("World Map", ignoreCase = true) ||
                            text.equals("Quests", ignoreCase = true) ||
                            text.equals("Bookmarks", ignoreCase = true) ||
                            text.equals("Mail", ignoreCase = true)) {
                            isOutsideMapOrCity = true
                        }

                        // किसी भी फ़ोन के लिए यूनिवर्सल एंकर ("Alliance", "Mail", और दाईं तरफ़ का रैली टाइमर)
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

                        if (text.equals("Join", ignoreCase = true) &&
                            box.centerY() < screenHeight * 0.88) {
                            validJoinBoxes.add(box)
                        }

                        // असली March बटन हमेशा स्क्रीन के निचले आधे हिस्से (55% से नीचे) में होता है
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

                // प्राथमिकता 1: मार्च स्क्रीन खुली है -> प्रीसेट चुनें और March दबाएं
                if (marchBox != null) {
                    stuckCount = 0
                    val targetRoman = romanPresets[selectedPreset - 1]

                    if (selectPresetBox != null) {
                        val slotWidth = screenWidth / 8.0f
                        val presetX = (slotWidth * (selectedPreset - 0.5f))
                        val presetY = selectPresetBox.top - (selectPresetBox.height() * 1.4f)

                        statusText.text = "Selecting Preset $targetRoman..."
                        tapAt(presetX, presetY)

                        handler.postDelayed({
                            tapAt(marchBox.centerX().toFloat(), marchBox.centerY().toFloat())
                            statusText.text = "Marched! [Preset $targetRoman]"
                            if (autoRotatePreset) {
                                selectedPreset = if (selectedPreset >= 6) 1 else selectedPreset + 1
                            }
                            scheduleNextScan(Random.nextLong(5500, 7500))
                        }, 1100)
                        return@addOnSuccessListener
                    } else {
                        statusText.text = "Clicking March..."
                        tapAt(marchBox.centerX().toFloat(), marchBox.centerY().toFloat())
                        scheduleNextScan(Random.nextLong(5500, 7500))
                        return@addOnSuccessListener
                    }
                }

                // प्राथमिकता 2: रैली डिटेल स्क्रीन ("Join Alliance War") पर अटकने का पक्का इलाज
                if (joinAllianceWarDetailBox != null) {
                    stuckCount = 0
                    // अगर यहाँ City PvP है या World/Alliance Boss है, तो तुरंत Back Arrow दबाकर वापस War लिस्ट में आएं
                    if (skipBossBoxes.isNotEmpty() || pvpCityBadgeBoxes.isNotEmpty()) {
                        statusText.text = "PvP/Skip Boss -> Going Back!"
                        tapBackButton(screenWidth, screenHeight)
                        scheduleNextScan(1800)
                        return@addOnSuccessListener
                    } else if (currentMode == 0 || currentMode == 1) {
                        // अगर यह सुरक्षित Boss Monster (जैसे Cerberus) है, तो यहीं से Join Alliance War दबा दें!
                        statusText.text = "Joining Monster Rally!"
                        tapAt(joinAllianceWarDetailBox.centerX().toFloat(), joinAllianceWarDetailBox.centerY().toFloat())
                        scheduleNextScan(1800)
                        return@addOnSuccessListener
                    }
                }

                // प्राथमिकता 3: मेन Alliance War लिस्ट में सुरक्षित Boss Monster रैलियाँ जॉइन करें
                if ((currentMode == 0 || currentMode == 1) && validJoinBoxes.isNotEmpty()) {
                    stuckCount = 0
                    val sortedJoins = validJoinBoxes.sortedBy { it.top }

                    for (joinBox in sortedJoins) {
                        val isCityPvp = pvpCityBadgeBoxes.any { cityBox ->
                            val verticalDistance = joinBox.centerY() - cityBox.centerY()
                            verticalDistance in 0..(screenHeight * 0.16).toInt()
                        }
                        if (isCityPvp) {
                            statusText.text = "Skipped City PvP Rally!"
                            continue
                        }

                        val isMonsterRally = monsterBadgeBoxes.any { badgeBox ->
                            val verticalDistance = joinBox.centerY() - badgeBox.centerY()
                            verticalDistance in 0..(screenHeight * 0.16).toInt()
                        }
                        if (!isMonsterRally) {
                            statusText.text = "Skipped Non-Monster Rally!"
                            continue
                        }

                        val isSkippedBoss = skipBossBoxes.any { bossBox ->
                            val verticalDistance = joinBox.centerY() - bossBox.centerY()
                            verticalDistance in 0..(screenHeight * 0.22).toInt()
                        }
                        if (isSkippedBoss) {
                            statusText.text = "Skipped World/Alliance Boss"
                            continue
                        }

                        statusText.text = "Joining Boss Monster!"
                        tapAt(joinBox.centerX().toFloat(), joinBox.centerY().toFloat())
                        scheduleNextScan(Random.nextLong(1600, 2200))
                        return@addOnSuccessListener
                    }
                }

                // प्राथमिकता 4: बाहर मैप या सिटी में होने पर किसी भी फ़ोन में खुद नाप कर Alliance War आइकन खोलना
                if ((currentMode == 0 || currentMode == 1) && isOutsideMapOrCity && !isAllianceWarMainList) {
                    stuckCount = 0
                    statusText.text = "Opening Alliance War..."

                    when {
                        // तरीका 1: रैली टाइमर (00:00:16) के ठीक ऊपर वाला गोल आइकन दबाएं
                        warIconTimerBox != null -> {
                            val iconY = warIconTimerBox.top - (warIconTimerBox.height() * 1.8f)
                            tapAt(warIconTimerBox.centerX().toFloat(), iconY)
                        }
                        // तरीका 2: "Alliance" और "Mail" शब्दों की दूरी से किसी भी स्क्रीन साइज़ में सटीक जगह निकालें
                        allianceWordBox != null && mailWordBox != null -> {
                            val buttonSpacing = (mailWordBox.centerY() - allianceWordBox.centerY()).toFloat()
                            val warIconY = allianceWordBox.centerY() - (buttonSpacing * 1.85f)
                            tapAt(allianceWordBox.centerX().toFloat(), warIconY)
                        }
                        // तरीका 3: सिर्फ़ "Alliance" शब्द से ऊँचाई नापें
                        allianceWordBox != null -> {
                            val warIconY = allianceWordBox.centerY() - (screenHeight * 0.22f)
                            tapAt(allianceWordBox.centerX().toFloat(), warIconY)
                        }
                        // तरीका 4: बैकअप
                        else -> {
                            tapAt(screenWidth * 0.91f, screenHeight * 0.54f)
                        }
                    }

                    scheduleNextScan(2200)
                    return@addOnSuccessListener
                }

                // प्राथमिकता 5: मेन Alliance War लिस्ट में ऊपर-नीचे स्क्रॉल करके सारी रैलियाँ देखना
                if ((currentMode == 0 || currentMode == 1) && isAllianceWarMainList) {
                    stuckCount = 0
                    performSmartListScroll(screenWidth, screenHeight)
                    scheduleNextScan(Random.nextLong(2200, 3000))
                    return@addOnSuccessListener
                }

                // प्राथमिकता 6: किसी अनजान स्क्रीन या पॉपअप पर अटकने पर Back दबाना
                stuckCount++
                if (stuckCount >= 2) {
                    statusText.text = "Returning to War List..."
                    stuckCount = 0
                    tapBackButton(screenWidth, screenHeight)
                    scheduleNextScan(2000)
                } else {
                    statusText.text = "Checking screen..."
                    scheduleNextScan(2000)
                }
            }
            .addOnFailureListener {
                statusText.text = "Retrying scan..."
                scheduleNextScan(2500)
            }
    }

    private fun tapBackButton(screenWidth: Int, screenHeight: Int) {
        val backX = screenWidth * 0.08f
        val backY = screenHeight * 0.055f
        tapAt(backX, backY)
    }

    private fun performSmartListScroll(screenWidth: Int, screenHeight: Int) {
        val midX = screenWidth * 0.50f
        val bottomY = screenHeight * 0.70f
        val topY = screenHeight * 0.35f

        if (scrollingDown) {
            statusText.text = "Scrolling Down (${scrollStep + 1}/2)..."
            swipeScreen(midX, bottomY, midX, topY)
            scrollStep++
            if (scrollStep >= 2) {
                scrollingDown = false
            }
        } else {
            statusText.text = "Scrolling Up (${3 - scrollStep}/2)..."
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
            .addStroke(GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        floatingView?.let { windowManager.removeView(it) }
    }
}
