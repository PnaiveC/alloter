package dev.alloter.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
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
internal class PlanMatrix(context: Context, plan: Plan) : FrameLayout(context) {
    private val nameWidth = context.dp(112)
    private val dayWidth = context.dp(76)
    private val totalWidth = context.dp(64)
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
        background = context.rounded(surface, 8)
        clipToOutline = true
        val table = context.column()
        table.addView(header, LinearLayout.LayoutParams(-1, rowHeight))
        table.addView(rows, LinearLayout.LayoutParams(-1, 0, 1f))
        rows.dividerHeight = 0
        rows.setSelector(android.R.color.transparent)
        rows.isVerticalScrollBarEnabled = false
        rows.adapter = object : BaseAdapter() {
            override fun getCount() = plan.players.size
            override fun getItem(position: Int) = plan.players[position]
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
        viewport.addView(table, LayoutParams(nameWidth + DAY_COUNT * dayWidth + totalWidth, -1))
        addView(viewport, LayoutParams(-1, -1))
    }

    private inner class MatrixRow(private val heading: Boolean) : FrameLayout(this@PlanMatrix.context) {
        private val name = cell("玩家").apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(context.dp(10), 0, context.dp(6), 0)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        private val days = List(DAY_COUNT) { cell("第 ${it + 1} 天") }
        private val total = cell("总计")

        init {
            val cells = LinearLayout(context).apply { setPadding(nameWidth, 0, 0, 0) }
            days.forEach { cells.addView(it, LinearLayout.LayoutParams(dayWidth, -1)) }
            cells.addView(total, LinearLayout.LayoutParams(totalWidth, -1))
            addView(cells, LayoutParams(-1, -1))
            addView(name, LayoutParams(nameWidth, -1))
            if (heading) {
                setBackgroundColor(surface)
                name.setBackgroundColor(surface)
            } else {
                layoutParams = AbsListView.LayoutParams(-1, rowHeight)
            }
        }

        fun pinName(offset: Int) {
            name.translationX = offset.toFloat()
        }

        fun bind(player: Allocation, index: Int) {
            val rowColor = if (index % 2 == 0) 0xff172232.toInt() else 0xff1c293b.toInt()
            setBackgroundColor(rowColor)
            name.setBackgroundColor(rowColor)
            name.text = player.name
            total.text = context.getString(R.string.matrix_total, player.quota)
            for ((day, mask) in player.days.withIndex()) {
                val types = (0 until ITEM_COUNT).filter { mask and (1 shl it) != 0 }
                val letters = types.joinToString(" ") { ('A' + it).toString() }
                val cell = days[day]
                cell.text = if (types.isEmpty()) "—" else SpannableString(letters).apply {
                    types.forEachIndexed { i, type ->
                        setSpan(ForegroundColorSpan(itemColors[type]), i * 2, i * 2 + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                cell.contentDescription = "第 ${day + 1} 天，${letters.ifEmpty { "未领取" }}"
            }
        }

        private fun cell(text: String): TextView =
            context.label(text, 14, if (heading) Color.WHITE else muted, heading).apply {
                gravity = Gravity.CENTER
                if (heading && Build.VERSION.SDK_INT >= 28) setAccessibilityHeading(true)
            }
    }
}
