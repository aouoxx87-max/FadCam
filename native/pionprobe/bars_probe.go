//go:build !fadcast_internal

package main

import (
	"bytes"
	_ "embed"
	"github.com/pion/webrtc/v4/pkg/media"
	"time"
)

//go:embed fixture/bars.h264
var fixture []byte

func (s *session) sendBars() ([]byte, error) {
	au := fixtureAU(s.seq)
	if !independentAU(au) {
		return nil, refused
	}
	s.seq++
	if err := s.tx.WriteSample(media.Sample{Data: au, Duration: time.Second / 30}); err != nil {
		return nil, err
	}
	return []byte{1}, nil
}

func fixtureAU(i int) []byte {
	parts := bytes.Split(fixture, []byte{0, 0, 0, 1, 9})
	if len(parts) < 2 {
		return nil
	}
	return append([]byte{0, 0, 0, 1, 9}, parts[1+i%(len(parts)-1)]...)
}
