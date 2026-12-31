package main

// ccspeed 官方源：内置公共节点池 + XOR 混淆隧道（协议自 callacat/ccspeed）。
//
// 与 zs 隧道（SS AEAD + preamble）完全不同：节点是「公共的」纯 TCP 端口，
// 连上后整个流按字节 XOR(0x41) 混淆；TCP 先发一帧带随机字节的 connect 头
// （内嵌 9 位隧道 ID 与目标 IPv4），此后双向 XOR 中继；UDP 是 14 字节头
// （assoc + 目标 IPv4 + 双端口字段）+ 载荷的 XOR 数据报，DNS 需走 TCP 隧道。
// 这些节点不需要凭据与取票，作为第二个「官方源」随包内置。

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/binary"
	"errors"
	"fmt"
	"log"
	mrand "math/rand/v2"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"
)

const ccXorKey = 0x41

// ccFallbackNodes 内置公共节点（ccspeed 实测名单）：地区与出口见名字。
var ccFallbackNodes = []node{
	{Host: "106.75.13.238", Port: 8012, Region: "jp", ISP: "CC", Name: "日本东京-CC", Protocol: "cc"},
	{Host: "116.63.208.114", Port: 8012, Region: "jp", ISP: "CC", Name: "日本东京-CC2", Protocol: "cc"},
	{Host: "106.75.225.124", Port: 9007, Region: "kr", ISP: "CC", Name: "韩国首尔-CC", Protocol: "cc"},
	{Host: "106.75.225.124", Port: 9017, Region: "kr", ISP: "CC", Name: "韩国首尔-CC2", Protocol: "cc"},
	{Host: "116.63.208.114", Port: 8081, Region: "us", ISP: "CC", Name: "美国洛杉矶-CC", Protocol: "cc"},
	{Host: "116.63.208.114", Port: 8084, Region: "us", ISP: "CC", Name: "美国洛杉矶-CC2", Protocol: "cc"},
	{Host: "106.75.13.238", Port: 12120, Region: "eu", ISP: "CC", Name: "德国法兰克福-CC", Protocol: "cc"},
	{Host: "122.13.18.70", Port: 8001, Region: "hk", ISP: "CC", Name: "香港-CC", Protocol: "cc"},
	{Host: "125.94.47.254", Port: 9015, Region: "hk", ISP: "CC", Name: "香港-CC2", Protocol: "cc"},
	{Host: "125.94.47.254", Port: 9013, Region: "sea", ISP: "CC", Name: "新加坡-CC", Protocol: "cc"},
	{Host: "106.75.178.18", Port: 13130, Region: "hk", ISP: "CC", Name: "香港旺角-CC", Protocol: "cc"},
	{Host: "36.134.176.4", Port: 7038, Region: "cn", ISP: "CC", Name: "国内直连-CC", Protocol: "cc"},
}

// ccNodes 内置源启用与否与候选（由 -ccnodes 开关写入）。
var ccNodes []node

// ccEnabled 内置源是否为当前源：置位后内核不再登录/取目录/取票。
var ccEnabled bool

func setCcNodes(enable bool) {
	ccEnabled = enable
	if enable {
		ccNodes = ccFallbackNodes
	}
}

// ccRegionCandidates 按 -region 过滤内置节点；auto/空 = 全部。
func ccRegionCandidates(region string) []node {
	if region == "" || region == "auto" {
		return ccNodes
	}
	var out []node
	for _, w := range strings.Split(strings.ToLower(region), ",") {
		w = strings.TrimSpace(w)
		for _, n := range ccNodes {
			if w == n.Region {
				out = append(out, n)
			}
		}
	}
	return out
}

