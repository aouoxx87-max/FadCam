package main

import (
	"github.com/pion/webrtc/v4"
	"net"
	"strings"
	"testing"
)

// Same valid control and mutations as the independent parser report. No network or real credentials.
func TestCredentialAdmission(t *testing.T) {
	peer := net.UDPAddr{IP: net.IPv4(192, 0, 2, 11), Port: 43211}
	candidate := "a=candidate:1 1 udp 2130706431 192.0.2.11 43211 typ host"
	pwd := strings.Repeat("a", 24)
	good := strings.Join([]string{"v=0", "o=- 7 1 IN IP4 0.0.0.0", "s=-", "t=0 0", "a=fingerprint:sha-256 " + strings.Repeat("01:", 31) + "01", "m=video 9 UDP/TLS/RTP/SAVPF 102", "c=IN IP4 0.0.0.0", "a=mid:0", "a=rtcp-mux", "a=recvonly", "a=rtpmap:102 H264/90000", "a=fmtp:102 " + fmtp, "a=ice-ufrag:Lab1", "a=ice-pwd:" + pwd, candidate, "a=end-of-candidates", ""}, "\r\n")
	replace := func(from, to string) string { return strings.Replace(good, from, to, 1) }
	for _, input := range []string{good, replace(candidate, candidate+" ufrag Lab1"), replace(candidate, candidate+" generation 0 ufrag Lab1")} {
		s := &session{l: &link{peer: peer}}
		calls := 0
		err := s.acceptRemote([]byte(input), func(d webrtc.SessionDescription) error {
			calls++
			if d.Type != webrtc.SDPTypeAnswer || d.SDP != input {
				t.Fatal("submitted different bytes")
			}
			return nil
		})
		if err != nil || calls != 1 || string(s.remote.ufrag) != "Lab1" {
			t.Fatal("rejected valid generation")
		}
	}
	for name, input := range map[string]string{
		"staleUfrag": replace(candidate, candidate+" ufrag Old2"), "iceMismatch": replace(candidate, candidate+" generation 0 ufrag Old2"),
		"invalidUfrag": replace("Lab1", "L b1"), "badPwd": replace("ice-pwd:aaa", "ice-pwd:a a"),
		"duplicateMismatch":       replace(candidate, candidate+" ufrag Lab1 ufrag Old2"),
		"secondComponentMismatch": replace(candidate, candidate+"\r\n"+strings.Replace(candidate, "1 1 udp", "1 2 udp", 1)+" ufrag Old2"),
		"control":                 replace("Lab1", "L\tb1"), "short": replace("Lab1", "abc"), "overlong": replace(pwd, strings.Repeat("a", 257)),
	} {
		t.Run(name, func(t *testing.T) {
			s := &session{l: &link{peer: peer}, local: descr{raw: []byte("existing local")}, profile: 4}
			called := false
			err := s.acceptRemote([]byte(input), func(webrtc.SessionDescription) error { called = true; return nil })
			if err == nil || called || s.remote.raw != nil || s.remote.fp != nil || s.remote.ufrag != nil || string(s.local.raw) != "existing local" || s.profile != 4 || s.localBound || s.otherBound || s.localReady || s.otherReady || s.enabled.Load() {
				t.Fatal("rejected input reached submission or changed negotiation state")
			}
		})
	}
	for _, min := range []int{4, 22} {
		for _, n := range []int{min - 1, min, 256, 257} {
			if got := iceCredential(strings.Repeat("a", n), min); got != (n >= min && n <= 256) {
				t.Fatal("credential length boundary")
			}
		}
		if !iceCredential(strings.Repeat("Az9+/", 5), min) {
			t.Fatal("legal ICE alphabet rejected")
		}
	}
}
