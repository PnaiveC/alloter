package dev.alloter.app

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        internal var onPlanSaved: (() -> Unit)? = null
    }

    private val prefs by lazy { getSharedPreferences(OVERLAY_PREFS, Context.MODE_PRIVATE) }
    private val files by lazy { AllocationFiles(this) }
    private val windowContext by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = checkNotNull(getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY))
            createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
    }
    private val windows by lazy { windowContext.getSystemService(WindowManager::class.java) }
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val itemColors = intArrayOf(0xff78b5ff.toInt(), 0xff56d5a8.toInt(), 0xffffbf65.toInt())
    private val params = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "AlloterOverlay"
    }
    private var root: LinearLayout? = null
    private var plan: JSONObject? = null
    private var expanded = false
    private var day = 0
    private var type = 0
    private var positionX = 1f
    private var positionY = .38f

    private val onPermission = AppOpsManager.OnOpChangedListener { _, _ ->
        handler.post { if (!Settings.canDrawOverlays(this)) stopSelf() }
    }

    override fun onCreate() {
        super.onCreate()
        day = prefs.getInt("overlayDay", 0).coerceIn(0, 7)
        type = prefs.getInt("overlayItem", 0).coerceIn(0, 2)
        positionX = prefs.getFloat("overlayX", 1f).coerceIn(0f, 1f)
        positionY = prefs.getFloat("overlayY", .38f).coerceIn(0f, 1f)
        onPlanSaved = { handler.post { if (refreshPlan()) draw() } }
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, onPermission)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "dev.alloter.app.CLOSE_OVERLAY") {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(12, notification())
            if (Settings.canDrawOverlays(this) && refreshPlan()) draw() else stopSelf()
        } catch (error: RuntimeException) {
            Log.w("AlloterOverlay", "Unable to start foreground overlay", error)
            Toast.makeText(this, "浮窗启动失败，请检查权限", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val channel = "alloter_overlay"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "游戏浮窗", NotificationManager.IMPORTANCE_LOW)
        )
        val close = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction("dev.alloter.app.CLOSE_OVERLAY"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("道具分配浮窗已开启")
            .setContentText("点击返回分配助手")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "关闭浮窗", close).build())
            .setOngoing(true)
            .build()
    }

    private fun refreshPlan(): Boolean {
        plan = runCatching { files.read(PLAN_FILE)?.let(::JSONObject) }.getOrNull()
        if (plan == null) stopSelf()
        return plan != null
    }

    private fun draw() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val saved = plan ?: return
        val bounds = safeBounds()
        val layout = root ?: LinearLayout(windowContext).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.removeAllViews()
        layout.background = background(
            if (expanded) 0xff202b3c.toInt() else 0xff214975.toInt(),
            if (expanded) 16 else 24
        )
        params.width = minOf(dp(if (expanded) 300 else 58), bounds.width())
        try {
            if (expanded) {
                panel(layout, saved)
            } else {
                layout.setPadding(0, 0, 0, 0)
                val bubble = label("D${day + 1}", 17, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                }
                drag(bubble, "第 ${day + 1} 天，展开浮窗") { expanded = true; requestDraw() }
                layout.addView(bubble, LinearLayout.LayoutParams(-1, dp(48)))
            }
            layout.measure(
                View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.AT_MOST)
            )
            params.height = layout.measuredHeight.coerceIn(1, bounds.height())
            clamp(
                bounds.left + ((bounds.width() - params.width) * positionX).roundToInt(),
                bounds.top + ((bounds.height() - params.height) * positionY).roundToInt()
            )
            if (root == null) {
                windows.addView(layout, params)
                root = layout
            } else windows.updateViewLayout(layout, params)
        } catch (error: Exception) {
            Log.w("AlloterOverlay", "Unable to display overlay", error)
            if (root == null && Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "无法显示浮窗，请重试", Toast.LENGTH_SHORT).show()
            }
            stopSelf()
        }
    }

    private fun panel(layout: LinearLayout, saved: JSONObject) {
        layout.setPadding(dp(10), dp(6), dp(10), dp(8))
        val bar = row()
        val header = label("分配查询", 15, Color.WHITE, true)
        header.gravity = Gravity.CENTER_VERTICAL
        drag(header, "拖动分配查询面板") { }
        bar.addView(header, LinearLayout.LayoutParams(0, dp(42), 1f))
        bar.addView(button("−", "收起浮窗") { expanded = false; requestDraw() }, dp(42), dp(42))
        bar.addView(button("×", "关闭浮窗") { stopSelf() }, dp(42), dp(42))
        layout.addView(bar)

        val content = LinearLayout(windowContext).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(ScrollView(windowContext).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(content)
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        val days = row()
        days.addView(button("‹", "上一天") { day = (day + 7) % 8; select() }, dp(44), dp(40))
        val selectedDay = label("第 ${day + 1} 天 / 8", 14, Color.WHITE, true)
        selectedDay.gravity = Gravity.CENTER
        days.addView(selectedDay, LinearLayout.LayoutParams(0, dp(40), 1f))
        days.addView(button("›", "下一天") { day = (day + 1) % 8; select() }, dp(44), dp(40))
        content.addView(days)

        val items = saved.getJSONArray("items")
        val choices = row()
        for (index in 0..2) {
            val control = button(('A' + index).toString(), items.getString(index)) {
                type = index
                select()
            }
            control.setTextColor(itemColors[index])
            if (index == type) {
                control.background = background(0xff354963.toInt(), 8)
                control.isSelected = true
            }
            choices.addView(control, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        content.addView(choices)
        content.addView(label(items.getString(type), 14, itemColors[type], true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(6), dp(8), dp(4))
        })

        val players = saved.getJSONArray("players")
        for (index in 0 until players.length()) {
            val player = players.getJSONObject(index)
            if (player.getJSONArray("days").getInt(day) and (1 shl type) == 0) continue
            val line = row().apply { setPadding(dp(8), 0, dp(8), 0) }
            val name = label(player.getString("name"), 14, Color.WHITE).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
            }
            val amount = label("1 份", 13, 0xffb8c8de.toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(name, LinearLayout.LayoutParams(0, -1, 1f))
            line.addView(amount, LinearLayout.LayoutParams(-2, -1))
            content.addView(line, -1, dp(30))
        }
    }

    private fun select() {
        prefs.edit().putInt("overlayDay", day).putInt("overlayItem", type).apply()
        requestDraw()
    }

    private fun requestDraw() {
        // Replacing children during touch dispatch can cancel the same gesture.
        handler.post { draw() }
    }

    private fun drag(view: View, description: String, tap: () -> Unit) {
        var startX = 0f
        var startY = 0f
        var x = 0
        var y = 0
        var dragging = false
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        view.contentDescription = description
        view.setOnClickListener { tap() }
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    x = params.x
                    y = params.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        clamp(x + dx.roundToInt(), y + dy.roundToInt())
                        root?.let { window ->
                            runCatching { windows.updateViewLayout(window, params) }.onFailure { stopSelf() }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        val bounds = safeBounds()
                        val roomX = (bounds.width() - params.width).coerceAtLeast(1)
                        val roomY = (bounds.height() - params.height).coerceAtLeast(1)
                        positionX = ((params.x - bounds.left).toFloat() / roomX).coerceIn(0f, 1f)
                        positionY = ((params.y - bounds.top).toFloat() / roomY).coerceIn(0f, 1f)
                        if (!expanded) positionX = if (positionX < .5f) 0f else 1f
                        prefs.edit().putFloat("overlayX", positionX).putFloat("overlayY", positionY).apply()
                        requestDraw()
                    } else target.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun clamp(x: Int, y: Int) {
        val bounds = safeBounds()
        params.x = x.coerceIn(bounds.left, (bounds.right - params.width).coerceAtLeast(bounds.left))
        params.y = y.coerceIn(bounds.top, (bounds.bottom - params.height).coerceAtLeast(bounds.top))
    }

    @Suppress("DEPRECATION")
    private fun safeBounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return Rect(insets.left, insets.top, metrics.bounds.width() - insets.right,
                metrics.bounds.height() - insets.bottom)
        }
        val display = DisplayMetrics().also { windows.defaultDisplay.getRealMetrics(it) }
        return Rect(dp(24), dp(32), display.widthPixels - dp(24), display.heightPixels - dp(48))
    }

    private fun dp(value: Int) = (windowContext.resources.displayMetrics.density * value).roundToInt()
    private fun row() = LinearLayout(windowContext).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) =
        TextView(windowContext).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun button(value: String, description: String, action: () -> Unit) =
        Button(windowContext).apply {
            text = value
            textSize = 17f
            contentDescription = description
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            background = background(0x00354963, 8)
            setOnClickListener { action() }
        }

    private fun background(color: Int, corner: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(corner).toFloat()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { if (root != null) draw() }
    }

    override fun onDestroy() {
        onPlanSaved = null
        appOps.stopWatchingMode(onPermission)
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { windows.removeViewImmediate(it) } }
        root = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
