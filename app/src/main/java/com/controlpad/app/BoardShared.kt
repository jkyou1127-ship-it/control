package com.controlpad.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView

fun Context.boardDpf(v: Float): Float = v * resources.displayMetrics.density

object BoardAspect {
    val names = listOf("판 전체", "16 : 9", "16 : 10", "4 : 3", "21 : 9")
        val ratios = floatArrayOf(0f, 16f / 9f, 16f / 10f, 4f / 3f, 21f / 9f)
}

object BoardKeys {
    const val Z = 0x1D
    const val X = 0x1B
    const val ESC = 0x29
    const val MOUSE_LEFT = -1
    const val MOUSE_RIGHT = -2

    val choices: List<Pair<String, Int>> = buildList {
        add("Z" to Z); add("X" to X)
        for (ch in "CVASDFJKL") add(ch.toString() to (0x04 + (ch - 'A')))
        add("Space" to 0x2C)
        add("Shift" to 0xE1)
        add("마우스 왼쪽" to MOUSE_LEFT)
        add("마우스 오른쪽" to MOUSE_RIGHT)
    }

        val all: List<Pair<String, Int>> = buildList {
        add("Esc" to ESC); add("` (빠른 재시작)" to 0x35); add("Space" to 0x2C); add("Enter" to 0x28); add("Tab" to 0x2B)
        add("Backspace" to 0x2A); add("Shift" to 0xE1); add("Ctrl" to 0xE0); add("Alt" to 0xE2)
        add("↑" to 0x52); add("↓" to 0x51); add("←" to 0x50); add("→" to 0x4F)
        for (ch in 'A'..'Z') add(ch.toString() to (0x04 + (ch - 'A')))
        for (n in 1..9) add(n.toString() to (0x1E + n - 1)); add("0" to 0x27)
        for (n in 1..12) add("F$n" to (0x3A + n - 1))
        add("-" to 0x2D); add("=" to 0x2E); add("[" to 0x2F); add("]" to 0x30); add(";" to 0x33); add("'" to 0x34)
        add("," to 0x36); add("." to 0x37); add("/" to 0x38)
        add("마우스 왼쪽" to MOUSE_LEFT); add("마우스 오른쪽" to MOUSE_RIGHT)
    }

    fun name(code: Int): String = (choices.firstOrNull { it.second == code } ?: all.firstOrNull { it.second == code })?.first ?: "?"
    fun short(code: Int): String = when (code) {
        MOUSE_LEFT -> "M1"; MOUSE_RIGHT -> "M2"; 0x35 -> "`"; else -> name(code)
    }
}

object BoardTheme {
    const val BG = 0xFF14161A.toInt()
    const val CARD = 0xFF1E2128.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val ACCENT = 0xFF4FC3F7.toInt()
    const val K1 = 0xFFFF66AA.toInt()
    const val K2 = 0xFF4FC3F7.toInt()
    const val OK = 0x9981C784.toInt()
    const val WAIT = 0xFFFFB74D.toInt()
    const val LINE = 0x26FFFFFF
    const val MUTED = 0x99FFFFFF.toInt()

        fun shade(color: Int, f: Float): Int {
        fun ch(shift: Int) = (((color shr shift) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

object BoardUi {
    const val SECTION = "ui-section"
    const val PRIMARY = "ui-primary"

    fun rounded(ctx: Context, fill: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill); cornerRadius = ctx.boardDpf(radiusDp.toFloat())
            if (stroke != 0) setStroke(ctx.dp(1), stroke)
        }

    private fun ripple(base: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(BoardTheme.ACCENT and 0x00FFFFFF or 0x44000000), base, null)

    fun restyle(view: View?) {
        if (view == null) return
        val ctx = view.context
        when (view) {
            is android.widget.Switch -> {
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                view.thumbTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT, 0xFFBDBDBD.toInt()))
                view.trackTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT and 0x00FFFFFF or 0x88000000.toInt(), BoardTheme.LINE))
                view.setTextColor(BoardTheme.TEXT)
            }
            is CheckBox, is RadioButton -> {
                view as CompoundButton
                view.buttonTintList = ColorStateList.valueOf(BoardTheme.ACCENT)
                view.setTextColor(BoardTheme.TEXT)
                view.minHeight = ctx.dp(40)
            }
            is Button -> {
                val primary = view.tag == PRIMARY
                view.isAllCaps = false
                view.stateListAnimator = null
                view.background = ripple(rounded(ctx, if (primary) BoardTheme.ACCENT else BoardTheme.CARD, 12, if (primary) 0 else BoardTheme.LINE))
                view.setTextColor(if (primary) 0xFF0B1A24.toInt() else BoardTheme.TEXT)
                view.minHeight = ctx.dp(42); view.minimumHeight = ctx.dp(42)
                view.minWidth = 0; view.minimumWidth = 0
                view.setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
                (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.setMargins(ctx.dp(3), ctx.dp(3), ctx.dp(3), ctx.dp(3)); view.layoutParams = it
                }
            }
            is android.widget.EditText -> {
                view.background = rounded(ctx, BoardTheme.BG, 12, BoardTheme.LINE)
                view.setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
                view.setTextColor(BoardTheme.TEXT)
                view.setHintTextColor(0x77FFFFFF)
            }
            is SeekBar -> {
                view.progressTintList = ColorStateList.valueOf(BoardTheme.ACCENT)
                view.thumbTintList = ColorStateList.valueOf(BoardTheme.ACCENT)
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) restyle(view.getChildAt(i))
    }

