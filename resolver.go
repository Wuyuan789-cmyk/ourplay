//go:build !windows

package main

// Android 壳适配：核心以 CGO_ENABLED=0 的纯 Go 解析器运行在 app 沙箱里，
// 而 Android 没有可读的 /etc/resolv.conf，纯 Go 解析器会退到 [::1]:53 并
// connection refused（真机 PHM110 实测 2026-11-30）。
//
// 壳通过 OURPLAY_DNS 注入一个可达的 DNS 服务器地址（如 223.5.5.5 或
// 223.5.5.5:53），这里只改 net.DefaultResolver 的拨号目标。
// 这是运行环境适配，不涉及 OurPlay 协议逻辑（协议实现全在 main.go，未改动）。

import (
	"context"
	"net"
	"os"
	"strings"
	"time"
)

func init() {
	dns := strings.TrimSpace(os.Getenv("OURPLAY_DNS"))
	if dns == "" {
		return
	}
	if !strings.Contains(dns, ":") {
		dns += ":53"
	}
	// 有出口代理（Android VPN 模式）时用 DNS-over-TCP 经代理出去：
	// Android 12 及以下没有 VpnService.excludeRoute（API 33+ 才有），
	// UDP DNS 会被自己的 TUN 吃掉（hev 不转发 UDP）→ 解析必然失败。
	// dialTCP 会把这条 TCP 交给受保护出口代理（protect 后绕过 TUN），
	// 于是解析不再依赖「把 DNS 服务器 IP 从路由里排除」这个高版本能力。
	useTCP := proxyEnabled()
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			if useTCP {
				return dialTCP(ctx, dns)
			}
			d := net.Dialer{Timeout: 5 * time.Second}
			return d.DialContext(ctx, "udp", dns)
		},
	}
}
