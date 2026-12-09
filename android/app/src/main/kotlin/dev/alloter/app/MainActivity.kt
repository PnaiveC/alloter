package dev.alloter.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    internal enum class Screen(val title: String) {
        EDITOR("分配助手"), ISSUE("发放管理"), HISTORY("历史任务"), SETTINGS("设置"), RESULT("分配方案")
    }

    private val files by lazy { TaskFiles(applicationContext) }
    internal lateinit var palette: Palette
        private set
    internal lateinit var body: LinearLayout
        private set
    internal var state = TaskState()
        private set
    internal var mode = Mode.DAILY
    internal var screen = Screen.EDITOR
    internal var preview: TaskPreview? = null
        private set
    internal var issueSlot: Int? = null
    internal var today = LocalDate.now()
        private set
    private var busy = true
    private var storageError = false
    private var pendingOverlay: String? = null
    private var scroll: ScrollView? = null
    private var unregisterBack: (() -> Unit)? = null
    private val dates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshDate()
    }

    override fun onCreate(saved: Bundle?) {
        palette = Palette.of(this)
        setTheme(if (palette.dark) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(saved)
        mode = saved?.getString("mode")?.let(Mode::valueOf) ?: Mode.DAILY
        screen = saved?.getString("screen")?.let(Screen::valueOf) ?: Screen.EDITOR
        pendingOverlay = saved?.getString("overlay")
        issueSlot = saved?.getInt("slot", -1)?.takeIf { it >= 0 }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dates, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(dates, filter)
        render()
        restore()
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { navigateBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(0, callback)
            unregisterBack = { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("mode", mode.name)
        out.putString("screen", if (preview != null) Screen.EDITOR.name else screen.name)
        out.putString("overlay", pendingOverlay)
        out.putInt("slot", issueSlot ?: -1)
    }

    override fun onResume() {
        super.onResume()
        refreshDate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val next = Palette.of(this)
        if (next != palette) applyPalette(next) else body.requestLayout()
    }

    override fun onDestroy() {
        unregisterBack?.invoke()
        unregisterReceiver(dates)
        super.onDestroy()
    }

    private fun refreshDate() {
        if (!busy && today != LocalDate.now()) render(preserveScroll = true)
    }

    private fun restore() {
        worker.execute {
            val result = runCatching { files.read() }
            onScreen {
                busy = false
                storageError = result.isFailure
                result.onSuccess {
                    state = it
                    if (it.migrationWarning) message("部分旧数据无法读取，原文件已保留")
                }
                render()
            }
        }
    }

    internal fun render(preserveScroll: Boolean = false) {
        val offset = if (preserveScroll) scroll?.scrollY ?: 0 else 0
        scroll = null
        today = LocalDate.now()
        val root = column().apply { setBackgroundColor(palette.background) }
        val heading = row()
        heading.addView(title("道具分配助手", 23), LinearLayout.LayoutParams(0, dp(54), 1f))
        heading.addView(button("主题") { chooseTheme() })
        root.addView(heading)
        body = column()
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = row()
        bottom.setPadding(0, dp(5), 0, 0)
        for (tab in listOf(Screen.EDITOR, Screen.ISSUE, Screen.HISTORY, Screen.SETTINGS)) {
            bottom.weighted(navigationControl(palette, tab.title, screen == tab) { show(tab) }.apply {
                isEnabled = !busy && !storageError
            })
        }
        root.addView(bottom)
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (palette.dark) 0 else light, light)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.ime())
                view.setPadding(dp(12) + safe.left, dp(4) + safe.top, dp(12) + safe.right, dp(6) + safe.bottom)
                insets
            }
            root.requestApplyInsets()
        } else {
            root.fitsSystemWindows = true
            root.setPadding(dp(12), dp(4), dp(12), dp(6))
        }
        when {
            busy -> {
                body.addView(ProgressBar(this), LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(24)
                })
                body.addView(detail("处理中…").apply { gravity = Gravity.CENTER })
            }
            storageError -> {
                body.addView(detail("无法读取任务数据，请检查存储后重试。"))
                body.addView(control(palette, "重试") { busy = true; render(); restore() })
            }
            else -> when (screen) {
                Screen.EDITOR -> renderEditor()
                Screen.ISSUE -> renderIssues()
                Screen.HISTORY -> renderHistory()
                Screen.RESULT -> renderResult()
                Screen.SETTINGS -> scrollBody().addCard(card(palette).apply {
                    addView(title("主题"))
                    val choices = row()
                    for (option in ThemeChoice.entries) choices.weighted(
                        button(option.title, ThemeChoice.read(this@MainActivity) == option) { setAppearance(option) }
                    )
                    addView(choices)
                })
            }
        }
        restoreScroll(offset)
    }

    internal fun show(next: Screen) {
        screen = next
        preview = null
        render()
    }

    internal fun addModes() {
        val switch = row()
        for (option in Mode.entries) switch.weighted(button(option.title, option == mode) {
            mode = option
            issueSlot = null
            render()
        })
        body.addView(switch, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    internal fun scrollBody(): LinearLayout {
        val content = column()
        val view = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        scroll = view
        body.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        return content
    }

    internal fun edit(draft: TaskDraft) {
        state = state.copy(drafts = state.drafts + (draft.mode to draft))
        render(preserveScroll = true)
        worker.execute {
            runCatching { files.update { it.copy(drafts = it.drafts + (draft.mode to draft)) } }
                .onFailure { onScreen { message("草稿保存失败，请检查设备存储") } }
        }
    }

    internal fun generate(config: TaskConfig, previous: Task? = null) {
        val date = LocalDate.now()
        busy = true
        render()
        worker.execute {
            val result = runCatching {
                val schedule = optimizeSchedule(config, date, previous?.locked(date).orEmpty())
                TaskPreview(
                    Task(previous?.id ?: UUID.randomUUID().toString(), previous?.revision ?: 0, config, schedule),
                    date, previous?.revision
                )
            }
            onScreen {
                busy = false
                result.onSuccess { preview = it; screen = Screen.RESULT }
                    .onFailure { message(it.message ?: "无法生成方案") }
                render()
            }
        }
    }

    internal fun mutate(feedback: String? = null, keepScroll: Boolean = false, update: (TaskState) -> TaskState) {
        val offset = if (keepScroll) scroll?.scrollY ?: 0 else 0
        busy = true
        render()
        worker.execute {
            val result = runCatching { files.update(update) }
            if (result.isSuccess) runOnUiThread { OverlayService.onTaskChanged?.invoke() }
            onScreen {
                busy = false
                result.onSuccess {
                    state = it
                    preview = null
                    feedback?.let(::message)
                }.onFailure { message(it.message ?: "保存失败，请重试") }
                render()
                restoreScroll(offset)
            }
        }
    }

    private fun restoreScroll(offset: Int) {
        if (offset != 0) scroll?.let { view -> view.post { view.scrollTo(0, offset) } }
    }

    private fun chooseTheme() {
        val options = ThemeChoice.entries
        AlertDialog.Builder(this).setTitle("主题").setSingleChoiceItems(
            options.map { it.title }.toTypedArray(), ThemeChoice.read(this).ordinal
        ) { dialog, index ->
            dialog.dismiss()
            setAppearance(options[index])
        }.setNegativeButton("取消", null).show()
    }

    private fun setAppearance(choice: ThemeChoice) {
        choice.store(this)
        applyPalette(Palette.of(this))
    }

    private fun applyPalette(next: Palette) {
        palette = next
        setTheme(if (palette.dark) R.style.AppThemeDark else R.style.AppTheme)
        OverlayService.onTaskChanged?.invoke()
        render(preserveScroll = true)
    }

    internal fun openOverlay(id: String) {
        pendingOverlay = id
        if (Settings.canDrawOverlays(this)) launchOverlay()
        else confirm("允许显示在其他应用上层", "请在系统设置中为道具分配助手开启浮窗权限。", "打开设置") {
            @Suppress("DEPRECATION")
            runCatching {
                startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                    OVERLAY_SETTINGS)
            }.onFailure { message("无法打开系统授权设置") }
        }
    }

    @Deprecated("Platform result dispatch for overlay settings")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != OVERLAY_SETTINGS) return
        if (Settings.canDrawOverlays(this)) launchOverlay()
        else {
            pendingOverlay = null
            message("未获得悬浮窗权限。仍可查看和保存任务。")
        }
    }

    private fun launchOverlay() {
        val id = pendingOverlay ?: return
        pendingOverlay = null
        runCatching {
            startForegroundService(Intent(this, OverlayService::class.java).putExtra(OverlayService.TASK_ID, id))
        }.onFailure { message("浮窗启动失败，请检查权限后重试") }
    }

    internal fun confirm(title: String, detail: String, action: String, click: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("取消", null)
            .setPositiveButton(action) { _, _ -> click() }.show()
    }

    internal fun pickDate(date: LocalDate, apply: (LocalDate) -> Unit) {
        DatePickerDialog(this, { _, year, month, day -> apply(LocalDate.of(year, month + 1, day)) },
            date.year, date.monthValue - 1, date.dayOfMonth).show()
    }

    internal fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    internal fun title(value: String, size: Int = 17) = label(value, size, palette.text, true).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(4), dp(2), dp(4))
    }
    internal fun detail(value: String, warning: Boolean = false) =
        label(value, 14, if (warning) palette.alert else palette.subdued).apply {
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
    internal fun button(value: String, selected: Boolean = false, click: () -> Unit) =
        control(palette, value, selected, click).apply { isEnabled = !busy && !storageError }
    internal fun message(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
    private fun onScreen(update: () -> Unit) = runOnUiThread { if (!isDestroyed && !isFinishing) update() }

    @android.annotation.SuppressLint("GestureBackNavigation") // API 33+ uses the platform dispatcher above.
    @Deprecated("Platform fallback on versions below API 33")
    override fun onBackPressed() = navigateBack()

    private fun navigateBack() {
        if (busy) return
        if (screen == Screen.EDITOR) finish()
        else show(if (preview?.replaceRevision != null) Screen.ISSUE else Screen.EDITOR)
    }

    private companion object {
        const val OVERLAY_SETTINGS = 301
        val worker = Executors.newSingleThreadExecutor()
    }
}

internal fun LinearLayout.weighted(view: android.view.View) {
    addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = context.dp(3) })
}
