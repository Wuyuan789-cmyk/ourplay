package main

import (
	"bufio"
	"context"
	"fmt"
	"net"
	"os"
	"strings"
	"time"
)

// upstreamProxy：Android 侧注入的「受保护本地出口代理」地址（127.0.0.1:port）。
//
// 背景：Android 上 VPN 应用自身流量（含同 UID 子进程）无法通过 addDisallowedApplication
// 或反向白名单排除；主流客户端用 VpnService.protect(fd) 逐 socket 放行。内核是独立进程，
// 拿不到 protect，因此由 App 在本机开一个代理：内核所有 TCP 出网先拨这个回环地址
// （loopback 永远不进 VPN），代理侧对真正的上游 socket 调 protect() 后再转发。
//
// 为空表示不启用（端口模式 / 桌面环境）。
var upstreamProxy = strings.TrimSpace(os.Getenv("OURPLAY_UPSTREAM_PROXY"))

const proxyDialTimeout = 10 * time.Second

func proxyEnabled() bool { return upstreamProxy != "" }

// dialTCP 是所有 TCP 出网的统一入口：配置了代理就走代理，否则直连。
func dialTCP(ctx context.Context, addr string) (net.Conn, error) {
	if upstreamProxy == "" {
		d := net.Dialer{Timeout: proxyDialTimeout}
		return d.DialContext(ctx, "tcp", addr)
	}
	d := net.Dialer{Timeout: proxyDialTimeout}
	c, err := d.DialContext(ctx, "tcp", upstreamProxy)
	if err != nil {
		return nil, fmt.Errorf("连本地出口代理失败: %w", err)
	}
	// 行协议：CONNECT <host> <port>\n → 代理回 OK\n
	if _, err := fmt.Fprintf(c, "CONNECT %s\n", addr); err != nil {
		c.Close()
		return nil, err
	}
	_ = c.SetReadDeadline(time.Now().Add(proxyDialTimeout))
	br := bufio.NewReader(c)
	line, err := br.ReadString('\n')
	_ = c.SetReadDeadline(time.Time{})
	if err != nil {
		c.Close()
		return nil, fmt.Errorf("本地出口代理无响应: %w", err)
	}
	if strings.TrimSpace(line) != "OK" {
		c.Close()
		return nil, fmt.Errorf("本地出口代理拒绝: %s", strings.TrimSpace(line))
	}
	if br.Buffered() > 0 {
		// 代理不会抢跑发数据，保险起见按缓冲读数包一层
		return &bufferedConn{Conn: c, r: br}, nil
	}
	return c, nil
}

// bufferedConn：把 bufio 里可能多读的字节接回去（正常路径不会用到）。
type bufferedConn struct {
	net.Conn
	r *bufio.Reader
}

func (b *bufferedConn) Read(p []byte) (int, error) { return b.r.Read(p) }
