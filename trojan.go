package main

// Trojan 协议：TLS 之上的极简代理。
//
//	握手：SHA224(password) 的十六进制 + CRLF + SOCKS5 地址头 + CRLF，之后是裸流。
//	（无需额外加密层，安全性由 TLS 提供。）
//
// 只支持 TCP 出网（与现有 SOCKS5 CONNECT 路径一致）；不支持 UDP / ws 变体。

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"encoding/hex"
	"fmt"
	"net"
	"net/url"
	"strings"
	"time"
)

// encodeTrojanAddr 复用 SOCKS5 地址头（IPv4/IPv6/域名 + 端口）。
func encodeTrojanAddr(target string) ([]byte, error) { return encodeAddr(target) }

// dialTrojan 建立一条 Trojan 连接并完成握手（目标地址在握手内声明）。
func dialTrojan(ctx context.Context, n node, target string) (net.Conn, error) {
	// 底层仍走受保护出口代理（protected socket），保证不被自己的 TUN 捕获
	raw, err := dialTCP(ctx, n.addr())
	if err != nil {
		return nil, err
	}
	serverName := n.SNI
	if serverName == "" {
		serverName = n.Host
	}
	cfg := &tls.Config{
		ServerName:         serverName,
		InsecureSkipVerify: n.Insecure, // 自签证书的公共节点很常见
		MinVersion:         tls.VersionTLS12,
	}
	tlsConn := tls.Client(raw, cfg)
	dctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	if err := tlsConn.HandshakeContext(dctx); err != nil {
		raw.Close()
		return nil, fmt.Errorf("trojan TLS 握手失败: %w", err)
	}

	h := sha224Hex(n.Password)
	addr, err := encodeTrojanAddr(target)
	if err != nil {
		tlsConn.Close()
		return nil, err
	}
	hs := make([]byte, 0, len(h)+4+len(addr))
	hs = append(hs, []byte(h)...)
	hs = append(hs, '\r', '\n')
	hs = append(hs, addr...)
	hs = append(hs, '\r', '\n')
	if _, err := tlsConn.Write(hs); err != nil {
		tlsConn.Close()
		return nil, fmt.Errorf("trojan 握手写入失败: %w", err)
	}
	return tlsConn, nil
}

// sha224Hex 计算 SHA224(password) 的十六进制串（标准库无 sha224 包，用 sha256 的花费过高，
// 这里用 crypto/sha256 的 Sum224）。
func sha224Hex(password string) string {
	sum := sha256.Sum224([]byte(password))
	return hex.EncodeToString(sum[:])
}

// parseTrojanURI 解析 trojan://password@host:port?sni=...&allowInsecure=1#name
func parseTrojanURI(uri string) (node, error) {
	body := strings.TrimPrefix(uri, "trojan://")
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
		return node{}, fmt.Errorf("trojan 链接缺少 @")
	}
	pass := decodePercentName(body[:at])
	hostPort := body[at+1:]
	host, portStr, err := net.SplitHostPort(hostPort)
	if err != nil {
		return node{}, fmt.Errorf("trojan 地址非法: %w", err)
	}
	port, err := strconvAtoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return node{}, fmt.Errorf("trojan 端口非法")
	}
	n := node{
		Host: host, Port: port, Password: pass,
		Protocol: "trojan", Region: "custom", ISP: "自定义",
	}
	if name != "" {
		n.Name = name
	}
	for _, kv := range strings.Split(query, "&") {
		k, v, ok := strings.Cut(kv, "=")
		if !ok {
			continue
		}
		// 与 vless 一致：query 值是 URL 编码的（sni 里常见 %2E 等）
		if unescaped, err := url.QueryUnescape(v); err == nil {
			v = unescaped
		}
		switch strings.ToLower(k) {
		case "sni", "peer", "host":
			if v != "" {
				n.SNI = v
			}
		case "allowinsecure", "insecure", "skip-cert-verify":
			n.Insecure = v == "1" || strings.EqualFold(v, "true")
		}
	}
	return n, nil
}

func strconvAtoi(s string) (int, error) {
	var v int
	_, err := fmt.Sscanf(s, "%d", &v)
	return v, err
}

func decodePercentName(s string) string {
	if !strings.Contains(s, "%") {
		return s
	}
	if out, err := url.QueryUnescape(s); err == nil {
		return out
	}
	return s
}
