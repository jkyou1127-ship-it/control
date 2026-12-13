package main

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"net/http"
	"net/http/httptest"
	"reflect"
	"testing"
	"time"
	"unsafe"
)

type recorder struct{ events []string }

func (r *recorder) Key(u int, d bool)    { r.events = append(r.events, fmt.Sprintf("key %02X %v", u, d)) }
func (r *recorder) Move(dx, dy int)      { r.events = append(r.events, fmt.Sprintf("move %d %d", dx, dy)) }
func (r *recorder) Button(i int, d bool) { r.events = append(r.events, fmt.Sprintf("btn %d %v", i, d)) }
func (r *recorder) Wheel(s int)          { r.events = append(r.events, fmt.Sprintf("wheel %d", s)) }
func (r *recorder) Pen(x, y float64, in, tip, barrel, mouse bool) {
	r.events = append(r.events, fmt.Sprintf("pen %.2f %.2f %v %v %v", x, y, in, tip, barrel))
}

func keyPacket(seq uint32, down ...int) []byte {
	rep := make([]byte, reportSize)
	for _, u := range down {
		if u >= 0xE0 {
			rep[0] |= 1 << (u - 0xE0)
		} else {
			rep[1+u/8] |= 1 << (u % 8)
		}
	}
	return append([]byte{'C', 'P', 1, byte(seq >> 24), byte(seq >> 16), byte(seq >> 8), byte(seq)}, rep...)
}

func mousePkt(seq uint32, dx, dy int16, buttons byte, wheel int8) []byte {
	return []byte{'C', 'M', 1, byte(seq >> 24), byte(seq >> 16), byte(seq >> 8), byte(seq),
		byte(uint16(dx) >> 8), byte(dx), byte(uint16(dy) >> 8), byte(dy), buttons, byte(wheel)}
}

func feed(k *Keys, p []byte) {
	if seq, rep, ok := parseKeys(p); ok {
		k.Feed(seq, rep, "tablet")
	}
}

func TestModifierPressedFirstReleasedLast(t *testing.T) {
	r := &recorder{}
	k := &Keys{inj: r, down: map[int]bool{}}
	feed(k, keyPacket(1, 0x06, 0xE0))
	feed(k, keyPacket(2))
	want := []string{"key E0 true", "key 06 true", "key 06 false", "key E0 false"}
	if !reflect.DeepEqual(r.events, want) {
		t.Fatalf("got %v", r.events)
	}
}

func TestRepeatsStalePacketsAndRestart(t *testing.T) {
	r := &recorder{}
	k := &Keys{inj: r, down: map[int]bool{}}
	feed(k, keyPacket(5000, 0x07))
	feed(k, keyPacket(5001, 0x07)) // 같은 상태 재전송
	feed(k, keyPacket(4999))       // 늦게 도착한 패킷
	if !reflect.DeepEqual(r.events, []string{"key 07 true"}) {
		t.Fatalf("got %v", r.events)
	}
	feed(k, keyPacket(1, 0x09)) // 앱이 다시 시작되어 순번이 처음부터
	if !k.down[0x09] || k.down[0x07] {
		t.Fatalf("down = %v", k.down)
	}
	feed(k, []byte("hello")) // 엉뚱한 패킷
	feed(k, keyPacket(2)[:20])
	if !k.down[0x09] {
		t.Fatal("garbage changed state")
	}
}

func TestHangulKeyAndLowLetters(t *testing.T) {
	_, rep, ok := parseKeys(keyPacket(1, 0x90, 0x04, 0x07))
	if !ok || !reflect.DeepEqual(usages(rep), map[int]bool{0x90: true, 0x04: true, 0x07: true}) {
		t.Fatalf("usages = %v", usages(rep))
	}
}

func TestMouse(t *testing.T) {
	r := &recorder{}
	m := &Mouse{inj: r}
	for _, p := range [][]byte{
		mousePkt(1, 4, -300, 0b001, 0),
		mousePkt(2, 0, 0, 0b001, 0), // 상태 유지용 재전송
		mousePkt(4, 0, 0, 0b010, -2),
		mousePkt(3, 0, 0, 0b001, 0), // 늦게 도착한 패킷
	} {
		mp, ok := parseMouse(p)
		if !ok {
			t.Fatal("not parsed")
		}
		m.Feed(mp)
	}
	m.ReleaseAll()
	want := []string{"move 4 -300", "btn 0 true", "wheel -2", "btn 0 false", "btn 1 true", "btn 1 false"}
	if !reflect.DeepEqual(r.events, want) {
		t.Fatalf("got %v", r.events)
	}
	if _, ok := parseMouse(keyPacket(1)); ok {
		t.Fatal("key packet parsed as mouse")
	}
}

