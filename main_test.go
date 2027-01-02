package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha1"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"hash/fnv"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"testing"
	"time"
)

// 抓包实测向量：23:34:16 从 ourplay-gw 发往 zsApiServer 的真实请求参数。
// t 是请求侧的随机填充参数，服务端不校验其内容（实测 garbage 也返回 200），不是凭据。
const (
	vecN  = "118553151"
	vecTS = "1795966456"
	vecT  = "qNjo+7Nq9O5x5v/xZS1lYnJzVhndUEZZw9+BJZ0c9a10PddYHr0py/oRKgVyjmOPyi3h+6A1l4jtjUwKeDrF2OE8MefBhG89lBmCv//hjvVwlMfPWLr7wIcGg9uNiTIJ"
	vecS  = 3530228387
)

func TestDjb2MatchesCapture(t *testing.T) {
	got := signToken("1", vecN, "300", vecT, vecTS)
	if got != vecS {
		t.Fatalf("s=%d 期望 %d", got, vecS)
	}
}

func TestPreambleShape(t *testing.T) {
	tk := "t=AAAAAAAA"
	p := preamble("www.gstatic.com", 443, "com.proxima.dfm", "0123456789abcdef", tk)

	want := []byte{
		0xE3, 15,
	}
	want = append(want, []byte("www.gstatic.com")...)
	want = append(want, 0x01, 0xBB) // port 443 BE16
	want = append(want, 34)         // uid 长度
	want = append(want, []byte("com.proxima.dfm:0,0123456789abcdef")...)
	want = append(want, 0x00, byte(len(tk))) // ticket 长度 BE16
	want = append(want, []byte(tk)...)

	if !bytes.Equal(p, want) {
		t.Fatalf("preamble 结构不符\n got=%x\nwant=%x", p, want)
	}
}

func TestEvpBytesToKeyLength(t *testing.T) {
	k := evpBytesToKey([]byte("secret"), 32)
	if len(k) != 32 {
		t.Fatalf("key len=%d", len(k))
	}
}

func TestCollectNodesFindsNested(t *testing.T) {
	tree := map[string]any{
		"a": map[string]any{
			"zsGameNodeList": []any{
				map[string]any{"server": "1.2.3.4", "server_port": float64(30001), "password": "p", "region": "hk"},
			},
		},
		"b": []any{map[string]any{"ip": "5.6.7.8", "port": "443", "key": "k", "nodeRegion": "us"}},
		"c": map[string]any{"server": "1.1.1.1", "port": float64(1)}, // 无密钥，应忽略
	}
	var got []node
	collectNodes(tree, &got)
	if len(got) != 2 {
		t.Fatalf("收到 %d 个节点，期望 2: %+v", len(got), got)
	}
	// collectNodes 递归遍历 map，顺序随机（Go map 迭代顺序不确定）——按内容断言，不按下标。
	var hk, us *node
	for i := range got {
		switch got[i].Host {
		case "1.2.3.4":
			hk = &got[i]
		case "5.6.7.8":
			us = &got[i]
		}
	}
	if hk == nil || hk.Region != "hk" || hk.Port != 30001 {
		t.Fatalf("hk 节点解析错误: %+v", got)
	}
	if us == nil || us.Port != 443 || us.Region != "us" {
		t.Fatalf("us 节点解析错误: %+v", got)
	}
}

func TestFilterByRegion(t *testing.T) {
	nodes := []node{
		{Host: "1.1.1.1", Port: 1, Region: "hk"},
		{Host: "2.2.2.2", Port: 2, Region: "us"},
		{Host: "3.3.3.3", Port: 3, Region: ""},
		{Host: "4.4.4.4", Port: 4, Region: "HK"},
	}
	if got := filterByRegion(nodes, "hk"); len(got) != 2 {
		t.Fatalf("hk 过滤得到 %d 个，期望 2（大小写不敏感）: %+v", len(got), got)
	}
	if got := filterByRegion(nodes, "auto"); len(got) != 4 {
		t.Fatalf("auto 应返回全部 4 个，实际 %d", len(got))
	}
	// 无 region 的节点不能出现在具体地区列表里
	for _, n := range filterByRegion(nodes, "us") {
		if n.Region == "" {
			t.Fatalf("us 过滤混入了无 region 节点: %+v", n)
		}
	}
}

