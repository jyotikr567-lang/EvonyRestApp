package com.evony.restapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var blackCurtain: View
    private lateinit var toggleButton: Button

    private var isRestModeOn = false
    private val handler = Handler(Looper.getMainLooper())

    private val autoClickRunnable = object : Runnable {
        override fun run() {
            if (isRestModeOn) {
                val metrics = resources.displayMetrics
                val tapX = metrics.widthPixels * 0.85f
                val tapY = metrics.heightPixels * 0.78f
                performTap(tapX, tapY)
                handler.postDelayed(this, 6000)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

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

        toggleButton = Button(this).apply {
            text = "REST: OFF"
            textSize = 18f
            setBackgroundColor(Color.parseColor("#2E7D32"))
            setTextColor(Color.WHITE)
            setPadding(36, 28, 36, 28)
            setOnClickListener {
                isRestModeOn = !isRestModeOn
                if (isRestModeOn) {
                    text = "REST: ON (Rokein)"
                    setBackgroundColor(Color.parseColor("#C62828"))
                    blackCurtain.visibility = View.VISIBLE
                    handler.post(autoClickRunnable)
                } else {
                    text = "REST: OFF"
                    setBackgroundColor(Color.parseColor("#2E7D32"))
                    blackCurtain.visibility = View.GONE
                    handler.removeCallbacks(autoClickRunnable)
                }
            }
        }

        val buttonParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 140
        }

        windowManager.addView(toggleButton, buttonParams)
    }

    private fun performTap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 100)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRestModeOn = false
        handler.removeCallbacks(autoClickRunnable)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(autoClickRunnable)
        if (::windowManager.isInitialized) {
            windowManager.removeView(toggleButton)
            windowManager.removeView(blackCurtain)
        }
    }
}
