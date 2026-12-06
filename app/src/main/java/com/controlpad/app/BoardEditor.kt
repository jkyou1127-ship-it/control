package com.controlpad.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

class BoardEditorActivity : Activity() {
    private lateinit var editor: BoardEditorView
    private lateinit var bar: LinearLayout
    private var barTop = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val start = if (BoardCfg.customLayout) BoardLayout.fromJson(BoardCfg.layoutJson) else null
        editor = BoardEditorView(this, start)

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = BoardUi.rounded(this@BoardEditorActivity, 0xEE1E2128.toInt(), 16, BoardTheme.LINE)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        fun tool(label: String, primary: Boolean = false, action: () -> Unit) = bar.addView(Button(this).apply {
            text = label; textSize = 13f
            if (primary) tag = BoardUi.PRIMARY
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-2, -2))
        tool("+ 추가") { add() }
        tool("편집") { editor.selected?.let { edit(it) } ?: hint() }
        tool("복제") { duplicate() }
        tool("삭제") { delete() }
        tool("되돌리기") { if (!editor.undo()) toast("되돌릴 것이 없습니다") }
        tool("기본 배치") {
            AlertDialog.Builder(this).setMessage("설정(버튼 폭 · 좌우 · ESC)으로 만든 기본 배치로 되돌릴까요?")
                .setPositiveButton("되돌리기") { _, _ -> editor.resetToDefaults() }
                .setNegativeButton("취소", null).show()
        }
        tool("⇅") { moveBar() }
        tool("저장", primary = true) { save(); finish() }

        val root = FrameLayout(this)
        root.addView(editor, FrameLayout.LayoutParams(-1, -1))
        root.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(6) })
        BoardUi.restyle(bar)
        setContentView(root)
    }

    private fun moveBar() {
        barTop = !barTop
        val scroller = bar.parent as View
        scroller.layoutParams = (scroller.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (barTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
            topMargin = if (barTop) dp(6) else 0
            bottomMargin = if (barTop) 0 else dp(6)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!editor.changed) { super.onBackPressed(); return }
        AlertDialog.Builder(this).setMessage("바꾼 배치를 저장할까요?")
            .setPositiveButton("저장") { _, _ -> save(); finish() }
            .setNegativeButton("저장 안 함") { _, _ -> finish() }
            .setNeutralButton("취소", null).show()
    }

    private fun save() {
        BoardCfg.layoutJson = BoardLayout.toJson(editor.parts)
        BoardCfg.customLayout = true
        toast("배치를 저장했습니다. 커스텀 배치를 씁니다")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun hint() = toast("먼저 조각을 눌러 고르세요")

    private fun add() {
        val have = editor.parts.map { it.kind }.toSet()
        val kinds = listOf(BoardPart.KEY, BoardPart.K1, BoardPart.K2, BoardPart.TOUCH).filter { it == BoardPart.KEY || it !in have }
        AlertDialog.Builder(this).setTitle("추가")
            .setItems(kinds.map { BoardPart.kindNames[it] }.toTypedArray()) { _, i ->
                val kind = kinds[i]
                val p = when (kind) {
                    BoardPart.KEY -> BoardPart(kind, 0.42f, 0.4f, 0.16f, 0.2f, key = BoardKeys.ESC)
                    BoardPart.TOUCH -> BoardPart(kind, 0.42f, 0.02f, 0.16f, 0.08f)
                    else -> BoardPart(kind, 0.4f, 0.3f, 0.2f, 0.4f)
                }
                editor.add(p)
                if (kind == BoardPart.KEY) edit(p)
            }.show()
    }

    private fun duplicate() {
        val s = editor.selected ?: return hint()
        if (s.kind != BoardPart.KEY) return toast("키 버튼만 복제할 수 있습니다")
        editor.add(s.copy().apply { x = (x + 0.03f).coerceAtMost(1f - w); y = (y + 0.03f).coerceAtMost(1f - h) })
    }

    private fun delete() {
        val s = editor.selected ?: return hint()
        if (s.kind == BoardPart.PANEL) return toast("타블릿 판은 지울 수 없습니다")
        editor.remove(s)
    }

        private fun edit(p: BoardPart) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(BoardUi.note(this, BoardPart.kindNames[p.kind]))

        val name = EditText(this).apply {
            setText(p.label); hint = "이름 (비우면 " + BoardPart(p.kind, 0f, 0f, 0f, 0f, key = p.key).shownLabel() + ")"
            isSingleLine = true
        }
        if (p.kind != BoardPart.PANEL) box.addView(name)

        var key = p.key
        var k1 = BoardCfg.k1
        var k2 = BoardCfg.k2
        when (p.kind) {
            BoardPart.KEY -> {
                box.addView(BoardUi.note(this, "누르면 입력할 키"))
                val all = BoardKeys.all
                box.addView(BoardUi.chips(this, all.map { it.first }, all.indexOfFirst { it.second == key }.coerceAtLeast(0)) { key = all[it].second })
            }
            BoardPart.K1, BoardPart.K2 -> {
                box.addView(BoardUi.note(this, if (p.kind == BoardPart.K1) "K1 키 (설정의 K1과 같음)" else "K2 키 (설정의 K2와 같음)"))
                val cur = if (p.kind == BoardPart.K1) k1 else k2
                box.addView(BoardUi.chips(this, BoardKeys.choices.map { it.first }, BoardKeys.choices.indexOfFirst { it.second == cur }.coerceAtLeast(0)) {
                    if (p.kind == BoardPart.K1) k1 = BoardKeys.choices[it].second else k2 = BoardKeys.choices[it].second
                })
            }
            BoardPart.PANEL -> box.addView(BoardUi.note(this, "판 안의 타블릿 영역(크기 · 비율 · 위치)은 설정 화면의 '타블릿 영역'에서 바꿉니다."))
        }

        box.addView(BoardUi.note(this, "색"))
        var color = p.color
        val names = listOf("기본") + PALETTE.indices.map { "●" }
        val chipRow = BoardUi.chips(this, names, if (color == 0) 0 else (PALETTE.indexOf(color) + 1).coerceAtLeast(0)) {
            color = if (it == 0) 0 else PALETTE[it - 1]
        }
        ((chipRow as android.widget.HorizontalScrollView).getChildAt(0) as LinearLayout).let { row ->
            for (i in 1 until row.childCount) (row.getChildAt(i) as TextView).apply { setTextColor(PALETTE[i - 1]); textSize = 18f }
        }
        box.addView(chipRow)
        BoardUi.restyle(box)

        AlertDialog.Builder(this).setTitle("편집").setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("확인") { _, _ ->
                editor.change {
                    p.label = name.text.toString().trim().take(12)
                    p.key = key
                    p.color = color
                }
                if (p.kind == BoardPart.K1) BoardCfg.k1 = k1
                if (p.kind == BoardPart.K2) BoardCfg.k2 = k2
                editor.invalidate()
            }
            .setNegativeButton("취소", null).show()
    }

    companion object {
                val PALETTE = intArrayOf(
            0xFFFF66AA.toInt(), 0xFF4FC3F7.toInt(), 0xFF81C784.toInt(), 0xFFFFB74D.toInt(),
            0xFFBA68C8.toInt(), 0xFFE57373.toInt(), 0xFFFFF176.toInt(), 0xFF9AA4B5.toInt(),
        )
    }
}