// ccDialNode 并发测速选最快节点（TCP 握手 RTT，死节点自然跳过）。
func ccDialNode(ctx context.Context, nodes []node, timeout time.Duration) (net.Conn, node, error) {
	if len(nodes) == 0 {
		return nil, node{}, errors.New("内置节点池为空")
	}
	type result struct {
		c   net.Conn
		n   node
		err error
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	ch := make(chan result, len(nodes))
	for _, n := range nodes {
		go func(n node) {
			// 统一走 newDialer：Control 钩子负责把 socket 交给 App protect，
			// 避免被本进程自己的 TUN 捕获成回环。
			d := newDialer(timeout)
			c, err := d.DialContext(ctx, "tcp", n.addr())
			ch <- result{c: c, n: n, err: err}
		}(n)
	}
	var firstErr error
	for i := 0; i < len(nodes); i++ {
		r := <-ch
		if r.err == nil {
			if i == len(nodes)-1 {
				return r.c, r.n, nil
			}
			// 先收下这个赢家，继续 drain 剩余结果并关掉其它已拨通的连接，
			// 否则每次 CONNECT 会泄漏 len(nodes)-1 条 fd，几十次建连就耗尽 fd。
			winner := r
			for j := i + 1; j < len(nodes); j++ {
				loser := <-ch
				if loser.c != nil {
					loser.c.Close()
				}
			}
			return winner.c, winner.n, nil
		}
		if firstErr == nil {
			firstErr = r.err
		}
	}
	return nil, node{}, firstErr
}

// ccConnectFrame 构造 connect 帧（协议见 ccspeed sendConnect）：
// 高 4 位随机 n 混在首字节，w9 由 n、端口与目标 IP 首字节推导，节点据此校验。
func ccConnectFrame(id string, ip net.IP, port int) []byte {
	i4 := ip.To4()
	if len(i4) != 4 {
		return nil
	}
	var rb [1]byte
	_, _ = rand.Read(rb[:])
	n := rb[0] & 0x0f
	x := (byte(port>>8) + i4[0]) & 0xff
	w9 := uint16(n)*0x1110 + uint16(n^x)
	frame := []byte{0x0a | n<<4, 0x01, 0x00, 0x01, byte(len(id))}
	frame = append(frame, id...)
	frame = append(frame, 0x80, 0x5a, 0x5d, 0x00)
	frame = append(frame, byte(w9), byte(w9>>8), 0x00, 0x00, 0x0b, 0x00, 0x00, 0x04)
	frame = append(frame, i4...)
	frame = append(frame, byte(port>>8), byte(port))
	return frame
}

// ccXor 就地 XOR 混淆（发与收同一个 key）。
func ccXor(b []byte) {
	for i := range b {
		b[i] ^= ccXorKey
	}
}

var ccIDOnce sync.Once
var ccTunnelID string

// ccID 9 位随机隧道 ID，会话内固定（ccspeed 每进程一个）。
func ccID() string {
	ccIDOnce.Do(func() {
		const chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
		b := make([]byte, 9)
		_, _ = rand.Read(b)
		for i := range b {
			b[i] = chars[int(b[i])%len(chars)]
		}
		ccTunnelID = string(b)
	})
	return ccTunnelID
}

// ccCandidates 当前源的候选节点：按 -region 过滤；-node 固定节点在池内时排在首位，
// 优先尝试但不再独占——固定节点失效时回退同区其余候选，不因单节点挂掉而全员失败。
func (p *pool) ccCandidates() []node {
	list := ccRegionCandidates(p.region)
	if p.pin != "" {
		for _, n := range ccNodes {
			if n.addr() == p.pin {
				out := []node{n}
				for _, c := range list {
					if c.addr() != p.pin {
						out = append(out, c)
					}
				}
				return out
			}
		}
	}
	return list
}

// ccDial 建 XOR 隧道到 target（host:port）：选最快节点 → connect 帧 → 双向 XOR 中继。
// 返回的 Conn 已完成混淆包装，调用方按普通流使用。
func (p *pool) ccDial(ctx context.Context, target string) (net.Conn, error) {
	host, portStr, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("目标地址非法 %q: %w", target, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("目标端口非法 %q", portStr)
	}
	// 帧只装 IPv4：先本地解析（带 TTL 缓存，见 ccResolveIPv4）
	ip, err := ccResolveIPv4(ctx, host)
	if err != nil {
		return nil, fmt.Errorf("解析 %s: %w", host, err)
	}
	cands := p.ccCandidates()
	if len(cands) == 0 {
		if p.region != "" && p.region != "auto" {
			return nil, fmt.Errorf("CC 区域 %q 无可用节点", p.region)
		}
		cands = ccNodes
	}
	// 固定节点优先：先单独试它；TCP 连不上就回退同区其余候选（单节点挂掉能自愈）
	var raw net.Conn
	var n node
	if p.pin != "" && len(cands) > 1 && cands[0].addr() == p.pin {
		d := net.Dialer{Timeout: 6 * time.Second}
		if c, derr := d.DialContext(ctx, "tcp", cands[0].addr()); derr == nil {
			raw, n = c, cands[0]
		} else {
			log.Printf("[cc] 固定节点 %s 不可达，回退同区候选: %v", p.pin, derr)
			cands = cands[1:]
		}
	}
	if raw == nil {
		var derr error
		raw, n, derr = ccDialNode(ctx, cands, 6*time.Second)
		if derr != nil {
			return nil, fmt.Errorf("内置节点不可达: %w", derr)
		}
	}
	frame := ccConnectFrame(ccID(), ip, port)
	if frame == nil {
		raw.Close()
		return nil, errors.New("目标不是 IPv4")
	}
	if _, err := raw.Write(frame); err != nil {
		raw.Close()
		return nil, fmt.Errorf("connect 帧发送失败: %w", err)
	}
	log.Printf("[cc] %s:%d via %s", host, port, n.Name)
	return ccConn{Conn: raw}, nil
}

// ccDNSCache 缓存目标域名的 IPv4 解析结果：connect 帧只装 IPv4，所以每条 TCP 连接都要
// 先解析；浏览器开一个页面就有几十条连接，同一域名反复查 DNS（Android 上还走 TCP DNS 经代理）。
var ccDNSCache = struct {
	sync.Mutex
	m map[string]ccDNSEntry
}{m: make(map[string]ccDNSEntry)}

type ccDNSEntry struct {
	ip  net.IP
	exp time.Time
}

const ccDNSTTL = 60 * time.Second

// ccResolveIPv4 解析 host 的首个 IPv4（60s TTL 缓存；host 字面量 IP 直接返回）。
func ccResolveIPv4(ctx context.Context, host string) (net.IP, error) {
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			return v4, nil
		}
		return nil, fmt.Errorf("无 IPv4 地址 %s", host)
	}
	now := time.Now()
	ccDNSCache.Lock()
	if e, ok := ccDNSCache.m[host]; ok && now.Before(e.exp) {
		ccDNSCache.Unlock()
		return e.ip, nil
	}
	ccDNSCache.Unlock()
	ips, err := net.DefaultResolver.LookupIP(ctx, "ip4", host)
	if err != nil {
		return nil, err
	}
	var ip net.IP
	for _, a := range ips {
		if v4 := a.To4(); v4 != nil {
			ip = v4
			break
		}
	}
	if ip == nil {
		return nil, fmt.Errorf("无 IPv4 解析结果 %s", host)
	}
	ccDNSCache.Lock()
	if len(ccDNSCache.m) >= 1024 {
		for k, e := range ccDNSCache.m {
			if now.After(e.exp) {
				delete(ccDNSCache.m, k)
			}
		}
		if len(ccDNSCache.m) >= 1024 {
			ccDNSCache.m = make(map[string]ccDNSEntry)
		}
	}
	ccDNSCache.m[host] = ccDNSEntry{ip: ip, exp: now.Add(ccDNSTTL)}
	ccDNSCache.Unlock()
	return ip, nil
}

