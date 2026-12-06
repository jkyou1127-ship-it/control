package com.controlpad.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

object BoardCfg {
    private val prefs get() = Link.prefs
    private fun int(key: String, def: Int, min: Int, max: Int) = prefs.getInt("b_$key", def).coerceIn(min, max)
    private fun put(key: String, v: Int) = prefs.edit().putInt("b_$key", v).apply()
    private fun bool(key: String, def: Boolean) = prefs.getBoolean("b_$key", def)
    private fun put(key: String, v: Boolean) = prefs.edit().putBoolean("b_$key", v).apply()

    var areaSize: Int get() = int("areaSize", 90, 30, 100); set(v) = put("areaSize", v)
    var areaX: Int get() = int("areaX", 50, 0, 100); set(v) = put("areaX", v)
    var areaY: Int get() = int("areaY", 50, 0, 100); set(v) = put("areaY", v)
    var aspect: Int get() = int("aspect", 1, 0, BoardAspect.names.size - 1); set(v) = put("aspect", v)
    var smoothing: Int get() = int("smoothing", 0, 0, 80); set(v) = put("smoothing", v)
    var k1: Int get() = prefs.getInt("b_k1", BoardKeys.Z); set(v) = put("k1", v)
    var k2: Int get() = prefs.getInt("b_k2", BoardKeys.X); set(v) = put("k2", v)
    var buttonSize: Int get() = int("buttonSize", 150, 90, 260); set(v) = put("buttonSize", v)
    var swap: Boolean get() = bool("swap", false); set(v) = put("swap", v)
    var touchMode: Int get() = int("touchMode", 0, 0, 2); set(v) = put("touchMode", v)
    var haptic: Boolean get() = bool("haptic", true); set(v) = put("haptic", v)
    var trail: Boolean get() = bool("trail", true); set(v) = put("trail", v)
    var escButton: Boolean get() = bool("escButton", true); set(v) = put("escButton", v)
    var pcWidth: Int get() = int("pcWidth", 1920, 320, 16384); set(v) = put("pcWidth", v)
    var pcHeight: Int get() = int("pcHeight", 1080, 240, 16384); set(v) = put("pcHeight", v)
    var resync: Boolean get() = bool("resync", true); set(v) = put("resync", v)
}

object BoardAspect {
    val names = listOf("판 전체", "16 : 9", "16 : 10", "4 : 3", "21 : 9")
    val ratios = floatArrayOf(0f, 16f / 9f, 16f / 10f, 4f / 3f, 21f / 9f)
}

object BoardKeys {
    const val Z = 0x1D
    const val X = 0x1B
    const val ESC = 0x29

    val choices: List<Pair<String, Int>> = buildList {
        add("Z" to Z); add("X" to X)
        for (ch in "CVASDFJKL") add(ch.toString() to (0x04 + (ch - 'A')))
        add("Space" to 0x2C)
        add("Shift" to 0xE1)
        add("마우스 왼쪽" to Keys.MOUSE_LEFT)
        add("마우스 오른쪽" to Keys.MOUSE_RIGHT)
    }

    fun name(code: Int): String = choices.firstOrNull { it.second == code }?.first ?: "?"
    fun short(code: Int): String = when (code) {
        Keys.MOUSE_LEFT -> "M1"; Keys.MOUSE_RIGHT -> "M2"; else -> name(code)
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

/** ControlPad 연결 위에서 돌아가는 통로. */
object BoardLink {
    private val state = KeyState()
    private var synced = false
    private var sentX = 0
    private var sentY = 0

    val penClicks: Boolean get() = Link.penReady
    val connected: Boolean get() = Link.connected

    fun status(): String = Link.status() + when {
        Link.penReady -> " · 펜"
        Link.mode == Link.MODE_UDP && Link.connected -> " · 수신 프로그램 업데이트 필요(마우스 방식)"
        else -> ""
    }

    fun penDown() { if (BoardCfg.resync) synced = false }
    fun penUp() = Link.tabletUp()

    fun move(nx: Float, ny: Float) {
        if (Link.penReady) { Link.sendTablet(nx, ny, false); return }
        val tx = Math.round(nx.coerceIn(0f, 1f) * (BoardCfg.pcWidth - 1))
        val ty = Math.round(ny.coerceIn(0f, 1f) * (BoardCfg.pcHeight - 1))
        if (!synced) {
            Link.sendMouse(-(BoardCfg.pcWidth + 64).coerceAtMost(32767), -(BoardCfg.pcHeight + 64).coerceAtMost(32767))
            sentX = 0; sentY = 0; synced = true
        }
        val dx = tx - sentX; val dy = ty - sentY
        if (dx != 0 || dy != 0) { Link.sendMouse(dx, dy); sentX = tx; sentY = ty }
    }

    fun setPressed(codes: Collection<Int>) {
        if (Link.penReady) {
            Link.setPenTip(Keys.MOUSE_LEFT in codes)
            state.clear(); state.press(codes.filter { !Keys.isMouse(it) })
            Link.send(state.report())
            Link.setMouseButtons(0)
            return
        }
        state.clear(); state.press(codes.toList())
        Link.send(state.report())
        Link.setMouseButtons(state.mouseButtons())
    }

    fun releaseAll() {
        state.clear()
        Link.send(state.report())
        Link.setMouseButtons(0)
        Link.setPenTip(false)
        Link.tabletUp()
        synced = false
    }
}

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
        view = BoardView(this) { startActivity(Intent(this, BoardSettingsActivity::class.java)) }
        setContentView(view)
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
        Link.setActive(true)
        view.start()
    }

