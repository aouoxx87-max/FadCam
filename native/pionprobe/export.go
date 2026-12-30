package main

/*
#include <stdint.h>
#include <stddef.h>
*/
import "C"
import (
	"crypto/hmac"
	"encoding/binary"
	"sync"
	"time"
	"unsafe"
)

// One process-local handle at a time. No Go pointer crosses C; inputs are copied before use.
var registry struct {
	sync.Mutex
	id uint64
	s  *session
}

func reserveABI(config unsafe.Pointer, n C.size_t, screen bool) C.uint64_t {
	if config == nil || n != 144 {
		return 0
	}
	b := C.GoBytes(config, C.int(n))
	defer clear(b)
	registry.Lock()
	defer registry.Unlock()
	if registry.s != nil {
		return 0
	}
	s, e := makeScopedSession(b, screen)
	if e != nil {
		return 0
	}
	registry.id++
	registry.s = s
	id := registry.id
	// Final bound even if a verification host forgets to close after losing its control link.
	time.AfterFunc(60*time.Second, func() {
		registry.Lock()
		defer registry.Unlock()
		if registry.id == id && registry.s == s && !s.enabled.Load() {
			registry.s = nil
			s.close()
		}
	})
	if !screen {
		time.AfterFunc(2*time.Minute, func() { closeABI(C.uint64_t(id), false) })
	}
	return C.uint64_t(registry.id)
}

func opABI(id C.uint64_t, op C.uint32_t, input unsafe.Pointer, n C.size_t, out unsafe.Pointer, cap C.size_t, screen bool) C.int32_t {
	limit := 512 * 1024
	if n > maxSDP || cap > C.size_t(limit) || (n > 0 && input == nil) || (cap > 0 && out == nil) {
		return -1
	}
	var b []byte
	if n > 0 {
		b = C.GoBytes(input, C.int(n))
	}
	registry.Lock()
	defer registry.Unlock()
	s := registry.s
	if s == nil || s.screen != screen || uint64(id) != registry.id || s.broken.Load() {
		return -1
	}
	var result []byte
	var err error
	switch op {
	case 1:
		result = s.portProof(s.l.local, true)
	case 2:
		err = s.start(b)
	case 3:
		result, err = s.localSDP()
	case 4:
		err = s.apply(b)
	case 5:
		result, err = s.proof("BIND", true)
		s.localBound = err == nil
	case 6:
		if s.otherBound {
			err = refused
			break
		}
		var proof []byte
		proof, err = s.proof("BIND", false)
		if !hmac.Equal(proof, b) {
			err = refused
		}
		s.otherBound = err == nil
	case 7:
		if !s.localBound || !s.otherBound || !s.path() {
			return 0
		}
		result, err = s.proof("READY", true)
		s.localReady = err == nil
		s.arm()
	case 8:
		if !s.localBound || !s.otherBound || s.otherReady {
			err = refused
			break
		}
		var proof []byte
		proof, err = s.proof("READY", false)
		if !hmac.Equal(proof, b) {
			err = refused
		}
		s.otherReady = err == nil
		s.arm()
	case 9:
		if screen || !s.enabled.Load() || !s.path() || n != 0 {
			return -1
		}
		result, err = s.sendBars()
	case 11:
		for _, v := range []uint64{s.l.ctr.extra.Load(), s.l.ctr.dns.Load(), s.l.ctr.wrong.Load(), s.l.ctr.rx.Load(), s.l.ctr.tx.Load(), s.l.ctr.mediaDrop.Load(), s.pli.Load()} {
			result = binary.BigEndian.AppendUint64(result, v)
		}
	case 12, 14, 17, 18, 19:
		result, err = s.screenCommand(uint32(op), b)
	default:
		err = refused
	}
	if err != nil {
		registry.s = nil
		s.close()
		return -1
	}
	if len(result) > int(cap) {
		registry.s = nil
		s.close()
		return -1
	}
	if len(result) > 0 {
		copy(unsafe.Slice((*byte)(out), len(result)), result)
	}
	return C.int32_t(len(result))
}

func closeABI(id C.uint64_t, screen bool) {
	registry.Lock()
	defer registry.Unlock()
	if registry.s != nil && registry.s.screen == screen && uint64(id) == registry.id {
		s := registry.s
		registry.s = nil
		s.close()
	}
}
func main() {}