func TestCandidatesPin(t *testing.T) {
	p := &pool{
		region: "us",
		pin:    "1.1.1.1:30001",
		nodes: []node{
			{Host: "1.1.1.1", Port: 30001, Region: "hk"},
			{Host: "2.2.2.2", Port: 30002, Region: "us"},
		},
	}
	got, err := p.candidates()
	if err != nil {
		t.Fatalf("candidates: %v", err)
	}
	// 固定节点优先于地区：手动指定就该用它，不能被 -region 过滤掉
	if len(got) != 1 || got[0].addr() != p.pin {
		t.Fatalf("固定节点应只返回 %s，实际 %+v", p.pin, got)
	}

	p.pin = "9.9.9.9:1"
	if _, err := p.candidates(); err == nil {
		t.Fatal("固定节点不在目录中时应报错")
	}

	// 快照解析出的节点不在实时目录里，但 candidates 仍应返回它（直接用它，不轮询）
	p.pin = "5.5.5.5:1"
	p.pinned = &node{Host: "5.5.5.5", Port: 1, Region: "jp"}
	got, err = p.candidates()
	if err != nil || len(got) != 1 || got[0].addr() != p.pin {
		t.Fatalf("快照固定节点应被返回: %+v err=%v", got, err)
	}
}

func TestNodeSnapshotRoundTrip(t *testing.T) {
	path := filepath.Join(t.TempDir(), "nodes.json")
	nodes := []node{{Host: "1.2.3.4", Port: 30001, Password: "pw", Method: "aes-256-gcm", Region: "hk", ISP: "联通"}}
	if err := writeNodeSnapshot(path, nodes); err != nil {
		t.Fatal(err)
	}
	fi, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if fi.Mode().Perm() != 0o600 {
		t.Fatalf("快照权限 %v，期望 0600", fi.Mode().Perm())
	}
	got, ok := findNodeInFile(path, "1.2.3.4:30001")
	if !ok || got.Password != "pw" || got.Region != "hk" || got.ISP != "联通" {
		t.Fatalf("快照查节点失败: %+v ok=%v", got, ok)
	}
	if _, ok := findNodeInFile(path, "9.9.9.9:1"); ok {
		t.Fatal("不存在的地址不应命中")
	}
}

func TestNodeInfoJSONShape(t *testing.T) {
	b, err := json.Marshal(nodeInfo{Server: "1.2.3.4", Port: 30001, ISP: "联通", Region: "hk", Alive: true, LatencyMS: 42})
	if err != nil {
		t.Fatal(err)
	}
	for _, key := range []string{`"server"`, `"port"`, `"isp"`, `"region"`, `"alive"`, `"latency_ms"`} {
		if !bytes.Contains(b, []byte(key)) {
			t.Fatalf("JSON 缺字段 %s: %s", key, b)
		}
	}
	if bytes.Contains(b, []byte("password")) {
		t.Fatalf("JSON 不得包含密码: %s", b)
	}
}

// 开放监听（非回环）必须要求认证：只有真正的回环地址免认证。
func TestListenIsLoopback(t *testing.T) {
	loopback := []string{"127.0.0.1:1080", "127.1.2.3:1080", "localhost:1080", "[::1]:1080"}
	for _, a := range loopback {
		if !listenIsLoopback(a) {
			t.Errorf("%s 应判定为回环（可免认证）", a)
		}
	}
	open := []string{
		"0.0.0.0:1080", ":1080", "[::]:1080",
		"192.168.1.5:1080", "10.0.0.1:1080", "example.com:1080", "bad-addr",
	}
	for _, a := range open {
		if listenIsLoopback(a) {
			t.Errorf("%s 应判定为对外开放（必须要求 -auth）", a)
		}
	}
}

func TestDefaultListenByOS(t *testing.T) {
	want := "127.0.0.1:1080"
	if runtime.GOOS == "windows" {
		want = "0.0.0.0:1080"
	}
	if got := defaultListen(); got != want {
		t.Fatalf("defaultListen()=%s，期望 %s（GOOS=%s）", got, want, runtime.GOOS)
	}
}

