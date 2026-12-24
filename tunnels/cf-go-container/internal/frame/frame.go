// Package frame reads and writes the tunnel's frames:
// [connection: u32, big endian][kind: u8][payload].
package frame

import (
	"encoding/binary"
	"errors"
)

type Kind byte

const (
	Open  Kind = 1
	Data  Kind = 2
	Close Kind = 3
	Push  Kind = 4
)

const HeaderSize = 5

// MaxPayload is the largest payload: one Noise message.
const MaxPayload = 65_535

type Frame struct {
	Connection uint32
	Kind       Kind
	Payload    []byte
}

var ErrInvalid = errors.New("invalid frame")

func Encode(connection uint32, kind Kind, payload []byte) []byte {
	out := make([]byte, HeaderSize+len(payload))
	binary.BigEndian.PutUint32(out, connection)
	out[4] = byte(kind)
	copy(out[HeaderSize:], payload)
	return out
}

// Decode reads a frame; its payload shares `data`'s memory.
func Decode(data []byte) (Frame, error) {
	if len(data) < HeaderSize || len(data) > HeaderSize+MaxPayload {
		return Frame{}, ErrInvalid
	}
	frame := Frame{
		Connection: binary.BigEndian.Uint32(data),
		Kind:       Kind(data[4]),
		Payload:    data[HeaderSize:],
	}
	switch frame.Kind {
	case Data, Push:
	case Open, Close:
		if len(frame.Payload) != 0 {
			return Frame{}, ErrInvalid
		}
	default:
		return Frame{}, ErrInvalid
	}
	return frame, nil
}
