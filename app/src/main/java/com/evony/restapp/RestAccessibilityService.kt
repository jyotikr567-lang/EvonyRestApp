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
    // 2. UNIVERSAL SCREEN CAPTURE + AI COORDINATE & FILTER LOOP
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
                handler.postDelayed(this, Random.nextLong(2600, 3800))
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

            val romanMap = mapOf(1 to "I", 2 to "II", 3 to "III", 4 to "IV", 5 to "V", 6 to "VI")
            val targetRoman = romanMap[currentAutoPreset] ?: "I"

            val prompt = """
                Analyze this Evony game screenshot and return exact normalized coordinates (0 to 1000 scale, where 0,0 is top-left and 1000,1000 is bottom-right).
                Reply in ONLY ONE of these exact formats:
                MARCH px py mx my
                JOIN jx jy
                WAIT

                Rules:
                1. MARCH SETUP SCREEN: If you see the preset icons (I, II, III, IV, V, VI) above "Select a Preset" AND the golden "March" button at the bottom:
                   - Find the exact center (px, py) of preset button "$targetRoman".
                   - Find the exact center (mx, my) of the golden "March" button at bottom right.
                   - Reply: MARCH px py mx my

                2. ALLIANCE WAR SCREEN:
                   - Look for a green "Join" button (NEVER click "Auto-Join" or "Battle Logs").
                   - STRICTLY SKIP (DO NOT JOIN):
                     * ALL World Bosses: Behemoth King, Bird of Hurricane, Thunder Scorpion, Lord of Lava, Fire Lord, Scorpion King, Elephant King.
                     * ALL Alliance Bosses: Three, Airavata, Chimera, Silver/Bronze/Golden Lionheart Knight (Obsidian, Mica, Cinnabar).
                     * ALL levels of: Outlander Elites, Fenrir.
                     * Low Normal Bosses B1-B13: Zombie, Redcap, Centaur, Skeleton Dragon, Werewolf, Manticore, Yasha, Peryton, Minotaur, Griffin, Ifrit, Kamaitachi, Fafnir.
                     * Low Event Boss levels:
                       - Cerberus: SKIP Junior, Medium, Lv1, Lv2 (JOIN ONLY Senior, Epic, Legendary, Lv3, Lv4, Lv5).
                       - Ymir: SKIP Lv1-Lv3 (JOIN ONLY Lv4-Lv7).
                       - Hydra: SKIP Lv1-Lv3 (JOIN ONLY Lv4-Lv6).
                       - Pan: SKIP Lv1-Lv3 (JOIN ONLY Lv4-Lv7).
                       - Knight Bayard: SKIP Lv1-Lv3 (JOIN ONLY Lv4-Lv5).
                       - Sphinx: SKIP Lv1-Lv4 (JOIN ONLY Lv5-Lv8).
                       - Nian: SKIP Lv1-Lv4 (JOIN ONLY Lv5-Lv6).
                       - Golem, Witch, Warlord: SKIP Lv1-Lv5 (JOIN ONLY Lv6-Lv7).
                       - Pumpkin Monster: SKIP Lv1-Lv6 (JOIN ONLY Lv7-Lv8).
                       - Vikings: JOIN ALL levels of King of the Vikings, Viking Chief, Viking Berserker, Viking Icebreaker. For any other Viking, JOIN ONLY "(Hell)" Lv30-Lv50 (SKIP Easy, Normal, Hard, or Lv1-Lv29).
                   - JOIN ALL LEVELS OF:
                     * High Bosses B14-B23 (Behemoth, Phoenix, Jormungandr, Typhon, Ammit, Stymphalian Bird, Kraken, Azazel, Leviathan, Garmr).
                     * Event Monsters: Garuda, Taotie, Carcinus, Arachne, Harpy, Serpopard, Nasu, Gugler Knight, Barbary Pirate, Temple Guard, Wasteland Ironmane, Savage Tiger Gladiator, Aglaope.
                     * ANY NEW / UNKNOWN EVENT MONSTER not listed in the skip list above (join all levels).
                   - If an allowed monster has a green "Join" button, find the exact center (jx, jy) of that green "Join" button and reply: JOIN jx jy

                3. Otherwise reply: WAIT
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

            val tokens = decision.split(Regex("\\s+"))

            handler.post {
                if (tokens.size >= 5 && tokens[0] == "MARCH") {
                    val px = (tokens[1].toFloatOrNull() ?: 95f) / 1000f
                    val py = (tokens[2].toFloatOrNull() ?: 122f) / 1000f
                    val mx = (tokens[3].toFloatOrNull() ?: 770f) / 1000f
                    val my = (tokens[4].toFloatOrNull() ?: 965f) / 1000f

                    updateStatus("Preset #$currentAutoPreset")
                    tapPercent(px, py)

                    handler.postDelayed({
                        tapPercent(mx, my)
                        dailyMarchCount++
                        counterTextView?.text = "Marches: $dailyMarchCount"
                        updateStatus("Sent #$currentAutoPreset!")
                        currentAutoPreset = if (currentAutoPreset >= 6) 1 else currentAutoPreset + 1
                        handler.postDelayed({ isBusy = false }, 3500)
                    }, Random.nextLong(950, 1250))

                } else if (tokens.size >= 3 && tokens[0] == "JOIN") {
                    val jx = (tokens[1].toFloatOrNull() ?: 855f) / 1000f
                    val jy = (tokens[2].toFloatOrNull() ?: 395f) / 1000f

                    updateStatus("Joining...")
                    tapPercent(jx, jy)
                    handler.postDelayed({ isBusy = false }, 1600)
                } else {
                    updateStatus("Watching...")
                    isBusy = false
                }
            }
        } catch (e: Exception) {
            updateStatus("Net Err")
            handler.post { isBusy = false }
        }
    }

    private fun tapPercent(xPercent: Float, yPercent: Float): Boolean {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val x = w * xPercent.coerceIn(0.02f, 0.98f)
        val y = h * yPercent.coerceIn(0.02f, 0.98f)

        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, Random.nextLong(60, 110)))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}