func TestEveryAppKeyCanBeInjected(t *testing.T) {
	// 앱의 Keys.kt 에 있는 usage 범위
	var app []int
	for u := 0x04; u < 0x47; u++ {
		if u != 0x32 {
			app = append(app, u)
		}
	}
	for u := 0x49; u < 0x64; u++ {
		app = append(app, u)
	}
	for u := 0xE0; u < 0xE7; u++ {
		app = append(app, u)
	}
	app = append(app, 0x90, 0x91)
	for _, u := range app {
		_, s := scancodes[u]
		_, v := vkeys[u]
		if !s && !v {
			t.Errorf("no mapping for %02X", u)
		}
	}
}

func TestInputStructLayoutMatchesWin64(t *testing.T) {
	// inject_windows.go 의 구조체와 같은 배치. INPUT 은 64비트에서 40바이트여야 한다.
	type kb struct {
		typ   uint32
		_     uint32
		vk    uint16
		scan  uint16
		flags uint32
		time  uint32
		_     uint32
		extra uintptr
		_     [8]byte
	}
	type ms struct {
		typ       uint32
		_         uint32
		dx, dy    int32
		mouseData uint32
		flags     uint32
		time      uint32
		_         uint32
		extra     uintptr
	}
	if unsafe.Sizeof(kb{}) != 40 || unsafe.Sizeof(ms{}) != 40 {
		t.Fatalf("sizes %d %d", unsafe.Sizeof(kb{}), unsafe.Sizeof(ms{}))
	}
	if unsafe.Offsetof(kb{}.extra) != 24 || unsafe.Offsetof(ms{}.extra) != 32 || unsafe.Offsetof(ms{}.flags) != 20 {
		t.Fatal("offsets differ from Win64 INPUT")
	}
}

func TestFetchUpdate(t *testing.T) {
	exe := []byte("MZ new receiver")
	sum := sha256.Sum256(exe)
	meta := fmt.Sprintf(`{"version": 7, "sha256": "%s"}`, hex.EncodeToString(sum[:]))
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/receiver.json":
			w.Write([]byte(meta))
		case "/ControlPadReceiver.exe":
			w.Write(exe)
		default:
			w.WriteHeader(404)
		}
	}))
	defer srv.Close()

	got, info, err := fetchUpdate(srv.URL+"/", 6)
	if err != nil || string(got) != string(exe) || info.Version != 7 {
		t.Fatalf("update not fetched: %v %q", err, got)
	}
	if got, _, err := fetchUpdate(srv.URL+"/", 7); err != nil || got != nil {
		t.Fatalf("same version should not download: %v %q", err, got)
	}
	meta = `{"version": 8, "sha256": "00"}` // 해시가 맞지 않으면 받지 않는다
	if got, _, err := fetchUpdate(srv.URL+"/", 6); err == nil || got != nil {
		t.Fatal("corrupt download accepted")
	}
	if _, _, err := fetchUpdate(srv.URL+"/missing/", 6); err == nil {
		t.Fatal("missing file should be an error")
	}
}

func TestDiscoveryReply(t *testing.T) {
	if got := discoveryReply([]byte{'C', 'D', 1}, "거실-PC"); string(got) != "CR\x01거실-PC" {
		t.Fatalf("got %q", got)
	}
	if discoveryReply(keyPacket(1), "pc") != nil || discoveryReply([]byte{'C', 'D', 2}, "pc") != nil {
		t.Fatal("non-discovery packet answered")
	}
}

