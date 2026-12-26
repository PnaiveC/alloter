package dev.alloter.app

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.Filter
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.time.LocalDate

internal fun MainActivity.renderEditor() {
    addModes()
    val area = scrollBody()
    val draft = state.drafts[mode] ?: TaskDraft.example(mode, today).copy(byScore = true)
    val unit = if (draft.byScore) "分数" else "额度"
    fun currentDraft() = state.drafts[draft.mode] ?: draft
    val last = draft.start.plusDays(if (mode == Mode.DAILY) 7 else 6)
    val overview = card(palette)
    val dates = row()
    dates.weighted(title(draft.start.rangeToLabel(last, today), 16))
    area.addView(dates)
    val active = state.active(mode)
    val metrics = row()
    val targetFormat = java.text.NumberFormat.getIntegerInstance().apply { isGroupingUsed = false }
    val targetTotal = title(targetFormat.format(draft.players.sumOf { (parseQuota(if (draft.byScore) it.score else it.quota) ?: 0L).toBigInteger() }), 24).apply { gravity = Gravity.CENTER }
    val delivered = title(targetFormat.format(0), 24).apply { gravity = Gravity.CENTER }
    val values = listOf(
        "理论总额度" to title(targetFormat.format(STOCK_PER_SLOT * draft.personalLimit), 24),
        (if (draft.byScore) "总分数" else "目标总额度") to targetTotal,
        "已发放额度" to delivered
    )
    values.forEach { (name, value) ->
        metrics.weighted(column().apply {
            addView(detail(name).apply { gravity = Gravity.CENTER }, -1, -2)
            addView(value.apply { gravity = Gravity.CENTER }, -1, -2)
        })
    }
    overview.addView(metrics)
    if (active != null) {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(palette.accent)
            progressBackgroundTintList = ColorStateList.valueOf(palette.tint)
        }
        overview.addView(bar)
        val config = active.config
        val period = config.start?.rangeToLabel(checkNotNull(config.end), today) ?: "未绑定日期"
        val percent = label("", 14, palette.item(0), true)
        overview.addView(row().apply {
            weighted(detail("已保存 · $period"))
            addView(percent)
        })
        val pending = detail("")
        overview.addView(pending)
        val slot = config.initialSlot(today)
        if (config.current(slot, today)) {
            pending.setOnClickListener {
                issueSlot = slot
                show(MainActivity.Screen.ISSUE)
            }
        }
        refreshOverview = {
            val task = state.task(active.id)
            val issued = TaskSummary(task, today).issued
            delivered.text = targetFormat.format(issued)
            bar.progress = (100.0 * issued / config.theoreticalTotal).toInt()
            percent.text = java.text.NumberFormat.getPercentInstance().format(bar.progress / 100.0)
            val scope = if (mode == Mode.DAILY) "今日" else "本周"
            val records = task.schedule.records.filter { it.portion.slot == slot }
            val remaining = records.filter { it.issuedOn == null }.groupingBy { it.portion.itemId }.eachCount()
            pending.text = when {
                config.start == null -> "绑定日期后查看待发"
                !config.current(slot, today) -> if (config.expired(slot, today)) "任务已结束" else "任务未开始"
                records.isEmpty() -> "${scope}无安排"
                remaining.isEmpty() -> "${scope}已全部发放 ✓"
                else -> "${scope}待发 ${remaining.values.sum()} 份 ›  " + config.items.mapNotNull { item ->
                    remaining[item.id]?.let { "${item.name} × $it" }
                }.joinToString("、")
            }
        }
        refreshOverview?.invoke()
    }
    dates.addView(button(if (mode == Mode.DAILY) "修改日期 ›" else "选择自然周") {
        pickDate(draft.start) {
            edit(currentDraft().copy(start = if (draft.mode == Mode.WEEKLY) draft.mode.normalize(it) else it))
        }
    })
    if (active != null || mode == Mode.WEEKLY) overview.addView(row().apply {
        if (mode == Mode.WEEKLY) weighted(button("沿用上周配置") { previousWeek(currentDraft()) })
        if (active != null) weighted(button("查看已保存方案") { show(MainActivity.Screen.RESULT) })
    })
    area.addCard(overview)

    val items = card(palette)
    items.addView(row().apply {
        addView(title("道具配置"), LinearLayout.LayoutParams(0, -2, 1f))
        addView(button("＋ 添加道具") { editItem(currentDraft(), null) })
    })
    draft.items.forEachIndexed { index, item ->
        val amount = (parseQuota(item.weight) ?: 0) * draft.mode.slots * STOCK_PER_SLOT
        items.addView(editorRow(
            item.name.ifBlank { "未命名道具" }, "单份 ${item.weight} 额度  ·  每时段 5 份", "$amount  ›", index
        ) { editItem(currentDraft(), item) })
    }
    items.addView(row().apply {
        weighted(title("优化策略", 15))
        addView(button(draft.strategy.title) {
            AlertDialog.Builder(this@renderEditor).setTitle("优化策略").setSingleChoiceItems(
                Strategy.entries.map { it.title }.toTypedArray(), draft.strategy.ordinal
            ) { dialog, index ->
                dialog.dismiss()
                edit(currentDraft().copy(strategy = Strategy.entries[index]))
            }.setNegativeButton("取消", null).show()
        })
    })

    area.addCard(items)

    fun addPlayer() {
        val current = currentDraft()
        val id = (current.players.maxOfOrNull { it.id } ?: 0) + 1
        edit(current.copy(players = current.players + PlayerInput(id, nextPlayerName(current.players), "1")))
    }
    val people = card(palette)
    people.addView(row().apply {
        weighted(title("人员目标"))
        addView(button("常用名单") { currentFocus?.clearFocus(); editPlayerNames(playerNames()) },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        addView(button("＋ 添加玩家") { addPlayer() })
    })
    people.addView(row().apply {
        weighted(button("按分数分配", draft.byScore) { edit(currentDraft().copy(byScore = true)) })
        weighted(button("手动指定额度", !draft.byScore) { edit(currentDraft().copy(byScore = false)) })
    })
    people.addView(button("批量添加玩家") { batchPlayers(currentDraft()) })
    people.addView(detail(if (draft.byScore) "按分数占比分配，填 0 不参与分配"
        else if (draft.personalLimit == 0L) "添加道具后可设置目标额度"
        else "目标 0–${draft.personalLimit}，填 0 不参与分配"))
    people.addView(row().apply {
        weighted(detail("玩家名称"))
        addView(detail(unit).apply { gravity = Gravity.CENTER }, dp(80), -2)
        addView(android.view.View(this@renderEditor), dp(48), 1)
    })
    draft.players.forEach { player ->
        val name = AutoCompleteTextView(this).apply {
            hint = "玩家名称"
            setSingleLine()
            setText(player.name, false)
            setSelectAllOnFocus(true)
            threshold = 1
            setAdapter(PlayerNameAdapter(this@renderEditor))
            var original = player.name
            setOnFocusChangeListener { _, focused ->
                val value = text.toString()
                if (!focused && value != original) {
                    rememberPlayers(listOf(value))
                    original = value
                }
            }
        }
        val quota = field(unit, if (draft.byScore) player.score else player.quota, numeric = true)
        for (input in listOf(name, quota)) input.apply {
            textSize = 15f
            setTextColor(palette.text)
            setHintTextColor(palette.subdued)
            gravity = if (input == quota) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rounded(palette.background, 9).apply {
                    setStroke(dp(1), palette.accent)
                })
                addState(intArrayOf(), rounded(palette.background, 9))
            }
        }
        fun savePlayer() {
            val current = currentDraft()
            val next = current.copy(players = current.players.map {
                when {
                    it.id != player.id -> it
                    draft.byScore -> it.copy(name = name.text.toString(), score = quota.text.toString())
                    else -> it.copy(name = name.text.toString(), quota = quota.text.toString())
                }
            })
            targetTotal.text = targetFormat.format(next.players.sumOf { (parseQuota(if (draft.byScore) it.score else it.quota) ?: 0L).toBigInteger() })
            edit(next, redraw = false)
        }
        name.observeEdit(::savePlayer)
        quota.observeEdit(::savePlayer)
        people.addView(row().apply {
            weighted(name)
            addView(quota, LinearLayout.LayoutParams(dp(80), -2))
            addView(button("删除") {
                val current = currentDraft()
                edit(current.copy(players = current.players.filterNot { it.id == player.id }))
            }.apply {
                setTextColor(palette.subdued)
                icon(R.drawable.ic_trash, "删除玩家 ${player.name}")
            }, dp(48), dp(48))
        })
    }
    if (draft.players.isNotEmpty()) people.addView(button("＋ 添加玩家") { addPlayer() })
    area.addCard(people)
    body.addView(button("预览与微调额度", true) {
        currentFocus?.clearFocus()
        runCatching { currentDraft().configuration().also { checkInputs(it, today) } }.onSuccess { review(it) }
            .onFailure { message(it.message ?: "配置无效") }
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
}

internal fun MainActivity.copyTask(task: Task, start: LocalDate? = null) {
    val draft = task.config.copyDraft(LocalDate.now())
    confirm("复制配置？", "当前${modeName(draft.mode)}草稿将载入复制的配置，请核对后生成新方案。", "载入配置") {
        mode = draft.mode
        screen = MainActivity.Screen.EDITOR
        edit(if (start == null) draft else draft.copy(start = start))
    }
}

private fun MainActivity.previousWeek(draft: TaskDraft) {
    val choices = state.tasks.filter { it.config.mode == Mode.WEEKLY && it.config.start == draft.start.minusWeeks(1) }
    when (choices.size) {
        0 -> message("上个自然周没有已保存任务")
        1 -> copyTask(choices.first(), draft.start)
        else -> AlertDialog.Builder(this).setTitle("选择上周任务")
            .setItems(choices.map { it.displayName(this) }.toTypedArray()) { _, index -> copyTask(choices[index], draft.start) }
            .show()
    }
}

private fun MainActivity.editItem(draft: TaskDraft, item: ItemInput?) {
    val name = field("道具名称", item?.name.orEmpty())
    val weight = field("单份额度", item?.weight ?: "1", true)
    val remove = item?.let { entry ->
        { confirm("删除道具？", entry.name, "删除") {
            edit(draft.copy(items = draft.items.filterNot { it.id == entry.id }))
        } }
    }
    editDialog(if (item == null) "添加道具" else "编辑道具", name, weight, remove) {
        val value = parseQuota(weight.text.toString())
        val display = name.text.toString().trim()
        when {
            display.isEmpty() -> { name.error = "请填写道具名称"; false }
            value == null || value !in 1..Int.MAX_VALUE -> {
                weight.error = "请输入 1 至 ${Int.MAX_VALUE} 的整数"
                false
            }
            else -> {
                val next = ItemInput(item?.id ?: ((draft.items.maxOfOrNull { it.id } ?: 0) + 1), display, value.toString())
                edit(draft.copy(items = if (item == null) draft.items + next
                    else draft.items.map { if (it.id == item.id) next else it }))
                true
            }
        }
    }
}

private fun MainActivity.editPlayerNames(names: List<String>) {
    val input = EditText(this).apply {
        hint = "每行一个玩家名，清空可删除全部"
        minLines = 4
        maxLines = 8
        gravity = Gravity.TOP or Gravity.START
        setText(names.joinToString("\n"))
    }
    AlertDialog.Builder(this).setTitle("常用名单").setView(column().apply {
        setPadding(dp(20), dp(8), dp(20), dp(8))
        addView(detail("每行一个名字，保存后可在玩家名称栏输入开头几个字补全。"))
        addView(input)
    }).setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
        val value = savedPlayerNames(input.text.toString()).joinToString("\n")
        getSharedPreferences("players", 0).edit().putString("names", value).apply()
        render(preserveScroll = true)
    }.show()
}

