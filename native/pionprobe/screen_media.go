package main

import (
	"bytes"
	"crypto/hmac"
	"encoding/binary"
	"time"
)

const screenFMTP = "level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=420028"
const maxAccessUnit = 2 << 20

func (s *session) codecFMTP() string {
	if s.screen {
		return screenFMTP
	}
	return fmtp
}
func (s *session) transportReady() bool {
	return s.localReady && s.otherReady && s.localBound && s.otherBound && s.path()
}

// Accept only Annex B baseline AVC. No opaque encoder descriptors, STAP/FU packets, audio or files.
func screenAU(b []byte) (valid, idr bool) {
	if len(b) < 5 || len(b) > maxAccessUnit {
		return
	}
	sep := []byte{0, 0, 1}
	first, rest, found := bytes.Cut(b, sep)
	if !found || len(bytes.Trim(first, "\x00")) != 0 {
		return
	}
	vcl := false
	config := false
	for count := 0; ; count++ {
		if count > 256 {
			return false, false
		}
		raw, next, more := bytes.Cut(rest, sep)
		n := bytes.TrimRight(raw, "\x00")
		if len(n) < 2 || n[0]&128 != 0 {
			return false, false
		}
		switch n[0] & 31 {
		case 7:
			if len(n) < 5 || n[1] != 66 || n[3] > 40 {
				return false, false
			}
			config = true
		case 8:
			config = true
		case 5:
			idr = true
			vcl = true
		case 1:
			vcl = true
		case 6, 9:
		default:
			return false, false
		}
		if !more {
			break
		}
		rest = next
	}
	return vcl && ((!idr && !config) || (idr && independentAU(b))), idr
}
func (s *session) pushScreen(b []byte, pts int64) error {
	s.writer.Lock()
	defer s.writer.Unlock()
	if !s.screen || !s.enabled.Load() || s.broken.Load() || s.screenRTP == nil || !s.path() || pts < 0 || pts <= s.lastPTS {
		return refused
	}
	valid, key := screenAU(b)
	if !valid || s.lastPTS < 0 && !key {
		return refused
	}
	if s.lastPTS < 0 {
		s.basePTS = pts
	}
	s.lastPTS = pts
	add := uint32(uint64(pts-s.basePTS) * 9 / 100)
	packets := s.packets.Packetize(b, 0)
	for _, p := range packets {
		if !s.enabled.Load() || s.broken.Load() {
			return refused
		}
		p.Timestamp += add
		if e := s.screenRTP.WriteRTP(p); e != nil {
			return e
		}
	}
	s.sentBytes.Add(uint64(len(b)))
	return nil
}

// 12 is reachable on the phone only after the nonexported projection service consumes
// its OS grant. Receiver independently checks that proof and returns a direction-bound ACK.
func (s *session) screenCommand(op uint32, b []byte) ([]byte, error) {
	if op == 19 && s.screen {
		s.enabled.Store(false)
		s.broken.Store(true)
		if s.sock != nil {
			s.sock.cut()
		}
		return nil, nil
	}
	if !s.screen || !s.transportReady() {
		return nil, refused
	}
	switch op {
	case 12:
		if s.grantSent {
			return nil, refused
		}
		s.grantSent = true
		return s.proof("PROJECTION-GRANTED", true)
	case 14:
		if !s.grantSent || s.granted {
			return nil, refused
		}
		p, e := s.proof("PROJECTION-ACK", false)
		if e != nil || !hmac.Equal(p, b) {
			return nil, refused
		}
		s.granted = true
		s.arm()
		return nil, nil
	case 17:
		return []byte{1}, nil
	case 18:
		if !s.enabled.Load() {
			return nil, refused
		}
		var rtt uint64
		if v, ok := s.dtls.ICETransport().GetSelectedCandidatePairStats(); ok {
			rtt = uint64(v.CurrentRoundTripTime * float64(time.Second/time.Millisecond))
		}
		var out []byte
		for _, v := range []uint64{s.sentBytes.Load(), s.receivedBytes.Load(), s.pli.Load(), uint64(s.loss.Load()), rtt} {
			out = binary.BigEndian.AppendUint64(out, v)
		}
		return out, nil
	}
	return nil, refused
}