func TestUIStateAndKeyNames(t *testing.T) {
	if keyName(0x04) != "A" || keyName(0x1E) != "1" || keyName(0x27) != "0" || keyName(0x3A) != "F1" || keyName(0x90) != "한/영" {
		t.Fatal("key names")
	}
	s := newState()
	r := &recorder{}
	u := uiInjector{inner: r, state: s}
	for i := 0; i < 15; i++ {
		u.Key(0x04, true)
		u.Key(0x04, false)
	}
	u.Key(0xE1, true)
	u.Button(1, true)
	v := s.view(time.Now())
	if v.Presses != 17 || len(v.Recent) != 12 || v.Recent[11] != "우클릭" || len(r.events) != 32 {
		t.Fatalf("view %+v events %d", v, len(r.events))
	}
	if v.KPS != 17 || v.Peak != 17 || len(v.Down) != 1 || v.Down[0] != "Shift" || v.LastInput != "마지막 입력 방금" {
		t.Fatalf("view %+v", v)
	}
	// 1초가 지나면 초당 입력 수는 0, 최고 기록은 남는다
	if v := s.view(time.Now().Add(2 * time.Second)); v.KPS != 0 || v.Peak != 17 || v.LastInput != "마지막 입력 2초 전" {
		t.Fatalf("later %+v", v)
	}
}

func TestPauseDropsInputAndReleasesHeldKeys(t *testing.T) {
	r := &recorder{}
	st := newState()
	inj := uiInjector{inner: r, state: st}
	a := &app{state: st, keys: &Keys{inj: inj, down: map[int]bool{}}, mouse: &Mouse{inj: inj}}
	feed(a.keys, keyPacket(1, 0x04))
	a.SetPaused(true)
	if !a.Paused() || r.events[len(r.events)-1] != "key 04 false" {
		t.Fatalf("pause should release: %v", r.events)
	}
	a.SetPaused(false)
	a.ReleaseAll()
}

func TestAckCarriesPauseFlagAndGraph(t *testing.T) {
	p := keyPacket(0x01020304)
	if a := ackPacket(p, false); string(a[:2]) != "CA" || a[2] != 1 || a[5] != 4 || a[6]&1 != 0 || a[6]&2 == 0 || a[6]&4 == 0 {
		t.Fatalf("ack %v", a)
	}
	if a := ackPacket(p, true); a[6]&1 == 0 {
		t.Fatal("paused flag")
	}
	s := newState()
	now := time.Unix(1_000_000, 0)
	s.pressed("A", now.Add(-2*time.Second))
	s.pressed("B", now)
	s.pressed("C", now)
	s.heard(now)
	v := s.view(now)
	if len(v.History) != 60 || v.History[59] != 2 || v.History[57] != 1 || !v.Live {
		t.Fatalf("history %v live %v", v.History, v.Live)
	}
	if v := s.view(now.Add(5 * time.Second)); v.Live || v.History[59] != 0 || v.History[54] != 2 {
		t.Fatalf("later %v live %v", v.History, v.Live)
	}
	if v := s.view(now.Add(2 * time.Minute)); v.History[59] != 0 || v.History[0] != 0 {
		t.Fatal("old seconds must not come back")
	}
}

func TestWindowThemes(t *testing.T) {
	if len(windowThemes) != 12 {
		t.Fatalf("themes %d", len(windowThemes))
	}
	seen := map[string]bool{}
	for _, th := range windowThemes {
		if seen[th.Name] || th.Name == "" || th.Text == th.Bg || th.Accent == th.OnAccent {
			t.Fatalf("theme %+v", th)
		}
		seen[th.Name] = true
	}
	if themeAt(99).Name != windowThemes[0].Name || themeAt(-1).Name != windowThemes[0].Name {
		t.Fatal("out of range falls back to default")
	}
	if mix(0x000000, 0xFFFFFF, 0.5) != 0x808080 || mix(0x123456, 0xABCDEF, 0) != 0x123456 {
		t.Fatal("mix")
	}
}

func TestMouseScaleKeepsFractions(t *testing.T) {
	r := &recorder{}
	m := &Mouse{inj: r, Scale: 0.5}
	for i := 0; i < 4; i++ {
		m.Feed(mousePacket{seq: uint32(i + 1), dx: 1, dy: -3})
	}
	// 1 × 0.5 × 4 = 2, -3 × 0.5 × 4 = -6 (반 칸씩 버려지지 않고 모인다)
	sx, sy := 0, 0
	for _, e := range r.events {
		var dx, dy int
		if _, err := fmt.Sscanf(e, "move %d %d", &dx, &dy); err == nil {
			sx, sy = sx+dx, sy+dy
		}
	}
	if sx != 2 || sy != -6 {
		t.Fatalf("moved %d %d (%v)", sx, sy, r.events)
	}
	if mouseScale(3) != 1 || mouseScale(99) != 1 || mouseScale(7) != 3 {
		t.Fatal("scales")
	}
}

