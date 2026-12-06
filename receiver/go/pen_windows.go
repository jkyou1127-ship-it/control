package main

import (
	"sync"
	"unsafe"
)

var (
	pCreatePointerDevice = user32.NewProc("CreateSyntheticPointerDevice")
	pInjectPointer       = user32.NewProc("InjectSyntheticPointerInput")
	pGetSystemMetrics    = user32.NewProc("GetSystemMetrics")
)

const (
	ptPen                  = 3
	pointerFeedbackDefault = 1

	pointerFlagInRange     = 0x00000002
	pointerFlagInContact   = 0x00000004
	pointerFlagFirstButton = 0x00000010
	pointerFlagPrimary     = 0x00002000
	pointerFlagDown        = 0x00010000
	pointerFlagUpdate      = 0x00020000
	pointerFlagUp          = 0x00040000

	penFlagBarrel   = 0x1
	penMaskPressure = 0x1

	changeFirstDown = 1
	changeFirstUp   = 2
)

// Windows 구조체와 같은 배치(64비트). 크기는 pen_layout_test.go 에서 확인한다.
type winPoint struct{ x, y int32 }

type pointerInfo struct {
	pointerType           uint32
	pointerID             uint32
	frameID               uint32
	pointerFlags          uint32
	sourceDevice          uintptr
	hwndTarget            uintptr
	ptPixelLocation       winPoint
	ptHimetricLocation    winPoint
	ptPixelLocationRaw    winPoint
	ptHimetricLocationRaw winPoint
	dwTime                uint32
	historyCount          uint32
	inputData             int32
	dwKeyStates           uint32
	performanceCount      uint64
	buttonChangeType      int32
	_                     uint32
}

type pointerPenInfo struct {
	info     pointerInfo
	penFlags uint32
	penMask  uint32
	pressure uint32
	rotation uint32
	tiltX    int32
	tiltY    int32
}

// POINTER_TYPE_INFO: 종류 + (터치 정보 | 펜 정보) 공용체. 공용체 크기는 더 큰 터치 정보(144바이트)에 맞춘다.
type pointerTypeInfo struct {
	typ uint32
	_   uint32
	pen pointerPenInfo
	_   [24]byte
}

// useInk 가 켜져 있으면(-ink) 합성 펜 장치(Windows Ink)로 넣는다. 만들 수 없으면(Windows 10 1809 이전 등) 절대 좌표 마우스로 넣는다.
// 기본은 절대 좌표 마우스다: osu!lazer 는 Windows Ink 펜이 판 위에 있으면 키(Z/X)를 받지 않는 일이 있어서,
// OpenTabletDriver 의 절대 좌표 모드처럼 마우스 위치를 바로 정해 주는 쪽이 더 잘 맞는다.
var winPen struct {
	sync.Mutex
	dev    uintptr
	failed bool
	inside bool // 지난번에 판 위에 있었는지
	tip    bool // 지난번에 펜 끝이 닿아 있었는지
	mouseL bool // 마우스로 대신 넣을 때 왼쪽 버튼 상태
}

func (winInjector) Pen(x, y float64, inRange, tip, barrel bool) {
	winPen.Lock()
	defer winPen.Unlock()
	if useInk && !winPen.failed && injectPen(x, y, inRange, tip, barrel) {
		return
	}
	if useInk {
		winPen.failed = true
	}
	// 대신: 절대 좌표 마우스(0~65535 = 주 모니터 전체). 펜 끝은 왼쪽 버튼.
	if inRange || tip {
		sendMouse(int(x*65535+0.5), int(y*65535+0.5), 0, 0x0001|0x8000) // MOVE | ABSOLUTE
	}
	if tip != winPen.mouseL {
		winInjector{}.Button(0, tip)
		winPen.mouseL = tip
	}
}

func injectPen(x, y float64, inRange, tip, barrel bool) bool {
	if winPen.dev == 0 {
		if pCreatePointerDevice.Find() != nil {
			return false
		}
		d, _, _ := pCreatePointerDevice.Call(ptPen, 1, pointerFeedbackDefault)
		if d == 0 {
			return false
		}
		winPen.dev = d
	}
	var flags uint32
	var change int32
	switch {
	case tip && !winPen.tip:
		flags, change = pointerFlagInRange|pointerFlagInContact|pointerFlagFirstButton|pointerFlagDown, changeFirstDown
	case tip:
		flags = pointerFlagInRange | pointerFlagInContact | pointerFlagFirstButton | pointerFlagUpdate
	case winPen.tip:
		flags, change = pointerFlagInRange|pointerFlagUp, changeFirstUp
	case inRange:
		flags = pointerFlagInRange | pointerFlagUpdate
	case winPen.inside:
		flags = pointerFlagUpdate // 판에서 멀어짐
	default:
		return true // 이미 떠나 있음: 보낼 것 없음
	}
	w, _, _ := pGetSystemMetrics.Call(0) // SM_CXSCREEN (이 프로그램은 DPI 인식이라 실제 픽셀)
	h, _, _ := pGetSystemMetrics.Call(1) // SM_CYSCREEN
	px := int32(x*float64(int32(w)-1) + 0.5)
	py := int32(y*float64(int32(h)-1) + 0.5)

	var in pointerTypeInfo
	in.typ = ptPen
	pi := &in.pen.info
	pi.pointerType = ptPen
	pi.pointerFlags = flags | pointerFlagPrimary
	pi.ptPixelLocation = winPoint{px, py}
	pi.buttonChangeType = change
	in.pen.penMask = penMaskPressure
	if tip {
		in.pen.pressure = 1024
	}
	if barrel {
		in.pen.penFlags = penFlagBarrel
	}
	r, _, _ := pInjectPointer.Call(winPen.dev, uintptr(unsafe.Pointer(&in)), 1)
	if r == 0 {
		return false
	}
	winPen.tip = tip
	winPen.inside = inRange || tip
	// 펜 끝을 뗐지만 아직 판 위가 아니면 다음 패킷에서 '멀어짐'을 보낸다.
	if !tip && !inRange && change == changeFirstUp {
		winPen.inside = true
	}
	return true
}
