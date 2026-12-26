package dev.alloter.app

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate

internal fun Task.displayName(context: Context): String =
    "${context.modeName(config.mode)} · ${config.period()}"

internal fun MainActivity.renderResult() {
    val candidate = preview
    val task = candidate?.task ?: state.active(mode)
    if (task == null) {
        body.addView(detail("暂无已保存方案"))
        return
    }
    val config = task.config
    val summary = TaskSummary(task, today)
    val header = row()
    header.addView(button("‹ 返回") {
        show(when {
            candidate?.replaceRevision != null -> MainActivity.Screen.ISSUE
            candidate != null -> MainActivity.Screen.EDITOR
            else -> MainActivity.Screen.HISTORY
        })
    })
    header.weighted(title(if (candidate == null) "已保存方案" else "方案预览", 20))
    header.addView(button("额度与库存") { showSummary(task) })
    body.addView(header)
    body.addView(detail(task.displayName(this)))
    val warnings = diagnostics(task, summary)
    body.addView(detail(warnings.firstOrNull() ?: "方案已通过约束校验", warnings.isNotEmpty()))
    if (config.mode == Mode.DAILY) {
        body.addView(PlanMatrix(this, task, summary, palette, today), LinearLayout.LayoutParams(-1, 0, 1f))
        val legend = row()
        config.items.forEachIndexed { index, item ->
            legend.addView(label("${itemMark(index)}  ${item.name} · ${item.weight}", 13, palette.item(index), true)
                .apply { setPadding(dp(8), dp(6), dp(8), dp(6)) })
        }
        body.addView(HorizontalScrollView(this).apply { addView(legend) })
    } else {
        val area = scrollBody()
        val names = config.players.associate { it.id to it.name }
        config.items.forEachIndexed { index, item ->
            val card = card(palette)
            card.addView(title("${itemMark(index)}  ${item.name}"))
            card.addView(detail("单份 ${item.weight} 额度"))
            val recipients = task.schedule.recipients(0, item.id)
            if (recipients.isEmpty()) card.addView(detail("无分配"))
            for (record in recipients) {
                card.addView(detail("${names.getValue(record.portion.playerId)} · 1 份"))
            }
            area.addCard(card)
        }
    }
    val actions = row()
    if (candidate != null) {
        actions.weighted(button(if (candidate.replaceRevision == null) "保存分配任务" else "保存重新优化方案", true) {
            fun save() = mutate("方案已保存") { it.commit(candidate, LocalDate.now()) }
            val differences = config.players.mapNotNull { player ->
                val actual = summary.projected[player.id] ?: 0L
                if (actual == player.target) null else "${player.name}  ${player.target} → $actual"
            }
            if (differences.isEmpty()) save()
            else confirm("确认采用近似方案？", differences.joinToString("\n"), "确认保存", ::save)
        })
    } else {
        if (config.start == null) actions.weighted(button("绑定活动日期") { bindDate(task) })
        else actions.weighted(button("发放管理") { issueSlot = null; show(MainActivity.Screen.ISSUE) })
        actions.weighted(button("开启游戏浮窗", true) { openOverlay(task.id) })
    }
    body.addView(actions)
}

private fun diagnostics(task: Task, summary: TaskSummary): List<String> {
    val config = task.config
    val projected = summary.projected.values.sum()
    val target = config.players.sumOf { it.target }
    return buildList {
        if (summary.stock.values.any { it.expired > 0 }) add("有未发库存已过期失效")
        if (summary.stock.values.any { it.unassigned > 0 }) add("满足资格的玩家不足，部分有效库存未分配")
        if (task.schedule.targetsAdapted) add("已按库存总额度 ${config.theoreticalTotal} 调整分配目标")
        else if (target != projected) add("目标合计 $target，当前预计 $projected")
        else if (config.players.any { (summary.projected[it.id] ?: 0) != it.target }) {
            add(if (task.schedule.budgetReached) "当前方案存在个人偏差"
                else "受整份额度、领取上限或锁定记录影响，当前方案存在个人偏差")
        }
        if (task.schedule.budgetReached) add("组合搜索已达到预算，已保留当前最佳可行结果")
    }
}

