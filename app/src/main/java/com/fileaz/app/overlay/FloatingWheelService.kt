package com.fileaz.app.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.fileaz.app.MainActivity
import com.fileaz.app.R
import com.fileaz.app.engine.ConversionResult
import com.fileaz.app.engine.FileEngine
import com.fileaz.app.engine.FilterMode
import com.fileaz.app.engine.SharedFileStore
import com.fileaz.app.engine.WheelActionId
import com.fileaz.app.engine.WheelMode
import com.fileaz.app.engine.formatFileSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class FloatingWheelService : Service() {

    companion object {
        const val ACTION_START = "com.fileaz.app.action.START_FLOATING"
        const val ACTION_STOP = "com.fileaz.app.action.STOP_FLOATING"
        const val ACTION_EXPAND = "com.fileaz.app.action.EXPAND_WHEEL"
        const val ACTION_COLLAPSE = "com.fileaz.app.action.COLLAPSE_WHEEL"

        private const val CHANNEL_ID = "fileaz_floating_channel"
        private const val NOTIFICATION_ID = 4201
        private const val PREFS_NAME = "fileaz_prefs"
        private const val KEY_BUBBLE_ENABLED = "floating_bubble_enabled"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun isBubblePrefEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_BUBBLE_ENABLED, false)

        fun setBubblePrefEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_BUBBLE_ENABLED, enabled).apply()
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, FloatingWheelService::class.java).setAction(action)
            if (action == ACTION_STOP) {
                context.startService(intent)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bubbleView: MiniOrbView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var closeZoneView: View? = null
    private var closeZoneVisible = false

    private var expandedOverlay: FrameLayout? = null
    private var wheelView: FloatingWheelView? = null
    private var filesInfoText: TextView? = null
    private var clearBtn: TextView? = null
    private var convertTabBtn: TextView? = null
    private var editTabBtn: TextView? = null
    private var resultCardLayout: LinearLayout? = null
    private var resultTitleText: TextView? = null
    private var resultSubText: TextView? = null
    private var filterBarLayout: LinearLayout? = null

    private var currentMode = WheelMode.CONVERT
    private var currentResult: ConversionResult? = null
    private var isExpanded = false
    private var isProcessing = false

    private val idleDimRunnable = Runnable {
        bubbleView?.animate()?.alpha(0.52f)?.setDuration(350)?.start()
    }

    private val storeListener: () -> Unit = {
        mainHandler.post { syncExpandedUi() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        SharedFileStore.addListener(storeListener)
        createNotificationChannel()
        startForegroundSafe()

        if (!Settings.canDrawOverlays(this)) {
            setBubblePrefEnabled(this, false)
            stopSelf()
            return
        }

        isRunning = true
        setBubblePrefEnabled(this, true)
        showMiniBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            setBubblePrefEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                setBubblePrefEnabled(this, false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_EXPAND -> {
                if (bubbleView == null) showMiniBubble()
                expandWheel()
            }
            ACTION_COLLAPSE -> collapseWheel()
            else -> {
                if (bubbleView == null) showMiniBubble()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        SharedFileStore.removeListener(storeListener)
        mainHandler.removeCallbacks(idleDimRunnable)
        removeCloseZone()
        collapseWheel()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "الدائرة العائمة FileAz",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "إبقاء الدائرة العائمة السريعة جاهزة خارج التطبيق"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundSafe() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, FloatingWheelService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("FileAz — الدائرة العائمة مفعّلة")
            .setContentText("المس الكرة الصغيرة على حافة الشاشة لفتح الدائرة فورًا")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPending)
            .addAction(0, "إخفاء الدائرة", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun showMiniBubble() {
        if (bubbleView != null) return

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val orbSize = dp(46f)
        val edgeMargin = dp(6f)

        val orb = MiniOrbView(this)
        val params = WindowManager.LayoutParams(
            orbSize,
            orbSize,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - orbSize - edgeMargin
            y = (screenH * 0.34f).toInt()
        }

        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false
        val touchSlop = dp(8f).toFloat()

        orb.setOnTouchListener { _, event ->
            val sw = resources.displayMetrics.widthPixels
            val sh = resources.displayMetrics.heightPixels
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    mainHandler.removeCallbacks(idleDimRunnable)
                    orb.animate().alpha(1f).scaleX(1.06f).scaleY(1.06f).setDuration(120).start()
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                        showCloseZone()
                    }
                    if (dragging) {
                        params.x = (initialX + dx.toInt()).coerceIn(0, sw - orbSize)
                        params.y = (initialY + dy.toInt()).coerceIn(dp(24f), sh - orbSize - dp(24f))
                        runCatching { windowManager.updateViewLayout(orb, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    orb.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    val wasDragging = dragging
                    dragging = false
                    if (wasDragging) {
                        removeCloseZone()
                        val droppedAtClose =
                            event.rawY > sh - dp(125f) && abs(event.rawX - sw / 2f) < dp(75f)
                        if (droppedAtClose) {
                            setBubblePrefEnabled(this, false)
                            Toast.makeText(this, "تم إخفاء الدائرة العائمة", Toast.LENGTH_SHORT).show()
                            stopSelf()
                        } else {
                            // Magnetically snap to closest screen edge so it never blocks content
                            val targetX = if (params.x + orbSize / 2 < sw / 2) edgeMargin else (sw - orbSize - edgeMargin)
                            snapBubbleHorizontally(orb, params, targetX)
                            scheduleIdleDim()
                        }
                    } else {
                        expandWheel()
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = orb
        bubbleParams = params
        runCatching { windowManager.addView(orb, params) }
        scheduleIdleDim()
    }

    private fun scheduleIdleDim() {
        mainHandler.removeCallbacks(idleDimRunnable)
        mainHandler.postDelayed(idleDimRunnable, 2800L)
    }

    private fun snapBubbleHorizontally(view: View, params: WindowManager.LayoutParams, targetX: Int) {
        val startX = params.x
        ValueAnimator.ofInt(startX, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                if (bubbleView != null) {
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
            }
            start()
        }
    }

    private fun showCloseZone() {
        if (closeZoneVisible) return
        val size = dp(52f)
        val badge = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xDCE53935.toInt())
                setStroke(dp(1.5f), Color.WHITE)
            }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(42f)
        }
        closeZoneView = badge
        closeZoneVisible = true
        runCatching { windowManager.addView(badge, params) }
    }

    private fun removeCloseZone() {
        if (!closeZoneVisible) return
        closeZoneView?.let { runCatching { windowManager.removeView(it) } }
        closeZoneView = null
        closeZoneVisible = false
    }

    private fun expandWheel() {
        if (isExpanded) {
            syncExpandedUi()
            return
        }
        isExpanded = true
        bubbleView?.visibility = View.GONE

        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    collapseWheel()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(0x9905070B.toInt())
            isFocusableInTouchMode = true
            setOnClickListener { collapseWheel() }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            setOnClickListener { /* consume inside taps */ }
        }

        // Top compact bar: File status + Pick button + Clear + Close
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(0xF5171A23.toInt(), dp(18f), 0xFF2D3446.toInt())
            setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(0xFF94A3B8.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener { collapseWheel() }
        }

        val fileText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6f)
                marginEnd = dp(6f)
            }
        }
        filesInfoText = fileText

        val clearButton = TextView(this).apply {
            text = "مسح"
            setTextColor(0xFFEF4444.toInt())
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
            setOnClickListener {
                SharedFileStore.clearFiles()
                syncExpandedUi()
            }
        }
        clearBtn = clearButton

        val pickBtn = TextView(this).apply {
            text = "+ ملفات"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = roundedBg(0xFF3B82F6.toInt(), dp(12f), 0)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setOnClickListener { launchFilePickerFromOverlay() }
        }

        topBar.addView(pickBtn)
        topBar.addView(clearButton)
        topBar.addView(fileText)
        topBar.addView(closeBtn)

        container.addView(
            topBar,
            LinearLayout.LayoutParams(dp(330f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        )

        // Mode switcher pill
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(0xF5171A23.toInt(), dp(14f), 0xFF2D3446.toInt())
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }

        val convTab = TextView(this).apply {
            text = WheelMode.CONVERT.titleAr
            textSize = 12.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            setOnClickListener {
                currentMode = WheelMode.CONVERT
                filterBarLayout?.visibility = View.GONE
                syncExpandedUi()
            }
        }
        val edTab = TextView(this).apply {
            text = WheelMode.EDIT.titleAr
            textSize = 12.5f
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
            setOnClickListener {
                currentMode = WheelMode.EDIT
                syncExpandedUi()
            }
        }
        convertTabBtn = convTab
        editTabBtn = edTab

        modeRow.addView(convTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        modeRow.addView(edTab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        container.addView(
            modeRow,
            LinearLayout.LayoutParams(dp(260f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        )

        // The Floating Radial Wheel itself
        val wheelSize = dp(312f)
        val wheel = FloatingWheelView(this).apply {
            onSliceSelected = { slice -> handleOverlaySlice(slice.id) }
            onCenterTapped = {
                if (SharedFileStore.selectedFiles.isEmpty()) {
                    launchFilePickerFromOverlay()
                } else {
                    currentMode = if (currentMode == WheelMode.CONVERT) WheelMode.EDIT else WheelMode.CONVERT
                    filterBarLayout?.visibility = View.GONE
                    syncExpandedUi()
                }
            }
        }
        wheelView = wheel
        container.addView(wheel, LinearLayout.LayoutParams(wheelSize, wheelSize))

        // Inline Filter Picker bar (hidden unless user taps فلاتر)
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedBg(0xF5171A23.toInt(), dp(14f), 0xFF8B5CF6.toInt())
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            visibility = View.GONE
        }
        FilterMode.entries.forEach { fm ->
            val chip = TextView(this).apply {
                text = fm.label
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                background = roundedBg(0xFF1E2330.toInt(), dp(10f), 0xFF334155.toInt())
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                setOnClickListener {
                    filterRow.visibility = View.GONE
                    runOverlayTask { p -> FileEngine.applyFilter(this@FloatingWheelService, SharedFileStore.selectedFiles.toList(), fm, p) }
                }
            }
            filterRow.addView(
                chip,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(3f)
                    marginEnd = dp(3f)
                }
            )
        }
        filterBarLayout = filterRow
        container.addView(
            filterRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            }
        )

        // Compact Result Bar (appears when a file finishes converting!)
        val resCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(0xF7171A23.toInt(), dp(16f), 0xFF22C55E.toInt())
            setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
            visibility = View.GONE
        }
        val resTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val resTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val resSub = TextView(this).apply {
            setTextColor(0xFF22C55E.toInt())
            textSize = 11f
            maxLines = 1
        }
        resultTitleText = resTitle
        resultSubText = resSub
        resTextCol.addView(resTitle)
        resTextCol.addView(resSub)

        val openResBtn = TextView(this).apply {
            text = "فتح"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = roundedBg(0xFF3B82F6.toInt(), dp(10f), 0)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setOnClickListener {
                currentResult?.let { openUriFromService(it.outputUri, it.mimeType) }
            }
        }
        val shareResBtn = TextView(this).apply {
            text = "مشاركة"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = roundedBg(0xFF22C55E.toInt(), dp(10f), 0)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setOnClickListener {
                currentResult?.let { shareUriFromService(it.outputUri, it.mimeType) }
            }
        }

        resCard.addView(resTextCol)
        resCard.addView(openResBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6f)
        })
        resCard.addView(shareResBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6f)
        })
        resultCardLayout = resCard
        container.addView(
            resCard,
            LinearLayout.LayoutParams(dp(330f), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            }
        )

        root.addView(
            container,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        expandedOverlay = root
        runCatching { windowManager.addView(root, params) }
        syncExpandedUi()
    }

    private fun collapseWheel() {
        if (!isExpanded) return
        isExpanded = false
        expandedOverlay?.let { runCatching { windowManager.removeView(it) } }
        expandedOverlay = null
        wheelView = null
        bubbleView?.visibility = View.VISIBLE
        bubbleView?.alpha = 1f
        scheduleIdleDim()
    }

    private fun syncExpandedUi() {
        val files = SharedFileStore.selectedFiles.toList()
        currentResult = SharedFileStore.lastResult.value

        filesInfoText?.text = when {
            files.isEmpty() -> "لا توجد ملفات محددة"
            files.size == 1 -> files.first().name
            else -> "${files.size} ملفات محددة"
        }
        clearBtn?.visibility = if (files.isEmpty()) View.GONE else View.VISIBLE

        val isConvert = currentMode == WheelMode.CONVERT
        convertTabBtn?.apply {
            setTextColor(if (isConvert) Color.WHITE else 0xFF94A3B8.toInt())
            background = if (isConvert) roundedBg(0xFFE53935.toInt(), dp(10f), 0) else null
        }
        editTabBtn?.apply {
            setTextColor(if (!isConvert) Color.WHITE else 0xFF94A3B8.toInt())
            background = if (!isConvert) roundedBg(0xFF3B82F6.toInt(), dp(10f), 0) else null
        }

        wheelView?.apply {
            mode = currentMode
            centerTitle = when {
                files.isEmpty() -> "اختر ملف"
                files.size == 1 -> "1 × ${files.first().extension.uppercase(Locale.ROOT).ifBlank { "FILE" }}"
                else -> "${files.size} ملفات"
            }
            centerSubtitle = when {
                files.isEmpty() -> "اضغط لاختيار ملف"
                files.size == 1 -> formatFileSize(files.first().sizeBytes)
                else -> formatFileSize(files.sumOf { it.sizeBytes })
            }
        }

        val res = currentResult
        if (res != null) {
            resultCardLayout?.visibility = View.VISIBLE
            resultTitleText?.text = res.fileName
            val sizeText = if (res.originalSizeBytes > 0) {
                "\u200E${formatFileSize(res.originalSizeBytes)} → ${formatFileSize(res.outputSizeBytes)}"
            } else {
                "\u200E${formatFileSize(res.outputSizeBytes)}"
            }
            resultSubText?.text = sizeText
        } else {
            resultCardLayout?.visibility = View.GONE
        }
    }

    private fun launchFilePickerFromOverlay() {
        collapseWheel()
        val intent = Intent(this, OverlayPickerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun launchCropFromOverlay() {
        collapseWheel()
        val intent = Intent(this, OverlayCropActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun runOverlayTask(block: suspend ((Float) -> Unit) -> ConversionResult) {
        if (isProcessing) return
        val files = SharedFileStore.selectedFiles.toList()
        if (files.isEmpty()) {
            launchFilePickerFromOverlay()
            return
        }
        serviceScope.launch {
            isProcessing = true
            wheelView?.isProcessing = true
            wheelView?.showSuccessTick = false
            wheelView?.progress = 0.08f
            try {
                val res = block { p ->
                    mainHandler.post { wheelView?.progress = p }
                }
                wheelView?.progress = 1f
                wheelView?.showSuccessTick = true
                SharedFileStore.recordResult(res)
                syncExpandedUi()
                Toast.makeText(this@FloatingWheelService, res.summary, Toast.LENGTH_SHORT).show()
                delay(1100)
                wheelView?.showSuccessTick = false
            } catch (e: Exception) {
                Toast.makeText(this@FloatingWheelService, e.message ?: "حدث خطأ أثناء المعالجة", Toast.LENGTH_LONG).show()
            } finally {
                isProcessing = false
                wheelView?.isProcessing = false
                wheelView?.progress = 0f
            }
        }
    }

    private fun handleOverlaySlice(actionId: WheelActionId) {
        val files = SharedFileStore.selectedFiles.toList()
        if (files.isEmpty()) {
            launchFilePickerFromOverlay()
            return
        }
        filterBarLayout?.visibility = View.GONE
        when (actionId) {
            WheelActionId.TO_PNG -> runOverlayTask { p -> FileEngine.convertImagesFormat(this, files, "png", 100, p) }
            WheelActionId.TO_JPG -> runOverlayTask { p -> FileEngine.convertImagesFormat(this, files, "jpg", 92, p) }
            WheelActionId.TO_WEBP -> runOverlayTask { p -> FileEngine.convertImagesFormat(this, files, "webp", 85, p) }
            WheelActionId.TO_PDF -> runOverlayTask { p -> FileEngine.imagesOrPdfsToPdf(this, files, false, p) }
            WheelActionId.MERGE_PDF -> runOverlayTask { p -> FileEngine.imagesOrPdfsToPdf(this, files, true, p) }
            WheelActionId.PDF_TO_PNG -> runOverlayTask { p -> FileEngine.pdfToPng(this, files, p) }
            WheelActionId.TO_TXT -> runOverlayTask { p -> FileEngine.filesToTxt(this, files, p) }
            WheelActionId.ONE_ZIP, WheelActionId.EDIT_ONE_ZIP ->
                runOverlayTask { p -> FileEngine.filesToOneZip(this, files, p) }
            WheelActionId.ROTATE_90 -> runOverlayTask { p -> FileEngine.rotateImage90(this, files, p) }
            WheelActionId.HALF_SIZE -> runOverlayTask { p -> FileEngine.halfSizeImage(this, files, p) }
            WheelActionId.COMPRESS_IMAGE -> runOverlayTask { p -> FileEngine.compressImageSmart(this, files, p) }
            WheelActionId.MERGE_IMAGES -> runOverlayTask { p -> FileEngine.mergeImagesVertical(this, files, p) }
            WheelActionId.UNZIP_ARCHIVE -> runOverlayTask { p -> FileEngine.unzipArchive(this, files, p) }
            WheelActionId.CROP_IMAGE -> {
                if (files.none { it.isImage }) {
                    Toast.makeText(this, "اختر صورة لقصها", Toast.LENGTH_SHORT).show()
                } else {
                    launchCropFromOverlay()
                }
            }
            WheelActionId.FILTER_BW -> {
                if (files.none { it.isImage }) {
                    Toast.makeText(this, "اختر صورة لتطبيق الفلاتر عليها", Toast.LENGTH_SHORT).show()
                } else {
                    filterBarLayout?.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun openUriFromService(uri: Uri, mimeType: String) {
        collapseWheel()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "فتح الملف باستخدام").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, "لا يوجد تطبيق مثبت لفتح هذا النوع من الملفات", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareUriFromService(uri: Uri, mimeType: String) {
        collapseWheel()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(Intent.createChooser(intent, "مشاركة الملف").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun roundedBg(fillColor: Int, radiusPx: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeColor != 0) setStroke(dp(1f), strokeColor)
        }

    private class MiniOrbView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE610141D.toInt()
            style = Paint.Style.FILL
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF8FAFC.toInt()
            style = Paint.Style.FILL
        }
        private val arcRect = RectF()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(width, height) / 2f - 2f
            canvas.drawCircle(cx, cy, r, bgPaint)

            val ringR = r * 0.68f
            arcPaint.strokeWidth = r * 0.20f
            arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)

            arcPaint.color = 0xFF3B82F6.toInt()
            canvas.drawArc(arcRect, -80f, 70f, false, arcPaint)
            arcPaint.color = 0xFF22C55E.toInt()
            canvas.drawArc(arcRect, 10f, 70f, false, arcPaint)
            arcPaint.color = 0xFFE53935.toInt()
            canvas.drawArc(arcRect, 100f, 70f, false, arcPaint)
            arcPaint.color = 0xFF8B5CF6.toInt()
            canvas.drawArc(arcRect, 190f, 70f, false, arcPaint)

            canvas.drawCircle(cx, cy, r * 0.22f, centerPaint)
        }
    }
}
