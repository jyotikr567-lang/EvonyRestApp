package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null

    private var isRunning = false
    private var currentAutoPreset = 1 // 1 -> 2 -> 3 -> 4 -> 5 -> 6
    private var dailyMarchCount = 0

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var counterTextView: TextView? = null
    private var statusTextView: TextView? = null
    private var toggleButton: Button? = null
    private var isBusy = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        setupFloatingPanel()
        startMainLoop()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        floatingView?.let { windowManager?.removeView(it) }
    }

    // =========================================================================
    // 1. MEDICINE CAPSULE FLOATING PANEL
    // =========================================================================
    private fun createCapsuleDrawable(fillColorHex: String, borderColorHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.parseColor(fillColorHex))
            if (borderColorHex != null) {
                setStroke(3, Color.parseColor(borderColorHex))
            }
        }
    }

    private fun setupFloatingPanel() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = createCapsuleDrawable("#E6141414", "#80FFFFFF")
            setPadding(28, 18, 28, 18)
        }

        toggleButton = Button(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            background = createCapsuleDrawable("#C62828")
            textSize = 13f
            setPadding(36, 10, 36, 10)
            minHeight = 0
            minimumHeight = 0
            setOnClickListener {
                isRunning = !isRunning
                if (isRunning) {
                    text = "REST: ON"
                    background = createCapsuleDrawable("#2E7D32")
                    updateStatus("Scanning...")
                } else {
                    text = "REST: OFF"
                    background = createCapsuleDrawable("#C62828")
                    updateStatus("Stopped")
                }
            }
        }

        counterTextView = TextView(this).apply {
            text = "Marches: 0"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 0)
        }

        statusTextView = TextView(this).apply {
            text = "Ready"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 0)
        }

        layout.addView(toggleButton)
        layout.addView(counterTextView)
        layout.addView(statusTextView)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 320
            y = 140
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
                    windowManager?.updateViewLayout(layout, params)
                    true
                }
                else -> false
            }
        }

        floatingView = layout
        windowManager?.addView(floatingView, params)
    }

    private fun updateStatus(msg: String) {
        handler.post { statusTextView?.text = msg }
    }

    // =========================================================================
    // 2. SCREEN CAPTURE + GEMINI AI VISION LOOP
    // =========================================================================
    private fun startMainLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isRunning && !isBusy) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        captureAndAnalyzeScreen()
                    } else {
                        updateStatus("Need Android 11+")
                    }
                }
                handler.postDelayed(this, Random.nextLong(2800, 4200))
            }
        }, 2500)
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        isBusy = true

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
                        val apiKey = getSavedApiKey()
                        if (apiKey.isNotEmpty()) {
                            analyzeWithGemini(bitmap, apiKey)
                        } else {
                            updateStatus("Save Key in App")
                            isBusy = false
                        }
                    } else {
                        updateStatus("Screen Err")
                        isBusy = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    updateStatus("Cap Err: $errorCode")
                    isBusy = false
                }
            }
        )
    }

    private fun getSavedApiKey(): String {
        val prefs = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
        return prefs.getString("gemini_api_key", "")?.trim() ?: ""
    }

    private fun callGeminiModel(modelName: String, apiKey: String, bodyJson: String): Pair<Int, String> {
        val subDomain = "generativelanguage"
        val mainDomain = "googleapis.com"
        val fullUrl = "https://$subDomain.$mainDomain/v1beta/models/$modelName:generateContent?key=$apiKey"

        val url = URL(fullUrl)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.doOutput = true

        conn.outputStream.use { it.write(bodyJson.toByteArray()) }
        val code = conn.responseCode
        val text = if (code == 200) conn.inputStream.bufferedReader().readText() else ""
        return Pair(code, text)
    }

    private fun analyzeWithGemini(bitmap: Bitmap, apiKey: String) {
        try {
            updateStatus("Scanning AI...")
            val scaled = Bitmap.createScaledBitmap(bitmap, 540, 1170, true)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, baos)
            val base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

            val prompt = """
                Analyze this Evony game screenshot and reply with ONLY ONE word from:
                MARCH_SCREEN, JOIN_ROW_1, JOIN_ROW_2, JOIN_ROW_3, WAIT

                Rules:
                1. If "Select a Preset" and "March" button are visible at bottom, reply: MARCH_SCREEN
                2. If on "Alliance War" list, check Row 1 (top), Row 2 (middle), Row 3 (bottom) for a green "Join" button (NEVER click "Auto-Join" or "Battle Logs").
                3. ONLY join allowed monsters:
                   - SKIP ALL World Bosses (Behemoth King, Bird of Hurricane, Thunder Scorpion, Lord of Lava, Fire Lord, Scorpion King, Elephant King)
                   - SKIP ALL Alliance Bosses (Three, Airavata, Chimera, Silver/Bronze/Golden Lionheart Knight)
                   - SKIP Outlander Elites, Fenrir, and Low Bosses B1-B13 (Zombie, Redcap, Centaur, Skeleton Dragon, Werewolf, Manticore, Yasha, Peryton, Minotaur, Griffin, Ifrit, Kamaitachi, Fafnir)
                   - JOIN High Bosses B14-B23 (Behemoth, Phoenix, Jormungandr, Typhon, Ammit, Stymphalian Bird, Kraken, Azazel, Leviathan, Garmr)
                   - Cerberus: JOIN Senior, Epic, Legendary, Lv3, Lv4, Lv5 (SKIP Junior, Medium, Lv1, Lv2)
                   - Ymir: JOIN Lv4-Lv7 (SKIP Lv1-Lv3)
                   - Hydra: JOIN Lv4-Lv6 (SKIP Lv1-Lv3)
                   - Pan: JOIN Lv4-Lv7 (SKIP Lv1-Lv3)
                   - Knight Bayard: JOIN Lv4-Lv5 (SKIP Lv1-Lv3)
                   - Sphinx: JOIN Lv5-Lv8 (SKIP Lv1-Lv4)
                   - Nian: JOIN Lv5-Lv6 (SKIP Lv1-Lv4)
                   - Golem, Witch, Warlord: JOIN Lv6-Lv7 (SKIP Lv1-Lv5)
                   - Pumpkin Monster: JOIN Lv7-Lv8 (SKIP Lv1-Lv6)
                   - Vikings: JOIN ALL levels of King of the Vikings, Viking Chief, Viking Berserker, Viking Icebreaker. For other Vikings, ONLY join (Hell) Lv30-Lv50.
                   - JOIN ALL levels of Garuda, Taotie, Carcinus, Arachne, Harpy, Serpopard, Nasu, Gugler Knight, Barbary Pirate, Temple Guard, Wasteland Ironmane, Savage Tiger Gladiator, Aglaope, or any NEW unknown event monster.
                4. Reply JOIN_ROW_1 if Row 1 has green "Join" and allowed monster; else JOIN_ROW_2; else JOIN_ROW_3; else WAIT.
            """.trimIndent()

            val bodyJson = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray()
                        .put(JSONObject().put("text", prompt))
                        .put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "image/jpeg")
                            put("data", base64Img)
                        }))
                    )
                }))
            }.toString()

            // Try active 2026 Gemini models automatically so 404 never blocks it
            val modelsToTry = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash")
            var finalCode = 0
            var responseText = ""

            for (model in modelsToTry) {
                val (code, text) = callGeminiModel(model, apiKey, bodyJson)
                finalCode = code
                if (code == 200) {
                    responseText = text
                    break
                }
            }

            if (finalCode != 200) {
                updateStatus("API Err: $finalCode")
                isBusy = false
                return
            }

            val decision = JSONObject(responseText)
                .getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
                .getJSONObject(0).getString("text").trim().uppercase()

            updateStatus(decision)

            handler.post {
                when {
                    decision.contains("MARCH_SCREEN") -> executePresetAndMarch()
                    decision.contains("JOIN_ROW_1") -> {
                        tapPercent(0.85f, 0.44f)
                        handler.postDelayed({ isBusy = false }, 1800)
                    }
                    decision.contains("JOIN_ROW_2") -> {
                        tapPercent(0.85f, 0.66f)
                        handler.postDelayed({ isBusy = false }, 1800)
                    }
                    decision.contains("JOIN_ROW_3") -> {
                        tapPercent(0.85f, 0.88f)
                        handler.postDelayed({ isBusy = false }, 1800)
                    }
                    else -> isBusy = false
                }
            }
        } catch (e: Exception) {
            updateStatus("Net Err")
            handler.post { isBusy = false }
        }
    }

    // =========================================================================
    // 3. EXACT MARCH PRESET (I - VI) & MARCH BUTTON COORDINATES
    // =========================================================================
    private fun executePresetAndMarch() {
        val presetXList = floatArrayOf(0.095f, 0.212f, 0.330f, 0.448f, 0.565f, 0.682f)
        val presetIndex = (currentAutoPreset - 1).coerceIn(0, 5)
        val targetX = presetXList[presetIndex]
        val targetY = 0.122f

        updateStatus("Preset #$currentAutoPreset")
        tapPercent(targetX, targetY)

        handler.postDelayed({
            tapPercent(0.77f, 0.965f)
            dailyMarchCount++
            counterTextView?.text = "Marches: $dailyMarchCount"
            updateStatus("Sent #$currentAutoPreset!")
            currentAutoPreset = if (currentAutoPreset >= 6) 1 else currentAutoPreset + 1

            handler.postDelayed({ isBusy = false }, 3500)
        }, Random.nextLong(950, 1250))
    }

    private fun tapPercent(xPercent: Float, yPercent: Float): Boolean {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val x = w * xPercent
        val y = h * yPercent

        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, Random.nextLong(60, 110)))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}
