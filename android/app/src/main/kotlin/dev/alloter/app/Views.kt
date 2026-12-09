package dev.alloter.app

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal val ink = 0xffedf4fe.toInt()
internal val muted = 0xffa8b9cd.toInt()
internal val screenColor = 0xff101721.toInt()
internal val surface = 0xff233145.toInt()
internal val success = 0xff56d5a8.toInt()
internal val warning = 0xffffbf85.toInt()
internal val itemColors = intArrayOf(0xff78b5ff.toInt(), 0xff56d5a8.toInt(), 0xffffbf65.toInt())

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.label(value: String, size: Int = 14, color: Int = ink, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal fun Context.action(value: String, run: () -> Unit) = Button(this).apply {
    text = value
    isAllCaps = false
    minWidth = 0
    minimumWidth = 0
    setPadding(dp(8), 0, dp(8), 0)
    setOnClickListener { run() }
}

internal fun Context.rounded(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}
