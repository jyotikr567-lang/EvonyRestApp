package com.example.evonyrestapp // <-- इसे अपने ऐप के असली package name से मिला लें

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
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
    private var selectedPreset = "AUTO" // "I", "II", "III", "IV", "V", "VI", or "AUTO"
    private var autoPresetIndex = 0
    private val presetList = listOf("I", "II", "III", "IV", "V", "VI")

    private var isProcessing = false
    private var lastMarchTime = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var screenWidth = 1080
    private var screenHeight = 2400

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        updateScreenMetrics()
        createFloatingPanel()
        startMainLoop()
    }

    private fun updateScreenMetrics() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
    }

    private fun createFloatingPanel() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#DD1B261B"))
            setPadding(24, 16, 24, 16)
        }

        toggleButton = TextView(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setPadding(20, 10, 20, 10)
            setOnClickListener {
                isRestOn = !isRestOn
                updatePanelUI()
            }
        }

        marchesText = TextView(this).apply {
            text = "Marches: 0"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 4)
        }

        statusText = TextView(this).apply {
            text = "Idle..."
            setTextColor(Color.LTGRAY)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 8)
        }

        // March Presets Row (I to VI + A for Auto)
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val options = listOf("A", "I", "II", "III", "IV", "V", "VI")
        for (opt in options) {
            val btn = TextView(this).apply {
                text = opt
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(12, 6, 12, 6)
                setBackgroundColor(if (opt == "A") Color.parseColor("#2E7D32") else Color.parseColor("#37474F"))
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

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        // Dragging support for floating panel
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
            btn.setBackgroundColor(if (isSelected) Color.parseColor("#2E7D32") else Color.parseColor("#37474F"))
        }
    }

    private fun updatePanelUI() {
        handler.post {
            if (isRestOn) {
                toggleButton.text = "REST: ON"
                toggleButton.setBackgroundColor(Color.parseColor("#2E7D32"))
                statusText.text = "Thinking..."
            } else {
                toggleButton.text = "REST: OFF"
                toggleButton.setBackgroundColor(Color.parseColor("#B71C1C"))
                statusText.text = "Paused"
            }
            marchesText.text = "Marches: $marchCount"
        }
    }

    private fun updateStatus(msg: String) {
        handler.post { statusText.text = msg }
    }

    private fun startMainLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isRestOn && !isProcessing) {
                    val now = System.currentTimeMillis()
                    // March भेजने के बाद 8 से 12 सेकंड का इंसानी कूलडाउन
                    if (now - lastMarchTime < Random.nextLong(8000, 12000)) {
                        updateStatus("Cooldown...")
                    } else {
                        captureAndAnalyzeScreen()
                    }
                }
                // हर 2.5 से 4.0 सेकंड में अगला स्कैन
                handler.postDelayed(this, Random.nextLong(2500, 4000))
            }
        }, 2000)
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            updateStatus("Android 11+ required")
            return
        }

        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            updateStatus("Set API Key in App!")
            isRestOn = false
            updatePanelUI()
            return
        }

        isProcessing = true
        updateStatus("Observing AI...")

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            ?.copy(Bitmap.Config.ARGB_8888, false)
                        hardwareBuffer.close()

                        if (bitmap != null) {
                            processWithGeminiAI(bitmap, apiKey)
                        } else {
                            isProcessing = false
                        }
                    } catch (e: Exception) {
                        Log.e("EvonyAI", "Screenshot error: ${e.message}")
                        isProcessing = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    Log.e("EvonyAI", "Capture failed: $errorCode")
                    isProcessing = false
                }
            }
        )
    }

    private fun getApiKey(): String {
        // आपके MainActivity में जिस SharedPreferences नाम से API key सेव है, उसे यहाँ चेक करें
        val prefs1 = getSharedPreferences("EvonyRestPrefs", Context.MODE_PRIVATE)
        val key1 = prefs1.getString("gemini_api_key", "") ?: ""
        if (key1.isNotBlank()) return key1

        val prefs2 = getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        return prefs2.getString("api_key", "") ?: ""
    }

    private fun getTargetPreset(): String {
        return if (selectedPreset == "AUTO") {
            val p = presetList[autoPresetIndex % presetList.size]
            p
        } else {
            selectedPreset
        }
    }

    private fun processWithGeminiAI(bitmap: Bitmap, apiKey: String) {
        try {
            // इमेज को थोड़ा छोटा करें ताकि तेज़ और सटीक प्रोसेसिंग हो
            val scaledBitmap = Bitmap.createScaledBitmap(bitmap, 540, 1200, true)
            val outputStream = ByteArrayOutputStream()
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 75, outputStream)
            val base64Image = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)

            val targetPreset = getTargetPreset()

            val prompt = """
You are an intelligent visual decision-making AI for the game "Evony: The King's Return".
Follow this strict 4-step algorithm: OBSERVE -> EVALUATE -> REASON -> ACT.

CURRENT TARGET MARCH PRESET: "$targetPreset" (Roman numerals I, II, III, IV, V, or VI).

STRICT RULES:
1. POP-UPS & WRONG SCREENS (Highest Priority):
   - If ANY ad, pack offer, warning, daily reward, or error pop-up is blocking the screen, locate its Close Cross ('X') or Back Arrow ('<') and return action "CLICK".
   - If you are inside the Rally Details screen where the bottom button says "Join Alliance War" (and NOT the main rally list), DO NOT click "Join Alliance War". Instead, click the top-left Back Arrow ('<') to return to the Alliance War list.

2. STAMINA REFILL POP-UP:
   - If a Stamina refill pop-up appears:
     * Look ONLY for a green "Use" button next to a Stamina item in the bag (e.g., 25, 50, or 100 Stamina). If found, click that "Use" button.
     * STRICTLY FORBIDDEN: NEVER click any button with Gems, Buy, Purchase, or a price number.
     * If NO "Use" button is available (only Gem purchase buttons are visible), return action "STOP_NO_STAMINA" so the bot stops safely without spending Gems.

3. ALLIANCE WAR RALLY LIST:
   - Look ONLY for a "Join" button next to an active rally.
   - STRICTLY IGNORE "Auto-Join" and "Join Alliance War" buttons. Never click them.
   - If a valid "Join" button is visible, click its center.

4. MARCH SETUP SCREEN (Troop / General Selection):
   - If you see March Preset tabs (Roman numerals I, II, III, IV, V, VI) and a "March" button at the bottom:
     * First, if preset "$targetPreset" is not yet highlighted/selected, click on preset "$targetPreset".
     * Once preset "$targetPreset" is selected (or if presets aren't needed), click the "March" button and set action to "CLICK_MARCH".

5. NORMALIZATION:
   - Return X and Y coordinates normalized from 0 to 1000 (where 0,0 is top-left and 1000,1000 is bottom-right).

Respond ONLY with valid JSON in this exact format:
{
  "observe": "brief description of current screen",
  "reason": "step-by-step logic for what to do and what to avoid",
  "action": "CLICK" | "CLICK_MARCH" | "WAIT" | "STOP_NO_STAMINA",
  "x": 500,
  "y": 500
}
""".trimIndent()

            val requestJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", prompt))
                        put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "image/jpeg")
                            put("data", base64Image)
                        }))
                    })
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    put("response_mime_type", "application/json")
                })
            }

            val url = URL("https://googleapis.com")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 15000
            }

            OutputStreamWriter(conn.outputStream).use { it.write(requestJson.toString()) }

            val responseCode = conn.responseCode
            if (responseCode == 200) {
                val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                val jsonResponse = JSONObject(responseText)
                val aiText = jsonResponse.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")

                executeAIDecision(aiText)
            } else {
                Log.e("EvonyAI", "API Error: $responseCode")
                updateStatus("AI Busy ($responseCode)")
                isProcessing = false
            }
        } catch (e: Exception) {
            Log.e("EvonyAI", "Process error: ${e.message}")
            updateStatus("Net/AI Error")
            isProcessing = false
        }
    }

    private fun executeAIDecision(aiJsonText: String) {
        try {
            val cleanJson = aiJsonText.replace("```json", "").replace("```", "").trim()
            val decision = JSONObject(cleanJson)

            val reason = decision.optString("reason", "")
            val action = decision.optString("action", "WAIT")
            val normX = decision.optInt("x", -1)
            val normY = decision.optInt("y", -1)

            Log.d("EvonyAI", "Reason: $reason | Action: $action ($normX, $normY)")

            when (action) {
                "STOP_NO_STAMINA" -> {
                    isRestOn = false
                    updatePanelUI()
                    updateStatus("No Bag Stamina!")
                    isProcessing = false
                }
                "CLICK", "CLICK_MARCH" -> {
                    if (normX in 1..999 && normY in 1..999) {
                        val realX = (normX / 1000f) * screenWidth
                        val realY = (normY / 1000f) * screenHeight

                        // इंसानी रिएक्शन टाइम (300ms से 700ms रुक कर क्लिक)
                        handler.postDelayed({
                            performHumanClick(realX, realY)

                            if (action == "CLICK_MARCH") {
                                marchCount++
                                lastMarchTime = System.currentTimeMillis()
                                if (selectedPreset == "AUTO") {
                                    autoPresetIndex++
                                }
                                updatePanelUI()
                                updateStatus("March Sent!")
                            } else {
                                updateStatus("Clicked...")
                            }
                            isProcessing = false
                        }, Random.nextLong(300, 700))
                    } else {
                        isProcessing = false
                    }
                }
                else -> {
                    updateStatus("Scanning...")
                    isProcessing = false
                }
            }
        } catch (e: Exception) {
            Log.e("EvonyAI", "Parse error: ${e.message}")
            isProcessing = false
        }
    }

    private fun performHumanClick(x: Float, y: Float) {
        // सटीक लेकिन हल्का इंसानी वेरिएशन (±4 पिक्सल)
        val jitterX = (x + Random.nextInt(-4, 5)).coerceIn(1f, screenWidth - 1f)
        val jitterY = (y + Random.nextInt(-4, 5)).coerceIn(1f, screenHeight - 1f)

        val path = Path().apply {
            moveTo(jitterX, jitterY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, Random.nextLong(45, 95))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // सारा विज़न कंट्रोल AI लूप से चल रहा है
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