    fun header(ctx: Context, title: String, subtitle: String): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, ctx.dp(4))
        addView(TextView(ctx).apply {
            text = title; textSize = 26f; setTextColor(BoardTheme.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        addView(TextView(ctx).apply { text = subtitle; textSize = 13f; setTextColor(BoardTheme.MUTED) })
    }

        fun section(ctx: Context, title: String): TextView = TextView(ctx).apply {
        text = title; textSize = 13f; tag = SECTION
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(BoardTheme.ACCENT)
        setPadding(0, 0, 0, ctx.dp(6))
        val bar = rounded(ctx, BoardTheme.ACCENT, 2).apply { setSize(ctx.dp(4), ctx.dp(14)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(bar, null, null, null)
        compoundDrawablePadding = ctx.dp(8)
    }

    fun note(ctx: Context, s: String): TextView = TextView(ctx).apply {
        text = s; textSize = 12.5f; setTextColor(BoardTheme.MUTED); setLineSpacing(0f, 1.15f)
        setPadding(0, ctx.dp(2), 0, ctx.dp(6))
    }

        fun slider(ctx: Context, label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ctx.dp(4), 0, ctx.dp(4))
            addView(TextView(ctx).apply { text = label; textSize = 14f; setTextColor(BoardTheme.TEXT) },
                LinearLayout.LayoutParams(ctx.dp(96), -2))
            val out = TextView(ctx).apply {
                text = fmt(value); textSize = 14f; setTextColor(BoardTheme.TEXT); gravity = Gravity.END
            }
            addView(SeekBar(ctx).apply {
                this.max = max - min; progress = value - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        out.text = fmt(p + min); if (fromUser) onChange(p + min)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(out, LinearLayout.LayoutParams(ctx.dp(60), -2))
        }

        fun chips(ctx: Context, names: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, ctx.dp(4), 0, ctx.dp(4)) }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) = views.forEachIndexed { i, v ->
            val on = i == sel
            v.background = rounded(ctx, if (on) BoardTheme.ACCENT else BoardTheme.CARD, 20, if (on) 0 else BoardTheme.LINE)
            v.setTextColor(if (on) 0xFF0B1A24.toInt() else BoardTheme.TEXT)
            v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        names.forEachIndexed { i, name ->
            val v = TextView(ctx).apply {
                text = name; textSize = 14f; gravity = Gravity.CENTER
                setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8)); isClickable = true
                setOnClickListener { paint(i); onPick(i) }
            }
            views += v
            row.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ctx.dp(8) })
        }
        paint(selected)
        return android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }
}

class BoardSectionedLayout(ctx: Context) : LinearLayout(ctx) {
    private var card: LinearLayout? = null

    init { orientation = VERTICAL }

    override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
        if (child.tag == BoardUi.SECTION) {
            val c = LinearLayout(context).apply {
                orientation = VERTICAL
                background = BoardUi.rounded(context, BoardTheme.CARD, 20, BoardTheme.LINE)
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(12))
            }
            super.addView(c, -1, LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            c.addView(child)
            card = c
            return
        }
        val target = card
        if (target != null) target.addView(child, params) else super.addView(child, index, params)
    }
}
