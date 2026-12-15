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
	"net"
	"strings"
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

// encodeVlessAddr 编码目标地址（复用 SOCKS5 地址头格式）。
func encodeVlessAddr(target string) ([]byte, error) {
	_, port, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("VLESS 目标地址格式错误: %w", err)
	}
	p, err := strconvAtoi(port)
	if err != nil || p <= 0 || p > 65535 {
		return nil, fmt.Errorf("VLESS 端口非法")
	}

	// 复用 encodeAddr 的逻辑（IPv4/IPv6/域名）
	addrBytes, err := encodeAddr(target)
	if err != nil {
		return nil, err
	}
	// encodeAddr 返回的格式是：地址类型(1) + 地址(S)，直接拼接端口(2)
	result := make([]byte, 0, len(addrBytes)+2)
	// 端口（大端）
	result = append(result, byte(p>>8), byte(p&0xFF))
	result = append(result, addrBytes...)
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

	// 读取响应头（版本 1 字节 + 附加信息长度 1 字节 + 附加信息 N 字节）
	var respHdr [2]byte
	if _, err := conn.Read(respHdr[:]); err != nil {
		conn.Close()
		return nil, fmt.Errorf("VLESS 响应头读取失败: %w", err)
	}
	addonLen := int(respHdr[1])
	if addonLen > 0 {
		addons := make([]byte, addonLen)
		if _, err := conn.Read(addons); err != nil {
			conn.Close()
			return nil, fmt.Errorf("VLESS 附加信息读取失败: %w", err)
		}
	}

	return conn, nil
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
			// 只支持 tls，其他值（none, reality）暂不支持
			if v != "tls" && v != "reality" {
				return node{}, fmt.Errorf("vless 不支持 security=%s（仅支持 tls/reality）", v)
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
