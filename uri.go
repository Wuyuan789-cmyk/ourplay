package main

// 自定义节点的 URI 解析（ss:// 与 trojan:// 共用）。
// vmess:// 尚未支持（需要 AEAD 头实现）。

import (
	"encoding/base64"
	"fmt"
	"net"
	"net/url"
	"strconv"
	"strings"
)

// parseSSURI 解析 ss:// 链接，支持 SIP002 与旧式 base64。
func parseSSURI(uri string) (node, error) {
	body := strings.TrimPrefix(uri, "ss://")
	name := ""
	if i := strings.Index(body, "#"); i >= 0 {
		name = decodePercentName(body[i+1:])
		body = body[:i]
	}
	// 去掉 SIP002 的插件参数；再剥掉尾部的 path 分隔符（部分客户端导出链接带尾 "/"）。
	if i := strings.Index(body, "/?"); i >= 0 {
		body = body[:i]
	}
	body = strings.TrimRight(body, "/")
	var decoded string
	if strings.Contains(body, "@") {
		at := strings.LastIndex(body, "@")
		userInfo := body[:at]
		hostPort := body[at+1:]
		// userinfo 可能是 base64(method:pass)，也可能是明文（少数客户端）
		if raw, err := b64Decode(userInfo); err == nil && strings.Contains(raw, ":") {
			decoded = raw + "@" + hostPort
		} else if strings.Contains(userInfo, ":") {
			decoded = userInfo + "@" + hostPort
		} else {
			return node{}, fmt.Errorf("ss 链接 userinfo 无法解析")
		}
	} else {
		raw, err := b64Decode(body)
		if err != nil {
			return node{}, fmt.Errorf("ss 链接不是合法的 base64")
		}
		decoded = raw
	}
	at := strings.LastIndex(decoded, "@")
	if at < 0 {
		return node{}, fmt.Errorf("ss 链接缺少 @")
	}
	cred := decoded[:at]
	hostPort := decoded[at+1:]
	method := cred
	pass := ""
	if i := strings.Index(cred, ":"); i >= 0 {
		method = cred[:i]
		pass = cred[i+1:]
	}
	host, portStr, err := net.SplitHostPort(hostPort)
	if err != nil {
		return node{}, fmt.Errorf("ss 地址非法: %w", err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return node{}, fmt.Errorf("ss 端口非法")
	}
	if host == "" || pass == "" {
		return node{}, fmt.Errorf("ss host/password 为空")
	}
	// Method 仅 aes-256-gcm 有实现（newSSConn/evpBytesToKey 固定 32 字节密钥）；
	// 其它 method 不报错会在握手时收到 AEAD 认证失败，难以定位，应在解析期明确拒绝。
	if method != "" && method != "aes-256-gcm" {
		return node{}, fmt.Errorf("ss 加密方式 %q 不支持（仅 aes-256-gcm）", method)
	}
	return node{
		Host: host, Port: port, Password: pass, Method: method,
		Protocol: "ss", Name: name, Region: "custom", ISP: "自定义",
	}, nil
}

func b64Decode(s string) (string, error) {
	s = strings.TrimSpace(s)
	s = strings.TrimRight(s, "=")
	// URL-safe 与标准两种都可能出现
	if raw, err := base64.RawURLEncoding.DecodeString(s); err == nil {
		return string(raw), nil
	}
	if raw, err := base64.RawStdEncoding.DecodeString(s); err == nil {
		return string(raw), nil
	}
	return "", fmt.Errorf("base64 解码失败")
}

var _ = url.QueryUnescape