// 建连（dial）超过总预算时必须尽快回 REP 错误，且不影响后续连接被 accept——
// 这是「端口还在 LISTEN 但客户端全部卡死」的回归门。
func TestSocksDialTimeoutDoesNotWedgeServer(t *testing.T) {
	srv := &socksServer{
		handshakeTimeout: time.Second,
		dialTimeout:      200 * time.Millisecond,
		dial: func(ctx context.Context, _ string) (net.Conn, error) {
			<-ctx.Done()
			return nil, ctx.Err()
		},
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go srv.serve(ln)
	addr := ln.Addr().String()

	connect := func() byte {
		c, err := net.DialTimeout("tcp", addr, 2*time.Second)
		if err != nil {
			t.Fatalf("dial: %v", err)
		}
		defer c.Close()
		c.SetDeadline(time.Now().Add(3 * time.Second))
		c.Write([]byte{5, 1, 0})
		hello := make([]byte, 2)
		if _, err := io.ReadFull(c, hello); err != nil {
			t.Fatalf("greeting 无响应: %v", err)
		}
		if hello[0] != 5 || hello[1] != 0 {
			t.Fatalf("greeting 回复异常: %v", hello)
		}
		host := "example.com"
		req := append([]byte{5, 1, 0, 3, byte(len(host))}, []byte(host)...)
		req = append(req, 0, 80)
		c.Write(req)
		rep := make([]byte, 4)
		if _, err := io.ReadFull(c, rep); err != nil {
			t.Fatalf("CONNECT 回复超时: %v", err)
		}
		return rep[1]
	}

	start := time.Now()
	if rep := connect(); rep == 0 {
		t.Fatal("dial 超时应回非 0 REP")
	}
	if took := time.Since(start); took > 2*time.Second {
		t.Fatalf("CONNECT 失败回复耗时 %v，期望 ≤2s（总预算失效）", took)
	}
	if rep := connect(); rep == 0 {
		t.Fatal("第二次连接仍应被 accept 并回非 0 REP")
	}
}

// 验收判据：连→断→再连连续 10 次不退化；保持一条长连接期间，新连接仍能建立。
func TestSocksServerMultiConnAndLongConn(t *testing.T) {
	pipes := make(chan net.Conn, 64)
	srv := &socksServer{
		handshakeTimeout: time.Second,
		dialTimeout:      time.Second,
		dial: func(context.Context, string) (net.Conn, error) {
			server, client := net.Pipe()
			pipes <- client // 保留客户端侧，模拟不主动关闭的长连接
			return server, nil
		},
	}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go srv.serve(ln)
	addr := ln.Addr().String()

	open := func() net.Conn {
		c, err := net.DialTimeout("tcp", addr, 2*time.Second)
		if err != nil {
			t.Fatalf("dial: %v", err)
		}
		c.SetDeadline(time.Now().Add(3 * time.Second))
		c.Write([]byte{5, 1, 0})
		hello := make([]byte, 2)
		if _, err := io.ReadFull(c, hello); err != nil {
			t.Fatalf("greeting 无响应: %v", err)
		}
		host := "example.com"
		req := append([]byte{5, 1, 0, 3, byte(len(host))}, []byte(host)...)
		req = append(req, 0, 80)
		c.Write(req)
		rep := make([]byte, 4)
		if _, err := io.ReadFull(c, rep); err != nil {
			t.Fatalf("CONNECT 回复超时: %v", err)
		}
		if rep[1] != 0 {
			t.Fatalf("CONNECT 应成功，REP=%d", rep[1])
		}
		c.SetDeadline(time.Time{})
		return c
	}

	for i := 0; i < 10; i++ {
		open().Close()
	}
	longLived := open()
	defer longLived.Close()
	for i := 0; i < 5; i++ {
		open().Close()
	}
	close(pipes)
	for p := range pipes {
		p.Close()
	}
}

// 长连接空闲超时必须回收（上游静默丢包时释放 fd，让客户端重连）。
func TestRelayIdleTimeoutReclaims(t *testing.T) {
	old := relayIdleTimeout
	relayIdleTimeout = 120 * time.Millisecond
	defer func() { relayIdleTimeout = old }()

	aServer, aClient := net.Pipe()
	bServer, bClient := net.Pipe()
	defer aClient.Close()
	defer bClient.Close()
	go relay(aServer, bServer)

	aClient.SetReadDeadline(time.Now().Add(2 * time.Second))
	if _, err := aClient.Read(make([]byte, 1)); err == nil {
		t.Fatal("空闲连接应被回收")
	}
}

// relay 只能在 src 读尽后做一次半关闭（CloseWrite）；逐块调用会过早发 FIN，导致后续写入全部失败。
// net.Pipe 不支持 CloseWrite，这里必须用真实 TCP 连接，否则该类 bug 会被类型断言失败掩盖。
// 分两轮读写是为了避免 TCP 把多次写入合并成一次读取，从而掩盖 bug。
func TestRelayForwardsAllChunksThenHalfClose(t *testing.T) {
	lnA, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer lnA.Close()
	lnB, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer lnB.Close()

	peerA, err := net.Dial("tcp", lnA.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer peerA.Close()
	aEnd, err := lnA.Accept()
	if err != nil {
		t.Fatal(err)
	}
	peerB, err := net.Dial("tcp", lnB.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer peerB.Close()
	bEnd, err := lnB.Accept()
	if err != nil {
		t.Fatal(err)
	}

	go relay(aEnd, bEnd)

	buf := make([]byte, 64)
	// 第一轮：验证数据能从 a 转发到 b。
	if _, err := peerA.Write([]byte("round-1")); err != nil {
		t.Fatal(err)
	}
	peerB.SetReadDeadline(time.Now().Add(2 * time.Second))
	n, err := peerB.Read(buf)
	if err != nil || string(buf[:n]) != "round-1" {
		t.Fatalf("第一轮失败: got %q err %v", buf[:n], err)
	}

	// 第二轮：若 relay 在第一轮后就错误地半关闭（CloseWrite），这里会收到 EOF 而不是数据。
	if _, err := peerA.Write([]byte("round-2")); err != nil {
		t.Fatal(err)
	}
	peerB.SetReadDeadline(time.Now().Add(2 * time.Second))
	n, err = peerB.Read(buf)
	if err != nil {
		t.Fatalf("第二轮应仍可读（relay 过早半关闭）: err %v", err)
	}
	if string(buf[:n]) != "round-2" {
		t.Fatalf("第二轮数据不符: got %q", buf[:n])
	}
}

// 节点切换后应主动断开旧隧道（否则长连接一直挂在失效节点上）。
func TestPoolDropTunnelsOnNodeChange(t *testing.T) {
	p := &pool{tunnels: map[net.Conn]struct{}{}}
	c1, c2 := net.Pipe()
	defer c2.Close()
	p.trackTunnel(c1)

	same := node{Host: "1.1.1.1", Port: 1}
	p.dropTunnelsIfChanged(same, same)
	c2.SetReadDeadline(time.Now().Add(80 * time.Millisecond))
	if _, err := c2.Read(make([]byte, 1)); !errors.Is(err, os.ErrDeadlineExceeded) {
		t.Fatalf("同节点不应断开隧道，got %v", err)
	}

	p.dropTunnelsIfChanged(same, node{Host: "2.2.2.2", Port: 2})
	c2.SetReadDeadline(time.Now().Add(time.Second))
	if _, err := c2.Read(make([]byte, 1)); !errors.Is(err, io.EOF) {
		t.Fatalf("节点切换应断开隧道，got %v", err)
	}
}

// TestSSRekeyAtFrameLimit 证明「每 0x3FFF 帧换 salt/子密钥」在读写两侧都成立：
// 把两侧计数逼到边界前一帧，再各写/读一次，跨越边界后仍能正确解密。
// 若不变量被破坏（不 rekey），第二次读取会因为 nonce/密钥不匹配而报 zs 读帧错误。
func TestSSRekeyAtFrameLimit(t *testing.T) {
	// 必须用真实 TCP：net.Pipe 无缓冲，两个 newSSConn 都会先写 salt，
	// 彼此等对方读取 → 死锁。
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()
	type res struct {
		c   net.Conn
		err error
	}
	ch := make(chan res, 1)
	go func() {
		c, err := ln.Accept()
		ch <- res{c, err}
	}()
	c1, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	accepted := <-ch
	if accepted.err != nil {
		t.Fatalf("accept: %v", accepted.err)
	}
	c2 := accepted.c
	defer c1.Close()
	defer c2.Close()

	cli, err := newSSConn(c1, "test-password")
	if err != nil {
		t.Fatalf("cli newSSConn: %v", err)
	}
	srv, err := newSSConn(c2, "test-password")
	if err != nil {
		t.Fatalf("srv newSSConn: %v", err)
	}
	// 逼到边界：下一次写完/读完即触发 rekey
	cli.wcount = chunkMax - 1
	srv.rcount = chunkMax - 1

	done := make(chan struct{})
	go func() {
		defer close(done)
		cli.Write([]byte("A")) // 触发边界 + 换钥
		cli.Write([]byte("B")) // 换钥后必须仍可解密
	}()

	got := make([]byte, 2)
	for i := 0; i < 2; i++ {
		n, err := srv.Read(got[i:])
		if err != nil {
			t.Fatalf("第 %d 次读取失败（rekey 后解密应成功）: %v", i+1, err)
		}
		if n != 1 {
			t.Fatalf("第 %d 次读取 %d 字节，期望 1", i+1, n)
		}
	}
	if string(got) != "AB" {
		t.Fatalf("内容错误: %q", string(got))
	}
	// 写计数在 Write 返回后才自增：必须等写协程收尾，否则会读到上一轮的 0（曾偶发失败）
	<-done
	if cli.wcount != 1 {
		t.Fatalf("写计数应在新密钥上重新累计为 1，实际 %d", cli.wcount)
	}
	if srv.rcount != 1 {
		t.Fatalf("读计数应在新密钥上重新累计为 1，实际 %d", srv.rcount)
	}
}

// TestParseCustomURI 证明 ss:// 与 trojan:// 两种自定义节点链接都能正确解析。
func TestParseCustomURI(t *testing.T) {
	// ss://base64(aes-256-gcm:pass)@1.2.3.4:443#hk
	raw := base64RawURL("aes-256-gcm:secret")
	n, err := parseCustomNode("ss://" + raw + "@1.2.3.4:443#%E9%A6%99%E6%B8%AF")
	if err != nil {
		t.Fatalf("ss 解析失败: %v", err)
	}
	if n.Protocol != "ss" || n.Host != "1.2.3.4" || n.Port != 443 {
		t.Fatalf("ss 字段错误: %+v", n)
	}
	if n.Password != "secret" || n.Method != "aes-256-gcm" {
		t.Fatalf("ss 凭据错误: %+v", n)
	}
	if n.Name != "香港" {
		t.Fatalf("ss 名称未 URL 解码: %q", n.Name)
	}

	// trojan://password@example.com:443?sni=t.example.com&allowInsecure=1#jp
	tn, err := parseCustomNode("trojan://pw%40x@example.com:443?sni=t.example.com&allowInsecure=1#jp")
	if err != nil {
		t.Fatalf("trojan 解析失败: %v", err)
	}
	if tn.Protocol != "trojan" || tn.Host != "example.com" || tn.Port != 443 {
		t.Fatalf("trojan 字段错误: %+v", tn)
	}
	if tn.Password != "pw@x" {
		t.Fatalf("trojan 密码未 URL 解码: %q", tn.Password)
	}
	if tn.SNI != "t.example.com" || !tn.Insecure {
		t.Fatalf("trojan sni/insecure 错误: %+v", tn)
	}
}

func base64RawURL(s string) string {
	const table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
	var out []byte
	data := []byte(s)
	for i := 0; i < len(data); i += 3 {
		var chunk [3]byte
		n := copy(chunk[:], data[i:])
		out = append(out, table[chunk[0]>>2])
		out = append(out, table[(chunk[0]&0x03)<<4|chunk[1]>>4])
		if n > 1 {
			out = append(out, table[(chunk[1]&0x0F)<<2|chunk[2]>>6])
		}
		if n > 2 {
			out = append(out, table[chunk[2]&0x3F])
		}
	}
	return string(out)
}

// cmd=5（hev-socks5-tunnel 的 UDP-in-TCP 扩展）：
// 请求头后回标准 SOCKS5 应答，随后同一条 TCP 流上收发 [datlen][hdrlen][addr][data] 帧。
func TestUDPInTCPFraming(t *testing.T) {
	nodeConn, err := net.ListenUDP("udp", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer nodeConn.Close()
	const password = "test-pass"
	key := evpBytesToKey([]byte(password), 32)

	got := make(chan string, 1)
	go func() {
		buf := make([]byte, 64*1024)
		n, from, err := nodeConn.ReadFromUDP(buf)
		if err != nil {
			return
		}
		dec, err := ssUDPDecrypt(key, buf[:n])
		if err != nil {
			got <- "decrypt error: " + err.Error()
			return
		}
		target, data, _, err := parseAddrPrefix(dec)
		if err != nil {
			got <- "parse error: " + err.Error()
			return
		}
		got <- target + "|" + string(data)
		resp, err := ssUDPEncrypt(key, []byte("pong"))
		if err != nil {
			return
		}
		_, _ = nodeConn.WriteToUDP(resp, from)
	}()

	p := &pool{}
	_, portStr, _ := net.SplitHostPort(nodeConn.LocalAddr().String())
	port, _ := strconv.Atoi(portStr)
	p.setCustom(node{Host: "127.0.0.1", Port: port, Password: password, Protocol: "ss"})

	srv := &socksServer{pool: p, handshakeTimeout: time.Second, dialTimeout: time.Second}
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go srv.serve(ln)

	c, err := net.DialTimeout("tcp", ln.Addr().String(), 2*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(5 * time.Second))

	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		t.Fatal(err)
	}
	hello := make([]byte, 2)
	if _, err := io.ReadFull(c, hello); err != nil || hello[1] != 0 {
		t.Fatalf("greeting: %v %v", hello, err)
	}
	// cmd=5 请求：ATYP=1, 0.0.0.0:0（hev 客户端固定填零地址）
	if _, err := c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		t.Fatal(err)
	}
	rep := make([]byte, 10)
	if _, err := io.ReadFull(c, rep); err != nil {
		t.Fatalf("cmd=5 reply: %v", err)
	}
	if rep[0] != 5 || rep[1] != 0 {
		t.Fatalf("cmd=5 reply 应为成功: %v", rep)
	}

	addr, err := encodeAddr("1.2.3.4:53")
	if err != nil {
		t.Fatal(err)
	}
	payload := []byte("ping")
	frame := []byte{0, byte(len(payload)), byte(3 + len(addr))}
	frame = append(frame, addr...)
	frame = append(frame, payload...)
	if _, err := c.Write(frame); err != nil {
		t.Fatal(err)
	}

	var pre [3]byte
	if _, err := io.ReadFull(c, pre[:]); err != nil {
		t.Fatalf("回包前缀: %v", err)
	}
	datlen := int(pre[0])<<8 | int(pre[1])
	hdrlen := int(pre[2])
	if hdrlen != 3+len(addr) {
		t.Fatalf("回包 hdrlen=%d，期望 %d", hdrlen, 3+len(addr))
	}
	rest := make([]byte, hdrlen-3+datlen)
	if _, err := io.ReadFull(c, rest); err != nil {
		t.Fatalf("回包体: %v", err)
	}
	if string(rest[hdrlen-3:]) != "pong" {
		t.Fatalf("回包数据=%q，期望 pong", rest[hdrlen-3:])
	}

	select {
	case s := <-got:
		if s != "1.2.3.4:53|ping" {
			t.Fatalf("节点收到=%q", s)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("节点未收到 UDP 数据报")
	}
}

// v2ray-core 的 KDF 测试向量（proxy/vmess/aead/kdf_test.go）。
func TestVmessKDFVector(t *testing.T) {
	got := vmessKDF([]byte("Demo Key for KDF Value Test"),
		"Demo Path for KDF Value Test", "Demo Path for KDF Value Test2", "Demo Path for KDF Value Test3")
	want := "53e9d7e1bd7bd25022b71ead07d8a596efc8a845c7888652fd684b4903dc8892"
	if hex.EncodeToString(got) != want {
		t.Fatalf("KDF=%x want=%s", got, want)
	}
}

// vmess://base64(JSON) 解析。
func TestParseVmessURI(t *testing.T) {
	raw := `{"v":"2","ps":"n1","add":"1.2.3.4","port":"443","id":"b831381d-6324-4d53-ad4f-8cda48b30811","aid":"0","scy":"auto","net":"tcp","tls":"tls","sni":"example.com"}`
	uri := "vmess://" + base64StdEncode(raw)
	n, err := parseVmessURI(uri)
	if err != nil {
		t.Fatal(err)
	}
	if n.Host != "1.2.3.4" || n.Port != 443 || n.Protocol != "vmess" || n.Password != "b831381d-6324-4d53-ad4f-8cda48b30811" {
		t.Fatalf("解析结果不对: %+v", n)
	}
	if !n.TLS || n.SNI != "example.com" || n.Net != "tcp" || n.Scy != "auto" || n.Aid != 0 {
		t.Fatalf("参数不对: %+v", n)
	}
}

func base64StdEncode(s string) string {
	return base64.StdEncoding.EncodeToString([]byte(s))
}

// VMess AEAD 握手 + chunk 流往返：假服务端按协议解开请求头、回响应头，再收发一个 chunk。
func TestVmessDialRoundTrip(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()

	const uuidStr = "b831381d-6324-4d53-ad4f-8cda48b30811"
	uuid, _ := parseVmessUUID(uuidStr)
	cmdKey := vmessCmdKey(uuid)

	srvErr := make(chan error, 1)
	go func() {
		c, err := ln.Accept()
		if err != nil {
			srvErr <- err
			return
		}
		defer c.Close()
		var authID [16]byte
		if _, err := io.ReadFull(c, authID[:]); err != nil {
			srvErr <- err
			return
		}
		var encLen [18]byte
		if _, err := io.ReadFull(c, encLen[:]); err != nil {
			srvErr <- err
			return
		}
		var nonce [8]byte
		if _, err := io.ReadFull(c, nonce[:]); err != nil {
			srvErr <- err
			return
		}
		lenGCM, _ := vmessGCM(vmessKDF16(cmdKey, vmessHeaderLenKeySalt, string(authID[:]), string(nonce[:])))
		lenIV := vmessKDF(cmdKey, vmessHeaderLenIVSalt, string(authID[:]), string(nonce[:]))[:12]
		decLen, err := lenGCM.Open(nil, lenIV, encLen[:], authID[:])
		if err != nil {
			srvErr <- err
			return
		}
		length := int(binary.BigEndian.Uint16(decLen))
		hdrGCM, _ := vmessGCM(vmessKDF16(cmdKey, vmessHeaderKeySalt, string(authID[:]), string(nonce[:])))
		hdrIV := vmessKDF(cmdKey, vmessHeaderIVSalt, string(authID[:]), string(nonce[:]))[:12]
		encHdr := make([]byte, length+16)
		if _, err := io.ReadFull(c, encHdr); err != nil {
			srvErr <- err
			return
		}
		hdr, err := hdrGCM.Open(nil, hdrIV, encHdr, authID[:])
		if err != nil {
			srvErr <- err
			return
		}
		if len(hdr) < 40 || hdr[0] != 0x01 {
			srvErr <- errors.New("bad header")
			return
		}
		// fnv1a32 校验
		h := fnv.New32a()
		_, _ = h.Write(hdr[:len(hdr)-4])
		if binary.BigEndian.Uint32(hdr[len(hdr)-4:]) != h.Sum32() {
			srvErr <- errors.New("fnv mismatch")
			return
		}
		reqIV := hdr[1:17]
		reqKey := hdr[17:33]
		respHdr := hdr[33]
		security := hdr[35] & 0x0f
		if security != vmessSecAES128GCM {
			srvErr <- errors.New("unexpected security")
			return
		}
		// 目标地址：端口(2) + ATYP + ADDR（VMess 是 PortThenAddress，ATYP 2=域名）
		if binary.BigEndian.Uint16(hdr[38:40]) != 80 || hdr[40] != 2 || int(hdr[41]) != len("example.com") || string(hdr[42:42+len("example.com")]) != "example.com" {
			srvErr <- errors.New("bad target addr")
			return
		}
		// 响应头
		rk := sha256.Sum256(reqKey)
		rv := sha256.Sum256(reqIV)
		respKey := rk[:16]
		respIV := rv[:16]
		plainResp := []byte{respHdr, 0, 0, 0}
		lg, _ := vmessGCM(vmessKDF16(respKey, vmessRespLenKeySalt))
		liv := vmessKDF(respIV, vmessRespLenIVSalt)[:12]
		var lb [2]byte
		binary.BigEndian.PutUint16(lb[:], uint16(len(plainResp)))
		if _, err := c.Write(lg.Seal(nil, liv, lb[:], nil)); err != nil {
			srvErr <- err
			return
		}
		pg, _ := vmessGCM(vmessKDF16(respKey, vmessRespHeaderKeySalt))
		piv := vmessKDF(respIV, vmessRespHeaderIVSalt)[:12]
		if _, err := c.Write(pg.Seal(nil, piv, plainResp, nil)); err != nil {
			srvErr <- err
			return
		}
		// 读请求 chunk
		var clb [2]byte
		if _, err := io.ReadFull(c, clb[:]); err != nil {
			srvErr <- err
			return
		}
		ct := make([]byte, int(binary.BigEndian.Uint16(clb[:])))
		if _, err := io.ReadFull(c, ct); err != nil {
			srvErr <- err
			return
		}
		qg, _ := vmessGCM(reqKey)
		got, err := qg.Open(nil, vmessChunkNonce(reqIV, 0), ct, nil)
		if err != nil {
			srvErr <- err
			return
		}
		if string(got) != "ping" {
			srvErr <- errors.New("unexpected payload: " + string(got))
			return
		}
		// 回响应 chunk + EOF chunk
		rg, _ := vmessGCM(respKey)
		out := rg.Seal(nil, vmessChunkNonce(respIV, 0), []byte("pong"), nil)
		binary.BigEndian.PutUint16(lb[:], uint16(len(out)))
		_, _ = c.Write(lb[:])
		_, _ = c.Write(out)
		ef := rg.Seal(nil, vmessChunkNonce(respIV, 1), nil, nil)
		binary.BigEndian.PutUint16(lb[:], uint16(len(ef)))
		_, _ = c.Write(lb[:])
		_, _ = c.Write(ef)
		srvErr <- nil
	}()

	_, portStr, _ := net.SplitHostPort(ln.Addr().String())
	port, _ := strconv.Atoi(portStr)
	n := node{Host: "127.0.0.1", Port: port, Password: uuidStr, Protocol: "vmess", Scy: "aes-128-gcm"}

	conn, err := dialVmess(context.Background(), n, "example.com:80")
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	if _, err := conn.Write([]byte("ping")); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 16)
	rn, err := conn.Read(buf)
	if err != nil || string(buf[:rn]) != "pong" {
		t.Fatalf("read=%q err=%v", buf[:rn], err)
	}
	if _, err := conn.Read(buf); err != io.EOF {
		t.Fatalf("期望 EOF，得到 %v", err)
	}
	if err := <-srvErr; err != nil {
		t.Fatalf("服务端: %v", err)
	}
}

// WebSocket 传输：握手升级 + 掩码二进制帧往返。
func TestWSDialAndEcho(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		defer c.Close()
		br := bufio.NewReader(c)
		req, err := http.ReadRequest(br)
		if err != nil {
			return
		}
		key := req.Header.Get("Sec-WebSocket-Key")
		h := sha1.Sum([]byte(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"))
		accept := base64.StdEncoding.EncodeToString(h[:])
		_, _ = c.Write([]byte("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n"))
		// 读一个掩码客户端帧（短长度）
		var fh [2]byte
		if _, err := io.ReadFull(br, fh[:]); err != nil {
			return
		}
		ln2 := int(fh[1] & 0x7f)
		var mk [4]byte
		if _, err := io.ReadFull(br, mk[:]); err != nil {
			return
		}
		payload := make([]byte, ln2)
		if _, err := io.ReadFull(br, payload); err != nil {
			return
		}
		for i := range payload {
			payload[i] ^= mk[i%4]
		}
		// 回未掩码二进制帧
		_, _ = c.Write([]byte{0x82, byte(len(payload))})
		_, _ = c.Write(payload)
	}()

	raw, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	ws, err := dialWS(raw, "example.com", "/ws")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := ws.Write([]byte("hello-ws")); err != nil {
		t.Fatal(err)
	}
	buf := make([]byte, 32)
	n, err := ws.Read(buf)
	if err != nil || string(buf[:n]) != "hello-ws" {
		t.Fatalf("read=%q err=%v", buf[:n], err)
	}
}

// 受保护出口代理的会话密钥：内核必须先出示密钥，否则代理拒绝。
func TestDialTCPProxyRequiresToken(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()

	const token = "s3cr3t-token"
	done := make(chan string, 1)
	go func() {
		c, err := ln.Accept()
		if err != nil {
			done <- "accept: " + err.Error()
			return
		}
		defer c.Close()
		br := bufio.NewReader(c)
		auth, err := br.ReadString('\n')
		if err != nil {
			done <- "read auth: " + err.Error()
			return
		}
		if strings.TrimSpace(auth) != "AUTH "+token {
			c.Write([]byte("ERR auth\n"))
			done <- "bad auth: " + strings.TrimSpace(auth)
			return
		}
		c.Write([]byte("OK\n"))
		conn, err := br.ReadString('\n')
		if err != nil {
			done <- "read connect: " + err.Error()
			return
		}
		c.Write([]byte("OK\n"))
		done <- strings.TrimSpace(conn)
	}()

	oldProxy, oldToken := upstreamProxy, upstreamProxyToken
	upstreamProxy = ln.Addr().String()
	upstreamProxyToken = token
	defer func() { upstreamProxy, upstreamProxyToken = oldProxy, oldToken }()

	conn, err := dialTCP(context.Background(), "example.com:443")
	if err != nil {
		t.Fatalf("dialTCP: %v", err)
	}
	conn.Close()
	got := <-done
	if got != "CONNECT example.com:443" {
		t.Fatalf("代理看到的请求=%q，期望 CONNECT example.com:443", got)
	}
}

// 没有密钥时，代理会拒绝（不回 OK），内核必须报错而不是把流量发出去。
func TestDialTCPProxyRejectsWithoutToken(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()
	go func() {
		c, err := ln.Accept()
		if err != nil {
			return
		}
		defer c.Close()
		br := bufio.NewReader(c)
		if _, err := br.ReadString('\n'); err != nil {
			return
		}
		c.Write([]byte("ERR auth\n"))
	}()

	oldProxy, oldToken := upstreamProxy, upstreamProxyToken
	upstreamProxy = ln.Addr().String()
	upstreamProxyToken = "right-token"
	defer func() { upstreamProxy, upstreamProxyToken = oldProxy, oldToken }()

	conn, err := dialTCP(context.Background(), "example.com:443")
	if err == nil {
		conn.Close()
		t.Fatal("期望认证失败，实际连上了")
	}
	if !strings.Contains(err.Error(), "拒绝") {
		t.Fatalf("错误信息=%v，期望包含「拒绝」", err)
	}
}

// 直连失败必须回落到隧道：分流规则命中国内 IP 时，直连只是优化，
// 连不上不能把用户的请求直接判死。
func TestDirectFallsBackToTunnel(t *testing.T) {
	// 一个只会拒绝连接的假代理，模拟受保护出口代理直连超时
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()
	go func() {
		for {
			c, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				br := bufio.NewReader(c)
				if _, err := br.ReadString('\n'); err != nil {
					return
				}
				c.Write([]byte("ERR timeout\n"))
			}(c)
		}
	}()

	oldProxy, oldToken := upstreamProxy, upstreamProxyToken
	upstreamProxy = ln.Addr().String()
	upstreamProxyToken = "token"
	defer func() { upstreamProxy, upstreamProxyToken = oldProxy, oldToken }()

	// 规则把目标判成直连
	rt, err := loadRouteTable("", false)
	if err != nil {
		t.Fatalf("loadRouteTable: %v", err)
	}
	_, ipnet, _ := net.ParseCIDR("1.2.3.0/24")
	rt.rules = []routeRule{{net: ipnet, action: actionDirect}}
	p := &pool{routes: rt, http: &http.Client{Timeout: 100 * time.Millisecond}}

	ctx, cancel := context.WithTimeout(context.Background(), 200*time.Millisecond)
	defer cancel()
	_, err = p.dialTunnel(ctx, "1.2.3.4:443")
	if err == nil {
		t.Fatal("期望失败（没有可用节点），实际成功了")
	}
	if strings.Contains(err.Error(), "本地出口代理拒绝") {
		t.Fatalf("直连失败被直接返回给了调用方，没有回落隧道: %v", err)
	}
}
