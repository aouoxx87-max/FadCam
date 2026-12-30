package main

/*
#cgo android LDFLAGS: -landroid
#include "../fadcast/lan_socket.h"
#include <arpa/inet.h>
static inline uint32_t probe_network_order(uint32_t n){return htonl(n);}
int probe_direct(struct fc_link *l);
int probe_iface(int fd,unsigned index,char *name,int size,int *mtu,unsigned *flags);
int probe_reserve(struct fc_link *l,unsigned short *port);
int probe_connect(struct fc_link *l,int fd,unsigned short port);
*/
import "C"
import (
	"context"
	"encoding/binary"
	"errors"
	"github.com/pion/transport/v5"
	"golang.org/x/net/ipv4"
	"net"
	"os"
	"sync"
	"sync/atomic"
	"time"
)

var refused = errors.New("restricted transport refused")

type counts struct{ extra, dns, wrong, rx, tx, mediaDrop atomic.Uint64 }
type link struct {
	raw         C.struct_fc_link
	file        *os.File
	nic         *transport.Interface
	local, peer net.UDPAddr
	ctr         counts
}

func reserve(local, peer net.IP, index, prefix int, network uint64) (*link, error) {
	if index <= 0 || prefix < 1 || prefix > 30 || len(local) != 4 || len(peer) != 4 {
		return nil, refused
	}
	l := &link{local: net.UDPAddr{IP: local}, peer: net.UDPAddr{IP: peer}}
	l.raw.source = C.probe_network_order(C.uint32_t(binary.BigEndian.Uint32(local)))
	l.raw.peer = C.probe_network_order(C.uint32_t(binary.BigEndian.Uint32(peer)))
	l.raw.prefix = C.int(prefix)
	l.raw.ifindex = C.uint(index)
	l.raw.net_handle = C.uint64_t(network)
	var port C.ushort
	fd := C.probe_reserve(&l.raw, &port)
	if fd < 0 {
		return nil, refused
	}
	l.file = os.NewFile(uintptr(fd), "confined-udp")
	var name [64]C.char
	var mtu C.int
	var flags C.uint
	if C.probe_iface(fd, C.uint(index), &name[0], C.int(len(name)), &mtu, &flags) != 1 {
		l.file.Close()
		return nil, refused
	}
	f := net.FlagUp
	if flags&1 != 0 {
		f |= net.FlagBroadcast
	}
	if flags&2 != 0 {
		f |= net.FlagMulticast
	}
	if flags&4 != 0 {
		f |= net.FlagRunning
	}
	l.nic = transport.NewInterface(net.Interface{Index: index, Name: C.GoString(&name[0]), MTU: int(mtu), Flags: f})
	l.nic.AddAddress(&net.IPNet{IP: local, Mask: net.CIDRMask(prefix, 32)})
	l.local.Port = int(port)
	return l, nil
}
func (l *link) connect(port int) (*packet, error) {
	if l.file == nil || port < 1 || port > 65535 {
		return nil, refused
	}
	defer func() { l.file.Close(); l.file = nil }()
	if C.probe_connect(&l.raw, C.int(l.file.Fd()), C.ushort(port)) != 1 {
		return nil, refused
	}
	p, e := net.FilePacketConn(l.file)
	if e != nil {
		return nil, e
	}
	u, ok := p.(*net.UDPConn)
	if !ok {
		p.Close()
		return nil, refused
	}
	l.peer.Port = port
	v := ipv4.NewPacketConn(u)
	if e = v.SetControlMessage(ipv4.FlagInterface|ipv4.FlagDst, true); e != nil {
		u.Close()
		return nil, e
	}
	return &packet{u: u, meta: v, l: l}, nil
}

// Do not embed *net.UDPConn: Pion must not see a fast path or a write method that bypasses this policy.
type packet struct {
	u      *net.UDPConn
	meta   *ipv4.PacketConn
	l      *link
	mu     sync.Mutex
	cutRTP atomic.Bool
	media  bool
	dead   bool
}

