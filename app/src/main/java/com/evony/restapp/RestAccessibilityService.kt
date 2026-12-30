package com.evony.restapp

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
    // 1. COMPACT FLOATING PANEL (1 ON/OFF BUTTON + MARCH COUNTER)
    // =========================================================================
    private fun setupFloatingPanel() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#CC1A1A1A"))
            setPadding(20, 14, 20, 14)
        }

        toggleButton = Button(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B71C1C"))
            textSize = 13f
            setOnClickListener {
                isRunning = !isRunning
                if (isRunning) {
                    text = "REST: ON"
                    setBackgroundColor(Color.parseColor("#1B5E20"))
                } else {
                    text = "REST: OFF"
                    setBackgroundColor(Color.parseColor("#B71C1C"))
                }
            }
        }

        counterTextView = TextView(this).apply {
            text = "Marches: 0"
            setTextColor(Color.parseColor("#FFD54F"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 0)
        }

        layout.addView(toggleButton)
        layout.addView(counterTextView)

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
            y = 360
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

    // =========================================================================
    // 2. SCREEN CAPTURE + AI VISION / COORDINATE AUTOMATION LOOP
    // =========================================================================
    private fun startMainLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (isRunning && !isBusy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    captureAndAnalyzeScreen()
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
                        val prefs = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
                        val apiKey = prefs.getString("gemini_api_key", "") ?: ""

                        if (apiKey.isNotEmpty()) {
                            analyzeWithGemini(bitmap, apiKey)
                        } else {
                            // Fallback agar API key nahi daali hai: March screen detect karke preset + march dabaye
                            handleFallbackWithoutApiKey(bitmap)
                        }
                    } else {
                        isBusy = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    isBusy = false
                }
            }
        )
    }

    private fun handleFallbackWithoutApiKey(bitmap: Bitmap) {
        // Check if bottom-right has golden "March" button & top has "Select a Preset"
        val isMarchScreen = isMarchSetupScreenByPixel(bitmap)
        handler.post {
            if (isMarchScreen) {
                executePresetAndMarch()
            } else {
                // Row 1 Join button tap
                tapPercent(0.85f, 0.44f)
                handler.postDelayed({ isBusy = false }, 1800)
            }
        }
    }

    private fun isMarchSetupScreenByPixel(bitmap: Bitmap): Boolean {
        // Bottom-left "Reset" (reddish) and Bottom-right "March" (golden) check
        val w = bitmap.width
        val h = bitmap.height
        val marchPixel = bitmap.getPixel((w * 0.77f).toInt(), (h * 0.965f).toInt())
        val r = Color.red(marchPixel)
        val g = Color.green(marchPixel)
        return r > 140 && g > 100
    }

    private fun analyzeWithGemini(bitmap: Bitmap, apiKey: String) {
        try {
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

            val url = URL("https://googleapis.com")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true

            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray()
                        .put(JSONObject().put("text", prompt))
                        .put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "image/jpeg")
                            put("data", base64Img)
                        }))
                    )
                }))
            }

            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val responseText = conn.inputStream.bufferedReader().readText()
            val decision = JSONObject(responseText)
                .getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
                .getJSONObject(0).getString("text").trim().uppercase()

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
            handler.post { isBusy = false }
        }
    }

    // =========================================================================
    // 3. EXACT MARCH PRESET (I - VI) & MARCH BUTTON COORDINATES (SCREENSHOT 2)
    // =========================================================================
    private fun executePresetAndMarch() {
        // Exact X positions of Preset I, II, III, IV, V, VI from your March Setup screenshot
        val presetXList = floatArrayOf(0.095f, 0.212f, 0.330f, 0.448f, 0.565f, 0.682f)
        val presetIndex = (currentAutoPreset - 1).coerceIn(0, 5)
        val targetX = presetXList[presetIndex]
        val targetY = 0.122f // Center of the Preset I-VI circles

        // Step 1: Tap Preset Circle (I - VI)
        tapPercent(targetX, targetY)

        // Step 2: Wait 1.0s for General & Troops to load, then tap "March" button
        handler.postDelayed({
            tapPercent(0.77f, 0.965f) // Bottom-right "March" button
            dailyMarchCount++
            counterTextView?.text = "Marches: $dailyMarchCount"
            currentAutoPreset = if (currentAutoPreset >= 6) 1 else currentAutoPreset + 1

            // Cooldown before scanning next rally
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
