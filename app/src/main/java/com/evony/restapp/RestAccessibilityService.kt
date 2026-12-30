package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var dimOverlay: View
    private lateinit var controlPanel: LinearLayout
    private lateinit var btnBotToggle: Button
    private lateinit var btnModeToggle: Button
    private lateinit var btnDimToggle: Button
    private lateinit var statusText: TextView

    private var isBotOn = false
    private var isDimmed = false
    private var rallyMode = 0 // 0 = MONSTER, 1 = WAR, 2 = BOTH
    private val modes = listOf("MODE: MONSTER", "MODE: WAR", "MODE: BOTH")

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // AI Memory & Anti-Stuck Watchdog
    private var lastScreenSignature = ""
    private var stuckCounter = 0

    private val monsterKeywords = listOf(
        "ymir", "hydra", "cerberus", "pan", "baphomet", "witch", "warlord",
        "golem", "griffin", "kamaitachi", "nuckelavee", "fright", "behemoth",
        "phoenix", "dragon", "turtle", "knight", "vikings", "boss", "lv.", "junior", "senior"
    )

    private val aiLoopRunnable = object : Runnable {
        override fun run() {
            if (!isBotOn) return
            captureAndAnalyzeScreen()
            val nextDelay = Random.nextLong(2000, 3000)
            handler.postDelayed(this, nextDelay)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        // 80% Semi-Transparent Dimmer Overlay
        dimOverlay = View(this).apply {
            setBackgroundColor(Color.argb(205, 0, 0, 0))
            visibility = View.GONE
            setOnClickListener {
                toggleDimScreen(false)
            }
        }
        val dimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(dimOverlay, dimParams)

        setupControlPanel()
    }

    private fun setupControlPanel() {
        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            background = GradientDrawable().apply {
                setColor(Color.argb(220, 20, 24, 32))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
        }

        statusText = TextView(this).apply {
            text = "AI Co-Pilot Ready"
            setTextColor(Color.CYAN)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 8)
        }

        btnBotToggle = createStyledButton("BOT: OFF", "#D32F2F").apply {
            setOnClickListener {
                isBotOn = !isBotOn
                if (isBotOn) {
                    text = "BOT: ON"
                    background = createRoundedBg("#2E7D32")
                    stuckCounter = 0
                    statusText.text = "AI Active..."
                    handler.post(aiLoopRunnable)
                } else {
                    text = "BOT: OFF"
                    background = createRoundedBg("#D32F2F")
                    statusText.text = "AI Paused"
                    handler.removeCallbacks(aiLoopRunnable)
                }
            }
        }

        btnModeToggle = createStyledButton(modes[rallyMode], "#1565C0").apply {
            setOnClickListener {
                rallyMode = (rallyMode + 1) % modes.size
                text = modes[rallyMode]
            }
        }

        btnDimToggle = createStyledButton("DIM SCREEN", "#455A64").apply {
            setOnClickListener {
                toggleDimScreen(!isDimmed)
            }
        }

        controlPanel.addView(statusText)
        controlPanel.addView(btnBotToggle)
        controlPanel.addView(btnModeToggle)
        controlPanel.addView(btnDimToggle)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 180
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        statusText.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = initialX + (event.rawX - initialTouchX).toInt()
                    panelParams.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(controlPanel, panelParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(controlPanel, panelParams)
    }

    private fun createStyledButton(label: String, hexColor: String): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = createRoundedBg(hexColor)
            layoutParams = LinearLayout.LayoutParams(270, 95).apply {
                setMargins(0, 6, 0, 6)
            }
        }
    }

    private fun createRoundedBg(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = 20f
        }
    }

    private fun toggleDimScreen(dim: Boolean) {
        isDimmed = dim
        dimOverlay.visibility = if (dim) View.VISIBLE else View.GONE
        btnDimToggle.text = if (dim) "BRIGHTEN" else "DIM SCREEN"
    }

    private fun captureAndAnalyzeScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            handler.post { statusText.text = "Android 11+ needed" }
            return
        }

        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                    if (bitmap != null) {
                        val copyBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        hardwareBuffer.close()
                        processBitmapWithAI(copyBitmap)
                    } else {
                        hardwareBuffer.close()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    handler.post { statusText.text = "AI Waiting..." }
                }
            }
        )
    }

    private fun processBitmapWithAI(bitmap: Bitmap) {
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                runAutonomousBrain(visionText)
                bitmap.recycle()
            }
            .addOnFailureListener {
                bitmap.recycle()
            }
    }

    private fun runAutonomousBrain(visionText: Text) {
        val fullText = visionText.text.lowercase()

        // --- AI WATCHDOG: Detect if screen is stuck ---
        if (fullText == lastScreenSignature && fullText.isNotEmpty()) {
            stuckCounter++
            if (stuckCounter >= 6) {
                statusText.text = "AI Unsticking..."
                stuckCounter = 0
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
        } else {
            lastScreenSignature = fullText
            stuckCounter = 0
        }

        // --- PRIORITY 1: Stamina Refill AI ---
        if (fullText.contains("stamina") && (fullText.contains("use") || fullText.contains("replenish") || fullText.contains("insufficient"))) {
            val useBtn = findTextBounds(visionText, listOf("use", "replenish"))
            if (useBtn != null) {
                statusText.text = "AI: Refilling Stamina"
                performHumanTap(useBtn.centerX().toFloat(), useBtn.centerY().toFloat())
                return
            }
        }

        // --- PRIORITY 2: Error / Pop-up Auto-Dismiss AI ---
        if (fullText.contains("rally is full") || fullText.contains("disappeared") || fullText.contains("already started") || fullText.contains("reconnect")) {
            val okBtn = findTextBounds(visionText, listOf("confirm", "ok", "reconnect"))
            if (okBtn != null) {
                statusText.text = "AI: Closing Alert"
                performHumanTap(okBtn.centerX().toFloat(), okBtn.centerY().toFloat())
                return
            }
        }

        // --- PRIORITY 3: Troop Selection & March AI ---
        val marchBtn = findTextBounds(visionText, listOf("march"))
        if (marchBtn != null && (fullText.contains("troops") || fullText.contains("preset") || fullText.contains("march time"))) {
            val presetOne = findTextBounds(visionText, listOf("1"))
            if (presetOne != null && presetOne.top < marchBtn.top) {
                performHumanTap(presetOne.centerX().toFloat(), presetOne.centerY().toFloat())
            }
            handler.postDelayed({
                statusText.text = "AI: Marching!"
                performHumanTap(marchBtn.centerX().toFloat(), marchBtn.centerY().toFloat())
            }, 650)
            return
        }

        // --- PRIORITY 4: Smart Rally Filter & Join AI ---
        val joinButtons = findAllTextBounds(visionText, listOf("join"))
        if (joinButtons.isNotEmpty()) {
            for (joinRect in joinButtons) {
                val isMonster = isRowMonsterRally(visionText, joinRect)
                val allowed = when (rallyMode) {
                    0 -> isMonster       // MONSTER ONLY
                    1 -> !isMonster      // WAR ONLY
                    else -> true         // BOTH
                }
                if (allowed) {
                    statusText.text = if (isMonster) "AI: Monster Join!" else "AI: War Join!"
                    performHumanTap(joinRect.centerX().toFloat(), joinRect.centerY().toFloat())
                    return
                }
            }
            statusText.text = "AI: Filtering (${modes[rallyMode].removePrefix("MODE: ")})"
            return
        }

        // --- PRIORITY 5: Self-Healing Navigation AI ---
        // If inside Alliance menu, open Alliance War
        val allianceWarTab = findTextBounds(visionText, listOf("alliance war"))
        if (allianceWarTab != null) {
            statusText.text = "AI: Opening War"
            performHumanTap(allianceWarTab.centerX().toFloat(), allianceWarTab.centerY().toFloat())
            return
        }

        // If on Main City / World Map screen, open Alliance menu automatically
        if (fullText.contains("items") && fullText.contains("alliance")) {
            val allianceIcon = findTextBounds(visionText, listOf("alliance"))
            if (allianceIcon != null) {
                statusText.text = "AI: Going to Alliance"
                performHumanTap(allianceIcon.centerX().toFloat(), allianceIcon.centerY().toFloat())
                return
            }
        }

        statusText.text = "AI Scanning..."
    }

    private fun isRowMonsterRally(visionText: Text, joinRect: Rect): Boolean {
        for (block in visionText.textBlocks) {
            val box = block.boundingBox ?: continue
            if (abs(box.centerY() - joinRect.centerY()) < 145) {
                val rowText = block.text.lowercase()
                if (monsterKeywords.any { rowText.contains(it) }) {
                    return true
                }
            }
        }
        return false
    }

    private fun findTextBounds(visionText: Text, targets: List<String>): Rect? {
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val txt = line.text.trim().lowercase()
                if (targets.any { txt == it || txt.contains(it) }) {
                    return line.boundingBox
                }
            }
        }
        return null
    }

    private fun findAllTextBounds(visionText: Text, targets: List<String>): List<Rect> {
        val matches = mutableListOf<Rect>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val txt = line.text.trim().lowercase()
                if (targets.any { txt == it }) {
                    line.boundingBox?.let { matches.add(it) }
                }
            }
        }
        return matches
    }

    private fun performHumanTap(x: Float, y: Float) {
        val jitterX = x + Random.nextInt(-6, 7)
        val jitterY = y + Random.nextInt(-6, 7)

        val path = Path().apply {
            moveTo(jitterX.coerceAtLeast(1f), jitterY.coerceAtLeast(1f))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, Random.nextLong(60, 120)))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isBotOn = false
        handler.removeCallbacks(aiLoopRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        isBotOn = false
        handler.removeCallbacks(aiLoopRunnable)
        if (::windowManager.isInitialized) {
            if (::dimOverlay.isInitialized) windowManager.removeView(dimOverlay)
            if (::controlPanel.isInitialized) windowManager.removeView(controlPanel)
        }
    }
}
