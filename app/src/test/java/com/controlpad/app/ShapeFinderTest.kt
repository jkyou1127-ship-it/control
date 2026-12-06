package com.controlpad.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeFinderTest {
    /** 흰 바탕(240)에 검은 칠한 네모 두 개와, 선으로만 그린 동그라미 하나. */
    private fun sample(w: Int = 120, h: Int = 80): IntArray {
        val lum = IntArray(w * h) { 240 }
        fun rect(l: Int, t: Int, r: Int, b: Int) { for (y in t..b) for (x in l..r) lum[y * w + x] = 20 }
        rect(10, 10, 30, 30)
        rect(50, 12, 75, 28)
        // 동그라미 테두리(두께 2)
        for (y in 0 until h) for (x in 0 until w) {
            val d = Math.hypot((x - 95).toDouble(), (y - 55).toDouble())
            if (d in 13.0..15.0) lum[y * w + x] = 30
        }
        return lum
    }

    @Test
    fun findsFilledShapesAndFillsOutlinedOnes() {
        val r = ShapeFinder.find(sample(), 120, 80)
        assertEquals(3, r.shapes.size)
        // 위 줄 왼쪽부터 번호: 1 = 왼쪽 네모, 2 = 오른쪽 네모, 3 = 아래 동그라미
        assertEquals(1, r.labels[20 * 120 + 20])
        assertEquals(2, r.labels[20 * 120 + 60])
        // 선으로 그린 동그라미의 안쪽도 버튼(채워짐)
        assertEquals(3, r.labels[55 * 120 + 95])
        assertEquals(0, r.labels[70 * 120 + 5])          // 바탕
    }

    @Test
    fun darkBackgroundWithLightShapesAlsoWorks() {
        val lum = sample().map { 255 - it }.toIntArray()
        assertEquals(3, ShapeFinder.find(lum, 120, 80).shapes.size)
    }

    @Test
    fun tinySpecksAreIgnoredAndKeysAreAssigned() {
        val lum = sample()
        lum[75 * 120 + 3] = 0                             // 점 하나
        assertEquals(3, ShapeFinder.find(lum, 120, 80, minAreaFrac = 0.004f).shapes.size)
        assertEquals(0x04, ShapeFinder.keyFor(0))         // A
        assertEquals(0x16, ShapeFinder.keyFor(1))         // S
        assertEquals(ShapeFinder.keyFor(0), ShapeFinder.keyFor(ShapeFinder.defaultKeys.size))
    }

    @Test
    fun watermarkLastsThreeBuildsAndSurvivesSaving() {
        val l = PadLayout(name = "p", watermarkUntil = 100 + Watermark.BUILDS)
        assertTrue(Watermark.shown(l, 100))
        assertTrue(Watermark.shown(l, 102))
        assertFalse(Watermark.shown(l, 103))              // 만든 빌드 + 3 부터는 사라진다
        assertFalse(Watermark.shown(PadLayout(name = "plain"), 1))
        assertEquals(103, PadLayout.fromJson(JSONObject(l.toJson().toString())).watermarkUntil)
        assertEquals(103, Mirror.flip(l).watermarkUntil)
        assertEquals("make by IMCP", Watermark.TEXT)
    }

    @Test
    fun communityIndexAndUploadBody() {
        val idx = """{"version":1,"layouts":[
            {"id":"20261117T083000-abcdef","name":"리듬 4키","author":"가나","created":"2026-11-17T08:30:00.000Z","buttons":4,"bytes":2048},
            {"id":"../evil","name":"x"},
            {"id":"b","name":"","author":""}]}"""
        val list = Community.parseIndex(idx)
        assertEquals(listOf("20261117T083000-abcdef", "b"), list.map { it.id })     // 주소를 벗어나는 id 는 버린다
        assertEquals("익명", list[1].author)
        assertEquals("2026.11.17", Community.date(list[0].created))
        val body = JSONObject(Community.uploadBody("이름", "나", "{\"format\":\"controlpad-layout\"}"))
        assertEquals("이름", body.getString("name"))
        assertEquals("controlpad-layout", JSONObject(body.getString("layout")).getString("format"))
        val file = """{"id":"x","name":"n","layout":{"format":"controlpad-layout","buttons":[]}}"""
        assertEquals("controlpad-layout", JSONObject(Community.layoutText(file)).getString("format"))
        assertEquals(null, Community.problem(200, "{}"))
        assertTrue(Community.problem(400, "{\"error\":\"too_big\"}")!!.contains("너무 큽니다"))
        assertTrue(Community.problem(403, "{\"error\":\"bad_key\"}")!!.contains("이 기기에서 올린"))
        val del = JSONObject(Community.deleteBody("id1", "k"))
        assertEquals("id1", del.getString("id")); assertEquals("k", del.getString("key"))
    }

    @Test
    fun builtInLayoutsCannotBeUploadedAndTiersMatchTheRelay() {
        // 예시 레이아웃 그대로(이름만 바꿔도)는 기본 레이아웃, 고치면 내 것
        val t = Templates.create(1, "리듬게임 4키").apply { name = "내 4키" }
        assertTrue(Community.isBuiltIn(t))
        assertTrue(Community.isBuiltIn(PadLayout(name = "빈 것")))
        val edited = Templates.create(1, "x").apply { buttons[0].keys = mutableListOf(0x04) }
        assertFalse(Community.isBuiltIn(edited))
        assertEquals(Community.fingerprint(Templates.create(13, "a")), Community.fingerprint(Templates.create(13, "b")))
        // 등급(중계 서버 tierOf 와 같은 기준)
        assertEquals("🌱 새싹", Community.tierOf(0))
        assertEquals("🌿 일반", Community.tierOf(3))
        assertEquals("🌳 활동가", Community.tierOf(10))
        assertEquals("🏆 장인", Community.tierOf(30))
        assertEquals("매니저", Community.tierOf(0, true))
        assertEquals("https://api.github.com/repos/jkyou1127-ship-it/control/contents/community/index.json?ref=claude%2Fvibrant-ramanujan-pdzsly",
            Community.apiUrl("index.json"))
        // 실제 목록 파일을 읽으면 올라온 레이아웃이 나온다
        val real = java.io.File("../community/index.json").readText()
        assertEquals(JSONObject(real).getJSONArray("layouts").length(), Community.parseIndex(real).size)
        assertEquals("매니저", Community.shownTier("cupompu", ""))              // 등급 없이 올라간 관리자 글도 매니저
        assertTrue(Community.isManager("매니저") && Community.isManager("👑 관리자") && !Community.isManager("🌱 새싹"))
        assertEquals("🌿 일반", Community.shownTier("철수", "🌿 일반"))
        assertEquals(2, Community.toNextTier(1))
        assertEquals(0, Community.toNextTier(40))
        assertTrue(Community.isAdminName(" CupomPu "))
        val body = JSONObject(Community.uploadBody("n", "cupompu", "{}", 5, "pw"))
        assertEquals(5, body.getInt("uploads")); assertEquals("pw", body.getString("adminPassword"))
        assertFalse(JSONObject(Community.uploadBody("n", "a", "{}")).has("adminPassword"))
        assertEquals("🏆 장인", Community.parseIndex("""{"layouts":[{"id":"a","tier":"🏆 장인"}]}""")[0].tier)
        val posts = Community.parsePosts("""{"layouts":[],"posts":[{"id":"p1","title":"안녕","text":"본문\n둘째 줄","author":"","tier":"🌱 새싹","created":"2026-11-17T00:00:00Z"},{"id":"a/b","title":"x"}]}""")
        assertEquals(1, posts.size)
        assertEquals("익명", posts[0].author)
        assertEquals("본문\n둘째 줄", posts[0].text)
        val pb = JSONObject(Community.postBody("제목", "내용", "나", 2))
        assertEquals("제목", pb.getString("title")); assertEquals(2, pb.getInt("uploads"))
        assertEquals("post", JSONObject(Community.deleteBody("p1", "k", kind = "post")).getString("kind"))
    }

    @Test
    fun realCommunityLayoutImportsWithItsPicture() {
        val dir = java.io.File("../community/layouts")
        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        for (f in files) {
            val saved = HashMap<String, ByteArray>()
            val l = LayoutFile.import(Community.layoutText(f.readText())) { name, bytes -> saved[name] = bytes }
            assertTrue(l.buttons.isNotEmpty())
            // 버튼이 쓰는 그림은 모두 파일 안에 함께 들어 있어 받아진다
            for (b in l.buttons) if (b.image.isNotEmpty()) assertTrue("${f.name}: ${b.image}", b.image in saved)
        }
    }

    @Test
    fun boardPieces() {
        val l = Board.layout("오스", 16f / 10f)
        val pad = l.buttons.first()
        assertTrue(pad.isPad && pad.mode == PadButton.PAD_TABLET)
        assertEquals(16f / 9f, pad.w * 1.6f / pad.h, 1e-3f)                    // 화면에서 16:9
        assertEquals(listOf(0x1D, 0x1B), l.buttons.drop(1).map { it.keys.single() })   // Z X
        assertEquals(PadButton.PAD_TABLET, PadButton.fromJson(JSONObject(pad.toJson().toString())).mode)
        assertTrue(Templates.names[Templates.TAIKO].startsWith("타타콘"))
        assertTrue(Extra.isSdvx(Templates.create(4, "sdvx")))
        assertFalse(Extra.isSdvx(Templates.create(1, "4k")))
        assertEquals(Extra.H1, Extra.h("3/10"))
        assertEquals(Extra.H2, Extra.h("오스"))
        assertNotEquals(Extra.H1, Extra.h("3/9"))
    }

    private fun memStore() = object : Extra.Store {
        val m = HashMap<String, Int>()
        override fun get(k: String) = m[k] ?: 0
        override fun set(k: String, v: Int) { m[k] = v }
    }

    private fun play(l: PadLayout, aTimes: Int, bTimes: Int) {
        Extra.opened(l)
        val a = l.buttons.first { it.label == "BT-A" }; val b = l.buttons.first { it.label == "BT-B" }
        repeat(aTimes) { Extra.pressed(a) }; repeat(bTimes) { Extra.pressed(b) }
        Extra.closed(l)
    }

    @Test
    fun boardCommand() {
        Extra.store = memStore(); Extra.reset()
        val sdvx = Templates.create(4, "s")
        play(sdvx, 0, 0); play(sdvx, 3, 10)
        assertFalse(Extra.created(1, "오스"))                  // 다른 프리셋
        assertFalse(Extra.created(Templates.TAIKO, "오스2"))
        assertTrue(Extra.created(Templates.TAIKO, " 오스 "))
        assertTrue(Extra.unlocked)

        // 첫 실행에서 누르면 안 된다 · 수가 다르면 안 된다
        Extra.store = memStore(); Extra.reset()
        play(sdvx, 3, 10)
        assertFalse(Extra.created(Templates.TAIKO, "오스"))
        Extra.store = memStore(); Extra.reset()
        play(sdvx, 0, 0); play(sdvx, 3, 11)
        assertFalse(Extra.created(Templates.TAIKO, "오스"))

        // 나가는 방법과 상관없이(종료 처리 없이도) 누른 순간 맞으면 된다
        Extra.store = memStore(); Extra.reset()
        play(sdvx, 0, 0)
        Extra.opened(sdvx)
        repeat(10) { Extra.pressed(sdvx.buttons.first { it.label == "BT-B" }) }
        repeat(3) { Extra.pressed(sdvx.buttons.first { it.label == "BT-A" }) }
        assertTrue(Extra.created(Templates.TAIKO, "오스"))
    }

    @Test
    fun boardPacket() {
        val d = penPacket(ByteArray(12).also { it[0] = 'C'.code.toByte(); it[1] = 'T'.code.toByte(); it[2] = 1 }, 1f, 0.5f, true, true)
        assertEquals(listOf(0xFF, 0xFF, 0x80, 0x00, 3), (7..11).map { d[it].toInt() and 0xFF })
        assertEquals(1, penPacket(ByteArray(12), 0f, 0f, true, false)[11].toInt())
        assertEquals(0, penPacket(ByteArray(12), 0f, 0f, false, false)[11].toInt())
    }

    @Test
    fun boardBtReport() {
        assertEquals(listOf(0x11, 0xFF, 0x7F, 0x00, 0x00, 0xFF), btPenReport(1f, 0f, true, true).map { it.toInt() and 0xFF })
        assertEquals(0x10, btPenReport(0f, 0f, true, false)[0].toInt())
        assertEquals(0, btPenReport(0f, 0f, false, false)[0].toInt())
        val d = BtHid.DESCRIPTOR.map { it.toInt() and 0xFF }
        assertEquals(d.count { it == 0xA1 }, d.count { it == 0xC0 })      // 컬렉션 짝
        assertTrue(d.windowed(2).any { it == listOf(0x85, BtHid.PEN_ID) })
    }
}
