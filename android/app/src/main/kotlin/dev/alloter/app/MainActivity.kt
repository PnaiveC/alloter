package dev.alloter.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val files by lazy { AllocationFiles(applicationContext) }
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var navigation: Button
    private var editor: DraftEditor? = null
    private var resultAction: Button? = null
    private var resultStatus: TextView? = null
    private var draft = Draft.example()
    private var saved: Plan? = null
    private var shown: Plan? = null
    private var busy = true
    private var draftRevision = 0
    private var backCallbackCleanup: (() -> Unit)? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        root = column().apply {
            setBackgroundColor(screenColor)
            isFocusableInTouchMode = true
        }
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(label("道具分配助手", 22, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        navigation = action("") {
            if (shown != null) showEditor() else saved?.let(::showResult)
        }
        heading.addView(navigation, LinearLayout.LayoutParams(-2, -2))
        root.addView(heading, LinearLayout.LayoutParams(-1, -2))
        body = column()
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        applyInsets()
        body.addView(ProgressBar(this), LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(24)
        })
        refreshActions()
        restore()
    }

    private fun applyInsets() {
        val side = dp(16)
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.ime()
                )
                view.setPadding(side + safe.left, dp(4) + safe.top, side + safe.right, safe.bottom + dp(8))
                insets
            }
            root.requestApplyInsets()
        } else {
            root.fitsSystemWindows = true
            body.setPadding(side, 0, side, dp(8))
            (navigation.parent as View).setPadding(side, dp(4), side, 0)
        }
    }

    private fun restore() {
        worker.execute {
            val restoredDraft = runCatching { files.readDraft() }
            val restoredPlan = runCatching { files.readPlan() }
            onScreen {
                draft = restoredDraft.getOrNull() ?: Draft.example()
                saved = restoredPlan.getOrNull()
                busy = false
                showEditor()
                val warnings = listOfNotNull(
                    if (restoredDraft.isFailure) "草稿无法读取，已载入示例" else null,
                    if (restoredPlan.isFailure) "已保存的方案无法恢复" else null
                )
                if (warnings.isNotEmpty()) message(warnings.joinToString("，"))
            }
        }
    }

    private fun showEditor() {
        shown = null
        updateBackCallback()
        resultAction = null
        resultStatus = null
        body.removeAllViews()
        val next = DraftEditor(this, draft, ::saveDraft, ::generate)
        editor = next
        body.addView(next, LinearLayout.LayoutParams(-1, -1))
        root.requestFocus()
        refreshActions()
    }

    private fun showResult(plan: Plan) {
        shown = plan
        updateBackCallback()
        editor = null
        body.removeAllViews()
        body.addView(action("重新生成", ::generate), LinearLayout.LayoutParams(-2, -2))
        resultStatus = label("", 14, success).also { body.addView(it) }
        body.addView(PlanMatrix(this, plan), LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(8)
            bottomMargin = dp(6)
        })
        val legend = LinearLayout(this)
        for ((index, item) in plan.items.withIndex()) {
            legend.addView(label("${'A' + index}  $item", 13, itemColors[index], true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                tooltipText = item
                setPadding(dp(4), 0, dp(4), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(legend)
        resultAction = action("") {
            if (shown === saved) openOverlay() else confirmPlan(plan)
        }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        refreshActions()
    }

    private fun refreshActions() {
        val plan = shown
        navigation.text = if (plan != null) "返回配置" else "已保存"
        navigation.visibility = if (plan != null || saved != null) View.VISIBLE else View.GONE
        navigation.isEnabled = !busy
        editor?.setBusy(busy)
        if (plan != null) {
            val stored = saved === plan
            val status = when {
                busy -> "处理中…"
                stored -> "已保存"
                else -> "待确认保存"
            }
            resultStatus?.text = getString(R.string.plan_status, TOTAL_STOCK, status)
            resultAction?.text = if (stored) "开启游戏浮窗" else "保存分配方案"
            resultAction?.isEnabled = !busy
        }
    }

    private fun saveDraft(next: Draft) {
        draft = next
        val revision = ++draftRevision
        worker.execute {
            runCatching { files.writeDraft(next) }.onFailure {
                onScreen { if (revision == draftRevision) message("草稿保存失败，请检查设备存储") }
            }
        }
    }

    private fun generate() {
        if (busy) return
        val input = draft
        validateDraft(input)?.let {
            message(it)
            return
        }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
        root.requestFocus()
        busy = true
        refreshActions()
        worker.execute {
            val result = runCatching { generatePlan(input) }
            onScreen {
                busy = false
                when {
                    result.isFailure -> message("生成失败：${result.exceptionOrNull()?.message.orEmpty()}")
                    draft !== input -> message("配置已修改，请重新生成")
                    else -> showResult(result.getOrThrow())
                }
                refreshActions()
            }
        }
    }

    private fun confirmPlan(plan: Plan) {
        if (busy) return
        AlertDialog.Builder(this)
            .setTitle(if (saved == null) "保存方案？" else "替换已保存方案？")
            .setMessage("保存后，游戏浮窗将查询这份分配方案。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认保存") { _, _ -> savePlan(plan) }
            .show()
    }

    private fun savePlan(plan: Plan) {
        busy = true
        refreshActions()
        worker.execute {
            val result = runCatching { files.writePlan(plan) }
            runOnUiThread {
                if (result.isSuccess) OverlayService.onPlanSaved?.invoke()
                if (isDestroyed || isFinishing) return@runOnUiThread
                busy = false
                if (result.isSuccess) {
                    saved = plan
                    message("分配方案已保存")
                } else {
                    message("方案保存失败，请重试")
                }
                refreshActions()
            }
        }
    }

    private fun openOverlay() {
        if (Settings.canDrawOverlays(this)) {
            launchOverlay()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("允许显示在其他应用上层")
            .setMessage("在系统设置中为「道具分配助手」开启权限，返回后即可启动浮窗。")
            .setNegativeButton("取消", null)
            .setPositiveButton("打开设置") { _, _ -> openOverlaySettings() }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun openOverlaySettings() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivityForResult(intent, OVERLAY_SETTINGS) }
            .onFailure { message("无法打开系统授权设置") }
    }

    @Deprecated("Overrides platform Activity result dispatch for overlay settings")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == OVERLAY_SETTINGS) {
            if (Settings.canDrawOverlays(this)) launchOverlay()
            else message("未获得悬浮窗权限。仍可查看和保存方案。")
        }
    }

    private fun launchOverlay() {
        if (saved == null) {
            message("请先保存分配方案")
            return
        }
        runCatching { startForegroundService(Intent(this, OverlayService::class.java)) }
            .onSuccess { message("可切换至游戏，点击悬浮球查询") }
            .onFailure { message("浮窗启动失败，请检查权限后重试") }
    }

    private fun updateBackCallback() {
        backCallbackCleanup?.invoke()
        backCallbackCleanup = null
        if (Build.VERSION.SDK_INT >= 33 && shown != null) {
            val dispatcher = onBackInvokedDispatcher
            val callback = android.window.OnBackInvokedCallback { if (!busy) showEditor() }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallbackCleanup = { dispatcher.unregisterOnBackInvokedCallback(callback) }
        }
    }

    @SuppressLint("GestureBackNavigation") // API 33+ uses OnBackInvokedDispatcher.
    @Suppress("DEPRECATION")
    @Deprecated("Handles the back button on Android 12 and earlier")
    override fun onBackPressed() {
        if (shown == null) super.onBackPressed() else if (!busy) showEditor()
    }

    override fun onDestroy() {
        backCallbackCleanup?.invoke()
        super.onDestroy()
    }

    private fun onScreen(update: () -> Unit) {
        runOnUiThread { if (!isDestroyed && !isFinishing) update() }
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val OVERLAY_SETTINGS = 1
        private val worker = Executors.newSingleThreadExecutor()
    }
}
