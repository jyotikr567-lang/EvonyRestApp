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

                for (block in visionText.textBlocks) {
                    val blockText = block.text.trim()
                    if (blockText.contains("Auto", ignoreCase = true)) continue

                    for (line in block.lines) {
                        val text = line.text.trim()
                        val box = line.boundingBox ?: continue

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

                        if (text.equals("March", ignoreCase = true)) {
                            marchBox = box
                        }

                        if (text.contains("Select a Preset", ignoreCase = true) ||
                            text.contains("Select a", ignoreCase = true)) {
                            selectPresetBox = box
                        }
                    }
                }

                if (marchBox != null) {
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

                if ((currentMode == 0 || currentMode == 1) && validJoinBoxes.isNotEmpty()) {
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

                statusText.text = "Watching rallies..."
                scheduleNextScan(Random.nextLong(2200, 3200))
            }
            .addOnFailureListener {
                statusText.text = "Retrying scan..."
                scheduleNextScan(2500)
            }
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
