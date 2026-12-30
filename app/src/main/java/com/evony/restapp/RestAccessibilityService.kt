package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var isRunning = false
    private lateinit var toggleButton: TextView
    private lateinit var presetButton: TextView
    private lateinit var counterButton: TextView
    private lateinit var controlPanel: LinearLayout

    // 0 = Auto Rotate (I..VI), 1..6 = Fixed Preset I..VI, 7 = Default (no preset tap)
    private var presetMode = 0
    private var autoPresetSlot = 1
    private var presetTappedForCurrentMarch = false

    // Daily March Counter & Rest Session Timer
    private var dailyMarchCount = 0
    private var restStartTimeMs = 0L

    private var idleCycles = 0
    private var isProcessing = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        loadDailyCounter()
        setupControlPanel()
    }

    private fun getTodayDateString(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun loadDailyCounter() {
        val prefs = getSharedPreferences("EvonyRestStats", Context.MODE_PRIVATE)
        val savedDate = prefs.getString("counter_date", "") ?: ""
        val today = getTodayDateString()
        if (savedDate == today) {
            dailyMarchCount = prefs.getInt("march_count", 0)
        } else {
            dailyMarchCount = 0
            prefs.edit()
                .putString("counter_date", today)
                .putInt("march_count", 0)
                .apply()
        }
    }

    private fun incrementDailyCounter() {
        val prefs = getSharedPreferences("EvonyRestStats", Context.MODE_PRIVATE)
        val savedDate = prefs.getString("counter_date", "") ?: ""
        val today = getTodayDateString()
        if (savedDate != today) {
            dailyMarchCount = 1
        } else {
            dailyMarchCount++
        }
        prefs.edit()
            .putString("counter_date", today)
            .putInt("march_count", dailyMarchCount)
            .apply()
        mainHandler.post { updateCounterText() }
    }

    private fun resetDailyCounter() {
        dailyMarchCount = 0
        getSharedPreferences("EvonyRestStats", Context.MODE_PRIVATE)
            .edit()
            .putString("counter_date", getTodayDateString())
            .putInt("march_count", 0)
            .apply()
        updateCounterText()
    }

    private fun formatRestDuration(): String {
        if (!isRunning || restStartTimeMs == 0L) return ""
        val elapsedSec = (System.currentTimeMillis() - restStartTimeMs) / 1000L
        val mins = elapsedSec / 60L
        val hrs = mins / 60L
        val remMins = mins % 60L
        return if (hrs > 0) " (${hrs}h ${remMins}m)" else " (${mins}m)"
    }

    private fun updateCounterText() {
        if (!::counterButton.isInitialized) return
        // Check if day changed while service was running
        val prefs = getSharedPreferences("EvonyRestStats", Context.MODE_PRIVATE)
        val savedDate = prefs.getString("counter_date", "") ?: ""
        val today = getTodayDateString()
        if (savedDate.isNotEmpty() && savedDate != today) {
            dailyMarchCount = 0
            prefs.edit()
                .putString("counter_date", today)
                .putInt("march_count", 0)
                .apply()
        }
        counterButton.text = "M: $dailyMarchCount${formatRestDuration()}"
    }

    private fun setupControlPanel() {
        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 10, 12, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC1A1A1A"))
                cornerRadius = 30f
                setStroke(2, Color.parseColor("#444444"))
            }
        }

        toggleButton = TextView(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(18, 10, 18, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D32F2F"))
                cornerRadius = 20f
            }
            setOnClickListener {
                toggleRunningState()
            }
        }

        presetButton = TextView(this).apply {
            text = "P: AUTO (1)"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1976D2"))
                cornerRadius = 20f
            }
            setOnClickListener {
                presetMode = (presetMode + 1) % 8
                updatePresetButtonText()
            }
        }

        counterButton = TextView(this).apply {
            text = "M: $dailyMarchCount"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 13f
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2E2E2E"))
                cornerRadius = 20f
            }
            setOnClickListener {
                resetDailyCounter()
            }
        }

        val spacer1 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(10, 1)
        }
        val spacer2 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(10, 1)
        }

        controlPanel.addView(toggleButton)
        controlPanel.addView(spacer1)
        controlPanel.addView(presetButton)
        controlPanel.addView(spacer2)
        controlPanel.addView(counterButton)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 30
            y = 140
        }

        makeDraggable(controlPanel, panelParams)
        windowManager.addView(controlPanel, panelParams)
    }

    private fun updatePresetButtonText() {
        if (!::presetButton.isInitialized) return
        presetButton.text = when (presetMode) {
            0 -> "P: AUTO ($autoPresetSlot)"
            in 1..6 -> "P: $presetMode"
            else -> "P: DEF"
        }
    }

    private fun getActivePresetNumber(): Int {
        return when (presetMode) {
            0 -> autoPresetSlot
            in 1..6 -> presetMode
            else -> 0
        }
    }

    private fun getRomanNumeral(slot: Int): String {
        return when (slot) {
            1 -> "i"
            2 -> "ii"
            3 -> "iii"
            4 -> "iv"
            5 -> "v"
            6 -> "vi"
            else -> ""
        }
    }

    private fun makeDraggable(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isMoving = false

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isMoving = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) isMoving = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isMoving) v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleRunningState() {
        isRunning = !isRunning
        if (isRunning) {
            toggleButton.text = "REST: ON"
            (toggleButton.background as GradientDrawable).setColor(Color.parseColor("#388E3C"))
            restStartTimeMs = System.currentTimeMillis()
            idleCycles = 0
            presetTappedForCurrentMarch = false
            updateCounterText()
            scheduleNextScan(Random.nextLong(900L, 1500L))
        } else {
            toggleButton.text = "REST: OFF"
            (toggleButton.background as GradientDrawable).setColor(Color.parseColor("#D32F2F"))
            isProcessing = false
            presetTappedForCurrentMarch = false
            updateCounterText()
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun scheduleNextScan(delayMs: Long) {
        if (!isRunning) return
        mainHandler.postDelayed({
            if (isRunning && !isProcessing) {
                updateCounterText()
                scanScreenAndAct()
            }
        }, delayMs)
    }

    private fun scanScreenAndAct() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        isProcessing = true

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bitmap = Bitmap.wrapHardwareBuffer(
                        screenshot.hardwareBuffer,
                        screenshot.colorSpace
                    )?.copy(Bitmap.Config.ARGB_8888, false)
                    screenshot.hardwareBuffer.close()

                    if (bitmap == null) {
                        isProcessing = false
                        scheduleNextScan(2500L)
                        return
                    }

                    val image = InputImage.fromBitmap(bitmap, 0)
                    textRecognizer.process(image)
                        .addOnSuccessListener { visionText ->
                            if (!isRunning) {
                                bitmap.recycle()
                                isProcessing = false
                                return@addOnSuccessListener
                            }

                            var targetBox: Rect? = null
                            var foundAction = ""

                            val activePreset = getActivePresetNumber()
                            val activeRoman = getRomanNumeral(activePreset)
                            var presetBox: Rect? = null
                            var selectPresetLabelBox: Rect? = null

                            for (block in visionText.textBlocks) {
                                val blockTxt = block.text.trim().lowercase()
                                val isAutoBlock = blockTxt.contains("auto")

                                for (line in block.lines) {
                                    val txt = line.text.trim().lowercase()
                                    val box = line.boundingBox ?: continue

                                    // Anchor text "Select a Preset" directly below the 8 circular preset slots
                                    if (txt.contains("select a preset") || txt.contains("select preset")) {
                                        selectPresetLabelBox = box
                                    }

                                    // Direct OCR match for Roman numeral (I, II, III, IV, V, VI) in top preset bar
                                    if (activePreset in 1..6 &&
                                        txt == activeRoman &&
                                        box.top < bitmap.height * 0.25f
                                    ) {
                                        presetBox = box
                                    }

                                    if (txt == "march" || txt.contains("march")) {
                                        targetBox = box
                                        foundAction = "march"
                                    } else if (foundAction != "march" && !isAutoBlock && !txt.contains("auto") && (txt == "join" || txt.contains("join"))) {
                                        targetBox = box
                                        foundAction = "join"
                                    } else if (foundAction.isEmpty() && (txt.contains("alliance war") || txt.contains("confirm") || txt.contains("reconnect"))) {
                                        targetBox = box
                                        foundAction = "other"
                                    }
                                }
                            }

                            if (targetBox != null) {
                                idleCycles = 0

                                // Tap Preset (I..VI) before tapping March
                                if (foundAction == "march" && activePreset in 1..6 && !presetTappedForCurrentMarch) {
                                    presetTappedForCurrentMarch = true
                                    val tapX: Float
                                    val tapY: Float

                                    if (presetBox != null) {
                                        tapX = presetBox.exactCenterX() + Random.nextInt(-5, 6)
                                        tapY = presetBox.exactCenterY() + Random.nextInt(-5, 6)
                                    } else {
                                        // Dynamic universal calculation anchored to "Select a Preset" label
                                        val firstSlotX = bitmap.width * 0.088f
                                        val slotSpacing = bitmap.width * 0.118f
                                        tapX = firstSlotX + (activePreset - 1) * slotSpacing + Random.nextInt(-6, 7)

                                        tapY = if (selectPresetLabelBox != null) {
                                            (selectPresetLabelBox.top - bitmap.height * 0.032f) + Random.nextInt(-5, 6)
                                        } else {
                                            bitmap.height * 0.125f + Random.nextInt(-5, 6)
                                        }
                                    }

                                    performHumanClick(tapX, tapY)
                                    bitmap.recycle()
                                    isProcessing = false
                                    scheduleNextScan(Random.nextLong(850L, 1350L))
                                    return@addOnSuccessListener
                                }

                                if (foundAction == "march") {
                                    presetTappedForCurrentMarch = false
                                    incrementDailyCounter()
                                    // Rotate to next preset (1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 1) in Auto mode
                                    if (presetMode == 0) {
                                        autoPresetSlot = if (autoPresetSlot >= 6) 1 else autoPresetSlot + 1
                                        mainHandler.post { updatePresetButtonText() }
                                    }
                                } else if (foundAction == "join") {
                                    presetTappedForCurrentMarch = false
                                }

                                val driftX = Random.nextInt(-12, 13).toFloat()
                                val driftY = Random.nextInt(-10, 11).toFloat()
                                val tapX = targetBox.exactCenterX() + driftX
                                val tapY = targetBox.exactCenterY() + driftY

                                performHumanClick(tapX, tapY)
                                bitmap.recycle()
                                isProcessing = false

                                val nextDelay = when (foundAction) {
                                    "march" -> Random.nextLong(8000L, 12000L)
                                    "join" -> Random.nextLong(1400L, 2300L)
                                    else -> Random.nextLong(2200L, 3500L)
                                }
                                scheduleNextScan(nextDelay)
                            } else {
                                presetTappedForCurrentMarch = false
                                idleCycles++
                                val apiKey = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
                                    .getString("gemini_api_key", "") ?: ""

                                if (apiKey.isNotEmpty() && idleCycles % 5 == 0) {
                                    bgExecutor.execute {
                                        val coords = askGeminiForAction(apiKey, bitmap)
                                        bitmap.recycle()
                                        mainHandler.post {
                                            if (isRunning && coords != null) {
                                                performHumanClick(coords.first, coords.second)
                                            }
                                            isProcessing = false
                                            scheduleNextScan(Random.nextLong(2800L, 4200L))
                                        }
                                    }
                                } else {
                                    val rallyIconX = bitmap.width * 0.93f + Random.nextInt(-10, 11)
                                    val rallyIconY = bitmap.height * 0.42f + Random.nextInt(-18, 19)
                                    bitmap.recycle()

                                    if (idleCycles % 7 == 0) {
                                        performHumanClick(rallyIconX, rallyIconY)
                                    }
                                    isProcessing = false
                                    scheduleNextScan(Random.nextLong(2500L, 4200L))
                                }
                            }
                        }
                        .addOnFailureListener {
                            bitmap.recycle()
                            isProcessing = false
                            scheduleNextScan(2500L)
                        }
                }

                override fun onFailure(errorCode: Int) {
                    isProcessing = false
                    scheduleNextScan(2500L)
                }
            }
        )
    }

    private fun performHumanClick(x: Float, y: Float) {
        if (x < 0f || y < 0f) return
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + Random.nextInt(-3, 4), y + Random.nextInt(-3, 4))
        }
        val duration = Random.nextLong(90L, 170L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun askGeminiForAction(apiKey: String, bitmap: Bitmap): Pair<Float, Float>? {
        return try {
            val scaledWidth = 540
            val ratio = scaledWidth.toFloat() / bitmap.width
            val scaledHeight = (bitmap.height * ratio).toInt()
            val scaledBitmap = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)

            val outputStream = ByteArrayOutputStream()
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 60, outputStream)
            scaledBitmap.recycle()
            val base64Image = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)

            val prompt = """
                You are playing Evony: The King's Return. Look at this screenshot (${scaledWidth}x${scaledHeight}).
                Find the Rally icon, individual rally 'Join' button, March button, or close/confirm button if a popup is blocking.
                CRITICAL RULE: STRICTLY IGNORE and DO NOT tap any 'Auto Join' or 'Auto-Join' button or toggle.
                Respond ONLY in JSON: {"action":"tap","x":250,"y":600} or {"action":"none"}.
            """.trimIndent()

            val jsonBody = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", prompt))
                            put(JSONObject().put("inline_data", JSONObject().apply {
                                put("mime_type", "image/jpeg")
                                put("data", base64Image)
                            }))
                        })
                    })
                })
            }

            val host = "googleapis.com"
            val path = "/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val url = URL("https://$host$path")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 8000
                readTimeout = 8000
            }

            conn.outputStream.use { it.write(jsonBody.toString().toByteArray()) }

            if (conn.responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().readText()
                val textReply = JSONObject(responseText)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")

                val cleanJson = textReply.substringAfter("{").substringBeforeLast("}")
                val resultObj = JSONObject("{$cleanJson}")
                if (resultObj.optString("action") == "tap") {
                    val rawX = resultObj.getDouble("x").toFloat() / ratio
                    val rawY = resultObj.getDouble("y").toFloat() / ratio
                    return Pair(rawX, rawY)
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        try {
            if (::controlPanel.isInitialized) windowManager.removeView(controlPanel)
        } catch (_: Exception) {
        }
    }
}

