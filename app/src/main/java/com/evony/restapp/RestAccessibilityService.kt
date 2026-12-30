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
import android.provider.Settings
import android.util.Base64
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
    private var selectedPreset = "AUTO"
    private var autoPresetIndex = 0
    private val presetList = listOf("I", "II", "III", "IV", "V", "VI")

    private var isProcessingAI = false
    private var lastMarchTime = 0L
    private var lastAICallTime = 0L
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
            text = "Idle..."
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
                statusText.text = "Hybrid Active..."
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

    private fun startMainLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isRestOn && !isProcessingAI) {
                    val now = System.currentTimeMillis()
                    if (now - lastMarchTime < Random.nextLong(6000, 9000)) {
                        updateStatus("Cooldown...")
                    } else {
                        // Step 1: Fast Local Check (Sirf March screen aur Wrong screen ke liye, Join AI karega taaki monster filter chale)
                        val handledLocally = tryLocalFastPostJoin()

                        // Step 2: AI Vision for Monster Filtering + Join + Pop-ups + Stamina
                        if (!handledLocally && (now - lastAICallTime >= 8500L)) {
                            lastAICallTime = now
                            captureAndAnalyzeScreen()
                        }
                    }
                }
                handler.postDelayed(this, Random.nextLong(1500, 2200))
            }
        }, 1500)
    }

    // Fast Local Action: March button dabane aur wrong screen se baahar aane ke liye
    private fun tryLocalFastPostJoin(): Boolean {
        val root = rootInActiveWindow ?: return false
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes)

        // 1. Wrong Screen Check ("Join Alliance War")
        for (node in allNodes) {
            val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
            if (txt.contains("join alliance war")) {
                updateStatus("Back from detail...")
                performGlobalAction(GLOBAL_ACTION_BACK)
                return true
            }
        }

        // 2. March Screen Check ("March" button)
        for (node in allNodes) {
            val txt = node.text?.toString()?.trim()?.lowercase() ?: ""
            if (txt == "march") {
                val targetPreset = getTargetPreset()
                for (pNode in allNodes) {
                    if (pNode.text?.toString()?.trim() == targetPreset) {
                        val rect = Rect()
                        pNode.getBoundsInScreen(rect)
                        if (!rect.isEmpty) {
                            performHumanClick(rect.centerX().toFloat(), rect.centerY().toFloat())
                            Thread.sleep(350)
                            break
                        }
                    }
                }
                val mRect = Rect()
                node.getBoundsInScreen(mRect)
                if (!mRect.isEmpty) {
                    performHumanClick(mRect.centerX().toFloat(), mRect.centerY().toFloat())
                    marchCount++
                    lastMarchTime = System.currentTimeMillis()
                    if (selectedPreset == "AUTO") autoPresetIndex++
                    updatePanelUI()
                    updateStatus("March Sent!")
                    return true
                }
            }
        }

        return false
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        list.add(node)
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), list)
        }
    }

    // MainActivity.kt mein save ki gayi saari Monster Block settings ko dynamically padhta hai
    private fun getBlockedMonstersInstruction(): String {
        val prefs = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
        val allEntries = prefs.all
        val blockedItems = mutableListOf<String>()

        for ((key, value) in allEntries) {
            if (key == "gemini_api_key") continue
            when (value) {
                is Boolean -> {
                    if (value) {
                        val cleanName = key
                            .replace("ignore_", "", ignoreCase = true)
                            .replace("block_", "", ignoreCase = true)
                            .replace("_", " ")
                            .trim()
                        if (cleanName.isNotEmpty()) {
                            blockedItems.add(cleanName)
                        }
                    }
                }
                is String -> {
                    if (value.isNotBlank()) {
                        blockedItems.add(value.trim())
                    }
                }
            }
        }

        return if (blockedItems.isEmpty()) {
            "World Boss (Baphomet, Behemoth, Typhon, Bird of Hurricane, Lord of Lava)"
        } else {
            blockedItems.joinToString(", ")
        }
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return

        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            updateStatus("Set API Key in App!")
            isRestOn = false
            updatePanelUI()
            return
        }

        isProcessingAI = true
        updateStatus("AI Checking...")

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
                            isProcessingAI = false
                        }
                    } catch (e: Exception) {
                        Log.e("EvonyAI", "Screenshot error: ${e.message}")
                        isProcessingAI = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    isProcessingAI = false
                }
            }
        )
    }

    private fun getApiKey(): String {
        val prefs = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
        return prefs.getString("gemini_api_key", "") ?: ""
    }

    private fun getTargetPreset(): String {
        return if (selectedPreset == "AUTO") {
            presetList[autoPresetIndex % presetList.size]
        } else {
            selectedPreset
        }
    }

    private fun getApiHost(): String {
        return listOf("generativelanguage", "googleapis", "com").joinToString(".")
    }

    private fun callGeminiModel(modelName: String, apiKey: String, requestBody: String): Pair<Int, String> {
        val host = getApiHost()
        val urlString = "https://$host/v1beta/models/$modelName:generateContent?key=${apiKey.trim()}"
        val url = URL(urlString)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
            connectTimeout = 10000
            readTimeout = 15000
        }
        OutputStreamWriter(conn.outputStream).use { it.write(requestBody) }
        val code = conn.responseCode
        val body = if (code == 200) {
            conn.inputStream.bufferedReader().use { it.readText() }
        } else {
            conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
        }
        return Pair(code, body)
    }

    private fun processWithGeminiAI(bitmap: Bitmap, apiKey: String) {
        try {
            val scaledBitmap = Bitmap.createScaledBitmap(bitmap, 540, 1200, true)
            val outputStream = ByteArrayOutputStream()
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 70, outputStream)
            val base64Image = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)

            val targetPreset = getTargetPreset()
            val blockedMonsters = getBlockedMonstersInstruction()

            val prompt = """
You are an intelligent visual decision-making AI for "Evony: The King's Return".
Follow: OBSERVE -> EVALUATE -> REASON -> ACT.

TARGET MARCH PRESET: "$targetPreset"
STRICTLY BLOCKED / IGNORED MONSTERS: [$blockedMonsters]

RULES:
1. POP-UPS & WRONG SCREENS (Highest Priority):
   - If ANY ad, Flash Sale, offer, warning, or error pop-up is blocking the screen, click its Close Cross ('X') or top-left Back Arrow ('<').
   - If inside Rally Details where bottom button says "Join Alliance War", DO NOT click it; click top-left Back Arrow ('<').

2. STAMINA POP-UP:
   - If Stamina refill pop-up appears, click ONLY a green "Use" button next to a bag item (25/50/100 Stamina).
   - NEVER click Gems, Buy, Purchase, or any price number.
   - If no "Use" button exists (only Gem options), return action "STOP_NO_STAMINA".

3. ALLIANCE WAR RALLY LIST (Monster Filter):
   - Inspect each visible rally's monster name and level.
   - If a rally's monster matches ANY item in BLOCKED MONSTERS [$blockedMonsters], DO NOT click its Join button. Skip it completely.
   - STRICTLY IGNORE "Auto-Join" and "Join Alliance War" buttons.
   - Only for an ALLOWED rally, click its "Join" button center. If all visible rallies are blocked or none exist, return "WAIT".

4. MARCH SETUP SCREEN:
   - Click preset "$targetPreset" if not selected, then click "March" button and set action to "CLICK_MARCH".

5. Return normalized X, Y (0 to 1000).

Return ONLY JSON:
{"observe":"...","reason":"...","action":"CLICK"|"CLICK_MARCH"|"WAIT"|"STOP_NO_STAMINA","x":500,"y":500}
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
                })
            }.toString()

            var result = callGeminiModel("gemini-2.5-flash-lite", apiKey, requestJson)
            if (result.first != 200) {
                result = callGeminiModel("gemini-2.5-flash", apiKey, requestJson)
            }

            if (result.first == 200) {
                val jsonResponse = JSONObject(result.second)
                val aiText = jsonResponse.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")

                executeAIDecision(aiText)
            } else {
                Log.e("EvonyAI", "API Error (${result.first}): ${result.second}")
                if (result.first == 429) {
                    updateStatus("Quota Wait (15s)...")
                    lastAICallTime = System.currentTimeMillis() + 10000L
                } else {
                    updateStatus("AI Err (${result.first})")
                }
                isProcessingAI = false
            }
        } catch (e: Exception) {
            Log.e("EvonyAI", "Process error: ${e.message}")
            updateStatus("Net/AI Error")
            isProcessingAI = false
        }
    }

    private fun executeAIDecision(aiJsonText: String) {
        try {
            val startIdx = aiJsonText.indexOf('{')
            val endIdx = aiJsonText.lastIndexOf('}')
            if (startIdx == -1 || endIdx == -1) {
                isProcessingAI = false
                return
            }
            val cleanJson = aiJsonText.substring(startIdx, endIdx + 1)
            val decision = JSONObject(cleanJson)

            val action = decision.optString("action", "WAIT")
            val normX = decision.optInt("x", -1)
            val normY = decision.optInt("y", -1)

            when (action) {
                "STOP_NO_STAMINA" -> {
                    isRestOn = false
                    updatePanelUI()
                    updateStatus("No Bag Stamina!")
                    isProcessingAI = false
                }
                "CLICK", "CLICK_MARCH" -> {
                    if (normX in 1..999 && normY in 1..999) {
                        val realX = (normX / 1000f) * screenWidth
                        val realY = (normY / 1000f) * screenHeight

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
                            isProcessingAI = false
                        }, Random.nextLong(250, 550))
                    } else {
                        isProcessingAI = false
                    }
                }
                else -> {
                    updateStatus("Filtered / Wait")
                    isProcessingAI = false
                }
            }
        } catch (e: Exception) {
            Log.e("EvonyAI", "Parse error: ${e.message}")
            isProcessingAI = false
        }
    }

    private fun performHumanClick(x: Float, y: Float) {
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
        // Controlled by hybrid main loop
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
