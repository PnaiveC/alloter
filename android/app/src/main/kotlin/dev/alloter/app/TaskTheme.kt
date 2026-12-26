package dev.alloter.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import java.time.LocalDate

internal enum class ThemeChoice(val title: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色");

    companion object {
        fun read(context: Context): ThemeChoice =
            context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", null)
                ?.let { value -> entries.firstOrNull { it.name == value } } ?: SYSTEM
    }

    fun store(context: Context) {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("theme", name).apply()
    }

    fun isDark(context: Context): Boolean = when (this) {
        SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        LIGHT -> false
        DARK -> true
    }
}

internal fun Context.modeName(mode: Mode): String =
    getSharedPreferences("mode_names", Context.MODE_PRIVATE).getString(mode.name, null) ?: mode.title

internal fun Context.saveModeName(mode: Mode, label: String) {
    getSharedPreferences("mode_names", Context.MODE_PRIVATE).edit().apply {
        if (label.isBlank()) remove(mode.name) else putString(mode.name, label)
    }.apply()
}

internal data class Palette(
    val dark: Boolean,
    val accent: Int,
    val onAccent: Int,
    val background: Int,
    val card: Int,
    val tint: Int,
    val text: Int,
    val subdued: Int,
    val alert: Int,
    val items: List<Int>
) {
    fun item(index: Int): Int = items[index % items.size]

    companion object {
        private val light = Palette(
            false, 0xff087f70.toInt(), Color.WHITE, 0xfff6f8fa.toInt(), Color.WHITE,
            0xffe9edf2.toInt(), 0xff192537.toInt(), 0xff59697d.toInt(), 0xff9a420b.toInt(),
            listOf(0xff08756c.toInt(), 0xff355fa1.toInt(), 0xff9a420b.toInt(), 0xff854b8c.toInt())
        )
        private val dark = Palette(
            true, 0xff2dd4bf.toInt(), 0xff102325.toInt(), 0xff101b20.toInt(), 0xff1c2c31.toInt(),
            0xff253b41.toInt(), 0xffedf5f7.toInt(), 0xffa9bbc4.toInt(), 0xfff9b384.toInt(),
            listOf(0xff2dd4bf.toInt(), 0xff99baff.toInt(), 0xffffbc83.toInt(), 0xffe6a8e8.toInt())
        )

        fun of(context: Context): Palette = if (ThemeChoice.read(context).isDark(context)) dark else light
    }
}

internal fun Context.control(
    palette: Palette,
    title: String,
    selected: Boolean = false,
    click: () -> Unit
): Button = action(title, click).apply {
    setTextColor(if (selected) palette.onAccent else palette.item(0))
    background = RippleDrawable(
        ColorStateList.valueOf(if (palette.dark) 0x28ffffff else 0x24002520),
        rounded(if (selected) palette.accent else Color.TRANSPARENT, 12), null
    )
    stateListAnimator = null
    elevation = 0f
    gravity = Gravity.CENTER
    textSize = 14f
    minHeight = dp(48)
}

internal fun Palette.soft(color: Int): Int =
    Color.valueOf(color).let { foreground ->
        val ratio = if (dark) 0.18f else 0.09f
        val base = Color.valueOf(card)
        Color.rgb(
            foreground.red() * ratio + base.red() * (1 - ratio),
            foreground.green() * ratio + base.green() * (1 - ratio),
            foreground.blue() * ratio + base.blue() * (1 - ratio)
        )
    }

internal fun Button.icon(id: Int, description: String) {
    text = null
    contentDescription = description
    setPadding(context.dp(13), 0, context.dp(13), 0)
    setCompoundDrawablesWithIntrinsicBounds(context.getDrawable(id)?.mutate()?.apply {
        setTint(currentTextColor)
    }, null, null, null)
}

internal fun MainActivity.segments() = row().apply {
    background = rounded(palette.tint, 13)
    setPadding(dp(4), dp(4), dp(4), dp(4))
}

internal fun LinearLayout.segment(palette: Palette, name: String, active: Boolean, click: () -> Unit) {
    addView(context.control(palette, name, false, click).apply {
        isSelected = active
        minHeight = context.dp(40)
        setTextColor(if (active) palette.item(0) else palette.subdued)
        if (active) background = context.rounded(palette.card, 10)
    }, LinearLayout.LayoutParams(0, -2, 1f))
}

internal fun Context.navigationControl(
    palette: Palette, title: String, icon: Int, selected: Boolean, click: () -> Unit
) = control(palette, title, false, click).apply {
    setTextColor(if (selected) palette.item(0) else palette.subdued)
    setCompoundDrawablesWithIntrinsicBounds(null, context.getDrawable(icon)?.mutate()?.apply {
        setTint(currentTextColor)
    }, null, null)
    compoundDrawablePadding = dp(3)
    setPadding(0, dp(7), 0, dp(5))
    textSize = 12f
    isSelected = selected
}

internal fun Context.card(palette: Palette): LinearLayout = column().apply {
    background = rounded(palette.card, 16).apply { setStroke(dp(1), palette.tint) }
    setPadding(dp(14), dp(10), dp(14), dp(10))
}

internal fun LinearLayout.addCard(card: LinearLayout) {
    addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
}

internal fun LocalDate.shortDate(): String = "${monthValue}月${dayOfMonth}日"
internal fun TaskConfig.period(): String = start?.let { first ->
    val last = checkNotNull(end)
    "${first.year}年${first.shortDate()}—${if (last.year != first.year) "${last.year}年" else ""}${last.shortDate()}"
} ?: "旧方案 · 未绑定日期"

internal fun itemMark(index: Int): String =
    if (index in 0..25) ('A' + index).toString() else (index + 1).toString()

internal fun LocalDate.rangeToLabel(last: LocalDate, today: LocalDate): String {
    val yearPrefix = if (year == today.year && year == last.year) "" else "${year}年"
    val endPrefix = if (year == last.year) "" else "${last.year}年"
    return "$yearPrefix${shortDate()} – $endPrefix${last.shortDate()}"
}
