package com.controlpad.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoardLayoutTest {
    @Test fun roundTrip() {
        val parts = mutableListOf(
            BoardPart(BoardPart.PANEL, 0.2f, 0.1f, 0.6f, 0.8f),
            BoardPart(BoardPart.KEY, 0.01f, 0.01f, 0.1f, 0.1f, label = "재시작", key = 0x35, color = 0xFF81C784.toInt()),
        )
        val back = BoardLayout.fromJson(BoardLayout.toJson(parts))!!
        assertEquals(2, back.size)
        assertEquals(BoardPart.KEY, back[1].kind)
        assertEquals("재시작", back[1].label)
        assertEquals(0x35, back[1].key)
        assertEquals(0xFF81C784.toInt(), back[1].color)
        assertEquals(0.6f, back[0].w, 1e-6f)
    }

    @Test fun needsOnePanel() {
        assertNull(BoardLayout.fromJson(BoardLayout.toJson(listOf(BoardPart(BoardPart.K1, 0f, 0f, 0.2f, 0.2f)))))
        val two = BoardLayout.fromJson(BoardLayout.toJson(listOf(BoardPart(BoardPart.PANEL, 0f, 0f, 0.5f, 0.5f), BoardPart(BoardPart.PANEL, 0.5f, 0f, 0.5f, 0.5f))))!!
        assertEquals(1, two.size)
    }

    @Test fun keptOnScreen() {
        val p = BoardLayout.fromJson(BoardLayout.toJson(listOf(BoardPart(BoardPart.PANEL, 0.9f, -0.2f, 0.5f, 0.001f))))!![0]
        assertEquals(0.5f, p.x, 1e-6f)
        assertEquals(0f, p.y, 1e-6f)
        assertEquals(BoardLayout.MIN, p.h, 1e-6f)
    }

    @Test fun garbage() { assertNull(BoardLayout.fromJson("not json")) }
}
