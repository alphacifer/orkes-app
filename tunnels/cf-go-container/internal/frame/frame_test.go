package frame

import (
	"bytes"
	"testing"
)

func TestEncodeThenDecode(t *testing.T) {
	data := Encode(7, Data, []byte("hi"))
	got, err := Decode(data)
	if err != nil || got.Connection != 7 || got.Kind != Data || !bytes.Equal(got.Payload, []byte("hi")) {
		t.Fatalf("Decode = %+v, %v", got, err)
	}
	if _, err := Decode(Encode(1, Open, nil)); err != nil {
		t.Fatal(err)
	}
}

func TestDecodeRefusesInvalidFrames(t *testing.T) {
	for name, data := range map[string][]byte{
		"short":          {0, 0, 0},
		"unknown kind":   Encode(1, Kind(9), nil),
		"open with data": Encode(1, Open, []byte{1}),
		"too long":       Encode(1, Data, make([]byte, MaxPayload+1)),
	} {
		if _, err := Decode(data); err == nil {
			t.Errorf("%s: decoded", name)
		}
	}
}

func FuzzDecode(f *testing.F) {
	f.Add(Encode(1, Data, []byte("x")))
	f.Add([]byte{})
	f.Fuzz(func(t *testing.T, data []byte) {
		got, err := Decode(data)
		if err != nil {
			return
		}
		again := Encode(got.Connection, got.Kind, got.Payload)
		if !bytes.Equal(again, data) {
			t.Fatalf("Encode(Decode(%x)) = %x", data, again)
		}
	})
}
