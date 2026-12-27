// Package tailnet 은 앱 안에 Tailscale 노드를 하나 띄우고, Funnel로 들어온 HTTPS 연결을
// 이 휴대폰의 중계 서버(target)로 넘긴다.
package tailnet

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"sync"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

// Host 는 안드로이드 쪽에서 구현한다.
type Host interface {
	// Interfaces 는 네트워크 장치 목록을 JSON으로 준다. 안드로이드 11부터 Go가 직접 볼 수 없다.
	Interfaces() string
	// Event 의 state: starting, login(detail=주소), enable(detail=주소), address(로그인됨, 주소와 인증서를 만드는 중. detail=늦어지는 이유), check(인증서까지 받음. detail=주소), error(detail=설명)
	Event(state, detail string)
	// Expiry 는 로그인이 끝나는 시각(유닉스 초)을 알린다. 끝나지 않게 해 두었으면 0
	Expiry(at int64)
}

type iface struct {
	Name  string   `json:"name"`
	Index int      `json:"index"`
	MTU   int      `json:"mtu"`
	Up    bool     `json:"up"`
	Loop  bool     `json:"loop"`
	Multi bool     `json:"multi"`
	Addrs []string `json:"addrs"`
}

func parseInterfaces(text string) ([]netmon.Interface, error) {
	var list []iface
	if err := json.Unmarshal([]byte(text), &list); err != nil {
		return nil, err
	}
	var out []netmon.Interface
	for _, i := range list {
		n := &net.Interface{Index: i.Index, MTU: i.MTU, Name: i.Name}
		if i.Up {
			n.Flags |= net.FlagUp | net.FlagRunning
		}
		if i.Loop {
			n.Flags |= net.FlagLoopback
		}
		if i.Multi {
			n.Flags |= net.FlagMulticast
		}
		addrs := []net.Addr{} // nil이면 Go가 직접 찾으려다 실패한다.
		for _, a := range i.Addrs {
			if p, err := netip.ParsePrefix(a); err == nil {
				addrs = append(addrs, &net.IPNet{IP: p.Addr().AsSlice(), Mask: net.CIDRMask(p.Bits(), p.Addr().BitLen())})
			}
		}
		out = append(out, netmon.Interface{Interface: n, AltAddrs: addrs})
	}
	return out, nil
}

type Node struct {
	server *tsnet.Server
	host   Host
	target string
	cancel context.CancelFunc
	// restart 는 지금 run만 끝내고 처음부터 다시 하게 한다.
	restart context.CancelFunc
	done    sync.WaitGroup
}

// Start 는 바로 돌아온다. 진행 상황은 host.Event로 알린다.
func Start(dir, hostname, target, defaultInterface string, host Host) *Node {
	os.Setenv("HOME", dir)
	os.Setenv("TMPDIR", dir)
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) { return parseInterfaces(host.Interfaces()) })
	setDefaultInterface(defaultInterface)
	ctx, cancel := context.WithCancel(context.Background())
	n := &Node{host: host, target: target, cancel: cancel, server: &tsnet.Server{
		Dir: dir, Hostname: hostname, UserLogf: func(string, ...any) {}, Logf: func(string, ...any) {},
	}}
	n.done.Add(1)
	go func() {
		defer n.done.Done()
		for wait := 5 * time.Second; ctx.Err() == nil; wait = min(wait*2, 2*time.Minute) {
			began := time.Now()
			if err := n.run(ctx); err != nil && ctx.Err() == nil && !errors.Is(err, context.Canceled) {
				log.Printf("tailnet: %v", err)
				host.Event("error", err.Error())
			}
			if time.Since(began) > 5*time.Minute {
				wait = 5 * time.Second
			}
			select {
			case <-ctx.Done():
			case <-time.After(wait):
			}
		}
	}()
	return n
}

