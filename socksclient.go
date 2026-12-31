package main

// 本地 SOCKS5 客户端拨号：把自定义节点的目标经外部内核（Xray）的 SOCKS5 入口转发。

import (
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"time"
)

// upstreamSocksAuth：-upstream-socks-auth user:pass。
//
// Xray 的本地 SOCKS5 入口开随机账号，避免同设备任意 App 直接把它当开放代理用。
var upstreamSocksAuth string

func upstreamSocksUserPass() (string, string) {
	if upstreamSocksAuth == "" {
		return "", ""
	}
	user, pass, _ := strings.Cut(upstreamSocksAuth, ":")
	return user, pass
}

// socks5Handshake 完成 SOCKS5 协商（含 RFC1929 用户名密码认证）。
func socks5Handshake(c net.Conn) error {
	user, pass := upstreamSocksUserPass()
	if user == "" {
		if _, err := c.Write([]byte{5, 1, 0}); err != nil {
			return fmt.Errorf("socks5 握手: %w", err)
		}
		var greet [2]byte
		if _, err := io.ReadFull(c, greet[:]); err != nil {
			return fmt.Errorf("socks5 握手: %w", err)
		}
		if greet[0] != 5 || greet[1] != 0 {
			return fmt.Errorf("socks5 握手被拒: %v", greet)
		}
		return nil
	}
	if len(user) > 255 || len(pass) > 255 {
		return fmt.Errorf("socks5 认证账号过长")
	}
	if _, err := c.Write([]byte{5, 2, 0, 2}); err != nil {
		return fmt.Errorf("socks5 握手: %w", err)
	}
	var greet [2]byte
	if _, err := io.ReadFull(c, greet[:]); err != nil {
		return fmt.Errorf("socks5 握手: %w", err)
	}
	if greet[0] != 5 || greet[1] != 2 {
		return fmt.Errorf("socks5 握手被拒: %v", greet)
	}
	auth := make([]byte, 0, 3+len(user)+len(pass))
	auth = append(auth, 1, byte(len(user)))
	auth = append(auth, user...)
	auth = append(auth, byte(len(pass)))
	auth = append(auth, pass...)
	if _, err := c.Write(auth); err != nil {
		return fmt.Errorf("socks5 认证: %w", err)
	}
	var resp [2]byte
	if _, err := io.ReadFull(c, resp[:]); err != nil {
		return fmt.Errorf("socks5 认证: %w", err)
	}
	if resp[0] != 1 || resp[1] != 0 {
		return fmt.Errorf("socks5 认证失败")
	}
	return nil
}

func dialSocks5(ctx context.Context, proxyAddr, target string) (net.Conn, error) {
	host, portStr, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("目标地址非法 %q: %w", target, err)
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("目标端口非法 %q", portStr)
	}
	d := newDialer(10 * time.Second)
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
	if err := socks5Handshake(c); err != nil {
		return fail(err)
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

// udpSocksRoundTrip 经本地 SOCKS5（Xray）的 UDP ASSOCIATE 转发一个 UDP 数据报，等一个回包。
// 一次性：TCP 控制连接 + UDP 发送 + 读回包后关闭（与 udpRoundTrip 的语义一致）。
func udpSocksRoundTrip(proxyAddr, target string, data []byte) ([]byte, error) {
	ctrl, err := net.DialTimeout("tcp", proxyAddr, 5*time.Second)
	if err != nil {
		return nil, fmt.Errorf("socks5 udp 控制连接失败: %w", err)
	}
	defer ctrl.Close()
	_ = ctrl.SetDeadline(time.Now().Add(5 * time.Second))
	if err := socks5Handshake(ctrl); err != nil {
		return nil, err
	}
	// UDP ASSOCIATE：BND 填 0.0.0.0:0，由代理分配中继地址
	if _, err := ctrl.Write([]byte{5, 3, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return nil, err
	}
	var hdr [4]byte
	if _, err := io.ReadFull(ctrl, hdr[:]); err != nil {
		return nil, err
	}
	if hdr[0] != 5 || hdr[1] != 0 {
		return nil, fmt.Errorf("socks5 udp associate 被拒: rep=%d", hdr[1])
	}
	var relayHost string
	var relayPort int
	readPort := func() (int, error) {
		var p [2]byte
		if _, err := io.ReadFull(ctrl, p[:]); err != nil {
			return 0, err
		}
		return int(binary.BigEndian.Uint16(p[:])), nil
	}
	switch hdr[3] {
	case 1:
		var b [4]byte
		if _, err := io.ReadFull(ctrl, b[:]); err != nil {
			return nil, err
		}
		relayHost = net.IP(b[:]).String()
	case 4:
		var b [16]byte
		if _, err := io.ReadFull(ctrl, b[:]); err != nil {
			return nil, err
		}
		relayHost = net.IP(b[:]).String()
	case 3:
		var l [1]byte
		if _, err := io.ReadFull(ctrl, l[:]); err != nil {
			return nil, err
		}
		hb := make([]byte, l[0])
		if _, err := io.ReadFull(ctrl, hb); err != nil {
			return nil, err
		}
		relayHost = string(hb)
	default:
		return nil, fmt.Errorf("socks5 udp associate 地址类型非法: %d", hdr[3])
	}
	if relayPort, err = readPort(); err != nil {
		return nil, err
	}
	if relayHost == "" || relayHost == "0.0.0.0" || relayHost == "::" {
		if ph, _, e := net.SplitHostPort(proxyAddr); e == nil {
			relayHost = ph
		}
	}
	raddr, err := net.ResolveUDPAddr("udp", net.JoinHostPort(relayHost, strconv.Itoa(relayPort)))
	if err != nil {
		return nil, err
	}
	conn, err := net.DialUDP("udp", nil, raddr)
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	addr, err := encodeAddr(target)
	if err != nil {
		return nil, err
	}
	pkt := make([]byte, 0, 3+len(addr)+len(data))
	pkt = append(pkt, 0, 0, 0)
	pkt = append(pkt, addr...)
	pkt = append(pkt, data...)
	if _, err := conn.Write(pkt); err != nil {
		return nil, fmt.Errorf("socks5 udp 发送失败: %w", err)
	}
	buf := make([]byte, 64*1024)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, err
	}
	if n < 4 {
		return nil, fmt.Errorf("socks5 udp 回包过短")
	}
	// RSV 必须是 0，FRAG 必须为 0（本实现不支持分片）：否则把残缺分片当完整载荷
	if buf[0] != 0 || buf[1] != 0 {
		return nil, fmt.Errorf("socks5 udp 回包 RSV 非零")
	}
	if buf[2] != 0 {
		return nil, fmt.Errorf("socks5 udp 分片不支持（FRAG=%d）", buf[2])
	}
	_, payload, _, err := parseAddrPrefix(buf[3:n])
	if err != nil {
		return nil, err
	}
	return payload, nil
}
