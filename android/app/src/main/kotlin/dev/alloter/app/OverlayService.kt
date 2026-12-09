package dev.alloter.app

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

class OverlayService : Service() {
    companion object {
        internal const val TASK_ID = "dev.alloter.app.TASK_ID"
        internal var onTaskChanged: (() -> Unit)? = null
    }

    private val prefs by lazy { getSharedPreferences(OVERLAY_PREFS, Context.MODE_PRIVATE) }
    private val files by lazy { TaskFiles(this) }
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
    @SuppressLint("RtlHardcoded") // Drag positions are absolute device coordinates.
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
    private var task: Task? = null
    private var taskId: String? = null
    private lateinit var palette: Palette
    private var expanded = false
    private var day = 0
    private var type = 0
    private var positionX = 1f
    private var positionY = .38f
    private var touching = false
    private var redrawPending = false
    private var panelScroll: ScrollView? = null

    private val dates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = requestDraw()
    }

    private val onPermission = AppOpsManager.OnOpChangedListener { _, _ ->
        handler.post { if (!Settings.canDrawOverlays(this)) stopSelf() }
    }

    override fun onCreate() {
        super.onCreate()
        palette = Palette.of(this)
        positionX = prefs.getFloat("overlayX", 1f).coerceIn(0f, 1f)
        positionY = prefs.getFloat("overlayY", .38f).coerceIn(0f, 1f)
        onTaskChanged = { handler.post { if (refreshTask()) requestDraw() } }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dates, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(dates, filter)
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, onPermission)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "dev.alloter.app.CLOSE_OVERLAY") {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(12, notification())
            taskId = intent?.getStringExtra(TASK_ID) ?: taskId
            if (Settings.canDrawOverlays(this) && refreshTask()) requestDraw() else stopSelf()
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

    private fun refreshTask(): Boolean {
        val next = runCatching { files.read().task(checkNotNull(taskId)) }.getOrNull()
        if (next == null) {
            stopSelf()
            return false
        }
        if (task?.id != next.id || (task?.config?.start == null && next.config.start != null)) {
            day = next.config.initialSlot(LocalDate.now(), prefs.getInt("overlayDay", 0))
            val key = if (next.config.mode == Mode.DAILY) "overlayItem" else "weeklyItem"
            type = prefs.getInt(key, 0).coerceIn(next.config.items.indices)
        }
        task = next
        return true
    }

    private fun draw() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val saved = task ?: return
        palette = Palette.of(this)
        val bounds = safeBounds()
        val layout = root ?: object : LinearLayout(windowContext) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) touching = true
                val handled = super.dispatchTouchEvent(event)
                if (!handled || event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    touching = false
                    if (redrawPending) requestDraw()
                }
                return handled
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.removeAllViews()
        layout.background = background(
            if (expanded) palette.card else palette.accent,
            if (expanded) 16 else 24
        )
        params.width = minOf(dp(if (expanded) 300 else 58), bounds.width())
        try {
            if (expanded) {
                panel(layout, saved)
            } else {
                layout.setPadding(0, 0, 0, 0)
                val weekly = saved.config.mode == Mode.WEEKLY
                val bubble = label(if (weekly) "周" else "D${day + 1}", 17, palette.onAccent, true).apply {
                    gravity = Gravity.CENTER
                }
                drag(bubble, if (weekly) "按周任务，展开浮窗" else "第 ${day + 1} 天，展开浮窗") {
                    expanded = true
                    requestDraw()
                }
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

    private fun panel(layout: LinearLayout, saved: Task) {
        val config = saved.config
        val today = LocalDate.now()
        layout.setPadding(dp(10), dp(6), dp(10), dp(8))
        val bar = row()
        val header = label(config.mode.title, 15, palette.text, true)
        header.gravity = Gravity.CENTER_VERTICAL
        drag(header, "拖动分配查询面板") { }
        bar.addView(header, LinearLayout.LayoutParams(0, dp(42), 1f))
        bar.addView(button("−", "收起浮窗") { expanded = false; requestDraw() }, dp(42), dp(42))
        bar.addView(button("×", "关闭浮窗") { stopSelf() }, dp(42), dp(42))
        layout.addView(bar)

        val content = LinearLayout(windowContext).apply { orientation = LinearLayout.VERTICAL }
        val offset = panelScroll?.scrollY ?: 0
        val scroll = ScrollView(windowContext).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            addView(content)
        }
        panelScroll = scroll
        layout.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll.post { scroll.scrollTo(0, offset) }
        content.addView(label(
            "${config.period()} · ${if (config.imported) "旧版" else saved.id.take(6)}", 12, palette.subdued
        ))

        if (config.mode == Mode.DAILY) {
            val days = row()
            days.addView(button("‹", "上一天") {
                day = (day + config.mode.slots - 1) % config.mode.slots
                select()
            }, dp(44), dp(42))
            val date = config.slotDate(day)?.let { " · ${it.shortDate()}" }.orEmpty()
            val marker = if (config.current(day, today)) " · 今天" else ""
            val selectedDay = label("第 ${day + 1} 天$date$marker", 14, palette.text, true)
            selectedDay.gravity = Gravity.CENTER
            days.addView(selectedDay, LinearLayout.LayoutParams(0, dp(42), 1f))
            days.addView(button("›", "下一天") { day = (day + 1) % config.mode.slots; select() }, dp(44), dp(42))
            content.addView(days)
            if (marker.isEmpty() && config.current(config.initialSlot(today), today)) {
                content.addView(label("今天 · ${today.shortDate()}", 12, palette.subdued))
            }
        } else if (config.current(0, today)) {
            content.addView(label("本周 · 今天 ${today.shortDate()}", 12, palette.subdued))
        }

        val choices = row()
        for ((index, item) in config.items.withIndex()) {
            val control = button(itemMark(index), item.name) {
                type = index
                select()
            }
            control.setTextColor(palette.item(index))
            if (index == type) {
                control.background = background(palette.tint, 8)
                control.isSelected = true
            }
            choices.addView(control, dp(46), dp(42))
        }
        content.addView(HorizontalScrollView(windowContext).apply {
            addView(choices)
            post { scrollTo(choices.getChildAt(type).left - width / 3, 0) }
        })
        val item = config.items[type]
        content.addView(label("${item.name} · 单份 ${item.weight}", 14, palette.item(type), true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(6), dp(8), dp(4))
        })

        val names = config.players.associate { it.id to it.name }
        val recipients = saved.schedule.recipients(day, item.id)
        if (recipients.isEmpty()) content.addView(label("无分配", 13, palette.subdued))
        for (recipient in recipients) {
            val line = row().apply { setPadding(dp(8), 0, dp(8), 0) }
            val name = label(names.getValue(recipient.portion.playerId), 14, palette.text).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
            }
            val status = recipient.status(config, today)
            val amount = label(if (config.start == null) "1 份" else "1 份 · ${status.title}", 12,
                if (status == IssueStatus.EXPIRED) palette.alert else palette.subdued).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(name, LinearLayout.LayoutParams(0, -1, 1f))
            line.addView(amount, LinearLayout.LayoutParams(-2, -1))
            content.addView(line, -1, dp(32))
        }
    }

    private fun select() {
        val config = task?.config ?: return
        prefs.edit().apply {
            if (config.start == null) putInt("overlayDay", day)
            putInt(if (config.mode == Mode.WEEKLY) "weeklyItem" else "overlayItem", type)
            apply()
        }
        requestDraw()
    }

    private fun requestDraw() {
        if (redrawPending && touching) return
        redrawPending = true
        handler.post {
            if (redrawPending && !touching) {
                redrawPending = false
                draw()
            }
        }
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
            setTextColor(palette.text)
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
        if (root != null) requestDraw()
    }

    override fun onDestroy() {
        onTaskChanged = null
        unregisterReceiver(dates)
        appOps.stopWatchingMode(onPermission)
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { windows.removeViewImmediate(it) } }
        root = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
