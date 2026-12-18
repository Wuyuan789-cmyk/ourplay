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

// readSecretFile 读出一个只含凭据的临时文件并立即删除它。
// 文件由 App 以 0600 写入应用私有目录；读完删掉，避免凭据在盘上长期残留。
func readSecretFile(path string) (string, error) {
	b, err := os.ReadFile(path)
	os.Remove(path)
	if err != nil {
		return "", err
	}
	return strings.TrimSpace(string(b)), nil
}

// upstreamProxy：Android 侧注入的「受保护本地出口代理」地址（127.0.0.1:port）。
//
// 背景：Android 上 VPN 应用自身流量（含同 UID 子进程）无法通过 addDisallowedApplication
// 或反向白名单排除；主流客户端用 VpnService.protect(fd) 逐 socket 放行。内核是独立进程，
// 拿不到 protect，因此由 App 在本机开一个代理：内核所有 TCP 出网先拨这个回环地址
// （loopback 永远不进 VPN），代理侧对真正的上游 socket 调 protect() 后再转发。
//
// 为空表示不启用（端口模式 / 桌面环境）。
var upstreamProxy = strings.TrimSpace(os.Getenv("OURPLAY_UPSTREAM_PROXY"))

// upstreamProxyToken：App 侧受保护出口代理的共享密钥。
//
// 这个代理在回环上监听且不带认证，同设备任意 App 扫到端口就能借它把流量绕出隧道；
// 用一次性密钥把「能连上端口」变成「知道本次会话的密钥」，密钥由 App 启动时随机生成。
var upstreamProxyToken = strings.TrimSpace(os.Getenv("OURPLAY_PROXY_TOKEN"))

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
	// 首次连接先出示密钥：AUTH <token>\n → 代理回 OK\n（无密钥的旧代理不接受）
	br := bufio.NewReader(c)
	if upstreamProxyToken != "" {
		if _, err := fmt.Fprintf(c, "AUTH %s\n", upstreamProxyToken); err != nil {
			c.Close()
			return nil, err
		}
		if err := expectProxyOK(c, br); err != nil {
			c.Close()
			return nil, err
		}
	}
	if _, err := fmt.Fprintf(c, "CONNECT %s\n", addr); err != nil {
		c.Close()
		return nil, err
	}
	if err := expectProxyOK(c, br); err != nil {
		c.Close()
		return nil, err
	}
	if br.Buffered() > 0 {
		// 代理不会抢跑发数据，保险起见按缓冲读数包一层
		return &bufferedConn{Conn: c, r: br}, nil
	}
	return c, nil
}

// expectProxyOK 读一行代理应答并要求恰好是 OK。
func expectProxyOK(c net.Conn, br *bufio.Reader) error {
	_ = c.SetReadDeadline(time.Now().Add(proxyDialTimeout))
	line, err := br.ReadString('\n')
	_ = c.SetReadDeadline(time.Time{})
	if err != nil {
		return fmt.Errorf("本地出口代理无响应: %w", err)
	}
	if strings.TrimSpace(line) != "OK" {
		return fmt.Errorf("本地出口代理拒绝: %s", strings.TrimSpace(line))
	}
	return nil
}

// bufferedConn：把 bufio 里可能多读的字节接回去（正常路径不会用到）。
type bufferedConn struct {
	net.Conn
	r *bufio.Reader
}

func (b *bufferedConn) Read(p []byte) (int, error) { return b.r.Read(p) }