private fun MainActivity.showSummary(task: Task) {
    val summary = TaskSummary(task, today)
    val adjusted = if (task.schedule.targetsAdapted) task.config.adaptedTargets() else emptyMap()
    val content = column().apply { setPadding(dp(18), dp(8), dp(18), dp(14)) }
    diagnostics(task, summary).forEach { content.addView(detail(it, true)) }
    content.addView(title("个人额度"))
    task.config.players.forEach { player ->
        val projected = summary.projected[player.id] ?: 0
        val deviation = projected - (adjusted[player.id] ?: player.target)
        val sign = if (deviation > 0) "+" else ""
        val adaptation = adjusted[player.id]?.let { " · 调整后 $it" }.orEmpty()
        content.addView(detail("${player.name} · 目标 ${player.target}$adaptation · 预计 $projected · 偏差 $sign$deviation"))
    }
    content.addView(title("道具库存"))
    task.config.items.forEach { item ->
        val stock = summary.stock.getValue(item.id)
        content.addView(detail("${item.name} · 未分配 ${stock.unassigned} 份 · 已失效 ${stock.expired} 份"))
    }
    AlertDialog.Builder(this).setTitle("额度与库存").setView(ScrollView(this).apply { addView(content) })
        .setPositiveButton("关闭", null).show()
}

internal fun MainActivity.renderIssues() {
    addModes()
    val area = scrollBody()
    val task = state.active(mode)
    if (task == null) {
        area.addCard(emptyTaskCard("暂无${modeName(mode)}任务"))
        return
    }
    val config = task.config
    val heading = row()
    heading.weighted(title(config.start?.rangeToLabel(checkNotNull(config.end), today) ?: "旧方案", 16))
    heading.addView(button("切换任务 ⌄") { show(MainActivity.Screen.HISTORY) })
    area.addView(heading)
    if (config.start == null) {
        area.addView(detail("绑定旧方案的活动日期后可记录发放。"))
        area.addView(button("绑定活动日期", true) { bindDate(task) })
        return
    }
    val slot = issueSlot ?: config.initialSlot(today)
    val bySlot = task.schedule.records.groupBy { it.portion.slot }
    if (mode == Mode.DAILY) {
        val dates = row().apply { gravity = Gravity.CENTER }
        repeat(config.mode.slots) { day ->
            val date = checkNotNull(config.slotDate(day))
            val progress = bySlot[day].orEmpty().issueProgress()
            val caption = if (date == today) "今天" else mode.dayLabel(day, config.start)
            val control = button("$caption\n${date.dayOfMonth}", day == slot) {
                issueSlot = day
                render()
            }.apply {
                isSelected = day == slot
                setPadding(dp(2), dp(4), dp(2), dp(4))
                textSize = 13f
                if (!isSelected) setTextColor(palette.subdued)
                val dot = when {
                    progress.complete -> palette.item(0)
                    date < today && progress.total > 0 -> palette.alert
                    else -> palette.subdued
                }
                val marker = rounded(if (isSelected) palette.onAccent else dot, 4)
                marker.setBounds(0, 0, dp(5), dp(5))
                compoundDrawablePadding = dp(3)
                setCompoundDrawables(null, null, null, marker)
                contentDescription = "${date.shortDate()} ${config.weekday(day)}，已发 ${progress.issued} / ${progress.total}"
            }
            dates.addView(control, LinearLayout.LayoutParams(dp(46), -2))
        }
        area.addView(HorizontalScrollView(this).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            addView(dates)
            setPadding(0, 0, 0, dp(10))
            post { scrollTo(dates.getChildAt(slot).left - width / 3, 0) }
        })
    }
    val records = bySlot[slot].orEmpty()
    val caption = when {
        mode == Mode.WEEKLY -> "本期发放进度"
        config.current(slot, today) -> "今日发放进度"
        else -> "${config.slotDate(slot)?.shortDate()}发放进度"
    }
    area.addCard(card(palette).apply { addProgress(caption, records.issueProgress(), palette) })
    val expired = TaskSummary(task, today).stock.values.sumOf { it.expired }
    if (expired > 0) area.addView(detail("本期 $expired 份未发放库存已失效", true))
    val names = config.players.associate { it.id to it.name }
    val groups = records.groupBy { it.portion.itemId }
    config.items.forEachIndexed { index, item ->
        val card = card(palette)
        val group = groups[item.id].orEmpty()
        val progress = group.issueProgress()
        card.addView(row().apply {
            val color = palette.item(index)
            addView(label(itemMark(index), 15, color, true).apply {
                background = rounded(palette.soft(color), 10)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
            weighted(title(item.name, 16))
            val summary = when {
                group.isEmpty() -> "无分配"
                progress.complete -> "全部完成"
                else -> "已发 ${progress.issued} / ${progress.total}"
            }
            addView(label(summary, 13, if (progress.complete) palette.item(0) else palette.subdued))
            setPadding(0, 0, 0, dp(8))
        })
        for (record in group) {
            val status = record.status(config, today)
            val name = names.getValue(record.portion.playerId)
            card.divider(palette)
            card.addView(row().apply {
                weighted(title(name, 15).apply { typeface = android.graphics.Typeface.DEFAULT })
                addView(detail("1 份"), dp(54), -2)
                val color = when (status) {
                    IssueStatus.ISSUED -> palette.item(0)
                    IssueStatus.EXPIRED -> palette.alert
                    else -> palette.subdued
                }
                val text = when (status) {
                    IssueStatus.ISSUED -> "✓ 已发"
                    IssueStatus.PENDING -> "○ 待发"
                    IssueStatus.PLANNED -> "未到期"
                    IssueStatus.EXPIRED -> "已失效"
                }
                val badge = label(text, 13, color).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(5), dp(6), dp(5))
                    background = rounded(palette.soft(color), 20)
                }
                val target = column().apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    addView(badge, -1, -2)
                    if (status == IssueStatus.ISSUED) {
                        contentDescription = "$name 已发，点击撤销"
                        setOnClickListener {
                            mutate(keepScroll = true) {
                                it.changeIssue(task.id, task.revision, record.portion, false, LocalDate.now())
                            }
                        }
                    }
                }
                addView(target, dp(80), -2)
            })
        }
        area.addCard(card)
    }
}

