package com.attoai.app.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.launch
import com.attoai.app.AttoRuntime
import com.attoai.app.core.FloatingOrbSnapMath
import com.attoai.app.core.OrbDismissMath
import com.attoai.app.core.OrbMotionSpec
import com.attoai.app.core.OrbOverlayPolicy
import com.attoai.app.ui.AttoTheme
import com.attoai.app.ui.VoiceOrb
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import java.util.Calendar
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Foreground service displaying the Sapphire Floating Voice Orb over Maps/other apps.
 * Uses native MotionEvent.rawX/rawY touch handling on a wrapper container so dragging never jitters
 * or conflicts with Compose tap gestures, with 16dp edge snap, BYD AC dock safe-area clamping,
 * 400ms long-press Quick Panel, double-tap Mute, and Night Auto-Dim (70%).
 *
 * Motion edition: the orb tilts with the finger and collapses slightly while dragged, then springs
 * back into the nearest edge over 220ms (OrbMotionSpec.SNAP_BACK_MS) instead of teleporting.
 */
class FloatingOrbService : LifecycleService(), SavedStateRegistryOwner {

    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private var rootContainer: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rateLimitObserverStarted = false


    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        enterForeground()
        if (AttoRuntime.get(this).settingsStore.orbDismissed) {
            // Closed by the user (drag-to-close / notification button): a STICKY restart must not
            // bring the orb back. Opening attoAI again clears this flag.
            isRunning = false
            stopSelf()
            return
        }
        if (Settings.canDrawOverlays(this)) {
            isRunning = true
            attachOrb()
        } else {
            stopSelf()
        }
    }

    /**
     * Promotes the service with the specialUse type. On Android 14+ startForeground without a
     * matching type throws, and a SecurityException here used to take the whole app down on
     * first launch, so the overlay still attaches even if the system refuses the promotion.
     */
    private fun enterForeground() {
        val notification = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }
    }

    /**
     * Closes attoAI from the orb itself (drag the orb into the bottom strip, or use the
     * notification action). The overlay switch is turned off first so nothing restarts the orb,
     * then the process ends so the whole program closes rather than lingering in the background.
     */
    private fun dismissProgram() {
        runCatching { AttoRuntime.get(this).settingsStore.markOrbDismissed() }
        isRunning = false
        Toast.makeText(this, "ปิด attoAI แล้ว — เปิดใหม่ได้จากไอคอนแอป", Toast.LENGTH_SHORT).show()
        stopSelf()
        // A fresh Handler is required: onDestroy() clears this service's mainHandler queue, which
        // would cancel a kill posted there.
        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 400L)
    }

    /**
     * Kept sticky so the orb survives being backgrounded, task-switched or reaped by the system:
     * Android re-creates the service and we simply re-attach the overlay view.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_DISMISS) {
            dismissProgram()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_APP_VISIBILITY) {
            applyOverlayVisibility()
            return START_STICKY
        }
        if (!Settings.canDrawOverlays(this) || AttoRuntime.get(this).settingsStore.orbDismissed) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (rootContainer == null) attachOrb()
        isRunning = true
        observeRateLimitNotice()
        return START_STICKY
    }

    /** Mirror the rate-limit countdown into the notification so it is visible while backgrounded. */
    private fun observeRateLimitNotice() {
        if (rateLimitObserverStarted) return
        rateLimitObserverStarted = true
        lifecycleScope.launch {
            AttoRuntime.get(this@FloatingOrbService).rateLimitNotice.collect { text ->
                runCatching {
                    val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    mgr.notify(NOTIF_ID, buildNotification(text))
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOrb() {
        val runtime = AttoRuntime.get(this)
        val dm = resources.displayMetrics
        val density = dm.density
        val orbHitPx = (74 * density).roundToInt()
        val edgeMarginPx = (16 * density).roundToInt()
        val topMinPx = (24 * density).roundToInt()
        val dockSafeBottomPx = (96 * density).roundToInt() // safe area above BYD AC bar
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.coerceAtLeast((8 * density).roundToInt())

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - orbHitPx - edgeMarginPx
            y = (dm.heightPixels * 0.45f).roundToInt()
        }
        params = lp

        // Drag feedback targets shared with the Compose orb (tilt follows the finger)
        val dragTiltTarget = mutableStateOf(0f)
        val dragCollapseTarget = mutableStateOf(0f)
        // Drag the orb into the bottom strip to close attoAI.
        val dismissArmed = mutableStateOf(false)
        val dismissZoneTopPx = OrbDismissMath.zoneTopPx(dm.heightPixels, dockSafeBottomPx)

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@FloatingOrbService)
            setViewTreeSavedStateRegistryOwner(this@FloatingOrbService)
            setContent {
                val state by runtime.orbState.collectAsState()
                val cfg by runtime.settings.collectAsState()
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val isNight = cfg.nightAutoDim && (hour >= 20 || hour < 6)
                val visualDp = if (cfg.compactMapsMode) 40.dp else 64.dp
                val tilt by animateFloatAsState(
                    targetValue = dragTiltTarget.value,
                    animationSpec = tween(durationMillis = 140),
                    label = "orb_overlay_tilt"
                )
                val collapse by animateFloatAsState(
                    targetValue = dragCollapseTarget.value,
                    animationSpec = tween(durationMillis = 140),
                    label = "orb_overlay_collapse"
                )

                AttoTheme {
                    // Gestures are handled natively by rootContainer so rawX/rawY dragging is 100% smooth
                    VoiceOrb(
                        state = state,
                        visualSize = visualDp,
                        hitSize = 74.dp,
                        alphaOverride = when {
                            dismissArmed.value -> 0.40f
                            isNight -> 0.70f
                            else -> 1f
                        },
                        interactive = false,
                        dragTiltDeg = tilt,
                        dragCollapse = collapse
                    )
                }
            }
        }

        val container = object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true
        }.apply {
            setViewTreeLifecycleOwner(this@FloatingOrbService)
            setViewTreeSavedStateRegistryOwner(this@FloatingOrbService)
            addView(composeView)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressFired = false
        var pendingSingleTap: Runnable? = null

        val longPressRunnable = Runnable {
            if (!dragging) {
                longPressFired = true
                pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                pendingSingleTap = null
                runtime.toggleQuickPanel(true)
                val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                if (launch != null) startActivity(launch)
            }
        }

        container.setOnTouchListener { _, event ->
            val curDm = resources.displayMetrics
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    snapAnimator = null
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressFired = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, 400L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
                        pendingSingleTap = null
                        dragCollapseTarget.value = 1f
                    }
                    if (dragging) {
                        val rawY = startY + dy.roundToInt()
                        val armed = OrbDismissMath.isArmed(rawY, orbHitPx, dismissZoneTopPx)
                        if (armed != dismissArmed.value) dismissArmed.value = armed
                        val pos = FloatingOrbSnapMath.clampPosition(
                            x = startX + dx.roundToInt(),
                            y = rawY,
                            screenWidthPx = curDm.widthPixels,
                            screenHeightPx = curDm.heightPixels,
                            orbSizePx = orbHitPx,
                            edgeMarginPx = edgeMarginPx,
                            topSafePx = topMinPx,
                            bottomSafePx = dockSafeBottomPx
                        )
                        lp.x = pos.x
                        lp.y = if (armed) {
                            rawY.coerceIn(topMinPx, OrbDismissMath.dragBottomLimitPx(curDm.heightPixels, orbHitPx))
                        } else {
                            pos.y
                        }
                        dragTiltTarget.value = OrbMotionSpec.dragTiltDegrees(dx, orbHitPx)
                        runCatching { windowManager.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    dragTiltTarget.value = 0f
                    dragCollapseTarget.value = 0f
                    if (dragging && dismissArmed.value) {
                        dismissArmed.value = false
                        dismissProgram()
                        return@setOnTouchListener true
                    }
                    if (dragging) {
                        val snapped = FloatingOrbSnapMath.snapToHorizontalEdge(
                            currentX = lp.x,
                            currentY = lp.y,
                            screenWidthPx = curDm.widthPixels,
                            screenHeightPx = curDm.heightPixels,
                            orbSizePx = orbHitPx,
                            edgeMarginPx = edgeMarginPx,
                            topSafePx = topMinPx,
                            bottomSafePx = dockSafeBottomPx
                        )
                        animateSnapTo(container, lp, snapped)
                    } else if (!longPressFired && event.actionMasked == MotionEvent.ACTION_UP) {
                        if (pendingSingleTap != null) {
                            // Double tap -> Mute toggle
                            mainHandler.removeCallbacks(pendingSingleTap!!)
                            pendingSingleTap = null
                            runtime.onOrbDoubleTap()
                        } else {
                            val single = Runnable {
                                pendingSingleTap = null
                                runtime.onOrbTap()
                            }
                            pendingSingleTap = single
                            mainHandler.postDelayed(single, 260L)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        rootContainer = container
        windowManager.addView(container, lp)
        applyOverlayVisibility()
    }

    /**
     * One orb at a time: the floating window is hidden while attoAI's own dashboard (with its
     * Sapphire orb) is in front, and shown again as soon as the app leaves the foreground.
     */
    private fun applyOverlayVisibility() {
        val container = rootContainer ?: return
        val show = OrbOverlayPolicy.shouldShowFloatingOrb(
            appInForeground = appInForeground,
            overlaySettingEnabled = AttoRuntime.get(this).settings.value.overlayEnabled,
            dismissedByUser = AttoRuntime.get(this).settingsStore.orbDismissed,
            canDrawOverlays = Settings.canDrawOverlays(this)
        )
        container.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * Springs the orb from its dropped position to the nearest screen edge over
     * [OrbMotionSpec.SNAP_BACK_MS] (220ms) with a decelerating curve, instead of teleporting.
     */
    private fun animateSnapTo(
        container: FrameLayout,
        lp: WindowManager.LayoutParams,
        target: FloatingOrbSnapMath.Position
    ) {
        val fromX = lp.x
        val fromY = lp.y
        if (fromX == target.x && fromY == target.y) {
            runCatching { windowManager.updateViewLayout(container, lp) }
            return
        }
        snapAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = OrbMotionSpec.SNAP_BACK_MS.toLong()
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val eased = OrbMotionSpec.snapEase(anim.animatedFraction)
                lp.x = fromX + ((target.x - fromX) * eased).roundToInt()
                lp.y = fromY + ((target.y - fromY) * eased).roundToInt()
                runCatching { windowManager.updateViewLayout(container, lp) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    lp.x = target.x
                    lp.y = target.y
                    runCatching { windowManager.updateViewLayout(container, lp) }
                }
            })
        }
        snapAnimator = animator
        animator.start()
    }

    override fun onDestroy() {
        snapAnimator?.cancel()
        snapAnimator = null
        mainHandler.removeCallbacksAndMessages(null)

        rootContainer?.let { runCatching { windowManager.removeView(it) } }
        rootContainer = null
        isRunning = false
        super.onDestroy()
    }

    private fun buildNotification(rateLimitText: String? = null): Notification {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "attoAI Voice Orb", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
        val stopPending = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingOrbService::class.java).setAction(ACTION_DISMISS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "ปิด attoAI",
            stopPending
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("attoAI พร้อมรับคำสั่ง")
            .setContentText(rateLimitText ?: "ลากลงล่างสุดเพื่อปิด attoAI · แตะลูกแก้วเพื่อคุย")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .addAction(stopAction)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "attoai_orb_channel"
        private const val NOTIF_ID = 4101

        /** Intent action used by the notification "ปิด attoAI" button. */
        const val ACTION_DISMISS = "com.attoai.app.action.DISMISS_ORB"

        /** Read by MainActivity so it never stacks a second overlay service instance. */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** True while attoAI's own UI is on screen (the in-app Sapphire orb is already visible). */
        @Volatile
        var appInForeground: Boolean = false
            private set

        /** Intent action: MainActivity tells the service whether its own UI is visible. */
        private const val ACTION_APP_VISIBILITY = "com.attoai.app.action.APP_VISIBILITY"

        /**
         * Hides the floating orb while attoAI itself is in the foreground and shows it again when the
         * app goes to the background (Maps, launcher, YT Music) — so the user never sees two orbs.
         */
        fun setAppForeground(context: Context, visible: Boolean) {
            appInForeground = visible
            if (!isRunning) return
            runCatching {
                context.startService(
                    Intent(context, FloatingOrbService::class.java).setAction(ACTION_APP_VISIBILITY)
                )
            }
        }
    }
}
