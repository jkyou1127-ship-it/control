package com.controlpad.app

import org.json.JSONArray
import org.json.JSONObject

class BoardPart(
    var kind: Int,
    var x: Float, var y: Float, var w: Float, var h: Float,
    var label: String = "",
        var key: Int = 0,
        var color: Int = 0,
) {
    fun copy() = BoardPart(kind, x, y, w, h, label, key, color)

    fun contains(px: Float, py: Float) = px >= x && px < x + w && py >= y && py < y + h

    fun shownColor(): Int = if (color != 0) color else when (kind) {
        K1 -> BoardTheme.K1
        K2 -> BoardTheme.K2
        PANEL -> BoardTheme.K1
        else -> 0xFF9AA4B5.toInt()
    }

    fun shownLabel(): String = label.ifEmpty {
        when (kind) {
            K1 -> "K1"; K2 -> "K2"; PANEL -> "타블릿"; TOUCH -> "터치"
            else -> BoardKeys.short(key)
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind).put("x", x.toDouble()).put("y", y.toDouble()).put("w", w.toDouble()).put("h", h.toDouble())
        .put("label", label).put("key", key).put("color", color)

    companion object {
        const val PANEL = 0
        const val K1 = 1
        const val K2 = 2
        const val KEY = 3
        const val TOUCH = 4

        val kindNames = listOf("타블릿 판", "K1", "K2", "키 버튼", "터치 켜고 끄기")

        fun fromJson(o: JSONObject) = BoardPart(
            o.getInt("kind").coerceIn(PANEL, TOUCH),
            o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
            o.getDouble("w").toFloat(), o.getDouble("h").toFloat(),
            o.optString("label"), o.optInt("key"), o.optInt("color"),
        )
    }
}

object BoardLayout {
        const val MIN = 0.04f

    fun toJson(parts: List<BoardPart>): String = JSONArray().also { a -> parts.forEach { a.put(it.toJson()) } }.toString()

    fun fromJson(s: String): MutableList<BoardPart>? = runCatching {
        val a = JSONArray(s)
        MutableList(a.length()) { BoardPart.fromJson(a.getJSONObject(it)) }
    }.getOrNull()?.let { fix(it) }

        fun fix(parts: MutableList<BoardPart>): MutableList<BoardPart>? {
        val panels = parts.filter { it.kind == BoardPart.PANEL }
        if (panels.isEmpty()) return null
        panels.drop(1).forEach { parts.remove(it) }
        for (p in parts) {
            p.w = p.w.coerceIn(MIN, 1f); p.h = p.h.coerceIn(MIN, 1f)
            p.x = p.x.coerceIn(0f, 1f - p.w); p.y = p.y.coerceIn(0f, 1f - p.h)
        }
        return parts
    }

        fun defaults(w: Float, h: Float, d: Float): MutableList<BoardPart> {
        val m = 12 * d
        val top = 40 * d
        val col = (BoardCfg.buttonSize * d).coerceAtMost(w * 0.3f)
        fun part(kind: Int, l: Float, t: Float, r: Float, b: Float, key: Int = 0) =
            BoardPart(kind, l / w, t / h, (r - l) / w, (b - t) / h, key = key)
        val left = floatArrayOf(m, top, m + col, h - m)
        val right = floatArrayOf(w - m - col, top, w - m, h - m)
        val (a, b) = if (BoardCfg.swap) right to left else left to right
        val out = mutableListOf(
            part(BoardPart.PANEL, m + col + m, top, w - m - col - m, h - m),
            part(BoardPart.K1, a[0], a[1], a[2], a[3]),
            part(BoardPart.K2, b[0], b[1], b[2], b[3]),
        )
        val escL = w - m - 64 * d
        if (BoardCfg.escButton) out += part(BoardPart.KEY, escL, 6 * d, w - m, 34 * d, BoardKeys.ESC)
        val tR = if (BoardCfg.escButton) escL - 10 * d else w - m
        out += part(BoardPart.TOUCH, tR - 92 * d, 6 * d, tR, 34 * d)
        return out
    }

        fun current(w: Float, h: Float, d: Float): MutableList<BoardPart> =
        (if (BoardCfg.customLayout) fromJson(BoardCfg.layoutJson) else null) ?: defaults(w, h, d)
}
