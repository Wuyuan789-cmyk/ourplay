//go:build windows

package main

import (
	"net"
	"time"
)

// Windows 没有抽象命名空间 Unix socket，也没有 SCM_RIGHTS 传 fd，保护通道不可用。
// 桌面 CLI 场景本就不跑在 TUN 自捕获环境里，出站直接走普通 dialer 即可。
func openProtectChannel(name string) {}

func newDialer(timeout time.Duration) *net.Dialer {
	return &net.Dialer{Timeout: timeout}
}
