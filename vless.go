package main

// VLESS 协议：极简无加密代理，依赖外层 TLS/REALITY 提供安全。
//
//	请求头：版本(1) + UUID(16) + 附加信息长度(1) + 附加信息(M) + 指令(1) + 端口(2) + 地址类型(1) + 地址(S)
//	响应头：版本(1) + 附加信息长度(1) + 附加信息(N) + 数据
//
// 只支持 TCP 出网（与现有 SOCKS5 CONNECT 路径一致）；不支持 UDP / Mux / WebSocket 变体。

import (
	"context"
	"crypto/tls"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	vlessVersion    = 0x00
	vlessCmdTCP     = 0x01
	vlessAtypIPv4   = 0x01
	vlessAtypDomain = 0x02
	vlessAtypIPv6   = 0x03
)

// parseVlessUUID 解析 UUID 字符串为 16 字节原始数据。
func parseVlessUUID(s string) ([16]byte, error) {
	var uuid [16]byte
	// 去除连字符
	s = strings.ReplaceAll(s, "-", "")
	b, err := hex.DecodeString(s)
	if err != nil {
		return uuid, fmt.Errorf("VLESS UUID 解析失败: %w", err)
	}
	if len(b) != 16 {
		return uuid, fmt.Errorf("VLESS UUID 长度应为 16 字节，实际 %d", len(b))
	}
	copy(uuid[:], b)
	return uuid, nil
}

// encodeProxyAddr 按 VLESS/VMess 的地址类型编码主机（1=IPv4, 2=域名, 3=IPv6），不含端口。
// 注意与 SOCKS5 的 1/3/4 不同（见 v2ray-core common/protocol/headers.go AddressType*）。
func encodeProxyAddr(host string) ([]byte, error) {
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			return append([]byte{1}, v4...), nil
		}
		return append([]byte{3}, ip.To16()...), nil
	}
	if len(host) > 255 {
		return nil, fmt.Errorf("域名过长")
	}
	b := make([]byte, 0, 2+len(host))
	b = append(b, 2, byte(len(host)))
	b = append(b, host...)
	return b, nil
}

// encodeVlessAddr 编码 VLESS 目标地址：端口(2, 大端) + ATYP + ADDR。
func encodeVlessAddr(target string) ([]byte, error) {
	host, port, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("VLESS 目标地址格式错误: %w", err)
	}
	p, err := strconvAtoi(port)
	if err != nil || p <= 0 || p > 65535 {
		return nil, fmt.Errorf("VLESS 端口非法")
	}
	addr, err := encodeProxyAddr(host)
	if err != nil {
		return nil, err
	}
	result := make([]byte, 0, len(addr)+2)
	result = append(result, byte(p>>8), byte(p&0xFF))
	result = append(result, addr...)
	return result, nil
}

// dialVless 建立一条 VLESS 连接并完成握手。
func dialVless(ctx context.Context, n node, target string) (net.Conn, error) {
	// 底层仍走受保护出口代理（protected socket），保证不被自己的 TUN 捕获
	raw, err := dialTCP(ctx, n.addr())
	if err != nil {
		return nil, err
	}

	serverName := n.SNI
	if serverName == "" {
		serverName = n.HostHdr
	}
	if serverName == "" {
		serverName = n.Host
	}
	cfg := &tls.Config{
		ServerName:         serverName,
		InsecureSkipVerify: n.Insecure,
		MinVersion:         tls.VersionTLS12,
	}
	tlsConn := tls.Client(raw, cfg)
	dctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	if err := tlsConn.HandshakeContext(dctx); err != nil {
		raw.Close()
		return nil, fmt.Errorf("VLESS TLS 握手失败: %w", err)
	}

	conn := net.Conn(tlsConn)
	switch n.Net {
	case "", "tcp", "ws":
	default:
		tlsConn.Close()
		return nil, fmt.Errorf("VLESS 不支持 net=%s（仅支持 tcp/ws）", n.Net)
	}
	if n.Net == "ws" {
		wsHost := n.HostHdr
		if wsHost == "" {
			wsHost = serverName
		}
		ws, err := dialWS(conn, wsHost, n.Path)
		if err != nil {
			tlsConn.Close()
			return nil, err
		}
		conn = ws
	}

	uuid, err := parseVlessUUID(n.Password)
	if err != nil {
		conn.Close()
		return nil, err
	}

	addr, err := encodeVlessAddr(target)
	if err != nil {
		conn.Close()
		return nil, err
	}

	// 构造请求头
	hs := make([]byte, 0, 1+16+1+1+len(addr))
	hs = append(hs, vlessVersion) // 版本
	hs = append(hs, uuid[:]...)   // UUID (16 bytes)
	hs = append(hs, 0x00)         // 附加信息长度 = 0
	hs = append(hs, vlessCmdTCP)  // 指令 = TCP
	hs = append(hs, addr...)      // 端口 + 地址

	if _, err := conn.Write(hs); err != nil {
		conn.Close()
		return nil, fmt.Errorf("VLESS 握手写入失败: %w", err)
	}

	// VLESS 服务端的响应头是懒发送的（有回程数据时才写），不能在这里阻塞等；
	// 包一层 vlessConn，在第一次 Read 时剥掉 [版本][附加信息长度][附加信息]。
	return &vlessConn{Conn: conn}, nil
}

