package main

import (
	"bytes"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"github.com/pion/ice/v4"
	"github.com/pion/interceptor"
	"github.com/pion/logging"
	"github.com/pion/rtcp"
	"github.com/pion/rtp"
	"github.com/pion/rtp/codecs"
	"github.com/pion/sdp/v3"
	"github.com/pion/webrtc/v4"
	"io"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const localPhone = true

const fmtp = "level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42c00a"
const maxSDP = 64 * 1024

func lp(fields ...[]byte) []byte {
	var b bytes.Buffer
	for _, f := range fields {
		binary.Write(&b, binary.BigEndian, uint32(len(f)))
		b.Write(f)
	}
	return b.Bytes()
}
func hash(b []byte) []byte { v := sha256.Sum256(b); return v[:] }
func sign(key []byte, fields ...[]byte) []byte {
	h := hmac.New(sha256.New, key)
	h.Write(lp(fields...))
	return h.Sum(nil)
}

type descr struct{ raw, fp, ufrag []byte }

// RFC 8839 ice-char is ASCII ALPHA / DIGIT / "+" / "/", not arbitrary UTF-8.
func iceCredential(value string, min int) bool {
	if len(value) < min || len(value) > 256 {
		return false
	}
	for i := 0; i < len(value); i++ {
		c := value[i]
		if !(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '/') {
			return false
		}
	}
	return true
}

func parse(raw []byte, phone bool, addr net.UDPAddr) (descr, error) {
	return parseDescription(raw, phone, addr, fmtp)
}
func parseDescription(raw []byte, phone bool, addr net.UDPAddr, expectedFMTP string) (descr, error) {
	var bad descr
	if len(raw) < 4 || len(raw) > maxSDP || bytes.ContainsRune(raw, 0) {
		return bad, refused
	}
	// Reject noncanonical CR before the SDP lexer can strip it from an attribute.
	for i, c := range raw {
		if c == 13 && (i+1 == len(raw) || raw[i+1] != 10) {
			return bad, refused
		}
	}
	var s sdp.SessionDescription
	if s.Unmarshal(raw) != nil || len(s.MediaDescriptions) != 1 {
		return bad, refused
	}
	m := s.MediaDescriptions[0]
	if m.MediaName.Media != "video" || m.MediaName.Port.Value == 0 || strings.Join(m.MediaName.Protos, "/") != "UDP/TLS/RTP/SAVPF" || strings.Join(m.MediaName.Formats, " ") != "102" {
		return bad, refused
	}
	want := "recvonly"
	if phone {
		want = "sendonly"
	}
	attrs := map[string][]string{}
	for _, a := range append(append([]sdp.Attribute{}, s.Attributes...), m.Attributes...) {
		attrs[a.Key] = append(attrs[a.Key], a.Value)
	}
	one := func(k string) string {
		if len(attrs[k]) == 1 {
			return attrs[k][0]
		}
		return ""
	}
	dirs := 0
	for _, d := range []string{"sendonly", "recvonly", "sendrecv", "inactive"} {
		dirs += len(attrs[d])
	}
	if expectedFMTP == screenFMTP {
		if len(attrs["rid"])+len(attrs["simulcast"])+len(attrs["ssrc-group"]) != 0 || len(attrs["msid"]) > 1 {
			return bad, refused
		}
		var ssrc string
		for _, v := range attrs["ssrc"] {
			fields := strings.Fields(v)
			if len(fields) < 2 || ssrc != "" && ssrc != fields[0] {
				return bad, refused
			}
			ssrc = fields[0]
		}
	}
	if dirs != 1 || len(attrs[want]) != 1 || len(attrs["rtcp-mux"]) != 1 || len(attrs["end-of-candidates"]) != 1 || len(attrs["crypto"])+len(attrs["remote-candidates"])+len(attrs["ice-lite"]) != 0 || one("mid") != "0" || !strings.EqualFold(one("rtpmap"), "102 H264/90000") || one("fmtp") != "102 "+expectedFMTP {
		return bad, refused
	}
	fp := strings.Fields(one("fingerprint"))
	if len(fp) != 2 || fp[0] != "sha-256" {
		return bad, refused
	}
	h, e := hex.DecodeString(strings.ReplaceAll(fp[1], ":", ""))
	if e != nil || len(h) != 32 {
		return bad, refused
	}
	u := one("ice-ufrag")
	pwd := one("ice-pwd")
	if !iceCredential(u, 4) || !iceCredential(pwd, 22) {
		return bad, refused
	}
	var seen [3]bool
	for _, v := range attrs["candidate"] {
		c, e := ice.UnmarshalCandidate(v)
		if e != nil || c.Type() != ice.CandidateTypeHost || c.NetworkType() != ice.NetworkTypeUDP4 || c.Address() != addr.IP.String() || c.Port() != addr.Port || c.RelatedAddress() != nil || c.Component() < 1 || c.Component() > 2 || seen[c.Component()] {
			return bad, refused
		}
		// Validate every extension (including component 2); GetExtension alone
		// would not detect a conflicting second copy. No ufrag is legal here:
		// such an embedded candidate inherits this description’s ICE generation.
		hasUfrag := false
		for _, ext := range c.Extensions() {
			if strings.EqualFold(ext.Key, "ufrag") {
				if hasUfrag || ext.Key != "ufrag" || ext.Value != u {
					return bad, refused
				}
				hasUfrag = true
			}
		}
		seen[c.Component()] = true
	}
	if !seen[1] {
		return bad, refused
	}
	return descr{bytes.Clone(raw), h, []byte(u)}, nil
}

// Shared confined transport. Only the separately tagged internal ABI admits screen scopes.
type session struct {
	screen, granted, grantSent bool
	profile                    byte
	screenRTP                  *webrtc.TrackLocalStaticRTP
	packets                    rtp.Packetizer
	writer                     sync.Mutex
	basePTS, lastPTS           int64
	receivedBytes, sentBytes   atomic.Uint64
	loss                       atomic.Uint32

	l                                              *link
	sock                                           *packet
	mux                                            ice.UDPMux
	pc                                             *webrtc.PeerConnection
	tx                                             *webrtc.TrackLocalStaticSample
	dtls                                           *webrtc.DTLSTransport
	key, ctx                                       []byte
	local, remote                                  descr
	localBound, otherBound, localReady, otherReady bool
	enabled                                        atomic.Bool
	broken                                         atomic.Bool
	done                                           chan struct{}
	gather                                         <-chan struct{}
	opened                                         time.Time
	seq                                            int
	pli                                            atomic.Uint64
}

func makeSession(cfg []byte) (*session, error) { return makeScopedSession(cfg, false) }
func mediaContext(cfg []byte, screen bool) ([]byte, error) {
	if len(cfg) != 144 {
		return nil, refused
	}
	policy := []byte("synthetic-bars-only;audio=0;save=0;control=0")
	domain := "FadCast-Probe/1"
	if screen {
		if cfg[0] != 2 || cfg[3]&0x7f < 1 || cfg[3]&0x7f > 4 {
			return nil, refused
		}
		domain = "FadCast-Screen/1"
		policy = lp([]byte("android-system-picker;video-only;control=0;record=0"), cfg[3:4])
	} else if cfg[0] != 1 || cfg[3] != 0 {
		return nil, refused
	}
	if cfg[1] > 1 || binary.BigEndian.Uint64(cfg[24:32]) == 0 || bytes.Equal(cfg[112:144], make([]byte, 32)) {
		return nil, refused
	}
	return lp([]byte(domain), cfg[32:48], cfg[24:32], cfg[48:80], cfg[80:112], policy), nil
}
func makeScopedSession(cfg []byte, screen bool) (*session, error) {
	ctx, e := mediaContext(cfg, screen)
	if e != nil || cfg[1] != 0 {
		return nil, refused
	}
	l, e := reserve(net.IP(bytes.Clone(cfg[4:8])), net.IP(bytes.Clone(cfg[8:12])), int(binary.BigEndian.Uint32(cfg[12:16])), int(cfg[2]), binary.BigEndian.Uint64(cfg[16:24]))
	if e != nil {
		return nil, e
	}
	return &session{screen: screen, profile: cfg[3], lastPTS: -1, l: l, key: bytes.Clone(cfg[112:]), ctx: ctx, done: make(chan struct{}), opened: time.Now()}, nil
}
func (s *session) role(local bool) []byte {
	if localPhone == local {
		return []byte("phone")
	}
	return []byte("mac")
}
func (s *session) portProof(a net.UDPAddr, local bool) []byte {
	p := binary.BigEndian.AppendUint16(nil, uint16(a.Port))
	return append(p, sign(s.key, s.ctx, []byte("PORT"), s.role(local), a.IP.To4(), p)...)
}
func (s *session) start(b []byte) error {
	if s.pc != nil || len(b) != 34 || time.Since(s.opened) > 60*time.Second {
		return refused
	}
	a := s.l.peer
	a.Port = int(binary.BigEndian.Uint16(b))
	if !hmac.Equal(b, s.portProof(a, false)) {
		return refused
	}
	p, e := s.l.connect(a.Port)
	if e != nil {
		return e
	}
	s.sock = p
	n := &restrictedNet{s.l}
	log := &logging.DefaultLoggerFactory{Writer: io.Discard, DefaultLogLevel: logging.LogLevelDisabled}
	s.mux = ice.NewUDPMuxDefault(ice.UDPMuxParams{UDPConn: p, Net: n, Logger: log.NewLogger("udp")})
	var set webrtc.SettingEngine
	set.LoggerFactory = log
	set.SetNet(n)
	set.SetICEUDPMux(s.mux)
	set.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeUDP4})
	set.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	set.DisableActiveTCP(true)
	set.SetInterfaceFilter(func(name string) bool { return name == s.l.nic.Name })
	set.SetIPFilter(func(ip net.IP) bool { return ip.Equal(s.l.local.IP) })
	set.SetRemoteIPFilter(func(ip net.IP) bool { return ip.Equal(s.l.peer.IP) })
	set.SetICETimeouts(4*time.Second, 8*time.Second, time.Second)
	m := &webrtc.MediaEngine{}
	cap := webrtc.RTPCodecCapability{MimeType: webrtc.MimeTypeH264, ClockRate: 90000, SDPFmtpLine: s.codecFMTP()}
	if e = m.RegisterCodec(webrtc.RTPCodecParameters{RTPCodecCapability: cap, PayloadType: 102}, webrtc.RTPCodecTypeVideo); e != nil {
		return e
	}
	ir := &interceptor.Registry{}
	if e = webrtc.RegisterDefaultInterceptorsWithOptions(m, ir, webrtc.WithInterceptorLoggerFactory(log)); e != nil {
		return e
	}
	api := webrtc.NewAPI(webrtc.WithSettingEngine(set), webrtc.WithMediaEngine(m), webrtc.WithInterceptorRegistry(ir))
	s.pc, e = api.NewPeerConnection(webrtc.Configuration{BundlePolicy: webrtc.BundlePolicyMaxBundle, RTCPMuxPolicy: webrtc.RTCPMuxPolicyRequire})
	if e != nil {
		return e
	}
	s.pc.OnConnectionStateChange(func(st webrtc.PeerConnectionState) {
		if st == webrtc.PeerConnectionStateFailed || st == webrtc.PeerConnectionStateDisconnected {
			s.broken.Store(true)
			s.enabled.Store(false)
			p.Close()
		}
	})
	var track webrtc.TrackLocal
	if s.screen {
		s.screenRTP, e = webrtc.NewTrackLocalStaticRTP(cap, "screen", "cast")
		track = s.screenRTP
		s.packets = rtp.NewPacketizer(1160, 102, 0, &codecs.H264Payloader{}, rtp.NewRandomSequencer(), 90000)
	} else {
		s.tx, e = webrtc.NewTrackLocalStaticSample(cap, "bars", "probe")
		track = s.tx
	}
	if e != nil {
		return e
	}
	tr, e := s.pc.AddTransceiverFromTrack(track, webrtc.RTPTransceiverInit{Direction: webrtc.RTPTransceiverDirectionSendonly})
	if e != nil {
		return e
	}
	s.dtls = tr.Sender().Transport()
	s.watchSelected()
	go func() {
		for {
			pkts, _, e := tr.Sender().ReadRTCP()
			if e != nil {
				return
			}
			for _, f := range pkts {
				if rr, ok := f.(*rtcp.ReceiverReport); ok && len(rr.Reports) > 0 {
					s.loss.Store(uint32(rr.Reports[0].FractionLost))
				}
				if _, ok := f.(*rtcp.PictureLossIndication); ok {
					s.pli.Add(1)
				}
			}
		}
	}()
	offer, e := s.pc.CreateOffer(nil)
	if e != nil {
		return e
	}
	s.gather = webrtc.GatheringCompletePromise(s.pc)
	return s.pc.SetLocalDescription(offer)
}
func (s *session) localSDP() ([]byte, error) {
	if s.gather == nil {
		return nil, nil
	}
	select {
	case <-s.gather:
	default:
		return nil, nil
	}
	d := s.pc.LocalDescription()
	if d == nil {
		return nil, refused
	}
	parsed, e := parseDescription([]byte(d.SDP), localPhone, s.l.local, s.codecFMTP())
	if e != nil {
		return nil, e
	}
	s.local = parsed
	return s.local.raw, nil
}

