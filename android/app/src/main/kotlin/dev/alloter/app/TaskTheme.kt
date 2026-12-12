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
            false, 0xff0d9488.toInt(), 0xff071f1c.toInt(), 0xffeff7f5.toInt(), Color.WHITE,
            0xffe2efeb.toInt(), 0xff182939.toInt(), 0xff4d6576.toInt(), 0xff9a420b.toInt(),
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
    setTextColor(if (selected) palette.onAccent else palette.text)
    background = RippleDrawable(
        ColorStateList.valueOf(if (palette.dark) 0x28ffffff else 0x24002520),
        rounded(if (selected) palette.accent else palette.tint, 10), null
    )
    stateListAnimator = null
    elevation = 0f
    gravity = Gravity.CENTER
    textSize = 14f
    minimumHeight = dp(48)
}

internal fun Context.navigationControl(palette: Palette, title: String, selected: Boolean, click: () -> Unit) =
    control(palette, title, false, click).apply {
        setTextColor(if (selected) palette.item(0) else palette.subdued)
        background = RippleDrawable(
            ColorStateList.valueOf(0x24008776), if (selected) rounded(palette.tint, 10) else null,
            rounded(palette.tint, 10)
        )
        isSelected = selected
    }

internal fun Context.card(palette: Palette): LinearLayout = column().apply {
    background = rounded(palette.card, 16)
    setPadding(dp(16), dp(16), dp(16), dp(16))
}

internal fun LinearLayout.addCard(card: LinearLayout) {
    addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })
}

internal fun LocalDate.shortDate(): String = "${monthValue}月${dayOfMonth}日"
internal fun TaskConfig.period(): String = start?.let { first ->
    val last = checkNotNull(end)
    "${first.year}年${first.shortDate()}—${if (last.year != first.year) "${last.year}年" else ""}${last.shortDate()}"
} ?: "旧方案 · 未绑定日期"

internal fun itemMark(index: Int): String =
    if (index in 0..25) ('A' + index).toString() else (index + 1).toString()
