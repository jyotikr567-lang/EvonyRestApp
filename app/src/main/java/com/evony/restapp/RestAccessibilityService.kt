import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

class RestAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var capsuleView: LinearLayout? = null
    private lateinit var statusText: TextView

    private var isRunning = false
    // 6 March Presets (I, II, III, IV, V, VI) ki screen width ke hisab se exact X-position
    private val presetXRatios = listOf(0.105f, 0.215f, 0.325f, 0.435f, 0.550f, 0.660f)

    private var presetTryIndex = 0
    private var waitingForPresetLoad = false
    private var nextLoopDelayMs = 2200L

    // Scroll aur Busy Cooldown timers
    private var lastScrollTimeMs = 0L
    private var nextScrollIntervalMs = 22000L
    private var scrollDownNext = true
    private var marchBusyUntilMs = 0L

    // Jin rallies ko join nahi karna hai (Alliance Boss, World Boss, aur PvP / Sub City)
    private val blockedTargets = listOf(
        "Alliance Boss",
        "Silver Lionheart",
        "Lionheart",
        "Obsidian",
        "Mica",
        "Cinnabar",
        "World Boss",
        "Behemoth King",
        "Bird of Hurricane",
        "Thunder Scorpion",
        "Scorpion King",
        "Subordinate City",
        "Sub City",
        "Throne",
        "Temple"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val loopRunnable = object : Runnable {
        override fun run() {
            nextLoopDelayMs = Random.nextLong(2100L, 2800L)
            if (isRunning) {
                performGameStep()
            }
            handler.postDelayed(this, nextLoopDelayMs)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        showFloatingCapsule()
        handler.post(loopRunnable)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        isRunning = false
        updateCapsuleUI()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(loopRunnable)
        capsuleView?.let { windowManager?.removeView(it) }
    }

    private fun showFloatingCapsule() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0.72f
            setPadding(dpToPx(12), dpToPx(5), dpToPx(12), dpToPx(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(50).toFloat()
                setColor(Color.parseColor("#CC1E1E1E"))
                setStroke(dpToPx(1), Color.parseColor("#88FFFFFF"))
            }
        }

        statusText = TextView(this).apply {
            text = "OFF"
            setTextColor(Color.parseColor("#FF5252"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }

        container.addView(statusText)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 250
        }

        setupDragAndClick(container, params)
        capsuleView = container
        windowManager?.addView(container, params)
    }

    private fun setupDragAndClick(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { _, event ->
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
                    windowManager?.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = abs(event.rawX - initialTouchX)
                    val dy = abs(event.rawY - initialTouchY)
                    if (dx < 12 && dy < 12) {
                        isRunning = !isRunning
                        presetTryIndex = 0
                        waitingForPresetLoad = false
                        marchBusyUntilMs = 0L
                        updateCapsuleUI()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateCapsuleUI() {
        handler.post {
            if (isRunning) {
                statusText.text = "ON"
                statusText.setTextColor(Color.parseColor("#69F0AE"))
            } else {
                statusText.text = "OFF"
                statusText.setTextColor(Color.parseColor("#FF5252"))
            }
        }
    }

    private fun performGameStep() {
        val root = rootInActiveWindow ?: return
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes)

        val now = System.currentTimeMillis()

        // 1. Stamina Check: Stamina popup aane par khud Use ya Confirm dabayega
        val hasStaminaText = allNodes.any {
            val t = it.text?.toString() ?: ""
            t.contains("Stamina", ignoreCase = true) || t.contains("Replenish", ignoreCase = true)
        }
        if (hasStaminaText) {
            val useBtn = findNodeByExact(allNodes, listOf("Use", "Confirm"))
            if (useBtn != null) {
                clickNode(useBtn)
                return
            }
        }

        // 2. March Screen Check: Preset select karke sirf available general ke saath March dabayega
        val isMarchScreen = allNodes.any {
            val t = it.text?.toString()?.trim() ?: ""
            t.equals("March", ignoreCase = true) || t.contains("Select a Preset", ignoreCase = true)
        }
        if (isMarchScreen) {
            val marchBtn = allNodes.firstOrNull {
                it.text?.toString()?.trim()?.equals("March", ignoreCase = true) == true
            }
            handleMarchWithAvailableGeneral(allNodes, marchBtn)
            return
        } else {
            presetTryIndex = 0
            waitingForPresetLoad = false
        }

        // Agar abhi March/General busy hai toh 10-15 second tak baar-baar Join click na karein
        if (now < marchBusyUntilMs) {
            return
        }

        // 3. Rally Join Check (Alliance Boss, World Boss, aur PvP ko chhodkar)
        val joinCandidates = allNodes.filter {
            val txt = it.text?.toString()?.trim() ?: ""
            txt.equals("Join", ignoreCase = true) && !txt.contains("Auto", ignoreCase = true)
        }

        for (joinBtn in joinCandidates) {
            if (isAllowedMonsterRally(joinBtn, allNodes)) {
                presetTryIndex = 0
                waitingForPresetLoad = false
                clickNode(joinBtn)
                return
            }
        }

        // 4. Agar Alliance War list mein hain aur koi rally join nahi hui, toh 20-25s mein ek baar Scroll karein
        val isAllianceWarList = allNodes.any {
            val txt = it.text?.toString()?.trim() ?: ""
            txt.equals("Alliance War", ignoreCase = true) || txt.contains("Rallying", ignoreCase = true)
        }
        if (isAllianceWarList) {
            if (now - lastScrollTimeMs >= nextScrollIntervalMs) {
                performRallyListScroll(scrollDownNext)
                scrollDownNext = !scrollDownNext
                lastScrollTimeMs = now
                nextScrollIntervalMs = Random.nextLong(20000L, 25000L)
            }
            return
        }

        // 5. Bahar se Alliance War mein entry (Number Badge + Alliance Menu)
        tryEnterAllianceWar(allNodes)
    }

    private fun performRallyListScroll(scrollDown: Boolean) {
        val metrics = resources.displayMetrics
        val centerX = metrics.widthPixels * 0.5f
        val startY = if (scrollDown) metrics.heightPixels * 0.72f else metrics.heightPixels * 0.35f
        val endY = if (scrollDown) metrics.heightPixels * 0.35f else metrics.heightPixels * 0.72f

        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 420L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun tryEnterAllianceWar(allNodes: List<AccessibilityNodeInfo>): Boolean {
        val allianceWarBtn = allNodes.firstOrNull {
            val txt = it.text?.toString()?.trim() ?: ""
            txt.equals("Alliance War", ignoreCase = true) || txt.equals("War", ignoreCase = true)
        }
        if (allianceWarBtn != null) {
            clickNode(allianceWarBtn)
            return true
        }

        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels

        val rallyBadgeNode = allNodes.firstOrNull { node ->
            val txt = node.text?.toString()?.trim() ?: ""
            val num = txt.toIntOrNull()
            if (num != null && num in 1..99) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                rect.centerX() in (screenW * 0.55).toInt()..(screenW * 0.95).toInt() &&
                rect.centerY() in (screenH * 0.65).toInt()..(screenH * 0.92).toInt()
            } else {
                false
            }
        }

        if (rallyBadgeNode != null) {
            clickNode(rallyBadgeNode)
            return true
        }

        val allianceMenuBtn = allNodes.firstOrNull {
            it.text?.toString()?.trim()?.equals("Alliance", ignoreCase = true) == true
        }
        if (allianceMenuBtn != null) {
            clickNode(allianceMenuBtn)
            return true
        }

        return false
    }

    private fun handleMarchWithAvailableGeneral(
        allNodes: List<AccessibilityNodeInfo>,
        marchBtn: AccessibilityNodeInfo?
    ) {
        if (waitingForPresetLoad) {
            if (isPresetSuccessfullyApplied(allNodes)) {
                if (marchBtn != null) {
                    clickNode(marchBtn)
                } else {
                    val metrics = resources.displayMetrics
                    tapAt(metrics.widthPixels * 0.78f, metrics.heightPixels * 0.96f)
                }
                presetTryIndex = 0
                waitingForPresetLoad = false
                return
            } else {
                presetTryIndex++
                waitingForPresetLoad = false
            }
        }

        // Agar sabhi 6 presets check ho gaye aur koi general available nahi mila:
        // Back karke 10 se 15 second ka rest lein taaki baar-baar click na kare
        if (presetTryIndex >= presetXRatios.size) {
            presetTryIndex = 0
            waitingForPresetLoad = false
            val restDuration = Random.nextLong(10000L, 15000L)
            marchBusyUntilMs = System.currentTimeMillis() + restDuration
            performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }

        val metrics = resources.displayMetrics
        val tapX = metrics.widthPixels * presetXRatios[presetTryIndex]

        val anchorNode = allNodes.firstOrNull {
            it.text?.toString()?.contains("Select a Preset", ignoreCase = true) == true
        }

        val tapY = if (anchorNode != null) {
            val anchorRect = Rect()
            anchorNode.getBoundsInScreen(anchorRect)
            (anchorRect.top - dpToPx(42)).toFloat()
        } else {
            metrics.heightPixels * 0.132f
        }

        tapAt(tapX, tapY)
        waitingForPresetLoad = true
        nextLoopDelayMs = 1200L
    }

    private fun isPresetSuccessfullyApplied(allNodes: List<AccessibilityNodeInfo>): Boolean {
        var hasEmptyGeneralText = false
        var hasSelectedTroops = false
        val troopCountRegex = Regex("^([1-9][0-9,]*)\\s*/\\s*([0-9,]+)$")

        for (node in allNodes) {
            val t = node.text?.toString()?.trim() ?: ""
            if (t.isEmpty()) continue

            if (t.contains("Select a Main General", ignoreCase = true) ||
                t.contains("Select General", ignoreCase = true) ||
                t.contains("not available", ignoreCase = true) ||
                t.contains("unavailable", ignoreCase = true) ||
                t.contains("No troops", ignoreCase = true)
            ) {
                hasEmptyGeneralText = true
            }

            if (troopCountRegex.matches(t)) {
                hasSelectedTroops = true
            }
        }

        return !hasEmptyGeneralText && hasSelectedTroops
    }

    private fun isAllowedMonsterRally(
        joinBtn: AccessibilityNodeInfo,
        allNodes: List<AccessibilityNodeInfo>
    ): Boolean {
        val joinRect = Rect()
        joinBtn.getBoundsInScreen(joinRect)
        val rowTop = joinRect.top - dpToPx(85)
        val rowBottom = joinRect.bottom + dpToPx(85)

        val rowTexts = mutableListOf<String>()
        val nodeRect = Rect()

        for (node in allNodes) {
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                node.getBoundsInScreen(nodeRect)
                if (nodeRect.centerY() in rowTop..rowBottom) {
                    rowTexts.add(text)
                }
            }
        }

        val combinedRowText = rowTexts.joinToString(" ")

        for (blocked in blockedTargets) {
            if (combinedRowText.contains(blocked, ignoreCase = true)) {
                return false
            }
        }

        val hasMonsterLevel = rowTexts.any {
            it.contains("Lv.", ignoreCase = true) ||
            it.contains("Lv ", ignoreCase = true) ||
            Regex("Lv\\d+", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }
        if (!hasMonsterLevel) {
            return false
        }

        return true
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        list.add(node)
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), list)
        }
    }

    private fun findNodeByExact(
        nodes: List<AccessibilityNodeInfo>,
        targets: List<String>
    ): AccessibilityNodeInfo? {
        for (target in targets) {
            val match = nodes.firstOrNull {
                it.text?.toString()?.trim()?.equals(target, ignoreCase = true) == true
            }
            if (match != null) return match
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo) {
        if (node.isClickable) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return
        }
        var parent = node.parent
        while (parent != null) {
            if (parent.isClickable) {
                parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            parent = parent.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
        }
    }

    private fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
