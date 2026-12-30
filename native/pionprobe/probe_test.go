package main

import (
	"bytes"
	"github.com/pion/transport/v5"
	"net"
	"testing"
)

func TestNoAlternativeSocketOrDNS(t *testing.T) {
	l := &link{nic: transport.NewInterface(net.Interface{Name: "fixture", Index: 9})}
	n := &restrictedNet{l}
	if _, e := n.ListenPacket("udp4", "0.0.0.0:0"); e == nil {
		t.Fatal("wildcard socket allowed")
	}
	if _, e := n.CreateDialer(nil).Dial("tcp", "example.invalid:53"); e == nil {
		t.Fatal("TCP dial allowed")
	}
	if _, e := n.ResolveUDPAddr("udp", "receiver.invalid:1"); e == nil {
		t.Fatal("name resolution allowed")
	}
	if _, e := n.InterfaceByIndex(8); e == nil {
		t.Fatal("wrong interface exposed")
	}
}
func TestPortProofBindsEpochRoleAndPort(t *testing.T) {
	s := &session{key: bytes.Repeat([]byte{1}, 32), ctx: []byte("synthetic-epoch-1")}
	a := net.UDPAddr{IP: net.IPv4(10, 0, 0, 4), Port: 2244}
	v := s.portProof(a, true)
	if bytes.Equal(v, s.portProof(a, false)) {
		t.Fatal("role reflection")
	}
	a.Port++
	if bytes.Equal(v[2:], s.portProof(a, true)[2:]) {
		t.Fatal("wrong port")
	}
	a.Port--
	s.ctx = []byte("synthetic-epoch-2")
	if bytes.Equal(v, s.portProof(a, true)) {
		t.Fatal("replayed reservation")
	}
}