private fun LinearLayout.divider(palette: Palette) {
    addView(android.view.View(context).apply { setBackgroundColor(palette.tint) }, -1, context.dp(1))
}

private fun LinearLayout.addProgress(caption: String, progress: IssueProgress, palette: Palette) {
    addView(LinearLayout(context).apply {
        weighted(context.label(caption, 15, palette.text, true))
        addView(context.label("${progress.issued} / ${progress.total} 份", 15, palette.item(0), true))
    })
    addView(android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = progress.total.coerceAtLeast(1)
        this.progress = progress.issued
        progressTintList = android.content.res.ColorStateList.valueOf(palette.accent)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(palette.tint)
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
}

private fun MainActivity.emptyTaskCard(caption: String) = card(palette).apply {
    gravity = Gravity.CENTER
    addView(title(caption))
    addView(detail("生成并保存方案后，可在这里查看发放进度。"))
    addView(button("前往分配助手 ›") { show(MainActivity.Screen.EDITOR) })
}

internal fun MainActivity.renderHistory() {
    val area = scrollBody()
    if (state.tasks.isEmpty()) area.addCard(emptyTaskCard("暂无历史任务"))
    for (task in state.tasks) {
        val card = card(palette)
        val config = task.config
        val start = config.start
        val end = config.end
        val status = when {
            start == null || end == null -> "未绑定"
            today < start -> "未开始"
            today > end -> "已结束"
            else -> "进行中"
        }
        val color = if (start != null && end != null && today in start..end) palette.item(0) else palette.subdued
        card.addView(row().apply {
            weighted(title(start?.rangeToLabel(checkNotNull(end), today) ?: "旧方案", 16))
            addView(label(status, 13, color).apply {
                background = rounded(palette.soft(color), 16)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        })
        card.addView(detail("${modeName(config.mode)} · ${config.players.size} 名玩家 · ${config.items.size} 种道具").apply {
            setPadding(dp(2), dp(6), dp(2), dp(12))
        })
        card.addProgress("已发放", task.schedule.records.issueProgress(), palette)
        card.divider(palette)
        val actions = row()
        actions.weighted(button("删除") {
            confirm("删除此任务？", task.displayName(this), "删除") {
                mutate("任务已删除") { it.delete(task.id, task.revision) }
            }
        }.apply { setTextColor(palette.alert) })
        actions.weighted(button("复制") { copyTask(task) })
        actions.weighted(button("查看方案 ›") {
            mode = task.config.mode
            screen = MainActivity.Screen.RESULT
            issueSlot = null
            mutate { it.select(task.id) }
        })
        card.addView(actions)
        area.addCard(card)
    }
}

private fun MainActivity.bindDate(task: Task) {
    pickDate(Mode.DAILY.defaultStart(today)) { start ->
        confirm("绑定活动日期？", "活动从 $start 开始，名单保留。", "绑定") {
            mutate("日期已绑定") { it.bindDate(task.id, task.revision, start) }
        }
    }
}
