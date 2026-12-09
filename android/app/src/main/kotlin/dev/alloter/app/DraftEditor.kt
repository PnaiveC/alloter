package dev.alloter.app

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

@SuppressLint("ViewConstructor") // Created with a draft and callbacks in MainActivity.
internal class DraftEditor(
    context: Context,
    private var draft: Draft,
    onChange: (Draft) -> Unit,
    generate: () -> Unit
) : LinearLayout(context) {
    private val metric = context.label("", 17, ink, true)
    private val validation = context.label("")
    private val generateButton = context.action("生成分配方案", generate)
    private val players = context.column()
    private var busy = false
    private var nextId = draft.players.maxOfOrNull { it.id }?.takeIf { it in 1 until Long.MAX_VALUE }
        ?.plus(1) ?: 1L
    private val fields = context.column()
    private val scroll = ScrollView(context).apply {
        isFillViewport = true
        addView(fields)
    }

    init {
        orientation = VERTICAL
        addView(scroll, LayoutParams(-1, 0, 1f))
        fields.addView(context.label("8 天 · 3 种道具 · 每天每种 5 份", 14, muted).apply {
            setPadding(0, 0, 0, context.dp(12))
        })
        fields.addView(context.label("道具名称", 16, ink, true))
        draft.items.forEachIndexed { index, item ->
            val name = "道具 ${'A' + index}"
            fields.addView(input(item, name) { value ->
                val items = draft.items.toMutableList().apply { set(index, value) }
                update(draft.copy(items = items), onChange)
            }, LayoutParams(-1, -2))
        }
        fields.addView(context.label("玩家和周期额度", 16, ink, true).apply {
            setPadding(0, context.dp(12), 0, 0)
        })
        fields.addView(players, LayoutParams(-1, -2))
        draft.players.forEach { addPlayerRow(it, onChange) }
        fields.addView(context.action("添加玩家") {
            while (draft.players.any { it.id == nextId }) nextId++
            val entry = PlayerInput(nextId++, "", "0")
            update(draft.copy(players = draft.players + entry), onChange)
            val name = addPlayerRow(entry, onChange)
            name.requestFocus()
            scroll.post { scroll.smoothScrollTo(0, fields.height) }
        }, LayoutParams(-1, -2))

        addView(metric.apply { setPadding(0, context.dp(8), 0, 0) })
        addView(validation)
        addView(generateButton, LayoutParams(-1, -2))
        refresh()
    }

    fun setBusy(value: Boolean) {
        busy = value
        refresh()
    }

    private fun addPlayerRow(entry: PlayerInput, onChange: (Draft) -> Unit): EditText {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val name = input(entry.name, "玩家名称") { value ->
            editPlayer(entry.id, onChange) { it.copy(name = value) }
        }
        val quota = input(entry.quota, "额度", numeric = true) { value ->
            editPlayer(entry.id, onChange) { it.copy(quota = value) }
        }
        row.addView(name, LayoutParams(0, -2, 1f))
        row.addView(quota, LayoutParams(context.dp(76), -2).apply { marginStart = context.dp(8) })
        row.addView(context.action("删除") {
            players.removeView(row)
            update(draft.copy(players = draft.players.filterNot { it.id == entry.id }), onChange)
        }.apply {
            contentDescription = "删除玩家"
            setTextColor(warning)
        }, LayoutParams(context.dp(58), -2))
        players.addView(row, LayoutParams(-1, -2))
        return name
    }

    private fun editPlayer(id: Long, onChange: (Draft) -> Unit, edit: (PlayerInput) -> PlayerInput) {
        val next = draft.players.map { if (it.id == id) edit(it) else it }
        update(draft.copy(players = next), onChange)
    }

    private fun update(next: Draft, onChange: (Draft) -> Unit) {
        draft = next
        refresh()
        onChange(next)
    }

    private fun refresh() {
        val total = draft.total
        val difference = TOTAL_STOCK - total
        val delta = when {
            difference > 0 -> "还差 $difference 份"
            difference < 0 -> "超出 ${-difference} 份"
            else -> "库存正好"
        }
        metric.text = context.getString(R.string.draft_total, total, TOTAL_STOCK, delta)
        val issue = validateDraft(draft)
        validation.text = when {
            busy -> "正在生成分配方案…"
            issue != null -> issue
            else -> "配置校验通过"
        }
        validation.setTextColor(if (issue == null) success else warning)
        generateButton.isEnabled = issue == null && !busy
    }

    private fun input(value: String, label: String, numeric: Boolean = false, update: (String) -> Unit) =
        EditText(context).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            hint = label
            contentDescription = label
            inputType = if (numeric) {
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            setSingleLine()
            setText(value)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(text: Editable) = update(text.toString())
                override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
            })
        }
}
