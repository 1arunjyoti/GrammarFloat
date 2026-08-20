package app.grammarfloat.pro

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.animation.ValueAnimator
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.math.abs

@Suppress("DEPRECATION")
class GrammarAccessibilityService : AccessibilityService() {

    // ── WindowManager state ──────────────────────────────────────────────────
    private var windowManager: WindowManager? = null
    private var floatingTriggerView: View? = null
    private var windowLayoutParams: WindowManager.LayoutParams? = null
    private var isTriggerVisible = false

    // ── Temporary Session Dismissal state ────────────────────────────────────
    private val temporarilyDismissedPackages = mutableSetOf<String>()
    private var lastPackageName: String? = null
    private var foregroundPackageName: String? = null

    // ── Dismiss Target overlay ───────────────────────────────────────────────
    private var dismissTargetView: View? = null
    private var dismissTargetParams: WindowManager.LayoutParams? = null
    private var isDismissTargetVisible = false
    private var isInDropZone = false

    // ── Tracked accessibility node ───────────────────────────────────────────
    // Holds the currently focused editable node. Must be explicitly recycled
    // whenever it is replaced or the service shuts down.
    private var activeNodeInfo: AccessibilityNodeInfo? = null

    // When true we are waiting for OverlayService to send a replacement broadcast.
    // Do NOT recycle activeNodeInfo while this flag is set.
    private var isAwaitingReplacement = false

    // ── Handler / debounce ───────────────────────────────────────────────────
    private val handler = Handler(Looper.getMainLooper())

    // Reuse a single Runnable to avoid allocation churn — events fire 100s/s.
    private val visibilityUpdateRunnable = Runnable { updateTriggerVisibilitySafely() }

    // Safety reset: if OverlayService is killed without broadcasting, unblock
    // the service automatically after AWAITING_TIMEOUT_MS.
    private val awaitingTimeoutRunnable = Runnable {
        if (isAwaitingReplacement) {
            android.util.Log.w(TAG, "isAwaitingReplacement timed out — resetting")
            isAwaitingReplacement = false
            scheduleVisibilityUpdate()
        }
    }