// ccConn XOR 混淆流：Read/Write 各自异或后透传。
type ccConn struct{ net.Conn }

func (c ccConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	ccXor(p[:n])
	return n, err
}

// Write 就地异或，省掉每个中继块的复制分配（relay 用池化缓冲，写完即废）。
// 短写时把没发出去的部分异或回来：调用方会用剩余切片重试，届时再异或一次，不能二次混淆。
func (c ccConn) Write(q []byte) (int, error) {
	ccXor(q)
	n, err := c.Conn.Write(q)
	if n < len(q) {
		ccXor(q[n:])
	}
	return n, err
}

// ccTunnelProbe 真实隧道探活（对齐 ccspeed probeLatency）：connect 帧后在 XOR 流上对
// example.com 做 TLS 握手并 GET /，读到一个字节即算通。只测 TCP 握手会把「端口开着但
// 隧道死掉」的节点判活，选中后会表现为连接成功却一直超时。
func ccTunnelProbe(ctx context.Context, addr string, ip net.IP) (time.Duration, error) {
	start := time.Now()
	d := net.Dialer{Timeout: 4 * time.Second}
	c, err := d.DialContext(ctx, "tcp", addr)
	if err != nil {
		return 0, err
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(8 * time.Second))
	frame := ccConnectFrame(ccID(), ip, 443)
	if frame == nil {
		return 0, errors.New("探活目标不是 IPv4")
	}
	if _, err := c.Write(frame); err != nil {
		return 0, err
	}
	tc := tls.Client(ccConn{Conn: c}, &tls.Config{ServerName: "example.com", InsecureSkipVerify: true})
	if err := tc.Handshake(); err != nil {
		return 0, err
	}
	if _, err := tc.Write([]byte("GET / HTTP/1.0\r\nHost: example.com\r\n\r\n")); err != nil {
		return 0, err
	}
	b := make([]byte, 16)
	n, _ := tc.Read(b)
	if n == 0 {
		return 0, errors.New("no response")
	}
	return time.Since(start), nil
}

// ccUDPFrame 构造 UDP 数据报（协议见 ccspeed handleUDP）：
// 14 字节头 [1B 保留 | 2B assoc | 4B 目标 IPv4 | 2B 目标端口 | 2B 同端口回填 | 3B 固定] + 载荷。
func ccUDPFrame(assoc int, ip net.IP, port int, payload []byte) []byte {
	frame := make([]byte, 14)
	binary.BigEndian.PutUint16(frame[1:3], uint16(assoc))
	copy(frame[4:8], ip.To4())
	binary.BigEndian.PutUint16(frame[8:10], uint16(port))
	binary.BigEndian.PutUint16(frame[10:12], uint16(port))
	frame = append(frame, payload...)
	ccXor(frame)
	return frame
}

// ccUDPFrame 解析节点回包（XOR 解混淆后）。
func ccUDPFrameParse(pkt []byte) (ip net.IP, port int, payload []byte, ok bool) {
	if len(pkt) < 14 {
		return nil, 0, nil, false
	}
	ccXor(pkt)
	ip = net.IP(append([]byte(nil), pkt[4:8]...))
	port = int(binary.BigEndian.Uint16(pkt[8:10]))
	return ip, port, append([]byte(nil), pkt[14:]...), true
}

// ccUDPAssoc 给 UDP 会话一个本地端口号当 assoc（与上游一致的简化来源）。
func ccUDPAssoc() int {
	// math/rand 已用 mrand 别名引入；避免与 crypto/rand 冲突
	return mrand.IntN(60000) + 1024
}