func TestResetStatsKeepsTotal(t *testing.T) {
	s := newState()
	s.TotalBase = 100
	now := time.Now()
	s.pressed("A", now)
	s.pressed("B", now)
	if v := s.view(now); v.Total != 102 || v.Presses != 2 {
		t.Fatalf("%+v", v)
	}
	s.resetStats()
	if v := s.view(now); v.Total != 102 || v.Presses != 0 || v.Peak != 0 || len(v.Recent) != 0 || v.History[59] != 0 {
		t.Fatalf("after reset %+v", v)
	}
}

func TestLockOnlyAcceptsOneTablet(t *testing.T) {
	a := &app{state: newState()}
	if !a.accepts("10.0.0.2") {
		t.Fatal("unlocked accepts all")
	}
	a.SetLock("10.0.0.2")
	if !a.accepts("10.0.0.2") || a.accepts("10.0.0.3") {
		t.Fatal("locked")
	}
	a.SetLock("")
	if !a.accepts("10.0.0.3") {
		t.Fatal("unlock")
	}
	if opacityAt(0) != 100 || opacityAt(9) != 100 || opacityAt(4) != 60 {
		t.Fatal("opacity")
	}
}

func TestSettingsRoundTrip(t *testing.T) {
	path := t.TempDir() + "/sub/receiver.json"
	if d := loadSettings(path); d.OnTop || d.Mouse != 3 {
		t.Fatal("default")
	}
	if err := saveSettings(path, settings{OnTop: true}); err != nil || !loadSettings(path).OnTop {
		t.Fatal("round trip", err)
	}
}

func penPkt(seq uint32, x, y uint16, flags byte) []byte {
	return []byte{'C', 'T', 1, byte(seq >> 24), byte(seq >> 16), byte(seq >> 8), byte(seq),
		byte(x >> 8), byte(x), byte(y >> 8), byte(y), flags}
}

func TestPenPacket(t *testing.T) {
	pk, ok := parsePen(penPkt(7, 65535, 0, 3))
	if !ok || pk.seq != 7 || pk.x != 1 || pk.y != 0 || !pk.inRange || !pk.tip || pk.barrel {
		t.Fatalf("%+v %v", pk, ok)
	}
	if pk, _ := parsePen(penPkt(1, 0, 0, 8)); !pk.mouse || pk.inRange {
		t.Fatalf("mouse flag: %+v", pk)
	}
	if _, ok := parsePen(mousePkt(1, 0, 0, 0, 0)); ok {
		t.Fatal("mouse packet parsed as pen")
	}
	if _, ok := parseMouse(penPkt(1, 0, 0, 0)); ok {
		t.Fatal("pen packet parsed as mouse")
	}
}

func TestPenFeedAndRelease(t *testing.T) {
	r := &recorder{}
	p := &Pen{inj: r}
	feedPen := func(b []byte) { pk, _ := parsePen(b); p.Feed(pk) }
	feedPen(penPkt(2, 32768, 32768, 1))
	feedPen(penPkt(1, 0, 0, 1)) // 늦게 온 옛 패킷은 무시
	p.ReleaseAll()
	p.ReleaseAll()              // 두 번째는 아무것도 하지 않음
	feedPen(penPkt(1, 0, 0, 1)) // 놓은 뒤에는 1부터 다시 받음(앱 재시작)
	want := []string{"pen 0.50 0.50 true false false", "pen 0.50 0.50 false false false", "pen 0.00 0.00 true false false"}
	if !reflect.DeepEqual(r.events, want) {
		t.Fatalf("%v", r.events)
	}
	var nilPen *Pen
	nilPen.Feed(penPacket{seq: 1})
	nilPen.ReleaseAll()
}

func TestQrPayload(t *testing.T) {
	p := qrPayload([]string{"192.168.0.5", "fe80::1", "10.0.0.2"}, 34555, "MY;PC")
	if p != "CPAD1;34555;192.168.0.5,10.0.0.2;MY PC" {
		t.Fatal(p)
	}
	m := qrMatrix(p)
	if len(m) < 21 || len(m) != len(m[0]) {
		t.Fatal(len(m))
	}
}
