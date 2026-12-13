package main

import (
	"strconv"
	"strings"

	qrcode "github.com/skip2/go-qrcode"
)

// qrPayload 는 앱이 QR 로 읽는 연결 정보다: "CPAD1;포트;주소,주소;PC 이름".
func qrPayload(addrs []string, port int, host string) string {
	list := make([]string, 0, 3)
	for _, a := range addrs {
		if strings.Contains(a, ".") && len(list) < 3 {
			list = append(list, a)
		}
	}
	host = strings.NewReplacer(";", " ", "\n", " ").Replace(host)
	return "CPAD1;" + strconv.Itoa(port) + ";" + strings.Join(list, ",") + ";" + host
}

// qrMatrix 는 QR 의 어두운 칸(true)을 돌려준다. 가장자리 여백은 포함하지 않는다.
func qrMatrix(payload string) [][]bool {
	q, err := qrcode.New(payload, qrcode.Medium)
	if err != nil {
		return nil
	}
	q.DisableBorder = true
	return q.Bitmap()
}
