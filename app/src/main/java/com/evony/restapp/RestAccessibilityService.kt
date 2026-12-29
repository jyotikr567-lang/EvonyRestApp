package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.TextView
import kotlin.math.abs

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var blackCurtain: View
    private lateinit var toggleButton: Button
    private lateinit var prefs: SharedPreferences
    private val targetViews = mutableListOf<TextView>()
    private val targetParams = mutableListOf<WindowManager.LayoutParams>()
    private val savedTapCoords = Array(5) { FloatArray(2) }

    private var isRestModeOn = false
    private val handler = Handler(Looper.getMainLooper())
    private var currentStep = 0

    private val rallyLoopRunnable = object : Runnable {
        override fun run() {
            if (!isRestModeOn) return

            if (currentStep < savedTapCoords.size) {
                val tapX = savedTapCoords[currentStep][0]
                val tapY = savedTapCoords[currentStep][1]
                performTap(tapX, tapY)
                currentStep++
                handler.postDelayed(this, 2000)
            } else {
                currentStep = 0
                handler.postDelayed(this, 10000)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("EvonyRestPrefs", Context.MODE_PRIVATE)

        blackCurtain = View(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        val curtainParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(blackCurtain, curtainParams)

        val metrics = resources.displayMetrics
        val defaultPositions = listOf(
            Pair((metrics.widthPixels * 0.90).toInt(), (metrics.heightPixels * 0.12).toInt()),
            Pair((metrics.widthPixels * 0.85).toInt(), (metrics.heightPixels * 0.35).toInt()),
            Pair((metrics.widthPixels * 0.80).toInt(), (metrics.heightPixels * 0.45).toInt()),
            Pair((metrics.widthPixels * 0.25).toInt(), (metrics.heightPixels * 0.85).toInt()),
            Pair((metrics.widthPixels * 0.75).toInt(), (metrics.heightPixels * 0.85).toInt())
        )

        for (i in 0 until 5) {
            val circleShape = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#551565C0"))
                setStroke(3, Color.parseColor("#AAFFFFFF"))
            }

            val target = TextView(this).apply {
                text = "${i + 1}"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = circleShape
            }

            val savedX = prefs.getInt("target_${i}_x", defaultPositions[i].first)
            val savedY = prefs.getInt("target_${i}_y", defaultPositions[i].second)

            val params = WindowManager.LayoutParams(
                90,
                90,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = savedX
                y = savedY
            }

            makeDraggable(target, params, "target_$i", null)
            windowManager.addView(target, params)
            targetViews.add(target)
            targetParams.add(params)
        }

        toggleButton = Button(this).apply {
            text = "REST: OFF"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = createButtonBg("#661B5E20")
            setTextColor(Color.WHITE)
            setPadding(48, 28, 48, 28)
            elevation = 8f
        }

        val savedBtnX = prefs.getInt("toggle_btn_x", 40)
        val savedBtnY = prefs.getInt("toggle_btn_y", 120)

        val buttonParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedBtnX
            y = savedBtnY
        }

        makeDraggable(toggleButton, buttonParams, "toggle_btn") {
            toggleRestMode()
        }
        windowManager.addView(toggleButton, buttonParams)
    }

    private fun createButtonBg(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 100f
            setColor(Color.parseColor(hexColor))
            setStroke(3, Color.parseColor("#99FFFFFF"))
        }
    }

    private fun captureExactTargetLocations() {
        val loc = IntArray(2)
        for (i in targetViews.indices) {
            targetViews[i].getLocationOnScreen(loc)
            savedTapCoords[i][0] = loc[0] + 45f
            savedTapCoords[i][1] = loc[1] + 45f
        }
    }

    private fun toggleRestMode() {
        isRestModeOn = !isRestModeOn
        if (isRestModeOn) {
            captureExactTargetLocations()
            toggleButton.text = "REST: ON (Rokein)"
            toggleButton.background = createButtonBg("#55B71C1C")
            blackCurtain.visibility = View.VISIBLE
            targetViews.forEach { it.visibility = View.GONE }
            currentStep = 0
            handler.post(rallyLoopRunnable)
        } else {
            toggleButton.text = "REST: OFF"
            toggleButton.background = createButtonBg("#661B5E20")
            blackCurtain.visibility = View.GONE
            targetViews.forEach { it.visibility = View.VISIBLE }
            handler.removeCallbacks(rallyLoopRunnable)
        }
    }

    private fun makeDraggable(view: View, params: WindowManager.LayoutParams, saveKey: String, onClick: (() -> Unit)?) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isMoved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isMoved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        isMoved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isMoved) {
                        prefs.edit()
                            .putInt("${saveKey}_x", params.x)
                            .putInt("${saveKey}_y", params.y)
                            .apply()
                    } else {
                        onClick?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(rallyLoopRunnable)
        if (::windowManager.isInitialized) {
            if (::blackCurtain.isInitialized) windowManager.removeView(blackCurtain)
            if (::toggleButton.isInitialized) windowManager.removeView(toggleButton)
            targetViews.forEach { windowManager.removeView(it) }
        }
    }
}
