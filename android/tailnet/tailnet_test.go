package tailnet

import "testing"

func TestParseInterfaces(t *testing.T) {
	got, err := parseInterfaces(`[{"name":"wlan0","index":3,"mtu":1500,"up":true,"addrs":["192.168.0.7/24","fe80::1/64","bad"]},{"name":"lo","index":1,"loop":true,"addrs":[]}]`)
	if err != nil || len(got) != 2 {
		t.Fatal(got, err)
	}
	a, _ := got[0].Addrs()
	if len(a) != 2 || a[0].String() != "192.168.0.7/24" || !got[0].IsUp() || !got[1].IsLoopback() || got[1].AltAddrs == nil {
		t.Fatal(got, a)
	}
}