private fun android.content.Context.playerNames() =
    savedPlayerNames(getSharedPreferences("players", 0).getString("names", "").orEmpty())

private fun MainActivity.rememberPlayers(entered: List<String>) {
    val saved = playerNames()
    val updated = rememberNames(saved, entered)
    if (updated != saved) {
        getSharedPreferences("players", 0).edit().putString("names", updated.joinToString("\n")).apply()
    }
}

private class PlayerNameAdapter(context: android.content.Context) :
    ArrayAdapter<String>(context, android.R.layout.simple_dropdown_item_1line) {
    private val prefixFilter = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            val matches = matchingNames(context.playerNames(), constraint?.toString().orEmpty())
            return FilterResults().apply {
                values = matches
                count = matches.size
            }
        }

        override fun publishResults(constraint: CharSequence?, results: FilterResults) {
            setNotifyOnChange(false)
            clear()
            addAll((results.values as List<*>).filterIsInstance<String>())
            notifyDataSetChanged()
        }
    }

    override fun getFilter(): Filter = prefixFilter
}

internal fun EditText.observeEdit(update: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) = update()
        override fun afterTextChanged(value: Editable?) = Unit
    })
}

private fun MainActivity.editorRow(
    name: String, description: String, value: String, index: Int? = null, click: () -> Unit
) = row().apply {
    minimumHeight = dp(52)
    setPadding(0, dp(4), 0, dp(4))
    foreground = RippleDrawable(ColorStateList.valueOf(0x22008776), null, rounded(palette.tint, 10))
    if (index != null) addView(label(itemMark(index), 16, palette.item(index), true).apply {
        background = rounded(palette.soft(palette.item(index)), 10)
        gravity = Gravity.CENTER
    }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) })
    weighted(column().apply {
        addView(title(name).apply { setPadding(dp(2), 0, dp(2), 0) })
        if (description.isNotEmpty()) addView(detail(description).apply { setPadding(dp(2), 0, dp(2), 0) })
    })
    addView(title(value))
    setOnClickListener { click() }
    isFocusable = true
}

