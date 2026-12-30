package com.example.evonyrestapp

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
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private var isRunning = false
    private lateinit var toggleButton: TextView
    private lateinit var controlPanel: LinearLayout

    private val targetViews = mutableListOf<TextView>()
    private val targetParams = mutableListOf<WindowManager.LayoutParams>()

    private var loopCount = 0
    private var isAskingGemini = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        setupControlPanel()
        setupTargetButtons()
    }

    private fun setupControlPanel() {
        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC1A1A1A"))
                cornerRadius = 30f
                setStroke(2, Color.parseColor("#444444"))
            }
        }

        toggleButton = TextView(this).apply {
            text = "REST: OFF"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(24, 12, 24, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#D32F2F"))
                cornerRadius = 20f
            }
            setOnClickListener {
                toggleRunningState()
            }
        }

        controlPanel.addView(toggleButton)

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 50
            y = 150
        }

        makeDraggable(controlPanel, panelParams)
        windowManager.addView(controlPanel, panelParams)
    }

    private fun setupTargetButtons() {
        val prefs = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)

        for (i in 1..5) {
            val target = TextView(this).apply {
                text = i.toString()
                setTextColor(Color.WHITE)
                textSize = 14f
                gravity = Gravity.CENTER
                width = 90
                height = 90
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#9900796B"))
                    setStroke(3, Color.WHITE)
                }
            }

            val savedX = prefs.getInt("target_${i}_x", 150 + (i * 110))
            val savedY = prefs.getInt("target_${i}_y", 400)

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

            makeDraggable(target, params, i)
            windowManager.addView(target, params)
            targetViews.add(target)
            targetParams.add(params)
        }
    }

    private fun makeDraggable(view: View, params: WindowManager.LayoutParams, targetIndex: Int = -1) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isMoving = false

        view.setOnTouchListener { v, event ->
            if (isRunning && targetIndex != -1) return@setOnTouchListener false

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
                    if (!isMoving) {
                        v.performClick()
                    } else if (targetIndex != -1) {
                        getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
                            .edit()
                            .putInt("target_${targetIndex}_x", params.x)
                            .putInt("target_${targetIndex}_y", params.y)
                            .apply()
                    }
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
            setTargetsClickThrough(true)
            loopCount = 0
            startHumanRallyLoop(0)
        } else {
            toggleButton.text = "REST: OFF"
            (toggleButton.background as GradientDrawable).setColor(Color.parseColor("#D32F2F"))
            setTargetsClickThrough(false)
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun setTargetsClickThrough(clickThrough: Boolean) {
        for (i in targetViews.indices) {
            val params = targetParams[i]
            params.flags = if (clickThrough) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            targetViews[i].alpha = if (clickThrough) 0.45f else 1.0f
            windowManager.updateViewLayout(targetViews[i], params)
        }
    }

    private fun startHumanRallyLoop(stepIndex: Int) {
        if (!isRunning) return

        if (stepIndex == 0) {
            loopCount++
            val apiKey = getSharedPreferences("EvonyAIPrefs", Context.MODE_PRIVATE)
                .getString("gemini_api_key", "") ?: ""
            if (apiKey.isNotEmpty() && loopCount % 4 == 0 && !isAskingGemini) {
                consultGeminiBrain(apiKey)
                return
            }
        }

        val targetView = targetViews[stepIndex]
        val location = IntArray(2)
        targetView.getLocationOnScreen(location)

        val humanDriftX = Random.nextInt(-12, 13).toFloat()
        val humanDriftY = Random.nextInt(-12, 13).toFloat()

        val clickX = location[0] + (targetView.width / 2f) + humanDriftX
        val clickY = location[1] + (targetView.height / 2f) + humanDriftY

        performHumanClick(clickX, clickY)

        val nextStep = (stepIndex + 1) % targetViews.size
        val delayMs = if (nextStep == 0) {
            Random.nextLong(1800L, 2600L)
        } else {
            Random.nextLong(700L, 1150L)
        }

        mainHandler.postDelayed({
            startHumanRallyLoop(nextStep)
        }, delayMs)
    }

    private fun performHumanClick(x: Float, y: Float) {
        if (x < 0f || y < 0f) return
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + Random.nextInt(-2, 3), y + Random.nextInt(-2, 3))
        }
        val duration = Random.nextLong(75L, 136L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun consultGeminiBrain(apiKey: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            startHumanRallyLoop(0)
            return
        }

        isAskingGemini = true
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
                        isAskingGemini = false
                        startHumanRallyLoop(0)
                        return
                    }

                    bgExecutor.execute {
                        val actionCoords = askGeminiForAction(apiKey, bitmap)
                        bitmap.recycle()
                        mainHandler.post {
                            isAskingGemini = false
                            if (!isRunning) return@post
                            if (actionCoords != null) {
                                performHumanClick(actionCoords.first, actionCoords.second)
                            }
                            mainHandler.postDelayed({ startHumanRallyLoop(0) }, 1200L)
                        }
                    }
                }

                override fun onFailure(errorCode: Int) {
                    isAskingGemini = false
                    startHumanRallyLoop(0)
                }
            }
        )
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
                You are an AI assistant playing Evony: The King's Return. 
                Look at this game screenshot (${scaledWidth}x${scaledHeight}).
                If there is a popup blocking the screen (like Reconnect, Close X, Confirm, Join Rally, or March), return the exact X and Y pixel coordinates to tap.
                If everything looks normal and no special tap is needed, return {"action":"none"}.
                Respond ONLY in valid JSON like: {"action":"tap","x":250,"y":600}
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
            targetViews.forEach { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
    }
}
