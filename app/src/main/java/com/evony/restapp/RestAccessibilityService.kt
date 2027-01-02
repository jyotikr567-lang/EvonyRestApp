package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class RestAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var capsuleView: LinearLayout? = null
    private lateinit var statusText: TextView

    private var isRunning = false
    private var isScanning = false

    private val presetXRatios = listOf(0.105f, 0.215f, 0.325f, 0.435f, 0.550f, 0.660f)
    private var presetIndex = 0
    private var lastScrollTime = 0L
    private var scrollDown = true
    private var busyUntil = 0L
    private var staminaUsed = false

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    // सिर्फ यही 8 नाम ब्लॉक रहेंगे
    private val blockedBosses = listOf(
        "Silver Lionheart",
        "Obsidian",
        "Mica",
        "Cinnabar",
        "Behemoth King",
        "Bird of Hurricane",
        "Thunder Scorpion",
        "Scorpion King"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val loop = object : Runnable {
        override fun run() {
            if (isRunning && !isScanning) scanScreen()
            handler.postDelayed(this, 2200L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.post { createCapsule() }
        handler.post(loop)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        updateUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(loop)
        recognizer.close()
        capsuleView?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
    }

    private fun createCapsule() {
        if (capsuleView != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            alpha = 0.80f
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(50).toFloat()
                setColor(Color.parseColor("#DD1E1E1E"))
                setStroke(dp(1), Color.parseColor("#AAFFFFFF"))
            }
        }

        statusText = TextView(this).apply {
            text = "OFF"
            setTextColor(Color.parseColor("#FF5252"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        box.addView(statusText)

        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val type = if (canOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 400
        }

        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        box.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = params.x; sy = params.y; tx = e.rawX; ty = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = sx + (e.rawX - tx).toInt()
                    params.y = sy + (e.rawY - ty).toInt()
                    windowManager?.updateViewLayout(box, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(e.rawX - tx) < 15 && abs(e.rawY - ty) < 15) {
                        isRunning = !isRunning
                        presetIndex = 0
                        busyUntil = 0L
                        staminaUsed = false
                        updateUI()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager?.addView(box, params)
            capsuleView = box
        } catch (_: Exception) {}
    }

    private fun updateUI() {
        handler.post {
            if (!::statusText.isInitialized) return@post
            statusText.text = if (isRunning) "ON" else "OFF"
            statusText.setTextColor(Color.parseColor(if (isRunning) "#69F0AE" else "#FF5252"))
        }
    }

    private fun scanScreen() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        isScanning = true

        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(res: ScreenshotResult) {
                val raw = Bitmap.wrapHardwareBuffer(res.hardwareBuffer, res.colorSpace)
                res.hardwareBuffer.close()
                if (raw == null) { isScanning = false; return }

                val bmp = raw.copy(Bitmap.Config.ARGB_8888, false)
                raw.recycle()

                recognizer.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener { text ->
                        bmp.recycle()
                        isScanning = false
                        if (isRunning) handleText(text)
                    }
                    .addOnFailureListener {
                        bmp.recycle()
                        isScanning = false
                    }
            }

            override fun onFailure(code: Int) { isScanning = false }
        })
    }

    private data class Word(val text: String, val rect: Rect)

    private fun handleText(vision: Text) {
        val words = mutableListOf<Word>()
        for (b in vision.textBlocks) {
            for (l in b.lines) {
                l.boundingBox?.let { words.add(Word(l.text.trim(), it)) }
                for (el in l.elements) {
                    el.boundingBox?.let { words.add(Word(el.text.trim(), it)) }
                }
            }
        }

        val w = resources.displayMetrics.widthPixels
        val h = resources.displayMetrics.heightPixels
        val now = System.currentTimeMillis()

        // 1. Stamina Check
        val isUseItemScreen = words.any { it.text.contains("Use Item", true) || it.text.contains("Please select an item", true) }
        val isQuantityPopup = words.any { it.text.contains("You can receive", true) || it.text.equals("Max", true) }

        if (isQuantityPopup) {
            words.firstOrNull { it.text.equals("Use", true) && it.rect.centerX() > w * 0.45f }
                ?.let {
                    staminaUsed = true
                    tap(it.rect.centerX().toFloat(), it.rect.centerY().toFloat())
                    return
                }
        } else if (isUseItemScreen) {
            if (staminaUsed) {
                staminaUsed = false
                val header = words.firstOrNull { it.text.equals("Use Item", true) }
                val backY = header?.rect?.centerY()?.toFloat() ?: (h * 0.065f)
                tap(w * 0.065f, backY)
                return
            }

            val stamina100 = words.firstOrNull { it.text.contains("100 Stamina", true) }
            val targetUseBtn = if (stamina100 != null) {
                words.firstOrNull {
                    it.text.startsWith("Use", true) &&
                    it.rect.centerX() > w * 0.55f &&
                    abs(it.rect.centerY() - stamina100.rect.centerY()) < dp(60)
                }
            } else {
                words.filter { it.text.contains("Use (", true) && it.rect.centerX() > w * 0.55f }
                    .maxByOrNull { it.rect.centerY() }
            }

            targetUseBtn?.let {
                tap(it.rect.centerX().toFloat(), it.rect.centerY().toFloat())
                return
            }
        } else if (words.any { it.text.contains("Stamina", true) || it.text.contains("Replenish", true) }) {
            words.firstOrNull { it.text.equals("Use", true) || it.text.equals("Confirm", true) }
                ?.let { tap(it.rect.centerX().toFloat(), it.rect.centerY().toFloat()); return }
        }

        // 2. March Screen Check
        val marchBtn = words.firstOrNull { it.text.equals("March", true) && it.rect.centerY() > h * 0.80f }
        if (marchBtn != null || words.any { it.text.contains("Select a Preset", true) }) {
            val noGeneral = words.any { it.text.contains("Select a Main General", true) }
            if (!noGeneral && presetIndex > 0) {
                if (marchBtn != null) tap(marchBtn.rect.centerX().toFloat(), marchBtn.rect.centerY().toFloat())
                else tap(w * 0.78f, h * 0.96f)
                presetIndex = 0
                busyUntil = now + 5000L
                return
            }

            if (presetIndex >= presetXRatios.size) {
                presetIndex = 0
                busyUntil = now + 12000L
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }

            val anchor = words.firstOrNull { it.text.contains("Select a Preset", true) }
            val tapY = if (anchor != null) (anchor.rect.top - dp(42)).toFloat() else h * 0.132f
            tap(w * presetXRatios[presetIndex], tapY)
            presetIndex++
            return
        } else {
            presetIndex = 0
        }

        if (now < busyUntil) return

        // 3. Join Rally Check (ऊपर से नीचे तक सभी 3 कार्ड्स के लिए)
        val joinedRects = words.filter { it.text.contains("Joined", true) }.map { it.rect }
        val joins = words.filter { wItem ->
            wItem.text.startsWith("Join", true) &&
            !wItem.text.contains("Joined", true) &&
            !wItem.text.contains("Auto", true) &&
            wItem.rect.centerX() > w * 0.70 && wItem.rect.centerY() < h * 0.92 &&
            joinedRects.none { abs(it.centerY() - wItem.rect.centerY()) < dp(35) }
        }.distinctBy { it.rect.centerY() / 35 }

        for (join in joins) {
            val cardText = words.filter {
                it.rect.centerY() in (join.rect.top - dp(150))..(join.rect.bottom + dp(25))
            }.joinToString(" ") { it.text }

            val isBlocked = blockedBosses.any { cardText.contains(it, true) }
            val isBossMonster = cardText.contains("Boss Monster", true)

            if (!isBlocked && isBossMonster) {
                presetIndex = 0
                tap(join.rect.centerX().toFloat(), join.rect.centerY().toFloat())
                return
            }
        }

        // Fallback: अगर सबसे नीचे वाले Boss Monster कार्ड का Join बटन OCR से छूट जाए
        val bossLabels = words.filter { it.text.contains("Boss Monster", true) }
            .distinctBy { it.rect.centerY() / 40 }

        for (boss in bossLabels) {
            val btnY = boss.rect.centerY() + dp(56)
            if (btnY > h * 0.915f) continue
            val alreadyJoined = joinedRects.any { abs(it.centerY() - btnY) < dp(40) }
            if (alreadyJoined) continue

            val cardText = words.filter {
                it.rect.centerY() in (boss.rect.top - dp(95))..(boss.rect.bottom + dp(75))
            }.joinToString(" ") { it.text }

            val isBlocked = blockedBosses.any { cardText.contains(it, true) }
            if (!isBlocked) {
                presetIndex = 0
                tap(w * 0.855f, btnY.toFloat())
                return
            }
        }

        // 4. Alliance War लिस्ट में हैं तो हर 22 सेकंड में स्क्रॉल करें
        if (words.any { it.text.equals("Alliance War", true) || it.text.contains("Rallying", true) }) {
            if (now - lastScrollTime >= 22000L) {
                scroll(w * 0.5f, if (scrollDown) h * 0.72f else h * 0.35f, if (scrollDown) h * 0.35f else h * 0.72f)
                scrollDown = !scrollDown
                lastScrollTime = now
            }
            return
        }

        // 5. बाहर होने पर सीधे दो मुट्ठियों वाले आइकन पर टैप करें
        if (words.any { it.text.equals("Alliance", true) || it.text.equals("Mail", true) }) {
            tap(w * 0.915f, h * 0.675f)
        }
    }

    private fun tap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0L, 60L)).build(), null, null)
    }

    private fun scroll(x: Float, y1: Float, y2: Float) {
        val p = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0L, 400L)).build(), null, null)
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
