package dev.alloter.app

import android.app.AlertDialog
import android.widget.CheckBox
import android.widget.ScrollView

internal fun MainActivity.review(config: TaskConfig) {
    val model = QuotaReview(config)
    val content = column()
    val status = detail("")
    val warning = detail("", true)
    val approximate = CheckBox(this).apply {
        text = "智能近似（默认严格匹配，勾选允许偏差）"
        setTextColor(palette.text)
    }
    val locks = config.players.associate { it.id to CheckBox(this) }
    val fields = config.players.mapIndexed { index, player ->
        val id = player.id
        val value = model.suggested.getValue(id)
        val caption = detail("")
        val input = field("最终额度", value.toString(), true)
        input.setTextColor(palette.text)
        fun updateCaption() {
            val daily = if (config.mode == Mode.DAILY) {
                " · 日均 %.2f".format((parseQuota(input.text.toString()) ?: 0L) / config.mode.slots.toDouble())
            } else ""
            val score = config.source?.takeIf { it.byScore }?.players?.get(index)?.score
            val suffix = if (score == null) "" else " · ${score}分"
            caption.text = getString(R.string.quota_player, player.name, suffix, value, daily)
        }
        updateCaption()
        input.observeEdit(::updateCaption)
        content.addView(row().apply {
            weighted(caption)
            addView(input, dp(86), -2)
            addView(locks.getValue(id).apply { contentDescription = "锁定${player.name}" })
        })
        id to input
    }.toMap()
    fun values() = fields.mapValues { (_, input) ->
        requireNotNull(parseQuota(input.text.toString())?.takeIf { it in 0..config.personalLimit }) {
            "最终额度须为 0 至 ${config.personalLimit} 的整数"
        }
    }
    var updating = false
    fun refresh() {
        if (updating) return
        val total = config.theoreticalTotal
        status.text = getString(R.string.quota_total, total)
        warning.text = runCatching {
            val current = values()
            val sum = current.values.sum()
            status.text = getString(R.string.quota_remaining, total, sum, total - sum)
            model.confirm(current, !approximate.isChecked)
        }.exceptionOrNull()?.message.orEmpty()
    }
    fun replace(next: Map<Long, Long>) {
        updating = true
        fields.forEach { (id, input) -> input.setText("%d".format(java.util.Locale.ROOT, next.getValue(id))) }
        updating = false
        refresh()
    }
    fields.forEach { (id, input) ->
        input.observeEdit {
            if (!updating) locks.getValue(id).isChecked = true
            refresh()
        }
    }
    approximate.setOnCheckedChangeListener { _, _ -> refresh() }
    val view = column().apply {
        setBackgroundColor(palette.background)
        setPadding(dp(16), dp(6), dp(16), 0)
        addView(status)
        addView(detail("修改后自动勾选锁定，平衡时仅调整未锁定人员"))
        addView(ScrollView(this@review).apply { addView(content) },
            android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        addView(row().apply {
            weighted(button("自动平衡") {
                runCatching { model.balance(values().filterKeys { locks.getValue(it).isChecked }) }
                    .onSuccess(::replace).onFailure { warning.text = it.message }
            })
            weighted(button("恢复建议值") {
                locks.values.forEach { it.isChecked = false }
                replace(model.suggested)
            })
        })
        addView(approximate)
        addView(warning)
    }
    val dialog = AlertDialog.Builder(this).setTitle("确认周期额度").setView(view)
        .setNegativeButton("返回配置", null).setPositiveButton("生成方案", null).create()
    refresh()
    dialog.show()
    dialog.window?.setLayout(-1, -1)
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val strict = !approximate.isChecked
        runCatching { model.confirm(values(), strict) }.onFailure { warning.text = it.message }.onSuccess {
            dialog.dismiss()
            generate(it, strict = strict) { reason ->
                warning.text = reason
                dialog.show()
            }
        }
    }
}
