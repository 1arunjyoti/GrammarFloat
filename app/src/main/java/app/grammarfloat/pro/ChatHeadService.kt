package app.grammarfloat.pro

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Owns the Messenger-style draggable head opened by the Quick Settings tile. */
class ChatHeadService : Service() {
    private var headSize = 0
    private var windowManager: WindowManager? = null
    private var head: ImageView? = null
    private var params: WindowManager.LayoutParams? = null
    private var dismissTarget: View? = null
    private var dismissParams: WindowManager.LayoutParams? = null
    private var windowOpen = false
    private var previousX = 0
    private var previousY = 0
    private var inDropZone = false
    private var stateReceiverRegistered = false
    private var headAnimator: ValueAnimator? = null
    private val windowStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_WINDOW_BOUNDS && windowOpen) {
                val windowRight = intent.getIntExtra(EXTRA_WINDOW_X, 0) +
                    intent.getIntExtra(EXTRA_WINDOW_WIDTH, 0)
                val windowTop = intent.getIntExtra(EXTRA_WINDOW_Y, 0)
                val headView = head ?: return
                animateHeadTo(windowRight - headView.width / 2, windowTop - headView.height / 2)
            } else if (intent?.action == ACTION_WINDOW_CLOSED) {
                windowOpen = false
                animateHeadTo(previousX, previousY)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        headSize = 48.dp
        ContextCompat.registerReceiver(this, windowStateReceiver, IntentFilter().apply {
            addAction(ACTION_WINDOW_CLOSED)
            addAction(ACTION_WINDOW_BOUNDS)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        stateReceiverRegistered = true
        startForeground(NOTIFICATION_ID, notification())
        if (Settings.canDrawOverlays(this)) showHead()
        else stopSelf()
    }

    private fun showHead() {
        windowManager = getSystemService(WindowManager::class.java)
        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_edit)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(98, 0, 238))
            }
            setPadding(22, 22, 22, 22)
        }
        val layoutParams = WindowManager.LayoutParams(
            headSize, headSize,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - headSize
            y = 180.dp
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (windowOpen) return@setOnTouchListener true
                    downX = event.rawX; downY = event.rawY
                    startX = layoutParams.x; startY = layoutParams.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (windowOpen) return@setOnTouchListener true
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!isDragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        isDragging = true
                        showDismissTarget()
                    }
                    if (!isDragging) return@setOnTouchListener true
                    layoutParams.x = startX + dx.toInt()
                    layoutParams.y = startY + dy.toInt()
                    windowManager?.updateViewLayout(view, layoutParams)
                    val active = checkDropZone(event.rawX, event.rawY)
                    if (active != inDropZone) {
                        inDropZone = active
                        updateDismissTargetUI(active)
                        if (active) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (windowOpen) {
                        sendBroadcast(Intent(ACTION_CLOSE_WINDOW).setPackage(packageName))
                        return@setOnTouchListener true
                    }
                    val targetHit = inDropZone || checkDropZone(event.rawX, event.rawY)
                    hideDismissTarget()
                    inDropZone = false
                    if (targetHit) {
                        stopSelf()
                    } else if (kotlin.math.hypot(event.rawX - downX, event.rawY - downY) < 16.dp) {
                        previousX = layoutParams.x
                        previousY = layoutParams.y
                        windowOpen = true
                        try {
                            startActivity(Intent(this, ManualCheckActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            })
                        } catch (e: Exception) {
                            windowOpen = false
                            android.util.Log.e(TAG, "Failed to open manual checker", e)
                        }
                    } else {
                        val screenWidth = resources.displayMetrics.widthPixels
                        layoutParams.x = if (layoutParams.x + view.width / 2 < screenWidth / 2) 0 else screenWidth - view.width
                        windowManager?.updateViewLayout(view, layoutParams)
                    }
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    hideDismissTarget()
                    inDropZone = false
                    isDragging = false
                    true
                }
                else -> false
            }
        }
        head = view; params = layoutParams
        try {
            windowManager?.addView(view, layoutParams)
        } catch (e: Exception) {
            view.setOnTouchListener(null)
            head = null
            params = null
            android.util.Log.e(TAG, "Failed to add chat head", e)
            stopSelf()
        }
    }

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Chat head", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_edit)
            .setContentTitle(getString(R.string.quick_settings_tile_label))
            .setContentText("Chat head is active")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        headAnimator?.cancel()
        headAnimator = null
        if (stateReceiverRegistered) {
            unregisterReceiver(windowStateReceiver)
            stateReceiverRegistered = false
        }
        hideDismissTarget()
        head?.let { view ->
            view.animate().cancel()
            view.setOnTouchListener(null)
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        head = null
        params = null
        windowManager = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    private fun showDismissTarget() {
        if (dismissTarget != null) return
        val target = LayoutInflater.from(this).inflate(R.layout.overlay_dismiss_target, null)
        val targetLayout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 60.dp
        }
        dismissTarget = target
        dismissParams = targetLayout
        updateDismissTargetUI(false)
        try {
            windowManager?.addView(target, targetLayout)
        } catch (e: Exception) {
            dismissTarget = null
            dismissParams = null
            android.util.Log.e(TAG, "Failed to add dismiss target", e)
        }
    }

    private fun hideDismissTarget() {
        dismissTarget?.let { target ->
            target.animate().cancel()
            try {
                windowManager?.removeView(target)
            } catch (_: Exception) {
            }
        }
        dismissTarget = null
        dismissParams = null
        inDropZone = false
    }

    private fun updateDismissTargetUI(active: Boolean) {
        val target = dismissTarget ?: return
        target.setBackgroundResource(if (active) R.drawable.bg_dismiss_target_active else R.drawable.bg_dismiss_target)
        target.animate().scaleX(if (active) 1.25f else 1f).scaleY(if (active) 1.25f else 1f).setDuration(100).start()
    }

    private fun checkDropZone(rawX: Float, rawY: Float): Boolean {
        val density = resources.displayMetrics.density
        val centerX = resources.displayMetrics.widthPixels / 2f
        val centerY = resources.displayMetrics.heightPixels - 100f * density
        val radius = 140f * density
        if (kotlin.math.hypot(rawX - centerX, rawY - centerY) <= radius) return true
        val current = params ?: return false
        return kotlin.math.hypot(
            current.x + 28.dp - centerX,
            current.y + 28.dp - centerY
        ) <= radius
    }

    private fun animateHeadTo(targetX: Int, targetY: Int) {
        val view = head ?: return
        val layoutParams = params ?: return
        headAnimator?.cancel()
        val startX = layoutParams.x
        val startY = layoutParams.y
        headAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                if (head !== view || params !== layoutParams) {
                    cancel()
                    return@addUpdateListener
                }
                val fraction = animator.animatedValue as Float
                layoutParams.x = (startX + (targetX - startX) * fraction).toInt()
                layoutParams.y = (startY + (targetY - startY) * fraction).toInt()
                try {
                    windowManager?.updateViewLayout(view, layoutParams)
                } catch (_: Exception) {
                    cancel()
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (headAnimator === this@apply) headAnimator = null
                }
            })
            start()
        }
    }

    companion object {
        private const val TAG = "ChatHeadService"
        private const val CHANNEL_ID = "chat_head_service"
        private const val NOTIFICATION_ID = 2002
        const val ACTION_CLOSE_WINDOW = "app.grammarfloat.pro.CLOSE_MANUAL_WINDOW"
        const val ACTION_WINDOW_CLOSED = "app.grammarfloat.pro.MANUAL_WINDOW_CLOSED"
        const val ACTION_WINDOW_BOUNDS = "app.grammarfloat.pro.MANUAL_WINDOW_BOUNDS"
        const val EXTRA_WINDOW_X = "window_x"
        const val EXTRA_WINDOW_Y = "window_y"
        const val EXTRA_WINDOW_WIDTH = "window_width"
    }
}
