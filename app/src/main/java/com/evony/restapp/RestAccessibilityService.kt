package com.example.evonyrestapp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var floatingView: View? = null

    private var isRunning = false
    private var currentAutoPreset = 1 // Automatically rotates 1 -> 2 -> 3 -> 4 -> 5 -> 6
    private var dailyMarchCount = 0

    private val handler = Handler(Looper.getMainLooper())
    private var counterTextView: TextView? = null
    private var toggleButton: Button? = null

    private var isProcessingAction = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        setupFloatingPanel()
        startScanLoop()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Human-speed loop handles screen scanning safely
    }

    override fun onInterrupt() {
        isRunning = false
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        floatingView?.let { windowManager?.removeView(it) }
    }

    // =========================================================================
    // 1. COMPACT FLOATING PANEL (SIRF 1 ON/OFF BUTTON + MARCH COUNTER)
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
            x = 30
            y = 220
        }

        // Draggable Floating Panel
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
    // 2. MAIN HUMAN-SPEED SCANNER LOOP
    // =========================================================================
    private fun startScanLoop() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                var nextDelay = Random.nextLong(2500, 4200) // 2.5s - 4.2s normal scan

                if (isRunning && !isProcessingAction) {
                    val root = rootInActiveWindow
                    if (root != null) {
                        val actionDelay = processScreen(root)
                        if (actionDelay > 0) {
                            nextDelay = actionDelay
                        }
                    }
                }
                handler.postDelayed(this, nextDelay)
            }
        }, 2000)
    }

    private fun processScreen(root: AccessibilityNodeInfo): Long {
        // STEP A: March Setup Screen ("Select a Preset" aur "March" button)
        val marchNodes = findNodesByExactText(root, "March")
        val presetAnchor = root.findAccessibilityNodeInfosByText("Select a Preset")

        if (!marchNodes.isNullOrEmpty() && !presetAnchor.isNullOrEmpty()) {
            isProcessingAction = true
            val presetToUse = currentAutoPreset

            // 1. "Select a Preset" ke THEEK UPAR wale Preset button (I - VI) par tap karein
            val clickedPreset = clickMarchPresetAboveAnchor(presetAnchor[0], presetToUse)

            // 2. 0.9s - 1.35s ruk kar "March" button par click karein taaki saved general & troops load hon
            val marchDelay = Random.nextLong(900, 1350)
            handler.postDelayed({
                val freshRoot = rootInActiveWindow
                val freshMarchNodes = if (freshRoot != null) findNodesByExactText(freshRoot, "March") else marchNodes
                if (!freshMarchNodes.isNullOrEmpty()) {
                    clickNodeOrBounds(freshMarchNodes[0])
                    dailyMarchCount++
                    counterTextView?.text = "Marches: $dailyMarchCount"

                    // Agle march slot ke liye preset rotate karein (1 -> 2 -> 3 -> 4 -> 5 -> 6 -> 1)
                    if (clickedPreset) {
                        currentAutoPreset = if (currentAutoPreset >= 6) 1 else currentAutoPreset + 1
                    }
                }
                isProcessingAction = false
            }, marchDelay)

            // March bhejne ke baad 6 - 9 second ka cooldown taaki slots update ho jayein
            return Random.nextLong(6000, 9000)
        }

        // STEP B: Alliance War Screen par Active Rallies ko Scan Karein
        val joinNodes = findNodesByExactText(root, "Join")
        if (!joinNodes.isNullOrEmpty()) {
            for (joinNode in joinNodes) {
                val rallyContainer = getRallyCardContainer(joinNode)
                val containerText = collectAllText(rallyContainer ?: joinNode)

                // "Auto Join" / "Auto-Join" button ko strictly ignore karein
                if (isAutoJoinButton(containerText)) {
                    continue
                }

                // Monster & Level Filter check karein
                if (shouldJoinRally(containerText)) {
                    clickNodeOrBounds(joinNode)
                    // Join click karne ke baad March setup screen khulne ke liye 1.8s - 2.4s wait
                    return Random.nextLong(1800, 2400)
                }
            }
        }

        return 0L
    }

    // =========================================================================
    // 3. FIXED MARCH PRESET SELECTOR (TAPS ABOVE "Select a Preset")
    // =========================================================================
    private fun clickMarchPresetAboveAnchor(anchorNode: AccessibilityNodeInfo, presetIndex: Int): Boolean {
        if (presetIndex !in 1..6) return false

        val anchorRect = Rect()
        anchorNode.getBoundsInScreen(anchorRect)
        if (anchorRect.isEmpty) return false

        // Preset buttons (I, II, III, IV, V, VI) "Select a Preset" text ke THEEK UPAR hote hain
        val buttonRowY = anchorRect.top - (anchorRect.height() * 1.45f)

        // Screen width ke hisaab se 6 preset slots ki horizontal position
        val screenWidth = resources.displayMetrics.widthPixels.toFloat()
        val startX = screenWidth * 0.21f
        val endX = screenWidth * 0.79f
        val stepX = (endX - startX) / 5f

        val targetX = startX + (presetIndex - 1) * stepX
        return performTap(targetX, buttonRowY)
    }

    // =========================================================================
    // 4. COMPLETE MONSTER & LEVEL FILTER (ALL YOUR FINAL RULES)
    // =========================================================================
    private fun shouldJoinRally(rawText: String): Boolean {
        val text = rawText.lowercase()

        // 1. World Bosses, Alliance Bosses & Manual-Only Monsters (Strictly Skip)
        val manualOnlyBosses = listOf(
            // World Bosses
            "behemoth king", "bird of hurricane", "thunder scorpion", "lord of lava",
            "fire lord", "scorpion king", "elephant king",
            // Alliance Bosses (Summoned + Silver/Bronze/Golden Lionheart Knights)
            "three", "airavata", "chimera", "lionheart",
            // Unchecked in screenshots
            "outlander elites", "fenrir"
        )
        if (manualOnlyBosses.any { text.contains(it) }) return false

        // Rally text se Level number nikalna (e.g., "Lv5", "Lv14", "Lv35")
        val levelMatch = Regex("""lv\.?\s*(\d+)""").find(text)
        val level = levelMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0

        // 2. Normal Bosses (Terminator B1-B23: Sirf Lv14 se Lv23 tak join, B1-B13 skip)
        val lowNormalBosses = listOf(
            "zombie", "redcap", "centaur", "skeleton dragon", "werewolf",
            "manticore", "yasha", "peryton", "minotaur", "griffin",
            "ifrit", "kamaitachi", "fafnir"
        )
        if (lowNormalBosses.any { text.contains(it) }) return false

        val highNormalBosses = listOf(
            "behemoth", "phoenix", "jormungandr", "typhon", "ammit",
            "stymphalian", "kraken", "azazel", "leviathan", "garmr"
        )
        if (highNormalBosses.any { text.contains(it) }) return true

        // 3. Specific Monster & Level Rules
        return when {
            text.contains("cerberus") -> level in 3..5
            text.contains("ymir") -> level in 4..7
            text.contains("hydra") -> level in 4..6
            text.contains("pan") -> level in 4..7
            text.contains("bayard") -> level in 4..5
            text.contains("sphinx") -> level in 5..8
            text.contains("nian") -> level in 5..6
            text.contains("golem") -> level in 6..7
            text.contains("witch") -> level in 6..7
            text.contains("warlord") -> level in 6..7
            text.contains("pumpkin") -> level in 7..8

            // Ye 4 Vikings (King of the Vikings, Viking Chief, Viking Berserker, Viking Icebreaker) sabhi levels/stages join honge
            text.contains("king of the vikings") ||
            text.contains("king of vikings") ||
            text.contains("viking chief") ||
            text.contains("viking berserker") ||
            text.contains("viking icebreaker") -> true

            // Baaki Vikings ke sirf Hell level 30 se 50 tak join honge
            text.contains("viking") -> text.contains("hell") && level in 30..50

            // 4. Koi bhi naya ya baaki monster aaye toh uske SABHI levels auto-join honge
            else -> true
        }
    }

    // =========================================================================
    // 5. HELPER FUNCTIONS (NODE SEARCH, AUTO-JOIN FILTER & GESTURE TAP)
    // =========================================================================
    private fun isAutoJoinButton(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("auto join") || lower.contains("auto-join") || lower.contains("autojoin")
    }

    private fun getRallyCardContainer(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        for (i in 0 until 5) {
            val parent = current?.parent ?: break
            val rect = Rect()
            parent.getBoundsInScreen(rect)
            if (rect.height() in 140..550) {
                return parent
            }
            current = parent
        }
        return node.parent
    }

    private fun collectAllText(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        fun traverse(n: AccessibilityNodeInfo?) {
            if (n == null) return
            n.text?.let { sb.append(it).append(" ") }
            n.contentDescription?.let { sb.append(it).append(" ") }
            for (i in 0 until n.childCount) {
                traverse(n.getChild(i))
            }
        }
        traverse(node)
        return sb.toString().trim()
    }

    private fun findNodesByExactText(root: AccessibilityNodeInfo, target: String): List<AccessibilityNodeInfo> {
        val matches = mutableListOf<AccessibilityNodeInfo>()
        val candidates = root.findAccessibilityNodeInfosByText(target) ?: return matches
        for (node in candidates) {
            val nodeText = node.text?.toString()?.trim() ?: ""
            if (nodeText.equals(target, ignoreCase = true)) {
                matches.add(node)
            }
        }
        return matches
    }

    private fun clickNodeOrBounds(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            return performTap(rect.exactCenterX(), rect.exactCenterY())
        }
        return false
    }

    private fun performTap(x: Float, y: Float): Boolean {
        if (x < 0 || y < 0) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, Random.nextLong(55, 110)))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}