// vlessConn 在首次 Read 时消费 VLESS 响应头（版本 1 字节 + 附加信息长度 1 字节 + 附加信息 N 字节）。
type vlessConn struct {
	net.Conn
	rmu     sync.Mutex
	hdrDone bool
}

func (c *vlessConn) Read(p []byte) (int, error) {
	c.rmu.Lock()
	defer c.rmu.Unlock()
	if !c.hdrDone {
		var h [2]byte
		if _, err := io.ReadFull(c.Conn, h[:]); err != nil {
			return 0, fmt.Errorf("VLESS 响应头读取失败: %w", err)
		}
		if n := int(h[1]); n > 0 {
			addons := make([]byte, n)
			if _, err := io.ReadFull(c.Conn, addons); err != nil {
				return 0, fmt.Errorf("VLESS 附加信息读取失败: %w", err)
			}
		}
		c.hdrDone = true
	}
	return c.Conn.Read(p)
}

// parseVlessURI 解析 vless://uuid@host:port?encryption=none&security=tls&sni=...&allowInsecure=1#name
func parseVlessURI(uri string) (node, error) {
	body := strings.TrimPrefix(uri, "vless://")
	name := ""
	if i := strings.Index(body, "#"); i >= 0 {
		name = decodePercentName(body[i+1:])
		body = body[:i]
	}
	query := ""
	if i := strings.Index(body, "?"); i >= 0 {
		query = body[i+1:]
		body = body[:i]
	}
	at := strings.LastIndex(body, "@")
	if at < 0 {
		return node{}, fmt.Errorf("vless 链接缺少 @")
	}
	uuid := decodePercentName(body[:at])
	hostPort := body[at+1:]
	host, portStr, err := net.SplitHostPort(hostPort)
	if err != nil {
		return node{}, fmt.Errorf("vless 地址非法: %w", err)
	}
	port, err := strconvAtoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return node{}, fmt.Errorf("vless 端口非法")
	}
	n := node{
		Host: host, Port: port, Password: uuid,
		Protocol: "vless", Region: "custom", ISP: "自定义",
	}
	if name != "" {
		n.Name = name
	}
	for _, kv := range strings.Split(query, "&") {
		k, v, ok := strings.Cut(kv, "=")
		if !ok {
			continue
		}
		if d, err := url.QueryUnescape(v); err == nil {
			v = d
		}
		switch strings.ToLower(k) {
		case "sni", "peer":
			if v != "" {
				n.SNI = v
			}
		case "host":
			if v != "" {
				n.HostHdr = v
			}
		case "type", "net":
			if v != "" {
				n.Net = strings.ToLower(v)
			}
		case "path":
			n.Path = v
		case "allowinsecure", "insecure", "skip-cert-verify":
			n.Insecure = v == "1" || strings.EqualFold(v, "true")
		case "security":
			// 只实现普通 TLS；reality 需要 uTLS/公钥校验逻辑，放行只会让用户
			// 在连接期收到莫名证书错误，解析期直接拒绝并指明出路。
			if v != "tls" {
				return node{}, fmt.Errorf("vless 不支持 security=%s（仅支持 tls；reality 需走 -upstream-socks 的 Xray）", v)
			}
		case "encryption":
			// VLESS 加密已弃用，只支持 none
			if v != "none" && v != "" {
				return node{}, fmt.Errorf("vless 不支持 encryption=%s（仅支持 none）", v)
			}
		}
	}
	// 默认启用 TLS
	n.SNI = strings.TrimSpace(n.SNI)
	return n, nil
}