// Validate before calling Pion or committing a description/binding transcript.
func (s *session) acceptRemote(b []byte, submit func(webrtc.SessionDescription) error) error {
	if len(s.remote.raw) != 0 {
		return refused
	}
	d, e := parseDescription(b, !localPhone, s.l.peer, s.codecFMTP())
	if e != nil {
		return e
	}
	typ := webrtc.SDPTypeAnswer
	if e = submit(webrtc.SessionDescription{Type: typ, SDP: string(b)}); e != nil {
		return e
	}
	s.remote = d
	return nil
}
func (s *session) apply(b []byte) error {
	if s.pc == nil {
		return refused
	}
	if err := s.acceptRemote(b, s.pc.SetRemoteDescription); err != nil {
		return err
	}
	return nil
}

// Replacing the selected pair after grant revokes this epoch. New traffic needs new consent binding.
func (s *session) watchSelected() {
	if !s.screen || s.dtls == nil {
		return
	}
	s.dtls.ICETransport().OnSelectedCandidatePairChange(func(pair *webrtc.ICECandidatePair) {
		if pair == nil || pair.Local == nil || pair.Remote == nil || pair.Local.Typ != webrtc.ICECandidateTypeHost || pair.Remote.Typ != webrtc.ICECandidateTypeHost || pair.Local.Protocol != webrtc.ICEProtocolUDP || pair.Remote.Protocol != webrtc.ICEProtocolUDP || pair.Local.Address != s.l.local.IP.String() || int(pair.Local.Port) != s.l.local.Port || pair.Remote.Address != s.l.peer.IP.String() || int(pair.Remote.Port) != s.l.peer.Port || s.enabled.Load() {
			s.broken.Store(true)
			s.enabled.Store(false)
			s.sock.Close()
		}
	})
}
func (s *session) path() bool {
	if s.broken.Load() || s.pc == nil || s.dtls == nil || s.dtls.State() != webrtc.DTLSTransportStateConnected {
		return false
	}
	p, e := s.dtls.ICETransport().GetSelectedCandidatePair()
	ok := func(c *webrtc.ICECandidate, a net.UDPAddr) bool {
		return c != nil && c.Typ == webrtc.ICECandidateTypeHost && c.Protocol == webrtc.ICEProtocolUDP && c.Address == a.IP.String() && int(c.Port) == a.Port
	}
	return e == nil && p != nil && ok(p.Local, s.l.local) && ok(p.Remote, s.l.peer) && hmac.Equal(hash(s.dtls.GetRemoteCertificate()), s.remote.fp)
}
func (s *session) proof(phase string, local bool) ([]byte, error) {
	if len(s.local.raw) == 0 || len(s.remote.raw) == 0 {
		return nil, refused
	}
	a, b := s.local, s.remote
	x, y := s.l.local, s.l.peer

	return sign(s.key, s.ctx, []byte(phase), s.role(local), x.IP.To4(), binary.BigEndian.AppendUint16(nil, uint16(x.Port)), y.IP.To4(), binary.BigEndian.AppendUint16(nil, uint16(y.Port)), hash(a.raw), hash(b.raw), a.fp, b.fp, a.ufrag, b.ufrag), nil
}
func (s *session) arm() {
	if (!s.screen || s.granted) && s.transportReady() {
		s.sock.allowMedia(true)
		s.enabled.Store(true)
	}
}
func (s *session) close() {
	s.enabled.Store(false)
	s.broken.Store(true)
	if s.sock != nil {
		s.sock.Close()
	}
	if s.l.file != nil {
		s.l.file.Close()
	}
	if s.pc != nil {
		s.pc.Close()
	}
	if s.mux != nil {
		s.mux.Close()
	}
	clear(s.key)
	close(s.done)
}

// Structural admission of this Annex-B baseline probe, not a decoder. Strip
// trailing_zero_8bits (also handles four-byte start codes), not payload claims.
func independentAU(b []byte) bool {
	start := []byte{0, 0, 1}
	leading, rest, ok := bytes.Cut(b, start)
	if !ok || len(bytes.Trim(leading, "\x00")) != 0 {
		return false
	}
	var sps, pps, idr bool
	for {
		raw, next, more := bytes.Cut(rest, start)
		nal := bytes.TrimRight(raw, "\x00")
		if len(nal) < 2 || nal[0]&0x80 != 0 {
			return false
		}
		typ := nal[0] & 31
		if (typ == 7 || typ == 8 || typ == 5) && nal[0]&0x60 == 0 {
			return false
		}
		switch typ {
		case 7:
			if len(nal) < 5 || idr {
				return false
			}
			sps = true
		case 8:
			if !sps || idr {
				return false
			}
			pps = true
		case 5:
			if !sps || !pps {
				return false
			}
			idr = true
		}
		if !more {
			break
		}
		rest = next
	}
	return idr
}
