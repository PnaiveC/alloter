package dev.alloter.app

import android.app.AlertDialog
import android.content.Context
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
    header.addView(button("返回") {
        show(when {
            candidate?.replaceRevision != null -> MainActivity.Screen.ISSUE
            candidate != null -> MainActivity.Screen.EDITOR
            else -> MainActivity.Screen.HISTORY
        })
    })
    header.weighted(title(if (candidate == null) "已保存方案" else "方案预览"))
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
            mutate("方案已保存") { it.commit(candidate, LocalDate.now()) }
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
        area.addView(detail("请先生成并保存${modeName(mode)}任务"))
        return
    }
    val config = task.config
    val heading = row()
    heading.weighted(title(task.displayName(this)))
    heading.addView(button("切换任务") { show(MainActivity.Screen.HISTORY) })
    area.addView(heading)
    if (config.start == null) {
        area.addView(detail("绑定旧方案的活动日期后可记录发放。"))
        area.addView(button("绑定活动日期", true) { bindDate(task) })
        return
    }
    val slot = issueSlot ?: config.initialSlot(today)
    if (mode == Mode.DAILY) {
        val dates = row()
        repeat(config.mode.slots) { day ->
            val label = config.mode.dayLabel(day, config.start)
            val control = button(label, day == slot) { issueSlot = day; render(preserveScroll = true) }
            control.contentDescription = "${config.weekday(day)} ${config.slotDate(day)?.shortDate().orEmpty()}"
            dates.addView(control, LinearLayout.LayoutParams(dp(40), dp(44)).apply {
                marginEnd = dp(5)
                bottomMargin = dp(10)
            })
        }
        area.addView(HorizontalScrollView(this).apply {
            addView(dates)
            post { scrollTo(dates.getChildAt(slot).left - width / 3, 0) }
        })
    }
    val summary = TaskSummary(task, today)
    val expired = summary.stock.values.sumOf { it.expired }
    if (expired > 0) area.addView(detail("$expired 份未发放库存已失效", true))
    val names = config.players.associate { it.id to it.name }
    config.items.forEachIndexed { index, item ->
        val card = card(palette)
        card.addView(title("${itemMark(index)}  ${item.name}"))
        val records = task.schedule.recipients(slot, item.id)
        if (records.isEmpty()) card.addView(detail("无分配"))
        for (record in records) {
            val status = record.status(config, today)
            val name = names.getValue(record.portion.playerId)
            val line = row()
            val expiredLabel = if (status == IssueStatus.EXPIRED) " · 已失效" else ""
            line.weighted(detail("$name · 1 份$expiredLabel", status == IssueStatus.EXPIRED))
            if (record.issuedOn != null) {
                line.addView(button("✓") {
                    mutate(keepScroll = true) {
                        it.changeIssue(task.id, task.revision, record.portion, false, LocalDate.now())
                    }
                }.apply {
                    background = null
                    setTextColor(palette.item(0))
                    textSize = 21f
                    contentDescription = "撤销${name}的发放记录"
                }, dp(48), dp(48))
            }
            card.addView(line)
        }
        area.addCard(card)
    }
}

internal fun MainActivity.renderHistory() {
    val area = scrollBody()
    if (state.tasks.isEmpty()) area.addView(detail("暂无历史任务"))
    for (task in state.tasks) {
        val card = card(palette)
        card.addView(title(task.displayName(this)))
        card.addView(detail("${task.config.players.size} 名玩家 · ${task.config.items.size} 种道具"))
        val actions = row()
        actions.weighted(button("查看") {
            mode = task.config.mode
            screen = MainActivity.Screen.RESULT
            issueSlot = null
            mutate { it.select(task.id) }
        })
        actions.weighted(button("复制") { copyTask(task) })
        actions.weighted(button("删除") {
            confirm("删除此任务？", task.displayName(this), "删除") {
                mutate("任务已删除") { it.delete(task.id, task.revision) }
            }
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
