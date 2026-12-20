package tv.onibi.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal class TvStyle(private val context: Context) {
    val background = Color.rgb(16, 13, 22)
    val panel = Color.rgb(32, 26, 45)
    val text = Color.rgb(250, 247, 255)
    val muted = Color.rgb(188, 181, 199)
    val accent = Color.rgb(207, 188, 255)
    private val focusColor = Color.rgb(255,212,118)
    private val border = Color.rgb(65, 55, 83)
    private val palettes = arrayOf(
        intArrayOf(0xff253848.toInt(), 0xff141825.toInt()),
        intArrayOf(0xff523349.toInt(), 0xff24162c.toInt()),
        intArrayOf(0xff3c3559.toInt(), 0xff191720.toInt()),
        intArrayOf(0xff4d413e.toInt(), 0xff241b24.toInt()),
        intArrayOf(0xff2b4543.toInt(), 0xff152426.toInt())
    )

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun label(value: String, size: Int, color: Int = text, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    fun shape(fill: Int, radius: Int, stroke: Int? = null, width: Int = 1) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(width), stroke)
        }

    fun control(value: String, selected: Boolean = false, primary: Boolean = false): TextView {
        val idle = when {
            primary -> 0xff554172.toInt()
            selected -> 0xff302440.toInt()
            else -> panel
        }
        return label(value, 14, text, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(15), 0, dp(15), 0)
            minHeight = dp(40)
            setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(this@TvStyle.background, this@TvStyle.text)
                )
            )
            this.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(focusColor, 12))
                addState(intArrayOf(), shape(idle, 12, if (selected) accent else Color.TRANSPARENT))
            }
        }
    }

    fun focusOutline(view: FrameLayout, radius: Int) {
        view.foreground = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                shape(Color.TRANSPARENT, radius, focusColor, width = 3)
            )
            addState(intArrayOf(), shape(Color.TRANSPARENT, radius, border))
        }
    }

    fun artwork(key: String, drawable: Int? = null) = FrameLayout(context).apply {
        val palette = palettes[Math.floorMod(key.hashCode(), palettes.size)]
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, palette)
        if (drawable != null) {
            addView(ImageView(context).apply {
                setImageResource(drawable)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    fun outlineClip(view: FrameLayout, radius: Int) {
        view.background = shape(panel, radius)
        view.clipToOutline = true
    }

    fun wrap() = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
}
