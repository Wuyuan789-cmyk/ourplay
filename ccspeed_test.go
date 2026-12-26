package main

import (
	"bytes"
	"context"
	"net"
	"testing"
)

// connect 帧布局对齐 ccspeed sendConnect：首字节 0x0a|n<<4，第 5 字节为 9 位 id 长度，
// 尾部是目标 IPv4 + 大端端口。
func TestCcConnectFrameLayout(t *testing.T) {
	ip := net.IPv4(1, 1, 1, 1)
	frame := ccConnectFrame("TESTID001", ip, 443)
	if len(frame) != 5+9+4+8+4+2 {
		t.Fatalf("frame len = %d, want %d", len(frame), 5+9+4+8+4+2)
	}
	if frame[0]&0x0f != 0x0a {
		t.Errorf("low nibble = 0x%x, want 0x0a", frame[0]&0x0f)
	}
	if frame[4] != 9 || string(frame[5:14]) != "TESTID001" {
		t.Errorf("id 编码不对: % x", frame[4:14])
	}
	if !bytes.Equal(frame[len(frame)-6:len(frame)-2], []byte{1, 1, 1, 1}) {
		t.Errorf("IPv4 位置不对: % x", frame[len(frame)-6:])
	}
	if frame[len(frame)-2] != 0x01 || frame[len(frame)-1] != 0xbb {
		t.Errorf("端口不是大端 443: % x", frame[len(frame)-2:])
	}
	// w9 低字节在高位（小端写入）
	if ccConnectFrame(string(make([]byte, 9)), ip, 443) == nil {
		t.Fatal("9 字节 id 帧为 nil")
	}
}

func TestCcXorRoundTrip(t *testing.T) {
	b := []byte("hello xor tunnel")
	ccXor(b)
	if bytes.Equal(b, []byte("hello xor tunnel")) {
		t.Fatal("ccXor 未改变数据")
	}
	ccXor(b)
	if string(b) != "hello xor tunnel" {
		t.Fatalf("ccXor 两次未还原: %q", b)
	}
}

func TestCcUDPFrameRoundTrip(t *testing.T) {
	payload := []byte("dns-ish payload")
	raw := ccUDPFrame(1234, net.IPv4(8, 8, 8, 8), 53, payload)
	if len(raw) != 14+len(payload) {
		t.Fatalf("udp frame len = %d", len(raw))
	}
	// ccUDPFrame 返回的就是线上 XOR 过的帧；ccUDPFrameParse 自己会先 XOR 还原
	ip, port, got, ok := ccUDPFrameParse(raw)
	if !ok || !ip.Equal(net.IPv4(8, 8, 8, 8)) || port != 53 || string(got) != string(payload) {
		t.Fatalf("解析结果不对: ip=%v port=%d ok=%v payload=%q", ip, port, ok, got)
	}
	if _, _, _, ok := ccUDPFrameParse([]byte{1, 2, 3}); ok {
		t.Fatal("短包不应解析成功")
	}
}

func TestCcRegionCandidates(t *testing.T) {
	ccNodes = ccFallbackNodes
	hk := ccRegionCandidates("hk")
	if len(hk) == 0 {
		t.Fatal("hk 候选为空")
	}
	for _, n := range hk {
		if n.Region != "hk" {
			t.Errorf("hk 区混入 %s", n.Region)
		}
	}
	if all := ccRegionCandidates("auto"); len(all) != len(ccFallbackNodes) {
		t.Errorf("auto 应返回全部 %d 节点，得到 %d", len(ccFallbackNodes), len(all))
	}
	if none := ccRegionCandidates("tw"); len(none) != 0 {
		t.Errorf("CC 池无 tw 节点，却返回 %d 个", len(none))
	}
}

// -node 固定节点在 CC 池内时只用该节点；不在池内时回落地区候选。
func TestCcCandidatesPin(t *testing.T) {
	ccNodes = ccFallbackNodes
	p := &pool{region: "hk", pin: "122.13.18.70:8001"}
	c := p.ccCandidates()
	if len(c) == 0 || c[0].Host != "122.13.18.70" {
		t.Fatalf("pin 未排在首位: %v", c)
	}
	if len(c) != len(ccRegionCandidates("hk")) {
		t.Fatalf("pin 后应回退同区候选，got %d", len(c))
	}
	seen := map[string]bool{}
	for _, n := range c {
		if seen[n.addr()] {
			t.Fatalf("候选重复: %s", n.addr())
		}
		seen[n.addr()] = true
	}
	p.pin = "10.0.0.1:1"
	if c := p.ccCandidates(); len(c) == 0 || c[0].Host == "10.0.0.1" {
		t.Fatalf("池外 pin 应回落地区候选: %v", c)
	}
}

type stubWriteConn struct {
	net.Conn
	got   []byte
	limit int
}

func (s *stubWriteConn) Write(p []byte) (int, error) {
	n := len(p)
	if s.limit > 0 && n > s.limit {
		n = s.limit
	}
	s.got = append(s.got, p[:n]...)
	return n, nil
}

// 就地异或写：整包一次 XOR 发出；短写时未发出的部分恢复原样，重试不会被二次异或。
func TestCcConnWriteInPlacePartial(t *testing.T) {
	orig := []byte("hello xor tunnel")
	want := append([]byte(nil), orig...)
	ccXor(want)
	q := append([]byte(nil), orig...)
	st := &stubWriteConn{limit: 5}
	c := ccConn{Conn: st}
	n, err := c.Write(q)
	if err != nil || n != 5 {
		t.Fatalf("first write n=%d err=%v", n, err)
	}
	if !bytes.Equal(st.got, want[:5]) {
		t.Fatalf("written = % x, want % x", st.got, want[:5])
	}
	if !bytes.Equal(q[n:], orig[n:]) {
		t.Fatalf("tail not restored: %q", q[n:])
	}
	st.limit = 0
	n2, err := c.Write(q[n:])
	if err != nil || n2 != len(q)-5 {
		t.Fatalf("retry n=%d err=%v", n2, err)
	}
	if !bytes.Equal(st.got, want) {
		t.Fatalf("total = % x, want % x", st.got, want)
	}
}

func TestCcResolveIPv4Literal(t *testing.T) {
	ip, err := ccResolveIPv4(context.Background(), "1.2.3.4")
	if err != nil || !ip.Equal(net.IPv4(1, 2, 3, 4)) {
		t.Fatalf("literal resolve: %v %v", ip, err)
	}
	if _, err := ccResolveIPv4(context.Background(), "::1"); err == nil {
		t.Fatal("IPv6 literal should be rejected (frame only carries IPv4)")
	}
}
