package main

import (
	"bytes"
	"encoding/binary"
	"testing"
)

// Isolated policy/queue cases, not Android grants, real ICE pairs or capture substitutes.
func TestScreenContextIsNotFixtureConsent(t *testing.T) {
	cfg := make([]byte, 144)
	cfg[0] = 1
	cfg[112] = 19
	binary.BigEndian.PutUint64(cfg[24:32], 3)
	fixture, e := mediaContext(cfg, false)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = mediaContext(cfg, true); e == nil {
		t.Fatal("probe config entered screen ABI")
	}
	cfg[0], cfg[3] = 2, 1
	plain, e := mediaContext(cfg, true)
	if e != nil || bytes.Equal(plain, fixture) {
		t.Fatal("missing screen domain separation")
	}
	if _, e = mediaContext(cfg, false); e == nil {
		t.Fatal("screen config entered probe")
	}
	cfg[3] |= 128
	shot, e := mediaContext(cfg, true)
	if e != nil || bytes.Equal(plain, shot) {
		t.Fatal("screenshot permission not bound")
	}
	cfg[3] = 7
	if _, e = mediaContext(cfg, true); e == nil {
		t.Fatal("unknown profile")
	}
}
func TestScreenGateAndAccessUnits(t *testing.T) {
	s := &session{screen: true}
	au := []byte{0, 0, 1, 0x67, 66, 0, 10, 0x80, 0, 0, 1, 0x68, 0x80, 0, 0, 1, 0x65, 1}
	if ok, key := screenAU(au); !ok || !key {
		t.Fatal("config + IDR rejected")
	}
	if ok, _ := screenAU([]byte{0, 0, 1, 0x65, 0x80}); ok {
		t.Fatal("IDR without config accepted")
	}
	if ok, _ := screenAU([]byte{0, 0, 1, 0x41}); ok {
		t.Fatal("empty P slice accepted")
	}
	if e := s.pushScreen(au, 1000); e == nil {
		t.Fatal("screen data accepted before BIND/READY and grant")
	}
	for _, op := range []uint32{12, 13, 14, 16, 17} {
		if _, e := s.screenCommand(op, nil); e == nil || s.granted || s.enabled.Load() {
			t.Fatal("unverified control advanced grant")
		}
	}
}
