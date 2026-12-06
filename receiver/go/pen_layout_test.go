//go:build windows

package main

import (
	"testing"
	"unsafe"
)

// Windows SDK 의 64비트 크기: POINTER_INFO 96, POINTER_PEN_INFO 120, POINTER_TYPE_INFO 152.
func TestPointerStructSizes(t *testing.T) {
	if s := unsafe.Sizeof(pointerInfo{}); s != 96 {
		t.Fatalf("POINTER_INFO %d", s)
	}
	if s := unsafe.Sizeof(pointerPenInfo{}); s != 120 {
		t.Fatalf("POINTER_PEN_INFO %d", s)
	}
	if s := unsafe.Sizeof(pointerTypeInfo{}); s != 152 {
		t.Fatalf("POINTER_TYPE_INFO %d", s)
	}
	if o := unsafe.Offsetof(pointerTypeInfo{}.pen); o != 8 {
		t.Fatalf("union offset %d", o)
	}
}
