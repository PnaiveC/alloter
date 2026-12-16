package dev.alloter.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

@SuppressLint("ViewConstructor") // Created with a plan in MainActivity.
internal class PlanMatrix(
    context: Context,
    task: Task,
    private val summary: TaskSummary,
    private val palette: Palette,
    private val today: java.time.LocalDate
) : FrameLayout(context) {
    private val config = task.config
    private val itemIndices = config.items.mapIndexed { index, item -> item.id to index }.toMap()
    private val assignments = task.schedule.records.groupBy { it.portion.playerId to it.portion.slot }
    private val adjusted = if (task.schedule.targetsAdapted) config.adaptedTargets() else emptyMap()
    private val nameWidth = context.dp(112)
    private val dayWidth = context.dp(if (config.items.size <= 3) 62 else 92)
    private val totalWidth = context.dp(100)
    private val rowHeight = context.dp(48)
    private val header = MatrixRow(heading = true)
    private val rows = ListView(context)
    private val viewport = object : HorizontalScrollView(context) {
        override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
            super.onScrollChanged(x, y, oldX, oldY)
            header.pinName(x)
            for (index in 0 until rows.childCount) (rows.getChildAt(index) as MatrixRow).pinName(x)
        }
    }

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        background = context.rounded(palette.card, 8)
        clipToOutline = true
        val table = context.column()
        table.addView(header, LinearLayout.LayoutParams(-1, rowHeight))
        table.addView(rows, LinearLayout.LayoutParams(-1, 0, 1f))
        rows.dividerHeight = 0
        rows.setSelector(android.R.color.transparent)
        rows.isVerticalScrollBarEnabled = false
        rows.adapter = object : BaseAdapter() {
            override fun getCount() = config.players.size
            override fun getItem(position: Int) = config.players[position]
            override fun getItemId(position: Int) = getItem(position).id
            override fun hasStableIds() = true
            override fun areAllItemsEnabled() = false
            override fun isEnabled(position: Int) = false

            override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                val row = recycled as? MatrixRow ?: MatrixRow(heading = false)
                row.bind(getItem(position), position)
                row.pinName(viewport.scrollX)
                return row
            }
        }
        viewport.addView(table, LayoutParams(nameWidth + config.mode.slots * dayWidth + totalWidth, -1))
        addView(viewport, LayoutParams(-1, -1))
    }

    private inner class MatrixRow(private val heading: Boolean) : FrameLayout(this@PlanMatrix.context) {
        private val name = cell("玩家").apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(context.dp(10), 0, context.dp(6), 0)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        private val days = List(config.mode.slots) { slot ->
            cell(config.slotDate(slot)?.let { "${it.dayOfMonth} · ${config.mode.dayLabel(slot, config.start)}" } ?: config.weekday(slot)).apply {
                if (config.current(slot, today)) {
                    setTextColor(palette.item(0))
                    contentDescription = "${config.weekday(slot)}，今天"
                }
            }
        }
        private val total = cell("预计 / 目标")

        init {
            val cells = LinearLayout(context).apply { setPadding(nameWidth, 0, 0, 0) }
            days.forEach { cells.addView(it, LinearLayout.LayoutParams(dayWidth, -1)) }
            cells.addView(total, LinearLayout.LayoutParams(totalWidth, -1))
            addView(cells, LayoutParams(-1, -1))
            addView(name, LayoutParams(nameWidth, -1))
            if (heading) {
                setBackgroundColor(palette.tint)
                name.setBackgroundColor(palette.tint)
            } else {
                layoutParams = AbsListView.LayoutParams(-1, rowHeight)
            }
        }

        fun pinName(offset: Int) {
            name.translationX = offset.toFloat()
        }

        fun bind(player: Participant, index: Int) {
            val rowColor = if (index % 2 == 0) palette.card else palette.background
            setBackgroundColor(rowColor)
            name.setBackgroundColor(rowColor)
            name.text = player.name
            total.text = context.getString(R.string.matrix_total, summary.projected[player.id] ?: 0,
                adjusted[player.id] ?: player.target)
            for (day in days.indices) {
                val records = assignments[player.id to day].orEmpty()
                    .sortedBy { itemIndices.getValue(it.portion.itemId) }
                val letters = records.map { itemMark(itemIndices.getValue(it.portion.itemId)) }
                val cell = days[day]
                cell.text = if (records.isEmpty()) "—" else SpannableString(letters.joinToString(" ")).apply {
                    var start = 0
                    records.forEachIndexed { i, record ->
                        val end = start + letters[i].length
                        setSpan(ForegroundColorSpan(palette.item(itemIndices.getValue(record.portion.itemId))),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        val color = palette.item(itemIndices.getValue(record.portion.itemId))
                        setSpan(android.text.style.BackgroundColorSpan(palette.soft(color)),
                            start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (record.status(config, today) == IssueStatus.EXPIRED) {
                            setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        start = end + 1
                    }
                }
                cell.contentDescription = "${config.weekday(day)}，" + records.joinToString("，") {
                    val item = config.items[itemIndices.getValue(it.portion.itemId)]
                    "${item.name} ${it.status(config, today).title}"
                }.ifEmpty { "未领取" }
            }
        }

        private fun cell(text: String): TextView =
            context.label(text, 14, if (heading) palette.text else palette.subdued, heading).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                if (heading && Build.VERSION.SDK_INT >= 28) setAccessibilityHeading(true)
            }
    }
}