    override fun onPause() {
        super.onPause()
        view.stop()
        Link.setActive(false)
    }
}

@SuppressLint("ViewConstructor")
class BoardView(ctx: Context, private val openSettings: () -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density

    private val k1Rect = RectF()
    private val k2Rect = RectF()
    private val panel = RectF()
    private val area = RectF()
    private val escRect = RectF()
    private val touchRect = RectF()
    private val gearRect = RectF()

    private var k1 = BoardCfg.k1
    private var k2 = BoardCfg.k2
    private var touchMode = BoardCfg.touchMode
    private val fingers = LinkedHashMap<Int, Int>()
    private var nextSlot = 1
    private var haptic = BoardCfg.haptic
    private var showTrail = BoardCfg.trail
    private var showEsc = BoardCfg.escButton
    private var smooth = BoardCfg.smoothing / 100f

    private val targets = HashMap<Int, Int>()
    private var penId = -1
    private var hasPos = false
    private var sx = 0.5f
    private var sy = 0.5f
    private var lastPressed: Set<Int> = emptySet()
    private var lastSent: Set<Int> = emptySet()
    private val counts = IntArray(3)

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
            val s = BoardLink.status()
            val c = BoardLink.connected
            if (s != status || c != connected) { status = s; connected = c; invalidate() }
            postDelayed(this, 500)
        }
    }

    fun start() {
        k1 = BoardCfg.k1; k2 = BoardCfg.k2; touchMode = BoardCfg.touchMode; haptic = BoardCfg.haptic
        showTrail = BoardCfg.trail; showEsc = BoardCfg.escButton; smooth = BoardCfg.smoothing / 100f
        layoutParts(width, height)
        removeCallbacks(statusTick); post(statusTick)
    }

    fun stop() {
        removeCallbacks(statusTick)
        if (penId != -1) BoardLink.penUp()
        targets.clear(); fingers.clear(); penId = -1
        lastPressed = emptySet()
        lastSent = emptySet()
        BoardLink.releaseAll()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutParts(w, h)

    private fun layoutParts(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val m = 12 * d
        val top = 40 * d
        val col = (BoardCfg.buttonSize * d).coerceAtMost(w * 0.3f)
        val left = RectF(m, top, m + col, h - m)
        val right = RectF(w - m - col, top, w - m, h - m)
        if (BoardCfg.swap) { k1Rect.set(right); k2Rect.set(left) } else { k1Rect.set(left); k2Rect.set(right) }
        panel.set(left.right + m, top, right.left - m, h - m)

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

        escRect.set(w - m - 64 * d, 6 * d, w - m, 34 * d)
        touchRect.set(escRect.left - 10 * d - 92 * d, 6 * d, escRect.left - 10 * d, 34 * d)
        gearRect.set(touchRect.left - 10 * d - 40 * d, 6 * d, touchRect.left - 10 * d, 34 * d)
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                val t = when {
                    showEsc && escRect.contains(x, y) -> T_ESC
                    touchRect.contains(x, y) -> T_TOGGLE
                    gearRect.contains(x, y) -> T_GEAR
                    k1Rect.contains(x, y) -> T_K1
                    k2Rect.contains(x, y) -> T_K2
                    panel.contains(x, y) && (penId == -1 || touchMode == TOUCH_PLAY) -> T_PEN
                    else -> T_NONE
                }
                targets[id] = t
                if (t == T_GEAR) { post { openSettings() }; return true }
                if (t == T_TOGGLE) {
                    touchMode = if (touchMode == TOUCH_PLAY) TOUCH_HOVER else TOUCH_PLAY
                    BoardCfg.touchMode = touchMode
                    fingers.clear()
                }
                if (t == T_PEN) {
                    val first = penId == -1
                    penId = id
                    if (first) { hasPos = false; BoardLink.penDown() }
                    hasPos = hasPos && touchMode != TOUCH_PLAY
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
                        if (slot in used) update(force = true)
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

    private fun update(force: Boolean = false) {
        val penClick = BoardLink.penClicks
        if (force && !penClick) {
            val released = lastPressed - fingers.values.map { if (it == 1) k1 else k2 }.toSet()
            lastPressed = released
            lastSent = released
            BoardLink.setPressed(released)
        }
        val v = targets.values
        val k1Down = T_K1 in v || (touchMode == TOUCH_HOLD && penId != -1) || 1 in fingers.values
        val k2Down = T_K2 in v || 2 in fingers.values
        val escDown = T_ESC in v
        val now = HashSet<Int>(4)
        if (k1Down) now += k1
        if (k2Down) now += k2
        if (escDown) now += BoardKeys.ESC
        val wasK1 = k1 in lastPressed; val wasK2 = k2 in lastPressed
        val newPress = (k1Down && !wasK1) || (k2Down && !wasK2) || force
        if (k1Down && !wasK1) press(1)
        if (k2Down && !wasK2) press(2)
        if (escDown && BoardKeys.ESC !in lastPressed) press(0)
        lastPressed = now

        val sent: Set<Int> = if (!penClick) now else HashSet(now).apply {
            if (remove(k1) or remove(k2)) add(Keys.MOUSE_LEFT)
        }
        if (penClick && newPress && Keys.MOUSE_LEFT in sent && Keys.MOUSE_LEFT in lastSent) {
            BoardLink.setPressed(sent - Keys.MOUSE_LEFT)
            lastSent = sent - Keys.MOUSE_LEFT
        }
        if (sent != lastSent) {
            lastSent = sent
            BoardLink.setPressed(sent)
        }
        invalidate()
    }

    private fun press(which: Int) {
        counts[which]++
        if (haptic) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        drawPanel(c)
        drawKey(c, k1Rect, BoardTheme.K1, "K1", k1, k1 in lastPressed, counts[1])
        drawKey(c, k2Rect, BoardTheme.K2, "K2", k2, k2 in lastPressed, counts[2])

        small.color = if (connected) BoardTheme.OK else BoardTheme.WAIT
        small.textAlign = Paint.Align.LEFT
        c.drawText((if (connected) "● " else "○ ") + status, 14 * d, 26 * d, small)

        run {
            fill.color = BoardTheme.CARD
            c.drawRoundRect(gearRect, 14 * d, 14 * d, fill)
            stroke.color = BoardTheme.LINE; stroke.strokeWidth = 1 * d
            c.drawRoundRect(gearRect, 14 * d, 14 * d, stroke)
            small.color = BoardTheme.TEXT; small.textAlign = Paint.Align.CENTER
            c.drawText("⚙", gearRect.centerX(), gearRect.centerY() + small.textSize * 0.35f, small)
        }

        run {
            val on = touchMode == TOUCH_PLAY
            fill.color = if (on) BoardTheme.K1 else BoardTheme.CARD
            c.drawRoundRect(touchRect, 14 * d, 14 * d, fill)
            stroke.color = if (on) BoardTheme.K1 else BoardTheme.LINE; stroke.strokeWidth = 1 * d
            c.drawRoundRect(touchRect, 14 * d, 14 * d, stroke)
            small.color = if (on) Color.BLACK else BoardTheme.TEXT
            small.textAlign = Paint.Align.CENTER
            c.drawText(if (on) "터치 켜짐" else "터치 꺼짐", touchRect.centerX(), touchRect.centerY() + small.textSize * 0.35f, small)
        }

        if (showEsc) {
            val on = BoardKeys.ESC in lastPressed
            fill.color = if (on) BoardTheme.TEXT else BoardTheme.CARD
            c.drawRoundRect(escRect, 14 * d, 14 * d, fill)
            stroke.color = BoardTheme.LINE; stroke.strokeWidth = 1 * d
            c.drawRoundRect(escRect, 14 * d, 14 * d, stroke)
            small.color = if (on) Color.BLACK else BoardTheme.TEXT
            small.textAlign = Paint.Align.CENTER
            c.drawText("ESC", escRect.centerX(), escRect.centerY() + small.textSize * 0.35f, small)
        }
    }

    private fun drawPanel(c: Canvas) {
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

        val ar = 10 * d
        fill.color = BoardTheme.K1 and 0x00FFFFFF or 0x12000000
        c.drawRoundRect(area, ar, ar, fill)
        stroke.color = BoardTheme.K1 and 0x00FFFFFF or 0xCC000000.toInt(); stroke.strokeWidth = 2 * d
        c.drawRoundRect(area, ar, ar, stroke)
        small.color = BoardTheme.K1 and 0x00FFFFFF or 0xCC000000.toInt()
        small.textAlign = Paint.Align.LEFT
        c.drawText("타블릿 영역 · " + BoardAspect.names[BoardCfg.aspect], area.left + 10 * d, area.top + 20 * d, small)
        stroke.color = BoardTheme.K1 and 0x00FFFFFF or 0x55000000; stroke.strokeWidth = 1 * d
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
                stroke.color = Color.argb((life * 220).toInt(), 0xFF, 0x66, 0xAA)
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
                stroke.color = BoardTheme.K1; stroke.strokeWidth = 2 * d
                c.drawCircle(px, py, 12 * d, stroke)
            }
        }
    }

    private fun drawKey(c: Canvas, r: RectF, color: Int, label: String, code: Int, pressed: Boolean, count: Int) {
        val rad = minOf(r.width(), r.height()) * 0.14f
        fill.color = if (pressed) color else BoardTheme.shade(color, 0.38f)
        c.drawRoundRect(r, rad, rad, fill)
        stroke.color = color; stroke.strokeWidth = 1.5f * d
        c.drawRoundRect(r, rad, rad, stroke)

        val onLit = if (luminance(color) > 0.5f) Color.BLACK else Color.WHITE
        text.color = if (pressed) onLit else BoardTheme.TEXT
        text.textSize = (r.width() * 0.3f).coerceIn(18 * d, 56 * d)
        c.drawText(label, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2, text)

        small.textAlign = Paint.Align.CENTER
        small.color = if (pressed) 0xAA000000.toInt() else 0xAAFFFFFF.toInt()
        c.drawText(BoardKeys.short(code), r.centerX(), r.bottom - 16 * d, small)
        if (count > 0) {
            small.textAlign = Paint.Align.RIGHT
            c.drawText(count.toString(), r.right - 10 * d, r.top + 22 * d, small)
        }
    }

    private fun luminance(c: Int): Float =
        (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    companion object {
        const val T_NONE = 0
        const val T_K1 = 1
        const val T_K2 = 2
        const val T_PEN = 3
        const val T_ESC = 4
        const val T_TOGGLE = 5
        const val T_GEAR = 6
        const val TOUCH_HOVER = 0
        const val TOUCH_HOLD = 1
        const val TOUCH_PLAY = 2
        const val TRAIL = 24
        const val TRAIL_MS = 180L
    }
}

class BoardSettingsActivity : Activity() {
    private fun dpf(v: Float) = v * resources.displayMetrics.density

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dpf(radiusDp.toFloat())
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private var card: LinearLayout? = null
    private lateinit var root: LinearLayout

    private fun add(v: View) { (card ?: root).addView(v) }

    private fun section(title: String) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(BoardTheme.CARD, 20, BoardTheme.LINE)
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        root.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        card = c
        c.addView(TextView(this).apply {
            text = title; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(BoardTheme.ACCENT); setPadding(0, 0, 0, dp(6))
            val bar = rounded(BoardTheme.ACCENT, 2).apply { setSize(dp(4), dp(14)) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(bar, null, null, null)
            compoundDrawablePadding = dp(8)
        })
    }

    private fun note(s: String) = add(TextView(this).apply {
        text = s; textSize = 12.5f; setTextColor(BoardTheme.MUTED); setLineSpacing(0f, 1.15f)
        setPadding(0, dp(2), 0, dp(6))
    })

    private fun slider(label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) =
        add(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            addView(TextView(context).apply { text = label; textSize = 14f; setTextColor(BoardTheme.TEXT) },
                LinearLayout.LayoutParams(dp(96), -2))
            val out = TextView(context).apply { text = fmt(value); textSize = 14f; setTextColor(BoardTheme.TEXT); gravity = Gravity.END }
            addView(SeekBar(context).apply {
                this.max = max - min; progress = value - min
                progressTintList = ColorStateList.valueOf(BoardTheme.ACCENT)
                thumbTintList = ColorStateList.valueOf(BoardTheme.ACCENT)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        out.text = fmt(p + min); if (fromUser) onChange(p + min)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(out, LinearLayout.LayoutParams(dp(60), -2))
        })

    private fun chips(names: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) = views.forEachIndexed { i, v ->
            val on = i == sel
            v.background = rounded(if (on) BoardTheme.ACCENT else BoardTheme.CARD, 20, if (on) 0 else BoardTheme.LINE)
            v.setTextColor(if (on) 0xFF0B1A24.toInt() else BoardTheme.TEXT)
            v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        names.forEachIndexed { i, name ->
            val v = TextView(this).apply {
                text = name; textSize = 14f; gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8)); isClickable = true
                setOnClickListener { paint(i); onPick(i) }
            }
            views += v
            row.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        paint(selected)
        val sv = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        add(sv)
        return sv
    }

    private fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = add(Switch(this).apply {
        text = label; textSize = 14f; isChecked = on
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        setTextColor(BoardTheme.TEXT)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT, 0xFFBDBDBD.toInt()))
        trackTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT and 0x00FFFFFF or 0x88000000.toInt(), BoardTheme.LINE))
        setOnCheckedChangeListener { _, v -> set(v) }
    })

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; stateListAnimator = null
        background = rounded(BoardTheme.CARD, 12, BoardTheme.LINE)
        setTextColor(BoardTheme.TEXT)
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BoardTheme.BG
        window.navigationBarColor = BoardTheme.BG
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BoardTheme.BG); addView(root) }
        root.addView(TextView(this).apply {
            text = "osu! 타블릿"; textSize = 26f; setTextColor(BoardTheme.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "연결은 ControlPad 설정을 그대로 씁니다"; textSize = 13f; setTextColor(BoardTheme.MUTED)
        })

        section("PC 연결")
        note("블루투스는 PC에 펜 타블릿으로 연결되고, Wi-Fi · USB 방식은 수신 프로그램 12 이상이면 펜(Windows Ink)으로 들어갑니다. " +
            "어느 쪽이든 손가락 위치가 곧 커서 위치입니다. 연결 상태에 '· 펜'이 보이면 펜 방식입니다.\n" +
            "블루투스가 펜으로 안 들어가면 PC와 태블릿 양쪽에서 페어링을 지우고 다시 연결하세요.\n" +
            "옛 수신 프로그램(마우스 방식)에서는 아래 설정이 맞아야 손가락 위치와 커서가 일치합니다.\n" +
            "• osu! 설정 > 입력: 원시 입력(Raw input) 켜기, 감도 1.0\n" +
            "• Windows 마우스 설정의 '포인터 정확도 향상' 끄기\n" +
            "• 아래 PC 해상도를 실제 모니터 해상도와 같게")
        note("PC 해상도 — 마우스 방식에서만 씁니다")
        val presets = listOf(1920 to 1080, 2560 to 1440, 3840 to 2160, 1366 to 768, 1600 to 900, 1280 to 720, 2560 to 1080, 3440 to 1440)
        val presetNames = presets.map { "${it.first}×${it.second}" } + "직접 입력"
        val current = presets.indexOf(BoardCfg.pcWidth to BoardCfg.pcHeight).let { if (it < 0) presets.size else it }
        val custom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
        fun edit(h: String, v: Int) = EditText(this).apply {
            hint = h; setSingleLine(); inputType = InputType.TYPE_CLASS_NUMBER; setText(v.toString())
            background = rounded(BoardTheme.BG, 12, BoardTheme.LINE)
            setPadding(dp(12), dp(10), dp(12), dp(10)); setTextColor(BoardTheme.TEXT); setHintTextColor(0x77FFFFFF)
        }
        val wEdit = edit("가로", BoardCfg.pcWidth)
        val hEdit = edit("세로", BoardCfg.pcHeight)
        custom.addView(wEdit, LinearLayout.LayoutParams(0, -2, 1f))
        custom.addView(TextView(this).apply { text = " × "; setTextColor(BoardTheme.TEXT); textSize = 16f })
        custom.addView(hEdit, LinearLayout.LayoutParams(0, -2, 1f))
        custom.addView(button("적용") {
            wEdit.text.toString().toIntOrNull()?.let { BoardCfg.pcWidth = it }
            hEdit.text.toString().toIntOrNull()?.let { BoardCfg.pcHeight = it }
            Toast.makeText(this, "PC 해상도 ${BoardCfg.pcWidth}×${BoardCfg.pcHeight}", Toast.LENGTH_SHORT).show()
        })
        custom.visibility = if (current == presets.size) View.VISIBLE else View.GONE
        chips(presetNames, current) { i ->
            if (i < presets.size) {
                BoardCfg.pcWidth = presets[i].first; BoardCfg.pcHeight = presets[i].second
                wEdit.setText(BoardCfg.pcWidth.toString()); hEdit.setText(BoardCfg.pcHeight.toString())
                custom.visibility = View.GONE
            } else custom.visibility = View.VISIBLE
        }
        add(custom)
        toggle("손가락을 댈 때마다 커서 위치 다시 맞추기 (권장)", BoardCfg.resync) { BoardCfg.resync = it }

        section("타블릿 영역")
        note("가운데 판에서 PC 화면 전체에 대응하는 부분입니다. 작게 하면 손을 조금만 움직여도 커서가 멀리 갑니다.")
        note("영역 비율 — PC 모니터 비율에 맞추세요")
        chips(BoardAspect.names, BoardCfg.aspect) { BoardCfg.aspect = it }
        slider("크기", 30, 100, BoardCfg.areaSize, { "$it%" }) { BoardCfg.areaSize = it }
        slider("가로 위치", 0, 100, BoardCfg.areaX, { "$it%" }) { BoardCfg.areaX = it }
        slider("세로 위치", 0, 100, BoardCfg.areaY, { "$it%" }) { BoardCfg.areaY = it }
        slider("손떨림 보정", 0, 80, BoardCfg.smoothing, { if (it == 0) "끔" else "$it%" }) { BoardCfg.smoothing = it }
        toggle("커서 꼬리 표시", BoardCfg.trail) { BoardCfg.trail = it }

        section("버튼")
        val keyNames = BoardKeys.choices.map { it.first }
        note("K1 (osu! 왼쪽 클릭 키)")
        chips(keyNames, BoardKeys.choices.indexOfFirst { it.second == BoardCfg.k1 }.coerceAtLeast(0)) {
            BoardCfg.k1 = BoardKeys.choices[it].second
        }
        note("K2 (osu! 오른쪽 클릭 키)")
        chips(keyNames, BoardKeys.choices.indexOfFirst { it.second == BoardCfg.k2 }.coerceAtLeast(0)) {
            BoardCfg.k2 = BoardKeys.choices[it].second
        }
        slider("버튼 폭", 90, 260, BoardCfg.buttonSize, { "${it}dp" }) { BoardCfg.buttonSize = it }
        toggle("좌우 바꾸기 (왼손잡이)", BoardCfg.swap) { BoardCfg.swap = it }
        note("타블릿 영역을 누를 때 — 실행 화면 위쪽 '터치' 버튼으로도 바꿀 수 있습니다")
        chips(listOf("커서만 (호버)", "누르는 동안 K1", "터치 플레이"), BoardCfg.touchMode) { BoardCfg.touchMode = it }
        note("터치 플레이: 손가락을 대는 자리로 커서가 가고 바로 클릭합니다. 손가락마다 K1·K2를 번갈아 써서 연타·슬라이더도 됩니다.")
        toggle("오른쪽 위 ESC 버튼 (일시정지)", BoardCfg.escButton) { BoardCfg.escButton = it }
        toggle("누를 때 진동", BoardCfg.haptic) { BoardCfg.haptic = it }

        section("osu! 설정 팁")
        note("• osu! 키 설정을 K1 = Z, K2 = X 로 두세요(기본값).\n" +
            "• 펜 방식에서는 손가락을 대고 있는 동안 펜이 '떠 있는' 상태로 커서만 움직이고, 클릭은 K1/K2로 합니다(펜 끝 누르기로 들어감).\n" +
            "• 커서가 osu!에서만 안 움직이면 osu! 설정 > 입력의 '원시 입력(Raw input)'을 꺼 보세요(Windows Ink 펜 입력은 원시 입력으로 들어오지 않습니다).\n" +
            "• 모니터가 여러 대면 커서는 주 모니터에 맞춰집니다.")
        card = null
        setContentView(scroll)
    }
}
