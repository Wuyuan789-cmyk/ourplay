package main

// 本地 SOCKS5 客户端拨号：把自定义节点的目标经外部内核（Xray）的 SOCKS5 入口转发。

import (
	"context"
	"fmt"
	"io"
	"net"
	"strconv"
	"time"
)

func dialSocks5(ctx context.Context, proxyAddr, target string) (net.Conn, error) {
	host, portStr, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("目标地址非法 %q: %w", target, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("目标端口非法 %q", portStr)
	}
	d := net.Dialer{Timeout: 10 * time.Second}
	c, err := d.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, fmt.Errorf("连本地 SOCKS5 出口失败: %w", err)
	}
	if dl, ok := ctx.Deadline(); ok {
		_ = c.SetDeadline(dl)
	} else {
		_ = c.SetDeadline(time.Now().Add(30 * time.Second))
	}
	fail := func(e error) (net.Conn, error) {
		c.Close()
		return nil, e
	}
	if _, err := c.Write([]byte{5, 1, 0}); err != nil {
		return fail(fmt.Errorf("socks5 握手: %w", err))
	}
	var greet [2]byte
	if _, err := io.ReadFull(c, greet[:]); err != nil {
		return fail(fmt.Errorf("socks5 握手: %w", err))
	}
	if greet[0] != 5 || greet[1] != 0 {
		return fail(fmt.Errorf("socks5 握手被拒: %v", greet))
	}
	req := []byte{5, 1, 0}
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			req = append(req, 1)
			req = append(req, v4...)
		} else {
			req = append(req, 4)
			req = append(req, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			return fail(fmt.Errorf("域名过长"))
		}
		req = append(req, 3, byte(len(host)))
		req = append(req, host...)
	}
	req = append(req, byte(port>>8), byte(port))
	if _, err := c.Write(req); err != nil {
		return fail(fmt.Errorf("socks5 请求: %w", err))
	}
	var head [4]byte
	if _, err := io.ReadFull(c, head[:]); err != nil {
		return fail(fmt.Errorf("socks5 应答: %w", err))
	}
	if head[0] != 5 || head[1] != 0 {
		return fail(fmt.Errorf("socks5 建连失败: rep=%d", head[1]))
	}
	// 读掉 BND.ADDR + BND.PORT
	var skip int
	switch head[3] {
	case 1:
		skip = 4 + 2
	case 4:
		skip = 16 + 2
	case 3:
		var l [1]byte
		if _, err := io.ReadFull(c, l[:]); err != nil {
			return fail(fmt.Errorf("socks5 应答: %w", err))
		}
		skip = int(l[0]) + 2
	default:
		return fail(fmt.Errorf("socks5 应答地址类型非法: %d", head[3]))
	}
	if _, err := io.CopyN(io.Discard, c, int64(skip)); err != nil {
		return fail(fmt.Errorf("socks5 应答: %w", err))
	}
	_ = c.SetDeadline(time.Time{})
	return c, nil
}