func (p *packet) LocalAddr() net.Addr {
	return &net.UDPAddr{IP: append(net.IP(nil), p.l.local.IP...), Port: p.l.local.Port}
}
func (p *packet) cut() {
	p.cutRTP.Store(true)
	_ = p.u.SetWriteDeadline(time.Now())
	p.mu.Lock()
	p.media = false
	p.mu.Unlock()
	_ = p.u.SetWriteDeadline(time.Time{})
}
func (p *packet) Close() error {
	p.cutRTP.Store(true)
	err := p.u.Close() // Interrupt an in-flight native write before waiting for its policy lock.
	p.mu.Lock()
	p.dead = true
	p.media = false
	p.mu.Unlock()
	return err
}
func (p *packet) SetDeadline(t time.Time) error      { return p.u.SetDeadline(t) }
func (p *packet) SetReadDeadline(t time.Time) error  { return p.u.SetReadDeadline(t) }
func (p *packet) SetWriteDeadline(t time.Time) error { return p.u.SetWriteDeadline(t) }
func (p *packet) allowMedia(yes bool)                { p.mu.Lock(); p.media = yes && !p.dead; p.mu.Unlock() }
func isRTP(b []byte) bool                            { return len(b) > 0 && b[0] >= 128 && b[0] < 192 }
func (p *packet) ReadFrom(b []byte) (int, net.Addr, error) {
	for {
		n, c, a, e := p.meta.ReadFrom(b)
		if e != nil {
			return 0, nil, e
		}
		if C.probe_direct(&p.l.raw) != 1 {
			p.Close()
			return 0, nil, refused
		}
		src, ok := a.(*net.UDPAddr)
		if !ok || c == nil || c.IfIndex != p.l.nic.Index || !c.Dst.Equal(p.l.local.IP) || src.Port != p.l.peer.Port || !src.IP.Equal(p.l.peer.IP) {
			p.l.ctr.wrong.Add(1)
			continue
		}
		p.mu.Lock()
		media := p.media && !p.dead && !p.cutRTP.Load()
		p.mu.Unlock()
		if isRTP(b[:n]) && !media {
			p.l.ctr.mediaDrop.Add(1)
			continue
		}
		p.l.ctr.rx.Add(1)
		return n, src, nil
	}
}
func (p *packet) WriteTo(b []byte, a net.Addr) (int, error) {
	dst, ok := a.(*net.UDPAddr)
	if !ok || dst.Port != p.l.peer.Port || !dst.IP.Equal(p.l.peer.IP) {
		p.l.ctr.wrong.Add(1)
		return 0, refused
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.dead || C.probe_direct(&p.l.raw) != 1 {
		p.dead = true
		p.media = false
		p.u.Close()
		return 0, refused
	}
	if isRTP(b) && (!p.media || p.cutRTP.Load()) {
		p.l.ctr.mediaDrop.Add(1)
		return 0, refused
	}
	p.l.ctr.tx.Add(1)
	return p.u.Write(b)
}

// Complete transport.Net, no embedded standard implementation and no OS DNS lookup.
type restrictedNet struct{ l *link }

var _ transport.Net = (*restrictedNet)(nil)

func (n *restrictedNet) deny() error                                         { n.l.ctr.extra.Add(1); return refused }
func (n *restrictedNet) ListenPacket(string, string) (net.PacketConn, error) { return nil, n.deny() }
func (n *restrictedNet) ListenUDP(string, *net.UDPAddr) (transport.UDPConn, error) {
	return nil, n.deny()
}
func (n *restrictedNet) ListenTCP(string, *net.TCPAddr) (transport.TCPListener, error) {
	return nil, n.deny()
}
func (n *restrictedNet) Dial(string, string) (net.Conn, error) { return nil, n.deny() }
func (n *restrictedNet) DialUDP(string, *net.UDPAddr, *net.UDPAddr) (transport.UDPConn, error) {
	return nil, n.deny()
}
func (n *restrictedNet) DialTCP(string, *net.TCPAddr, *net.TCPAddr) (transport.TCPConn, error) {
	return nil, n.deny()
}
func (n *restrictedNet) ResolveIPAddr(string, string) (*net.IPAddr, error) {
	n.l.ctr.dns.Add(1)
	return nil, refused
}
func (n *restrictedNet) ResolveUDPAddr(string, string) (*net.UDPAddr, error) {
	n.l.ctr.dns.Add(1)
	return nil, refused
}
func (n *restrictedNet) ResolveTCPAddr(string, string) (*net.TCPAddr, error) {
	n.l.ctr.dns.Add(1)
	return nil, refused
}
func (n *restrictedNet) Interfaces() ([]*transport.Interface, error) {
	return []*transport.Interface{n.l.nic}, nil
}
func (n *restrictedNet) InterfaceByIndex(i int) (*transport.Interface, error) {
	if i == n.l.nic.Index {
		return n.l.nic, nil
	}
	return nil, refused
}
func (n *restrictedNet) InterfaceByName(s string) (*transport.Interface, error) {
	if s == n.l.nic.Name {
		return n.l.nic, nil
	}
	return nil, refused
}
func (n *restrictedNet) CreateDialer(*net.Dialer) transport.Dialer { return n }
func (n *restrictedNet) CreateListenConfig(*net.ListenConfig) transport.ListenConfig {
	return denyListen{n}
}

type denyListen struct{ n *restrictedNet }

func (d denyListen) Listen(context.Context, string, string) (net.Listener, error) {
	return nil, d.n.deny()
}
func (d denyListen) ListenPacket(context.Context, string, string) (net.PacketConn, error) {
	return nil, d.n.deny()
}