    // ── Preferences ──────────────────────────────────────────────────────────
    // Cached at onServiceConnected; never re-read per event to avoid I/O on main thread.
    private var sharedPrefs: SharedPreferences? = null
    private var excludedApps = emptySet<String>()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == ExcludedAppsActivity.KEY_EXCLUDED_APPS) {
            excludedApps = prefs.getStringSet(key, emptySet()) ?: emptySet()
            scheduleVisibilityUpdate(immediate = true)
        }
    }

    // ── Broadcast receiver ───────────────────────────────────────────────────
    private var isReceiverRegistered = false

    private val replaceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                // We got an answer — cancel the safety timeout
                handler.removeCallbacks(awaitingTimeoutRunnable)

                when (intent?.action) {
                OverlayService.ACTION_REPLACE_TEXT -> {
                    val replacement = intent.getStringExtra(OverlayService.EXTRA_REPLACEMENT_TEXT)
                    if (!replacement.isNullOrEmpty()) {
                        val node = activeNodeInfo
                        val selectionStart = intent.getIntExtra(OverlayService.EXTRA_SELECTION_START, -1)
                        val selectionEnd = intent.getIntExtra(OverlayService.EXTRA_SELECTION_END, -1)
                        if (
                            node != null &&
                            node.refresh() &&
                            node.isSafeReplacementTarget() &&
                            !isBlockedPackage(foregroundPackageName)
                        ) {
                            val currentText = node.text?.toString()
                            val replacementText = if (
                                currentText != null &&
                                selectionStart >= 0 &&
                                selectionEnd > selectionStart &&
                                selectionEnd <= currentText.length
                            ) {
                                currentText.substring(0, selectionStart) + replacement +
                                        currentText.substring(selectionEnd)
                            } else {
                                replacement
                            }
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    replacementText
                                )
                            }
                            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            // Refresh so subsequent taps see the corrected text.
                            node.refresh()
                        }
                    }
                    isAwaitingReplacement = false
                    // Re-evaluate visibility now that the overlay is gone
                    scheduleVisibilityUpdate()
                }
                OverlayService.ACTION_CANCEL_TEXT -> {
                    isAwaitingReplacement = false
                    scheduleVisibilityUpdate()
                    }
                }
            } catch (e: Exception) {
                // A host app can invalidate an accessibility node while the
                // result broadcast is being delivered. Do not kill the service.
                android.util.Log.e(TAG, "Failed to handle replacement broadcast", e)
                isAwaitingReplacement = false
                recycleActiveNode()
                scheduleVisibilityUpdate()
            }
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // Lifecycle
    // ────────────────────────────────────────────────────────────────────────

    override fun onServiceConnected() {
        super.onServiceConnected()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        // Load prefs once here; listener handles updates.
        sharedPrefs = getSharedPreferences(ExcludedAppsActivity.PREFS_NAME, Context.MODE_PRIVATE)
            .also { prefs ->
                excludedApps = prefs.getStringSet(ExcludedAppsActivity.KEY_EXCLUDED_APPS, emptySet())
                    ?: emptySet()
                prefs.registerOnSharedPreferenceChangeListener(prefsListener)
            }

        // Preload saved pill position into the params so the first createFloatingTrigger()
        // call can just read from windowLayoutParams instead of hitting disk again.
        windowLayoutParams = buildLayoutParams()

        val filter = IntentFilter().apply {
            addAction(OverlayService.ACTION_REPLACE_TEXT)
            addAction(OverlayService.ACTION_CANCEL_TEXT)
        }
        // RECEIVER_EXPORTED is required to receive broadcasts from OverlayService.
        // The broadcast is already restricted to our package via setPackage().
        ContextCompat.registerReceiver(this, replaceReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        isReceiverRegistered = true

        android.util.Log.i(TAG, "Service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            foregroundPackageName = event.packageName?.toString() ?: foregroundPackageName

            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_FOCUSED -> handleFocusEvent(event)

                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                    // event.source is a new pooled reference each call — recycle if we don't keep it.
                    val node = event.source
                    if (node != null && node.isEligibleInputNode()) {
                        setActiveNode(node)
                    } else {
                        node?.recycle()
                        if (!isAwaitingReplacement) {
                            recycleActiveNode()
                        }
                    }
                }
                // TYPE_WINDOW_STATE_CHANGED / TYPE_WINDOW_CONTENT_CHANGED:
                // No node access needed — just let the debounced runnable re-evaluate visibility.
            }

            scheduleVisibilityUpdate()
        } catch (e: Exception) {
            // Accessibility providers are third-party processes and can return
            // stale or malformed nodes. Never let one event disable this service.
            android.util.Log.e(TAG, "Failed to process accessibility event", e)
            if (!isAwaitingReplacement) {
                recycleActiveNode()
            }
            hideFloatingTrigger()
        }
    }

    override fun onInterrupt() {
        // Temporary interruption (e.g. incoming call). The service stays alive.
        // Only hide the pill so it is not stuck on screen; do NOT destroy state.
        hideFloatingTrigger()
    }

    override fun onDestroy() {
        super.onDestroy()

        android.util.Log.i(TAG, "Service destroyed")

        // 1. Cancel all pending callbacks first so nothing fires after cleanup.
        handler.removeCallbacks(visibilityUpdateRunnable)
        handler.removeCallbacks(awaitingTimeoutRunnable)
        hideDismissTarget()

        // 2. Unregister the broadcast receiver.
        if (isReceiverRegistered) {
            try { unregisterReceiver(replaceReceiver) } catch (_: Exception) {}
            isReceiverRegistered = false
        }

        // 3. Unregister prefs listener and clear reference.
        sharedPrefs?.unregisterOnSharedPreferenceChangeListener(prefsListener)
        sharedPrefs = null

        // 4. Remove the floating pill from the window manager.
        hideAndDestroyFloatingTrigger()

        // 5. Recycle the accessibility node.
        isAwaitingReplacement = false
        recycleActiveNode()
    }

    // ────────────────────────────────────────────────────────────────────────
    // Event handling
    // ────────────────────────────────────────────────────────────────────────

    /**
     * TYPE_VIEW_FOCUSED: determine which editable node (if any) now has input focus.
     *
     * We prefer [rootInActiveWindow.findFocus] because event source can be stale or
     * refer to a non-input focus node. event.source is used only as a fallback.
     */
    private fun handleFocusEvent(event: AccessibilityEvent) {
        val windowFocus = try {
            rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (_: Exception) { null }

        when {
            windowFocus != null && windowFocus.isEligibleInputNode() -> {
                // Recycle event.source only if it is a distinct object to avoid double-recycle.
                val eventNode = event.source
                if (eventNode != null && eventNode !== windowFocus) {
                    eventNode.recycle()
                } else if (eventNode === windowFocus) {
                    // Both references point to the same pooled slot — just use windowFocus;
                    // do NOT recycle eventNode, or we'd invalidate the object we're keeping.
                }
                setActiveNode(windowFocus)
            }
            else -> {
                windowFocus?.recycle()
                val eventNode = event.source
                if (eventNode != null && eventNode.isEligibleInputNode()) {
                    setActiveNode(eventNode)
                } else {
                    eventNode?.recycle()
                    if (!isAwaitingReplacement) {
                        recycleActiveNode()
                    }
                }
            }
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // Node management
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Safely swap the active node reference.
     *
     * AccessibilityNodeInfo objects are pooled. Rules:
     * - Always recycle the old reference when replacing, unless [isAwaitingReplacement].
     * - If [newNode] is the **same pooled slot** as [activeNodeInfo] (identity check),
     *   recycle [newNode] instead (the caller gave us a duplicate reference to a node
     *   we already own — keeping both would cause a double-free later).
     */
    private fun setActiveNode(newNode: AccessibilityNodeInfo) {
        if (activeNodeInfo === newNode) {
            // Duplicate reference to the same underlying node — recycle the extra copy.
            newNode.recycle()
            return
        }
        activeNodeInfo?.recycle()
        activeNodeInfo = newNode
    }

    private fun recycleActiveNode() {
        activeNodeInfo?.recycle()
        activeNodeInfo = null
    }

    private fun AccessibilityNodeInfo.isEligibleInputNode(): Boolean {
        return isEditable &&
                isFocused &&
                !isSensitiveInputNode() &&
                !isBlockedPackage(packageName?.toString())
    }

    private fun AccessibilityNodeInfo.isSafeReplacementTarget(): Boolean {
        return isEditable &&
                !isSensitiveInputNode() &&
                !isBlockedPackage(packageName?.toString())
    }

    private fun isBlockedPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return excludedApps.contains(packageName) || isSecuritySensitivePackage(packageName)
    }

    private fun isSecuritySensitivePackage(packageName: String): Boolean {
        if (SECURITY_SENSITIVE_PACKAGES.contains(packageName) ||
            SECURITY_SENSITIVE_PACKAGE_PREFIXES.any { packageName.startsWith(it) }
        ) {
            return true
        }

        // Financial and credential apps commonly use descriptive package names,
        // but they are not all known at build time. Treat matching package
        // segments as protected to avoid placing the trigger over them.
        val packageSegments = packageName.lowercase().split('.')
        return packageSegments.any { it in SECURITY_SENSITIVE_PACKAGE_SEGMENTS }
    }

    private fun AccessibilityNodeInfo.isSensitiveInputNode(): Boolean {
        if (isPassword) return true

        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val inputVariation = inputType and InputType.TYPE_MASK_VARIATION
        val isTextPassword = inputClass == InputType.TYPE_CLASS_TEXT &&
                inputVariation in TEXT_PASSWORD_VARIATIONS
        val isNumberPassword = inputClass == InputType.TYPE_CLASS_NUMBER &&
                inputVariation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        if (isTextPassword || isNumberPassword) return true

        val fieldMarker = listOfNotNull(viewIdResourceName, hintText?.toString())
            .joinToString(" ")
            .lowercase()
        if (fieldMarker.isBlank()) return false

        val normalizedMarker = fieldMarker.replace(Regex("[^a-z0-9]+"), " ").trim()
        val compactMarker = normalizedMarker.replace(" ", "")
        return SENSITIVE_FIELD_MARKERS.any { marker ->
            normalizedMarker.contains(marker) || compactMarker.contains(marker.replace(" ", ""))
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // Trigger visibility
    // ────────────────────────────────────────────────────────────────────────

    /** Schedule the debounced visibility update. Pass immediate=true to skip the delay. */
    private fun scheduleVisibilityUpdate(immediate: Boolean = false) {
        handler.removeCallbacks(visibilityUpdateRunnable)
        if (immediate) {
            handler.post(visibilityUpdateRunnable)
        } else {
            handler.postDelayed(visibilityUpdateRunnable, DEBOUNCE_MS)
        }
    }

    private fun updateTriggerVisibilitySafely() {
        try {
            updateTriggerVisibility()
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to update trigger visibility", e)
            hideFloatingTrigger()
        }
    }

    private fun updateTriggerVisibility() {
        activeNodeInfo?.let { node ->
            if (!node.refresh() || !node.isEligibleInputNode()) {
                if (!isAwaitingReplacement) {
                    recycleActiveNode()
                }
            }
        }

        val activePkg = activeNodeInfo?.packageName?.toString()
        val currentPkg = activePkg ?: foregroundPackageName

        // Track package changes — if user switches apps, clear previous package's temporary dismissal
        if (currentPkg != null && currentPkg != lastPackageName) {
            if (lastPackageName != null) {
                temporarilyDismissedPackages.remove(lastPackageName)
            }
            lastPackageName = currentPkg
        }

        val isKeyboardOpen = isKeyboardVisible()

        // If keyboard closes, reset temporary dismissal for current package so it re-appears next typing session
        if (!isKeyboardOpen && currentPkg != null && temporarilyDismissedPackages.contains(currentPkg)) {
            temporarilyDismissedPackages.remove(currentPkg)
        }

        val isBlocked = isBlockedPackage(activePkg) || isBlockedPackage(foregroundPackageName)
        val isTemporarilyDismissed = currentPkg != null && temporarilyDismissedPackages.contains(currentPkg)

        if (isKeyboardOpen && activeNodeInfo != null && !isBlocked && !isTemporarilyDismissed) {
            showFloatingTrigger()
        } else {
            hideFloatingTrigger()
        }
    }

    private fun isKeyboardVisible(): Boolean {
        return try {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        } catch (_: Exception) {
            false
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // Floating trigger: create / show / hide
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Build fresh WindowManager.LayoutParams, reading saved position from prefs.
     * Called once in [onServiceConnected] and again whenever the view needs recreation.
     */
    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val prefs = getSharedPreferences(ExcludedAppsActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val dm = resources.displayMetrics
        val screenWidth = dm.widthPixels
        val margin = (8 * dm.density).toInt()

        val rawX = prefs.getInt(PREF_TRIGGER_X, DEFAULT_TRIGGER_X)
        val rawY = prefs.getInt(PREF_TRIGGER_Y, DEFAULT_TRIGGER_Y)

        val pillCenterX = rawX + TRIGGER_SIZE_PX / 2
        val snappedX = if (pillCenterX < screenWidth / 2) {
            margin
        } else {
            screenWidth - TRIGGER_SIZE_PX - margin
        }

        return WindowManager.LayoutParams(
            TRIGGER_SIZE_PX, TRIGGER_SIZE_PX,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = snappedX
            y = rawY
        }
    }

    private fun snapToEdge(params: WindowManager.LayoutParams) {
        val wm = windowManager ?: return
        val view = floatingTriggerView ?: return
        val dm = resources.displayMetrics
        val screenWidth = dm.widthPixels
        val screenHeight = dm.heightPixels
        val pillWidth = view.width.takeIf { it > 0 } ?: TRIGGER_SIZE_PX
        val pillHeight = view.height.takeIf { it > 0 } ?: TRIGGER_SIZE_PX

        val margin = (8 * dm.density).toInt()
        val pillCenterX = params.x + pillWidth / 2
        val targetX = if (pillCenterX < screenWidth / 2) {
            margin
        } else {
            screenWidth - pillWidth - margin
        }

        val minY = (50 * dm.density).toInt()
        val maxY = screenHeight - pillHeight - (60 * dm.density).toInt()
        val targetY = params.y.coerceIn(minY, maxY)

        val startX = params.x
        val startY = params.y

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                params.x = (startX + (targetX - startX) * fraction).toInt()
                params.y = (startY + (targetY - startY) * fraction).toInt()
                try {
                    wm.updateViewLayout(view, params)
                } catch (_: Exception) {}
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    getSharedPreferences(ExcludedAppsActivity.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(PREF_TRIGGER_X, targetX)
                        .putInt(PREF_TRIGGER_Y, targetY)
                        .apply()
                }
            })
        }
        animator.start()
    }

    /**
     * Create a fresh [ImageView] pill and attach a drag/tap touch listener.
     *
     * Must be called whenever the previous view has been removed from WindowManager,
     * because a removed View **cannot** be re-added — Android will throw BadTokenException.
     */
    private fun dismissForCurrentSession() {
        val pkg = activeNodeInfo?.packageName?.toString() ?: lastPackageName
        if (!pkg.isNullOrEmpty()) {
            temporarilyDismissedPackages.add(pkg)
        }
        hideDismissTarget()
        hideFloatingTrigger()
        Toast.makeText(
            applicationContext,
            getString(R.string.floating_button_dismissed_temp),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun buildDismissTargetParams(): WindowManager.LayoutParams {
        val density = resources.displayMetrics.density
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (60 * density).toInt() // 60dp margin from bottom
        }
    }

    private fun showDismissTarget() {
        if (isDismissTargetVisible || windowManager == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }

        if (dismissTargetView == null) {
            val inflater = LayoutInflater.from(this)
            dismissTargetView = inflater.inflate(R.layout.overlay_dismiss_target, null)
        }

        if (dismissTargetParams == null) {
            dismissTargetParams = buildDismissTargetParams()
        }

        updateDismissTargetUI(active = false)

        try {
            windowManager?.addView(dismissTargetView, dismissTargetParams)
            isDismissTargetVisible = true
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to show dismiss target overlay", e)
            dismissTargetView = null
            isDismissTargetVisible = false
        }
    }

    private fun updateDismissTargetUI(active: Boolean) {
        val target = dismissTargetView ?: return
        if (active) {
            target.setBackgroundResource(R.drawable.bg_dismiss_target_active)
            target.animate().scaleX(1.25f).scaleY(1.25f).setDuration(100).start()
        } else {
            target.setBackgroundResource(R.drawable.bg_dismiss_target)
            target.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
        }
    }

    private fun hideDismissTarget() {
        if (!isDismissTargetVisible || windowManager == null) return
        val view = dismissTargetView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        } finally {
            isDismissTargetVisible = false
            dismissTargetView = null
            dismissTargetParams = null
            isInDropZone = false
        }
    }

    private fun checkDropZone(rawX: Float, rawY: Float): Boolean {
        val dm = resources.displayMetrics
        val density = dm.density
        val screenWidth = dm.widthPixels.toFloat()
        val screenHeight = dm.heightPixels.toFloat()

        // Center of the dismiss target at bottom of screen
        val targetCenterX = screenWidth / 2f
        val targetCenterY = screenHeight - (100f * density)

        // Drop zone radius (140dp)
        val dropRadius = 140f * density

        // Check distance from touch point (rawX, rawY) to dismiss target center
        val dxTouch = rawX - targetCenterX
        val dyTouch = rawY - targetCenterY
        if ((dxTouch * dxTouch + dyTouch * dyTouch) <= (dropRadius * dropRadius)) {
            return true
        }

        // Check distance from floating pill center to dismiss target center
        val params = windowLayoutParams
        if (params != null) {
            val pillCenterX = params.x + (TRIGGER_SIZE_PX / 2f)
            val pillCenterY = params.y + (TRIGGER_SIZE_PX / 2f)
            val dxPill = pillCenterX - targetCenterX
            val dyPill = pillCenterY - targetCenterY
            if ((dxPill * dxPill + dyPill * dyPill) <= (dropRadius * dropRadius)) {
                return true
            }
        }

        return false
    }

    /**
     * Create a fresh [ImageView] pill and attach a drag/tap touch listener.
     *
     * Must be called whenever the previous view has been removed from WindowManager,
     * because a removed View **cannot** be re-added — Android will throw BadTokenException.
     */
    private fun createFloatingTrigger() {
        // windowLayoutParams is always pre-built in onServiceConnected().
        // On retry paths, we preserve the existing params (including the current
        // x/y position the user dragged to) rather than re-reading from disk.
        val existingParams = windowLayoutParams
        if (existingParams == null) {
            windowLayoutParams = buildLayoutParams()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        floatingTriggerView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher_round)
            setBackgroundResource(android.R.color.transparent)
            setPadding(8, 8, 8, 8)
            contentDescription = "Grammar check button"

            var initialX = 0
            var initialY = 0
            var initialTouchX = 0f
            var initialTouchY = 0f
            var isDragging = false

            setOnTouchListener { _, event ->
                val params = windowLayoutParams ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDragging = false
                        isInDropZone = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                            showDismissTarget()
                        }
                        if (isDragging && isTriggerVisible) {
                            params.x = initialX + dx.toInt()
                            params.y = initialY + dy.toInt()
                            try {
                                windowManager?.updateViewLayout(floatingTriggerView, params)
                            } catch (_: Exception) {
                                // View may have been detached between events
                            }

                            val inZone = checkDropZone(event.rawX, event.rawY)
                            if (inZone != isInDropZone) {
                                isInDropZone = inZone
                                updateDismissTargetUI(active = isInDropZone)
                                if (isInDropZone) {
                                    try {
                                        floatingTriggerView?.performHapticFeedback(
                                            HapticFeedbackConstants.KEYBOARD_TAP
                                        )
                                    } catch (_: Exception) {}
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val droppedInZone = isInDropZone || checkDropZone(event.rawX, event.rawY)
                        hideDismissTarget()

                        when {
                            droppedInZone -> {
                                isInDropZone = false
                                windowLayoutParams?.apply {
                                    x = initialX
                                    y = initialY
                                }
                                dismissForCurrentSession()
                            }
                            isDragging -> {
                                snapToEdge(params)
                            }
                            else -> {
                                onTriggerClicked()
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        hideDismissTarget()
                        isDragging = false
                        isInDropZone = false
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun showFloatingTrigger() {
        // Re-check at the final overlay-creation boundary. Accessibility events
        // can arrive out of order when the foreground app changes.
        val activePackage = activeNodeInfo?.packageName?.toString()
        if (isBlockedPackage(activePackage) || isBlockedPackage(foregroundPackageName)) {
            hideFloatingTrigger()
            return
        }

        if (isTriggerVisible) return
        if (windowManager == null) return

        // Guard: overlay permission may have been revoked at runtime.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }

        // A removed View cannot be re-added — always work with a fresh instance.
        if (floatingTriggerView == null) {
            createFloatingTrigger()
        }

        try {
            windowManager!!.addView(floatingTriggerView, windowLayoutParams)
            isTriggerVisible = true
        } catch (e: Exception) {
            android.util.Log.e(TAG, "addView failed — recreating trigger and retrying", e)
            // The view object may be in a bad state. Recreate and try once more.
            floatingTriggerView = null
            try {
                createFloatingTrigger()
                windowManager!!.addView(floatingTriggerView, windowLayoutParams)
                isTriggerVisible = true
            } catch (e2: Exception) {
                android.util.Log.e(TAG, "Retry addView also failed", e2)
            }
        }
    }

    /**
     * Remove the trigger from the window. Nulls [floatingTriggerView] because Android
     * disallows re-adding a View that has been removed from a WindowManager session.
     */
    private fun hideFloatingTrigger() {
        if (!isTriggerVisible || windowManager == null) return
        val view = floatingTriggerView ?: return
        try {
            windowManager!!.removeView(view)
        } catch (_: Exception) {
            // View was already detached — safe to ignore
        } finally {
            isTriggerVisible = false
            floatingTriggerView = null  // Must recreate before next addView
        }
    }

    /** Full teardown for [onDestroy] — also nulls windowManager and params. */
    private fun hideAndDestroyFloatingTrigger() {
        hideDismissTarget()
        hideFloatingTrigger()
        windowLayoutParams = null
        windowManager = null
    }

    // ────────────────────────────────────────────────────────────────────────
    // Trigger tap
    // ────────────────────────────────────────────────────────────────────────

    private fun onTriggerClicked() {
        val node = activeNodeInfo
        if (
            node == null ||
            !node.refresh() ||
            !node.isEligibleInputNode() ||
            isBlockedPackage(foregroundPackageName)
        ) {
            if (!isAwaitingReplacement) {
                recycleActiveNode()
            }
            hideFloatingTrigger()
            return
        }

        val text = node.text?.toString()
        if (text.isNullOrBlank()) return

        val selectionStart = node.textSelectionStart
        val selectionEnd = node.textSelectionEnd
        val hasSelection = selectionStart >= 0 &&
                selectionEnd > selectionStart &&
                selectionEnd <= text.length
        val textToCheck = if (hasSelection) text.substring(selectionStart, selectionEnd) else text
        if (textToCheck.isBlank()) return

        // Block node recycling until OverlayService responds.
        isAwaitingReplacement = true

        // Safety net: if OverlayService never responds (killed by OS), reset after timeout.
        handler.removeCallbacks(awaitingTimeoutRunnable)
        handler.postDelayed(awaitingTimeoutRunnable, AWAITING_TIMEOUT_MS)

        val intent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_TEXT, textToCheck)
            putExtra(OverlayService.EXTRA_FROM_ACCESSIBILITY, true)
            putExtra(OverlayService.EXTRA_SOURCE_PACKAGE, node.packageName?.toString())
            if (hasSelection) {
                putExtra(OverlayService.EXTRA_SELECTION_START, selectionStart)
                putExtra(OverlayService.EXTRA_SELECTION_END, selectionEnd)
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Failed to start OverlayService", e)
            handler.removeCallbacks(awaitingTimeoutRunnable)
            isAwaitingReplacement = false
        }
    }

    // ────────────────────────────────────────────────────────────────────────
    // Constants
    // ────────────────────────────────────────────────────────────────────────

    private companion object {
        const val TAG = "GrammarAccessibility"
        const val DEBOUNCE_MS = 150L
        const val AWAITING_TIMEOUT_MS = 60_000L
        const val TRIGGER_SIZE_PX = 100
        const val DEFAULT_TRIGGER_X = 1000
        const val DEFAULT_TRIGGER_Y = 1500
        const val PREF_TRIGGER_X = "trigger_x"
        const val PREF_TRIGGER_Y = "trigger_y"
        val TEXT_PASSWORD_VARIATIONS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )
        val SENSITIVE_FIELD_MARKERS = listOf(
            "password",
            "passcode",
            "pin",
            "cvv",
            "cvc",
            "security code",
            "card number",
            "credit card",
            "debit card",
            "expiration",
            "expiry"
        )
        val SECURITY_SENSITIVE_PACKAGES = setOf(
            "com.google.android.apps.authenticator2",
            "com.microsoft.msa.authenticator",
            "com.authy.authy",
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.coinbase.android",
            "com.binance.dev",
            "com.robinhood.android",
            "in.org.npci.upiapp"
        )
        val SECURITY_SENSITIVE_PACKAGE_PREFIXES = listOf(
            "com.chase",
            "com.bankofamerica",
            "com.wellsfargo",
            "com.citi",
            "com.capitalone",
            "com.usaa",
            "com.ally",
            "com.sofi",
            "com.discover",
            "com.americanexpress"
        )
        val SECURITY_SENSITIVE_PACKAGE_SEGMENTS = setOf(
            "bank", "banking", "payment", "payments", "pay", "upi",
            "wallet", "finance", "financial", "fintech", "credit",
            "debit", "authenticator", "authentication", "auth", "otp",
            "password", "passwords", "passkey", "credential", "credentials",
            "2fa", "mfa", "secure"
        )
    }
}
