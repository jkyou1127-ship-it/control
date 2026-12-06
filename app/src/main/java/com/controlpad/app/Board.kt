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
    var pcInput: Int get() = int("pcInput", 0, 0, 1); set(v) = put("pcInput", v)
    var customLayout: Boolean get() = bool("customLayout", false); set(v) = put("customLayout", v)
    var layoutJson: String
        get() = prefs.getString("b_layoutJson", "") ?: ""
        set(v) { prefs.edit().putString("b_layoutJson", v).apply() }
}

/** ControlPad 연결 위에서 돌아가는 통로. */
object BoardLink {
    private val state = KeyState()
    private var synced = false
    private var sentX = 0
    private var sentY = 0

    val penClicks: Boolean get() { Link.penMouse = BoardCfg.pcInput == 1; return Link.penReady && !Link.penMouseActive }
    val connected: Boolean get() = Link.connected

    fun status(): String = Link.status() + when {
        Link.mode == Link.MODE_UDP && Link.penReady && BoardCfg.pcInput == 1 && Link.udp?.mouseFlagCapable != true -> " · 펜 (마우스 방식은 수신 프로그램 13 필요)"
        Link.mode == Link.MODE_UDP && Link.penReady && BoardCfg.pcInput == 1 -> " · 마우스 위치 + 키"
        Link.penReady -> " · 펜"
        Link.mode == Link.MODE_UDP && Link.connected -> " · 수신 프로그램 업데이트 필요(마우스 방식)"
        else -> ""
    }

    fun ensure() {}
    fun setActive(on: Boolean) = Link.setActive(on)

    private fun cp(code: Int) = when (code) {
        BoardKeys.MOUSE_LEFT -> Keys.MOUSE_LEFT
        BoardKeys.MOUSE_RIGHT -> Keys.MOUSE_RIGHT
        else -> code
    }

    fun penDown() { if (BoardCfg.resync) synced = false }
    fun penUp() = Link.tabletUp()

    fun move(nx: Float, ny: Float) {
        Link.penMouse = BoardCfg.pcInput == 1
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

    fun setPressed(given: Collection<Int>) {
        val codes = given.map { cp(it) }
        if (Link.penReady && !Link.penMouseActive) {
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

fun boardFrame(a: Activity, view: View): View {
    val frame = android.widget.FrameLayout(a)
    frame.addView(view)
    frame.addView(TextView(a).apply {
        text = "⚙"; textSize = 15f; gravity = Gravity.CENTER; setTextColor(BoardTheme.TEXT)
        background = GradientDrawable().apply {
            setColor(BoardTheme.CARD); cornerRadius = 14 * a.resources.displayMetrics.density
            setStroke(a.dp(1), BoardTheme.LINE)
        }
        setOnClickListener { a.startActivity(Intent(a, BoardSettingsActivity::class.java)) }
    }, android.widget.FrameLayout.LayoutParams(a.dp(40), a.dp(28), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = a.dp(6) })
    return frame
}

class BoardSettingsActivity : Activity() {
    private fun dpf(v: Float) = v * resources.displayMetrics.density

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dpf(radiusDp.toFloat())
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private var card: LinearLayout? = null
    private lateinit var root: LinearLayout
    private var customSwitch: Switch? = null

    override fun onResume() {
        super.onResume()
        customSwitch?.let { if (it.isChecked != BoardCfg.customLayout) it.isChecked = BoardCfg.customLayout }
    }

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
        note("Wi-Fi로 PC에 넣는 방식 (수신 프로그램 13 이상)")
        chips(listOf("펜 (Windows Ink)", "마우스 위치 + Z/X 키"), BoardCfg.pcInput) { BoardCfg.pcInput = it }
        note("펜: PC에 진짜 펜으로 넣고 클릭은 펜 끝 누르기입니다. osu!lazer 버전에 따라 펜 클릭이 안 먹을 수 있습니다(lazer 쪽 버그). " +
            "그럴 때는 '마우스 위치 + Z/X 키'를 고르세요. 커서는 똑같이 손가락 위치로 가고, 클릭은 K1/K2 키로 들어갑니다.")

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

        section("배치 (커스텀)")
        note("컨트롤 패드처럼 실행 화면을 직접 꾸밉니다. 타블릿 판 · K1 · K2 · 터치 버튼을 옮기고 크기를 바꾸고, 아무 키나 넣은 버튼(Esc, ` 빠른 재시작 등)을 더할 수 있습니다.")
        val customSwitch = Switch(this).apply {
            text = "커스텀 배치 쓰기"; textSize = 14f; isChecked = BoardCfg.customLayout
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)); setTextColor(BoardTheme.TEXT)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT, 0xFFBDBDBD.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(BoardTheme.ACCENT and 0x00FFFFFF or 0x88000000.toInt(), BoardTheme.LINE))
        }
        customSwitch.setOnCheckedChangeListener { _, on ->
            if (on && BoardLayout.fromJson(BoardCfg.layoutJson) == null) {
                customSwitch.isChecked = false
                startActivity(Intent(this, BoardEditorActivity::class.java))
            } else BoardCfg.customLayout = on
        }
        this.customSwitch = customSwitch
        add(customSwitch)
        add(button("배치 편집") { startActivity(Intent(this, BoardEditorActivity::class.java)) })
        note("커스텀 배치를 쓰는 동안에는 위의 버튼 폭 · 좌우 바꾸기 · ESC 버튼 설정 대신 편집한 배치를 씁니다. 타블릿 영역 설정(크기 · 비율 · 위치)은 판 안에서 그대로 적용됩니다.")

        section("osu! 설정 팁")
        note("• osu! 키 설정을 K1 = Z, K2 = X 로 두세요(기본값).\n" +
            "• 펜 방식에서는 손가락을 대고 있는 동안 펜이 '떠 있는' 상태로 커서만 움직이고, 클릭은 K1/K2로 합니다(펜 끝 누르기로 들어감).\n" +
            "• 커서가 osu!에서만 안 움직이면 osu! 설정 > 입력의 '원시 입력(Raw input)'을 꺼 보세요(Windows Ink 펜 입력은 원시 입력으로 들어오지 않습니다).\n" +
            "• 모니터가 여러 대면 커서는 주 모니터에 맞춰집니다.")
        card = null
        setContentView(scroll)
    }
}