func (n *Node) run(ctx context.Context) error {
	ctx, n.restart = context.WithCancel(ctx)
	defer n.restart()
	n.host.Event("starting", "")
	if err := n.server.Start(); err != nil {
		return err
	}
	lc, err := n.server.LocalClient()
	if err != nil {
		return err
	}
	// 로그인과 Funnel 허용은 사용자가 브라우저에서 한다. 끝날 때까지 상태를 본다.
	last, asked := "", time.Time{}
	tell := func(state, detail string) {
		if last != state+detail {
			last = state + detail
			n.host.Event(state, detail)
		}
	}
	var domain string
	for domain == "" {
		st, err := lc.StatusWithoutPeers(ctx)
		if err != nil {
			return err
		}
		if st.BackendState != "Running" {
			if st.AuthURL != "" {
				tell("login", st.AuthURL)
			}
		} else if ipn.NodeCanFunnel(st.Self) == nil && len(st.CertDomains) > 0 {
			tell("address", "")
			domain = st.CertDomains[0]
			break
		} else if time.Since(asked) > 30*time.Second {
			asked = time.Now()
			if q, err := lc.QueryFeature(ctx, "funnel"); err == nil && q.URL != "" {
				tell("enable", q.URL)
			} else {
				// 로그인은 끝났다. 화면이 로그인 안내에 머물지 않게 바로 알린다.
				tell("address", "")
			}
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(time.Second):
		}
	}
	ln, err := n.server.ListenFunnel("tcp", ":443")
	if err != nil {
		return err
	}
	defer ln.Close()
	stop := context.AfterFunc(ctx, func() { ln.Close() })
	defer stop()
	go n.watch(ctx, lc, domain)
	go func() {
		// 첫 요청이 인증서 발급을 기다리지 않게 미리 받아 둔다.
		for wait := 10 * time.Second; ; wait = min(wait*2, 5*time.Minute) { // 발급 횟수 제한에 걸리지 않게 점점 드물게 한다.
			c, cancel := context.WithTimeout(ctx, 2*time.Minute)
			_, _, err := lc.CertPair(c, domain)
			cancel()
			if ctx.Err() != nil {
				return
			}
			if err == nil {
				tell("check", "https://"+domain)
				return
			}
			tell("address", err.Error())
			select {
			case <-ctx.Done():
				return
			case <-time.After(wait):
			}
		}
	}()
	for {
		c, err := ln.Accept()
		if err != nil {
			if ctx.Err() != nil || errors.Is(err, net.ErrClosed) {
				return ctx.Err()
			}
			return err
		}
		go forward(c, n.target)
	}
}

// watch 는 연결된 뒤에도 로그인이 살아 있는지 본다. 로그인이 끝나면 login 상태로, 다시 로그인하면 check 상태로 알린다.
func (n *Node) watch(ctx context.Context, lc *local.Client, domain string) {
	expiry, out, asked, url := int64(-1), false, time.Time{}, ""
	for {
		select {
		case <-ctx.Done():
			return
		case <-time.After(5 * time.Second):
		}
		st, err := lc.StatusWithoutPeers(ctx)
		if err != nil {
			continue
		}
		if st.BackendState == "NeedsLogin" {
			out = true
			if st.AuthURL == "" && time.Since(asked) > 30*time.Second {
				asked = time.Now()
				lc.StartLoginInteractive(ctx)
			}
			if st.AuthURL != "" && st.AuthURL != url {
				url = st.AuthURL
				n.host.Event("login", url)
			}
			continue
		}
		if st.BackendState != "Running" || st.Self == nil {
			continue
		}
		if out {
			if len(st.CertDomains) == 0 || st.CertDomains[0] != domain {
				// 다른 계정이나 이름으로 로그인해 주소가 바뀌었다. 처음부터 다시 준비한다.
				n.restart()
				return
			}
			out, url = false, ""
			n.host.Event("check", "https://"+domain)
		}
		at := int64(0)
		if st.Self.KeyExpiry != nil && !st.Self.KeyExpiry.IsZero() {
			at = st.Self.KeyExpiry.Unix()
		}
		if at != expiry {
			expiry = at
			n.host.Expiry(at)
		}
	}
}

func forward(c net.Conn, target string) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(60 * time.Second))
	if t, ok := c.(*tls.Conn); ok && t.Handshake() != nil {
		return
	}
	to, err := net.DialTimeout("tcp", target, 5*time.Second)
	if err != nil {
		return
	}
	defer to.Close()
	to.SetDeadline(time.Now().Add(60 * time.Second))
	go func() {
		io.Copy(to, c)
		if t, ok := to.(*net.TCPConn); ok {
			t.CloseWrite()
		}
	}()
	io.Copy(c, to)
}

// NetworkChanged 는 와이파이나 모바일 데이터가 바뀌었을 때 부른다.
func (n *Node) NetworkChanged(defaultInterface string) {
	setDefaultInterface(defaultInterface)
	if m, ok := n.server.Sys().NetMon.GetOK(); ok {
		m.InjectEvent()
	}
}

// Stop 은 노드를 끈다. 로그인 정보는 dir에 남는다.
func (n *Node) Stop() {
	n.cancel()
	n.server.Close()
	n.done.Wait()
}