@SuppressLint("ViewConstructor")
class BoardEditorView(ctx: Context, start: MutableList<BoardPart>?) : View(ctx) {
    private val d = resources.displayMetrics.density
    var parts: MutableList<BoardPart> = start ?: mutableListOf()
        private set
    var selected: BoardPart? = null
        private set
    var changed = false
        private set
    private val history = ArrayDeque<String>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d }
    private val grid = Paint().apply { strokeWidth = 1f; color = 0x14FFFFFF }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Color.WHITE
        pathEffect = DashPathEffect(floatArrayOf(8 * d, 6 * d), 0f)
    }
    private val r = RectF()
    private val cell: Float get() = 8 * d

    init { setBackgroundColor(BoardTheme.BG) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (parts.isEmpty() && w > 0 && h > 0) parts = BoardLayout.defaults(w.toFloat(), h.toFloat(), d)
    }

    private fun remember() {
        history.addLast(BoardLayout.toJson(parts))
        if (history.size > 50) history.removeFirst()
        changed = true
    }

    fun change(block: () -> Unit) { remember(); block(); invalidate() }

    fun undo(): Boolean {
        val last = history.removeLastOrNull() ?: return false
        val idx = selected?.let { parts.indexOf(it) } ?: -1
        parts = BoardLayout.fromJson(last) ?: return false
        selected = parts.getOrNull(idx)
        invalidate()
        return true
    }

    fun add(p: BoardPart) = change { parts.add(p); selected = p }
    fun remove(p: BoardPart) = change { parts.remove(p); selected = null }
    fun resetToDefaults() = change {
        parts = BoardLayout.defaults(width.toFloat(), height.toFloat(), d); selected = null
    }

    private fun rectOf(p: BoardPart) = r.apply { set(p.x * width, p.y * height, (p.x + p.w) * width, (p.y + p.h) * height) }
    private fun snapX(px: Float) = (px / cell).roundToInt() * cell / width
    private fun snapY(px: Float) = (px / cell).roundToInt() * cell / height

    private enum class Drag { NONE, MOVE, RESIZE }
    private var drag = Drag.NONE
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var startW = 0f
    private var startH = 0f
    private var moved = false

    private fun handleHit(p: BoardPart, x: Float, y: Float): Boolean {
        rectOf(p)
        val reach = 26 * d
        return x >= r.right - reach && x <= r.right + reach * 0.6f && y >= r.bottom - reach && y <= r.bottom + reach * 0.6f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; moved = false
                val sel = selected
                val target = if (sel != null && handleHit(sel, x, y)) sel
                    else parts.lastOrNull { rectOf(it).contains(x, y) }
                selected = target
                drag = when {
                    target == null -> Drag.NONE
                    target === sel && handleHit(target, x, y) -> Drag.RESIZE
                    else -> Drag.MOVE
                }
                target?.let { startX = it.x; startY = it.y; startW = it.w; startH = it.h }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val p = selected ?: return true
                if (!moved && Math.hypot((x - downX).toDouble(), (y - downY).toDouble()) < 6 * d) return true
                if (!moved) { remember(); moved = true }
                val dx = x - downX; val dy = y - downY
                when (drag) {
                    Drag.MOVE -> {
                        p.x = snapX((startX * width + dx)).coerceIn(0f, 1f - p.w)
                        p.y = snapY((startY * height + dy)).coerceIn(0f, 1f - p.h)
                    }
                    Drag.RESIZE -> {
                        p.w = snapX((startX + startW) * width + dx).minus(p.x).coerceIn(BoardLayout.MIN, 1f - p.x)
                        p.h = snapY((startY + startH) * height + dy).minus(p.y).coerceIn(BoardLayout.MIN, 1f - p.y)
                    }
                    Drag.NONE -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drag = Drag.NONE
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        var gx = cell * 4
        while (gx < width) { c.drawLine(gx, 0f, gx, height.toFloat(), grid); gx += cell * 4 }
        var gy = cell * 4
        while (gy < height) { c.drawLine(0f, gy, width.toFloat(), gy, grid); gy += cell * 4 }

        for (p in parts) {
            rectOf(p)
            when (p.kind) {
                BoardPart.PANEL -> {
                    val rad = minOf(r.width(), r.height()) * 0.06f
                    fill.color = BoardTheme.shade(0xFF9AA4B5.toInt(), 0.14f)
                    c.drawRoundRect(r, rad, rad, fill)
                    stroke.color = p.shownColor(); stroke.strokeWidth = 2 * d
                    c.drawRoundRect(r, rad, rad, stroke)
                    text.color = p.shownColor() and 0x00FFFFFF or 0xCC000000.toInt()
                    text.textSize = 18 * d
                    c.drawText("타블릿 판", r.centerX(), r.centerY(), text)
                }
                BoardPart.K1 -> BoardKeyPainter.draw(c, r, p.shownColor(), p.shownLabel(), BoardKeys.short(BoardCfg.k1), false, 0, d, fill, stroke, text, small)
                BoardPart.K2 -> BoardKeyPainter.draw(c, r, p.shownColor(), p.shownLabel(), BoardKeys.short(BoardCfg.k2), false, 0, d, fill, stroke, text, small)
                BoardPart.KEY -> BoardKeyPainter.draw(c, r, p.shownColor(), p.shownLabel(), if (p.label.isEmpty()) "" else BoardKeys.short(p.key), false, 0, d, fill, stroke, text, small)
                BoardPart.TOUCH -> BoardKeyPainter.draw(c, r, if (p.color != 0) p.color else BoardTheme.K1, "터치", "", false, 0, d, fill, stroke, text, small)
            }
        }

        val sel = selected ?: run {
            small.color = BoardTheme.MUTED; small.textAlign = Paint.Align.CENTER
            c.drawText("조각을 눌러 고르고 끌어서 옮기세요 · 오른쪽 아래 손잡이로 크기 조절", width / 2f, height - 14 * d, small)
            return
        }
        rectOf(sel)
        c.drawRect(r, dash)
        fill.color = Color.WHITE
        c.drawCircle(r.right, r.bottom, 11 * d, fill)
        fill.color = BoardTheme.BG
        c.drawCircle(r.right, r.bottom, 5 * d, fill)
        small.color = Color.WHITE; small.textAlign = Paint.Align.LEFT
        val info = BoardPart.kindNames[sel.kind] + " · " + (sel.w * 100).roundToInt() + "% × " + (sel.h * 100).roundToInt() + "%"
        c.drawText(info, r.left.coerceAtLeast(6 * d), (r.top - 8 * d).coerceAtLeast(16 * d), small)
    }
}