internal fun MainActivity.field(description: String, value: String, numeric: Boolean = false) =
    EditText(this).apply {
        hint = description
        setSingleLine()
        if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
        setText(value)
    }

private fun MainActivity.editDialog(
    title: String, first: EditText, second: EditText, remove: (() -> Unit)?, save: () -> Boolean
) {
    val content = column().apply {
        setPadding(dp(18), dp(4), dp(18), dp(8))
        addView(detail(first.hint.toString()))
        addView(first)
        addView(detail(second.hint.toString()))
        addView(second)
    }
    val builder = AlertDialog.Builder(this).setTitle(title).setView(content)
        .setPositiveButton("保存", null).setNegativeButton("取消", null)
    if (remove != null) builder.setNeutralButton("删除") { _, _ -> remove() }
    val dialog = builder.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save()) dialog.dismiss() }
}

private fun MainActivity.batchPlayers(draft: TaskDraft) {
    val input = EditText(this).apply {
        hint = "小明 3\n小雨 0\n阿白"
        minLines = 4
        maxLines = 8
        gravity = Gravity.TOP or Gravity.START
    }
    val dialog = AlertDialog.Builder(this).setTitle("批量添加玩家").setView(column().apply {
        setPadding(dp(20), dp(8), dp(20), dp(8))
        addView(detail("每行一人，姓名和${if (draft.byScore) "分数" else "额度"}用空格、逗号或制表符分隔。省略数值默认 1，追加到当前名单。"))
        addView(input)
    }).setNegativeButton("取消", null).setPositiveButton("追加", null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        runCatching { draft.appendPlayers(input.text.toString()) }.onFailure {
            input.error = it.message
        }.onSuccess {
            rememberPlayers(it.players.drop(draft.players.size).map { player -> player.name })
            dialog.dismiss()
            edit(it)
        }
    }
}
