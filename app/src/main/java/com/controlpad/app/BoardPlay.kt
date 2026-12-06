package com.controlpad.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

class BoardActivity : Activity() {
    private lateinit var view: BoardView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        view = BoardView(this)
        setContentView(boardFrame(this, view))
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

    override fun onResume() {
        super.onResume()
        BoardLink.ensure()
        BoardLink.setActive(true)
        view.start()
    }

    override fun onPause() {
        super.onPause()
        view.stop()
        BoardLink.setActive(false)
    }
}

@SuppressLint("ViewConstructor")
class BoardView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var parts: List<BoardPart> = emptyList()
    private val rects = ArrayList<RectF>()
    private val panel = RectF()
    private val area = RectF()
    private var k1 = BoardCfg.k1
    private var k2 = BoardCfg.k2
        private var touchMode = BoardCfg.touchMode
        private val fingers = LinkedHashMap<Int, Int>()
    private var nextSlot = 1
    private var haptic = BoardCfg.haptic
    private var showTrail = BoardCfg.trail
    private var smooth = BoardCfg.smoothing / 100f
    private val targets = HashMap<Int, Int>()
    private var penId = -1
    private var hasPos = false
    private var sx = 0.5f
    private var sy = 0.5f
    private var lastPressed: Set<Int> = emptySet()
    private var lastSent: Set<Int> = emptySet()
    private var k1On = false
    private var k2On = false
    private var keyPartsOn: Set<Int> = emptySet()
    private var prevSources: Map<Int, Int> = emptyMap()
    private var counts = IntArray(0)
    private val trailX = FloatArray(TRAIL)
    private val trailY = FloatArray(TRAIL)
    private val trailT = LongArray(TRAIL)
    private var trailHead = 0

    private var status = ""
    private var connected = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d }
    private val grid = Paint().apply { strokeWidth = 1f; color = 0x0FFFFFFF }

    init {
        setBackgroundColor(BoardTheme.BG)
        isHapticFeedbackEnabled = true
    }

    private val statusTick = object : Runnable {
        override fun run() {
            BoardLink.ensure()
            val s = BoardLink.status()
            val c = BoardLink.connected
            if (s != status || c != connected) { status = s; connected = c; invalidate() }
            postDelayed(this, 500)
        }
    }

    fun start() {
        k1 = BoardCfg.k1; k2 = BoardCfg.k2; touchMode = BoardCfg.touchMode; haptic = BoardCfg.haptic
        showTrail = BoardCfg.trail; smooth = BoardCfg.smoothing / 100f
        layoutParts(width, height)
        removeCallbacks(statusTick); post(statusTick)
    }

    fun stop() {
        removeCallbacks(statusTick)
        if (penId != -1) BoardLink.penUp()
        targets.clear(); fingers.clear(); penId = -1
        lastPressed = emptySet()
        lastSent = emptySet()
        k1On = false; k2On = false; keyPartsOn = emptySet(); prevSources = emptyMap()
        BoardLink.releaseAll()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutParts(w, h)

    private fun layoutParts(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        parts = BoardLayout.current(w.toFloat(), h.toFloat(), d)
        rects.clear()
        for (p in parts) rects += RectF(p.x * w, p.y * h, (p.x + p.w) * w, (p.y + p.h) * h)
        if (counts.size != parts.size) counts = IntArray(parts.size)
        panel.set(rects[parts.indexOfFirst { it.kind == BoardPart.PANEL }])
        val inset = 10 * d
        val pw = panel.width() - inset * 2
        val ph = panel.height() - inset * 2
        val ratio = BoardAspect.ratios[BoardCfg.aspect]
        var aw = pw
        var ah = ph
        if (ratio > 0f) {
            if (pw / ph > ratio) aw = ph * ratio else ah = pw / ratio
        }
        val k = BoardCfg.areaSize / 100f
        aw *= k; ah *= k
        val ax = panel.left + inset + (pw - aw) * BoardCfg.areaX / 100f
        val ay = panel.top + inset + (ph - ah) * BoardCfg.areaY / 100f
        area.set(ax, ay, ax + aw, ay + ah)
        invalidate()
    }

    private fun hit(x: Float, y: Float): Int {
        for (i in rects.indices.reversed()) if (rects[i].contains(x, y)) return i
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                val h = hit(x, y)
                val t = when {
                    h < 0 -> T_NONE
                    parts[h].kind == BoardPart.PANEL -> if (penId == -1 || touchMode == TOUCH_PLAY) T_PEN else T_NONE
                    else -> h
                }
                targets[id] = t
                if (t >= 0 && parts[t].kind == BoardPart.TOUCH) {
                    touchMode = if (touchMode == TOUCH_PLAY) TOUCH_HOVER else TOUCH_PLAY
                    BoardCfg.touchMode = touchMode
                    fingers.clear()
                    if (haptic) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
                }
                if (t == T_PEN) {
                    val first = penId == -1
                    penId = id
                    if (first) { hasPos = false; BoardLink.penDown() }
                    hasPos = hasPos && !(touchMode == TOUCH_PLAY)
                    pen(x, y)
                    if (touchMode == TOUCH_PLAY) {
                        val used = fingers.values.toSet()
                        val slot = when {
                            1 !in used && 2 !in used -> nextSlot
                            1 !in used -> 1
                            2 !in used -> 2
                            else -> nextSlot
                        }
                        if (slot in used) fingers.entries.firstOrNull { it.value == slot }?.let { fingers.remove(it.key) }
                        fingers[id] = slot
                        nextSlot = if (slot == 1) 2 else 1
                    }
                }
                update()
            }
            MotionEvent.ACTION_MOVE -> {
                if (penId != -1) {
                    val i = e.findPointerIndex(penId)
                    if (i >= 0) pen(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                targets.remove(id)
                fingers.remove(id)
                if (id == penId) {
                    val next = fingers.keys.lastOrNull()
                    if (next != null) {
                        penId = next
                        val i = e.findPointerIndex(next)
                        if (i >= 0) { hasPos = false; pen(e.getX(i), e.getY(i)) }
                    } else { penId = -1; BoardLink.penUp() }
                }
                update()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (penId != -1) BoardLink.penUp()
                targets.clear(); fingers.clear(); penId = -1
                update()
            }
        }
        return true
    }

    private fun pen(x: Float, y: Float) {
        val nx = ((x - area.left) / area.width()).coerceIn(0f, 1f)
        val ny = ((y - area.top) / area.height()).coerceIn(0f, 1f)
        if (!hasPos || smooth == 0f) { sx = nx; sy = ny; hasPos = true }
        else { sx = sx * smooth + nx * (1 - smooth); sy = sy * smooth + ny * (1 - smooth) }
        BoardLink.move(sx, sy)
        if (showTrail) {
            trailHead = (trailHead + 1) % TRAIL
            trailX[trailHead] = area.left + sx * area.width()
            trailY[trailHead] = area.top + sy * area.height()
            trailT[trailHead] = SystemClock.uptimeMillis()
        }
        invalidate()
    }

        private fun sources(): Map<Int, Int> {
        val m = HashMap<Int, Int>()
        for ((id, t) in targets) if (t >= 0) when (parts[t].kind) { BoardPart.K1 -> m[id] = 1; BoardPart.K2 -> m[id] = 2 }
        for ((id, slot) in fingers) m[id] = slot
        if (touchMode == TOUCH_HOLD && penId != -1) m[penId] = 1
        return m
    }

        private fun update() {
        val penClick = BoardLink.penClicks
        val src = sources()
        val fresh = src.filterKeys { it !in prevSources }.values
        val k1Down = 1 in src.values
        val k2Down = 2 in src.values
        val keyParts = targets.values.filter { it >= 0 && parts[it].kind == BoardPart.KEY }.toSet()
        for (slot in fresh) press(parts.indexOfFirst { it.kind == if (slot == 1) BoardPart.K1 else BoardPart.K2 })
        for (i in keyParts) if (i !in keyPartsOn) press(i)

        val now = HashSet<Int>(4)
        if (k1Down) now += k1
        if (k2Down) now += k2
        for (i in keyParts) now += parts[i].key
        val sent: Set<Int> = if (!penClick) now else HashSet<Int>().apply {
            for (i in keyParts) add(parts[i].key)
            if (k1Down || k2Down) add(BoardKeys.MOUSE_LEFT)
        }
        val drop = HashSet<Int>()
        if (penClick) { if (fresh.isNotEmpty() && BoardKeys.MOUSE_LEFT in lastSent) drop += BoardKeys.MOUSE_LEFT }
        else for (slot in fresh) { val k = if (slot == 1) k1 else k2; if (k in lastSent) drop += k }
        if (drop.isNotEmpty()) {
            lastSent = lastSent - drop
            BoardLink.setPressed(lastSent)
        }
        if (sent != lastSent) {
            lastSent = sent
            BoardLink.setPressed(sent)
        }
        prevSources = src
        k1On = k1Down; k2On = k2Down; keyPartsOn = keyParts
        lastPressed = now
        invalidate()
    }

    private fun press(i: Int) {
        if (i in counts.indices) counts[i]++
        if (haptic) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    override fun onDraw(c: Canvas) {
        if (width == 0 || parts.isEmpty()) return
        parts.forEachIndexed { i, p ->
            val r = rects[i]
            when (p.kind) {
                BoardPart.PANEL -> drawPanel(c, p.shownColor())
                BoardPart.K1 -> drawKey(c, r, p.shownColor(), p.shownLabel(), BoardKeys.short(k1), k1On, counts[i])
                BoardPart.K2 -> drawKey(c, r, p.shownColor(), p.shownLabel(), BoardKeys.short(k2), k2On, counts[i])
                BoardPart.KEY -> drawKey(c, r, p.shownColor(), p.shownLabel(), if (p.label.isEmpty()) "" else BoardKeys.short(p.key), i in keyPartsOn, counts[i])
                BoardPart.TOUCH -> {
                    val on = touchMode == TOUCH_PLAY
                    drawKey(c, r, if (p.color != 0) p.color else BoardTheme.K1, if (on) "터치 켜짐" else "터치 꺼짐", "", on, 0)
                }
            }
        }
        small.color = if (connected) BoardTheme.OK else BoardTheme.WAIT
        small.textAlign = Paint.Align.LEFT
        c.drawText((if (connected) "● " else "○ ") + status, 14 * d, 26 * d, small)
    }

    private fun drawPanel(c: Canvas, accent: Int) {
        val r = minOf(panel.width(), panel.height()) * 0.06f
        fill.color = BoardTheme.shade(0xFF9AA4B5.toInt(), 0.14f)
        c.drawRoundRect(panel, r, r, fill)
        c.save(); c.clipRect(panel)
        val step = 32 * d
        var x = panel.left + step
        while (x < panel.right) { c.drawLine(x, panel.top, x, panel.bottom, grid); x += step }
        var y = panel.top + step
        while (y < panel.bottom) { c.drawLine(panel.left, y, panel.right, y, grid); y += step }
        c.restore()
        stroke.color = 0xFF3A3F4A.toInt(); stroke.strokeWidth = 1.5f * d
        c.drawRoundRect(panel, r, r, stroke)
        val rgb = accent and 0x00FFFFFF
        val ar = 10 * d
        fill.color = rgb or 0x12000000
        c.drawRoundRect(area, ar, ar, fill)
        stroke.color = rgb or 0xCC000000.toInt(); stroke.strokeWidth = 2 * d
        c.drawRoundRect(area, ar, ar, stroke)
        small.color = rgb or 0xCC000000.toInt()
        small.textAlign = Paint.Align.LEFT
        c.drawText("타블릿 영역 · " + BoardAspect.names[BoardCfg.aspect], area.left + 10 * d, area.top + 20 * d, small)
        stroke.color = rgb or 0x55000000; stroke.strokeWidth = 1 * d
        val cx = area.centerX(); val cy = area.centerY(); val l = 9 * d
        c.drawLine(cx - l, cy, cx + l, cy, stroke); c.drawLine(cx, cy - l, cx, cy + l, stroke)

        if (!hasPos) {
            small.color = BoardTheme.MUTED; small.textAlign = Paint.Align.CENTER
            c.drawText("손가락 위치 = PC 커서 위치", area.centerX(), area.centerY() + 34 * d, small)
        }
        val now = SystemClock.uptimeMillis()
        if (showTrail) {
            stroke.strokeCap = Paint.Cap.ROUND
            var anyAlive = false
            for (k in 1 until TRAIL) {
                val a = (trailHead - k + 1 + TRAIL) % TRAIL
                val b = (trailHead - k + TRAIL) % TRAIL
                val age = now - trailT[a]
                if (trailT[b] == 0L || age > TRAIL_MS) break
                anyAlive = true
                val life = 1f - age / TRAIL_MS.toFloat()
                stroke.color = Color.argb((life * 220).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
                stroke.strokeWidth = (2 + life * 6) * d
                c.drawLine(trailX[b], trailY[b], trailX[a], trailY[a], stroke)
            }
            stroke.strokeCap = Paint.Cap.BUTT
            if (anyAlive) postInvalidateOnAnimation()
        }
        if (hasPos) {
            val px = area.left + sx * area.width()
            val py = area.top + sy * area.height()
            fill.color = if (penId != -1) Color.WHITE else 0x66FFFFFF
            c.drawCircle(px, py, 7 * d, fill)
            if (penId != -1) {
                stroke.color = accent; stroke.strokeWidth = 2 * d
                c.drawCircle(px, py, 12 * d, stroke)
            }
        }
    }

        private fun drawKey(c: Canvas, r: RectF, color: Int, label: String, sub: String, pressed: Boolean, count: Int) =
        BoardKeyPainter.draw(c, r, color, label, sub, pressed, count, d, fill, stroke, text, small)

    companion object {
        const val T_NONE = -1
        const val T_PEN = -2
        const val TOUCH_HOVER = 0
        const val TOUCH_HOLD = 1
        const val TOUCH_PLAY = 2
        const val TRAIL = 24
        const val TRAIL_MS = 180L
    }
}

object BoardKeyPainter {
    fun luminance(c: Int): Float =
        (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    fun draw(c: Canvas, r: RectF, color: Int, label: String, sub: String, pressed: Boolean, count: Int,
             d: Float, fill: Paint, stroke: Paint, text: Paint, small: Paint) {
        val rad = minOf(r.width(), r.height()) * if (r.height() < 48 * d) 0.5f else 0.14f
        fill.color = if (pressed) color else BoardTheme.shade(color, 0.38f)
        c.drawRoundRect(r, rad, rad, fill)
        stroke.color = color; stroke.strokeWidth = 1.5f * d
        c.drawRoundRect(r, rad, rad, stroke)

        val onLit = if (luminance(color) > 0.5f) Color.BLACK else Color.WHITE
        val tall = r.height() >= 90 * d
        text.color = if (pressed) onLit else BoardTheme.TEXT
        text.textSize = minOf((r.width() * 0.3f).coerceIn(13 * d, 56 * d), r.height() * 0.45f, r.width() / (label.length.coerceAtLeast(1) * 0.62f))
        text.isFakeBoldText = true
        c.drawText(label, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2, text)
        if (!tall) return
        small.textAlign = Paint.Align.CENTER
        small.color = if (pressed) 0xAA000000.toInt() else 0xAAFFFFFF.toInt()
        if (sub.isNotEmpty()) c.drawText(sub, r.centerX(), r.bottom - 16 * d, small)
        if (count > 0) {
            small.textAlign = Paint.Align.RIGHT
            c.drawText(count.toString(), r.right - 10 * d, r.top + 22 * d, small)
        }
    }
}
