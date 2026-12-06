package main

// 펜(타블릿) 입력: osu! 타블릿 앱이 보내는 절대 위치 패킷.
//   'C' 'T' 버전(1) 순번(4바이트) x(2바이트) y(2바이트) 상태(1바이트), big-endian.
//   x, y 는 0~65535 로 나타낸 주 모니터 안의 위치. 상태 비트 0 = 펜이 판 위에 있음(호버),
//   1 = 펜 끝이 닿음(클릭), 2 = 펜 옆 버튼(배럴), 3 = 펜 대신 절대 좌표 마우스로 넣어 달라(버전 13부터).
// 이 수신 프로그램(버전 10부터)은 키 패킷 답의 상태 바이트 비트 1 로 펜 패킷을 받을 수 있음을 알린다.
// Windows 에서는 진짜 펜(Windows Ink)으로 넣는다(-mouse 를 주거나 펜을 못 쓰는 PC 에서는 절대 좌표 마우스).

type penPacket struct {
	seq                  uint32
	x, y                 float64 // 0~1
	inRange, tip, barrel bool
	mouse                bool // 펜 대신 절대 좌표 마우스로
}

// parsePen 은 펜 패킷이면 그 내용을 돌려준다.
func parsePen(p []byte) (penPacket, bool) {
	if len(p) != 12 || p[0] != 'C' || p[1] != 'T' || p[2] != 1 {
		return penPacket{}, false
	}
	f := p[11]
	return penPacket{
		seq:     seqOf(p),
		x:       float64(uint16(p[7])<<8|uint16(p[8])) / 65535,
		y:       float64(uint16(p[9])<<8|uint16(p[10])) / 65535,
		inRange: f&1 != 0,
		tip:     f&2 != 0,
		barrel:  f&4 != 0,
		mouse:   f&8 != 0,
	}, true
}

// useInk 는 펜 패킷을 Windows Ink 펜으로 넣을지 정한다(기본). -mouse 로 끄면 절대 좌표 마우스로 넣는다.
var useInk = true

// penner 는 펜 입력을 넣을 수 있는 Injector 다.
type penner interface {
	Pen(x, y float64, inRange, tip, barrel, mouse bool)
}

// Pen 은 펜 상태를 따라간다. nil 이어도 안전하다(펜을 쓰지 않는 시험용 app).
type Pen struct {
	inj    Injector
	seq    uint32
	x, y   float64
	active bool // 판 위에 있거나 닿아 있음
	mouse  bool // 마지막 패킷이 마우스 방식이었는지
}

func (p *Pen) Feed(pk penPacket) {
	if p == nil || !newer(pk.seq, p.seq) { // 늦게 도착한 옛 패킷은 무시
		return
	}
	p.seq = pk.seq
	p.x, p.y = pk.x, pk.y
	p.active = pk.inRange || pk.tip
	p.mouse = pk.mouse
	if pn, ok := p.inj.(penner); ok {
		pn.Pen(pk.x, pk.y, pk.inRange, pk.tip, pk.barrel, pk.mouse)
	}
}

// ReleaseAll 은 펜을 판에서 뗀 것으로 만든다(연결이 끊기거나 일시정지할 때).
// 순번도 처음으로 돌려, 앱을 다시 켜서 1부터 오는 패킷도 받는다.
func (p *Pen) ReleaseAll() {
	if p == nil {
		return
	}
	p.seq = 0
	if !p.active {
		return
	}
	p.active = false
	if pn, ok := p.inj.(penner); ok {
		pn.Pen(p.x, p.y, false, false, false, p.mouse)
	}
}

func (p *Pen) Active() bool { return p != nil && p.active }
