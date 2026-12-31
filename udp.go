package main

// SOCKS5 UDP ASSOCIATE + Shadowsocks 2017 AEAD UDP relay。
//
// 为什么需要：hev 只把 TCP 送进 SOCKS5，UDP（DNS/QUIC/语音/游戏）全被丢弃。
// 这里在内核侧补上 UDP：
//   App --UDP--> hev(tun) --UDP ASSOCIATE--> 本文件 --SS UDP--> 节点 --UDP--> 目标
//
// SS 2017 UDP 包格式：[salt 32B][AEAD( payload )]，nonce 全 0；
// payload = [ATYP][ADDR][PORT][DATA]；回包 payload 只有 DATA（无地址头）。

import (
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"strconv"
	"sync"
	"time"
)

// ssUDPEncrypt 加密一个 SS UDP 包（每次新 salt）。
func ssUDPEncrypt(key, plain []byte) ([]byte, error) {
	salt := make([]byte, 32)
	if _, err := rand.Read(salt); err != nil {
		return nil, err
	}
	sub := hkdfSHA1(key, salt, []byte("ss-subkey"), 32)
	block, err := aes.NewCipher(sub)
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, aead.NonceSize()) // UDP 固定全 0
	out := make([]byte, 0, 32+len(plain)+aead.Overhead())
	out = append(out, salt...)
	return aead.Seal(out, nonce, plain, nil), nil
}

// ssUDPDecrypt 解密一个 SS UDP 回包。
func ssUDPDecrypt(key, pkt []byte) ([]byte, error) {
	if len(pkt) < 32+16 {
		return nil, errors.New("UDP 包太短")
	}
	salt := pkt[:32]
	sub := hkdfSHA1(key, salt, []byte("ss-subkey"), 32)
	block, err := aes.NewCipher(sub)
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	nonce := make([]byte, aead.NonceSize())
	return aead.Open(nil, nonce, pkt[32:], nil)
}

// encodeAddr 把 host:port 编成 SOCKS5 地址头（ATYP + ADDR + PORT）。
func encodeAddr(target string) ([]byte, error) {
	host, portStr, err := net.SplitHostPort(target)
	if err != nil {
		return nil, err
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		return nil, fmt.Errorf("端口非法 %q", portStr)
	}
	var b []byte
	if ip := net.ParseIP(host); ip != nil {
		if v4 := ip.To4(); v4 != nil {
			b = append([]byte{1}, v4...)
		} else {
			b = append([]byte{4}, ip.To16()...)
		}
	} else {
		if len(host) > 255 {
			return nil, errors.New("域名过长")
		}
		b = append([]byte{3, byte(len(host))}, []byte(host)...)
	}
	return append(b, byte(port>>8), byte(port)), nil
}

// parseAddrPrefix 从 SOCKS5 地址头里解出 host:port，返回剩余数据与消耗长度。
func parseAddrPrefix(b []byte) (target string, rest []byte, n int, err error) {
	if len(b) < 1 {
		return "", nil, 0, io.ErrUnexpectedEOF
	}
	atyp := b[0]
	idx := 1
	var host string
	switch atyp {
	case 1:
		if len(b) < idx+4+2 {
			return "", nil, 0, io.ErrUnexpectedEOF
		}
		host = net.IP(b[idx : idx+4]).String()
		idx += 4
	case 4:
		if len(b) < idx+16+2 {
			return "", nil, 0, io.ErrUnexpectedEOF
		}
		host = net.IP(b[idx : idx+16]).String()
		idx += 16
	case 3:
		if len(b) < idx+1 {
			return "", nil, 0, io.ErrUnexpectedEOF
		}
		l := int(b[idx])
		idx++
		if len(b) < idx+l+2 {
			return "", nil, 0, io.ErrUnexpectedEOF
		}
		host = string(b[idx : idx+l])
		idx += l
	default:
		return "", nil, 0, fmt.Errorf("未知 ATYP %d", atyp)
	}
	port := int(binary.BigEndian.Uint16(b[idx : idx+2]))
	idx += 2
	return net.JoinHostPort(host, strconv.Itoa(port)), b[idx:], idx, nil
}

// serveUDPAssociate 处理 SOCKS5 cmd=3：开一个本地 UDP 口接客户端数据报，
// TCP 控制连接活着期间一直转发；控制连接断开即回收。
func (s *socksServer) serveUDPAssociate(ctl net.Conn) {
	// 绑定到控制连接的目的 IP：监听 0.0.0.0 时局域网客户端拿 127.0.0.1 是连不通的。
	// 回环客户端不受影响（目的 IP 就是 127.0.0.1）。
	localIP := net.IPv4(127, 0, 0, 1)
	if ta, ok := ctl.LocalAddr().(*net.TCPAddr); ok && ta.IP != nil && !ta.IP.IsUnspecified() {
		localIP = ta.IP
	}
	var expectedIP net.IP
	if ta, ok := ctl.RemoteAddr().(*net.TCPAddr); ok {
		expectedIP = ta.IP
	}
	pc, err := net.ListenUDP("udp", &net.UDPAddr{IP: localIP})
	if err != nil {
		ctl.Write([]byte{5, 0x01, 0, 1, 0, 0, 0, 0, 0, 0})
		return
	}
	defer pc.Close()

	// 回复实际绑定的 UDP 地址，客户端据此发数据报
	la := pc.LocalAddr().(*net.UDPAddr)
	rep := []byte{5, 0, 0, 1}
	rep = append(rep, la.IP.To4()...)
	rep = append(rep, byte(la.Port>>8), byte(la.Port))
	if _, err := ctl.Write(rep); err != nil {
		return
	}
	if s.logger {
		log.Printf("[socks5] UDP ASSOCIATE %s -> %s", ctl.RemoteAddr(), la.String())
	}

	done := make(chan struct{})
	go func() {
		io.Copy(io.Discard, ctl)
		close(done)
	}()

	// 每个会话最多打 3 条数据报日志，避免刷屏
	logged := 0
	buf := make([]byte, 64*1024)
	for {
		select {
		case <-done:
			return
		default:
		}
		_ = pc.SetReadDeadline(time.Now().Add(time.Second))
		n, cli, err := pc.ReadFromUDP(buf)
		if err != nil {
			if ne, ok := err.(net.Error); ok && ne.Timeout() {
				continue
			}
			return
		}
		// RFC 1928：只接受与 TCP 控制连接同源的数据报，避免本机任意进程直接借道
		if expectedIP != nil && cli != nil && !cli.IP.Equal(expectedIP) {
			continue
		}
		pkt := make([]byte, n)
		copy(pkt, buf[:n])
		verbose := logged < 3
		if verbose {
			logged++
		}
		release, ok := acquireUDPSlot()
		if !ok {
			continue
		}
		go func() {
			defer release()
			s.relayUDPDatagram(pc, cli, pkt, verbose)
		}()
	}
}

// udpSlots 限制并发在途的 UDP 数据报数：每包一个 goroutine（+ 节点 UDP socket），
// 本地被洪泛时不设上限会耗尽 goroutine / fd。满了直接丢包（与 UDP 本就丢包的语义一致）。
const maxInflightUDP = 64

var udpSlots = make(chan struct{}, maxInflightUDP)

func acquireUDPSlot() (func(), bool) {
	select {
	case udpSlots <- struct{}{}:
		return func() { <-udpSlots }, true
	default:
		return nil, false
	}
}

// relayUDPDatagram 把一个客户端数据报经节点转发到目标，再把回包送回去。
func (s *socksServer) relayUDPDatagram(pc *net.UDPConn, cli *net.UDPAddr, pkt []byte, verbose bool) {
	if s.pool == nil {
		return
	}
	// SOCKS5 UDP 请求头：RSV(2) FRAG(1) ATYP...
	if len(pkt) < 4 || pkt[0] != 0 || pkt[1] != 0 {
		return
	}
	if pkt[2] != 0 { // 不支持分片：直接丢弃
		return
	}
	target, data, _, err := parseAddrPrefix(pkt[3:])
	if err != nil {
		return
	}
	dec, err := s.udpRoundTrip(target, data, verbose)
	if err != nil {
		log.Printf("[socks5] UDP %s %v", target, err)
		return
	}
	// 回给客户端：SOCKS5 UDP 头（目标地址 + 数据）
	hdr, err := encodeAddr(target)
	if err != nil {
		return
	}
	resp := append([]byte{0, 0, 0}, hdr...)
	resp = append(resp, dec...)
	_, _ = pc.WriteToUDP(resp, cli)
}

// udpRoundTrip 把一个 UDP 数据报经节点发到目标，最多等 3s 取回包，返回解密后的载荷（只有 DATA，无地址头）。
func (s *socksServer) udpRoundTrip(target string, data []byte, verbose bool) ([]byte, error) {
	// 自定义节点走 Xray 外部内核时，UDP 也经它的 SOCKS5 UDP ASSOCIATE 转发
	if upstreamSocksAddr != "" {
		return udpSocksRoundTrip(upstreamSocksAddr, target, data)
	}
	// 内置 CC 源：UDP 数据报直接发到最快节点（14B XOR 帧）；回包在 relayUDPDatagram 处理不了
	// 每包新建 socket 的结构，这里沿用「一发一收」的往返模式，与 ccspeed 的常驻中继等价
	if ccEnabled {
		host, portStr, err := net.SplitHostPort(target)
		if err != nil {
			return nil, fmt.Errorf("目标地址非法 %q: %w", target, err)
		}
		port, err := strconv.Atoi(portStr)
		if err != nil {
			return nil, err
		}
		ip, err := ccResolveIPv4(context.Background(), host)
		if err != nil {
			return nil, fmt.Errorf("解析 %s: %w", host, err)
		}
		// 直接用固定节点 / 本区首个节点：ccDialNode 会对每个候选开 TCP 连接且连接被丢弃，
		// 每个 UDP 包都来一遍既泄漏连接又会让 UDP 落到别的地区节点上
		cands := s.pool.ccCandidates()
		if len(cands) == 0 {
			cands = ccNodes
		}
		raddr, err := net.ResolveUDPAddr("udp", cands[0].addr())
		if err != nil {
			return nil, err
		}
		conn, err := newDialer(3 * time.Second).DialContext(context.Background(), "udp", raddr.String())
		if err != nil {
			return nil, err
		}
		defer conn.Close()
		_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
		if _, err := conn.Write(ccUDPFrame(ccUDPAssoc(), ip, port, data)); err != nil {
			return nil, err
		}
		rbuf := make([]byte, 64*1024)
		rn, err := conn.Read(rbuf)
		if err != nil || rn <= 0 {
			return nil, fmt.Errorf("无回包: %v", err)
		}
		_, _, dec, ok := ccUDPFrameParse(rbuf[:rn])
		if !ok {
			return nil, errors.New("回包过短")
		}
		return dec, nil
	}
	n, _ := s.pool.snapshot()
	// 自定义节点按协议分支：trojan/vless/vmess 的 UDP 不走 Shadowsocks UDP 加密，
	// 直接发 SS UDP 密文会被服务端拒收并卡 3s；明确不支持而非静默失败。
	if s.pool.custom != nil && s.pool.custom.Protocol != "ss" {
		return nil, fmt.Errorf("该协议（%s）不支持 UDP 转发", s.pool.custom.Protocol)
	}
	if n.Password == "" {
		return nil, errors.New("无节点密码")
	}
	key := evpBytesToKey([]byte(n.Password), 32)

	plain, err := encodeAddr(target)
	if err != nil {
		return nil, err
	}
	plain = append(plain, data...)
	enc, err := ssUDPEncrypt(key, plain)
	if err != nil {
		return nil, err
	}
	// 内置 zs 隧道的 UDP 需要 preamble 鉴权（实验性，见 udpPreamble 注释）；
	// 自定义节点是标准 Shadowsocks，服务端不认 preamble，拼上必然被丢弃。
	if s.pool.custom == nil {
		if pre := s.pool.udpPreamble(target); len(pre) > 0 {
			enc = append(append([]byte{}, pre...), enc...)
		}
	}

	raddr, err := net.ResolveUDPAddr("udp", n.addr())
	if err != nil {
		return nil, err
	}
	conn, err := newDialer(3 * time.Second).DialContext(context.Background(), "udp", raddr.String())
	if err != nil {
		return nil, err
	}
	defer conn.Close()

	_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
	if _, err := conn.Write(enc); err != nil {
		return nil, fmt.Errorf("发送失败: %v", err)
	}
	if verbose {
		log.Printf("[socks5] UDP %s 发包 %dB", target, len(data))
	}
	rbuf := make([]byte, 64*1024)
	rn, err := conn.Read(rbuf)
	if err != nil || rn <= 0 {
		return nil, fmt.Errorf("无回包: %v", err)
	}
	dec, err := ssUDPDecrypt(key, rbuf[:rn])
	if err != nil {
		return nil, fmt.Errorf("回包解密失败: %v", err)
	}
	if verbose {
		log.Printf("[socks5] UDP %s 收包 %dB", target, len(dec))
	}
	return dec, nil
}

// serveUDPInTCP 处理 SOCKS5 cmd=5（hev-socks5-tunnel 的 UDP-in-TCP 扩展）：
// 请求头后回标准 SOCKS5 成功应答，随后在同一条 TCP 流上双向收发带长度前缀的 UDP 数据报帧：
//
//	[datlen u16 BE][hdrlen u8][ATYP+ADDR+PORT][DATA]   hdrlen = 3 + len(addr)
//
// 每个数据报独立往返（3s 超时），回包用请求帧里的地址头写回。
func (s *socksServer) serveUDPInTCP(ctl net.Conn) {
	if _, err := ctl.Write([]byte{5, 0, 0, 1, 0, 0, 0, 0, 0, 0}); err != nil {
		return
	}
	if s.logger {
		log.Printf("[socks5] UDP-in-TCP %s", ctl.RemoteAddr())
	}

	var wmu sync.Mutex
	writeFrame := func(addr, data []byte) error {
		if len(data) > 65535 {
			data = data[:65535]
		}
		hdrlen := 3 + len(addr)
		if hdrlen > 255 {
			return fmt.Errorf("hdrlen 超长 %d", hdrlen)
		}
		frame := make([]byte, 0, 3+len(addr)+len(data))
		frame = append(frame, byte(len(data)>>8), byte(len(data)))
		frame = append(frame, byte(hdrlen))
		frame = append(frame, addr...)
		frame = append(frame, data...)
		wmu.Lock()
		defer wmu.Unlock()
		_, err := ctl.Write(frame)
		return err
	}

	var pre [3]byte
	first := true
	for {
		if _, err := io.ReadFull(ctl, pre[:]); err != nil {
			return
		}
		datlen := int(binary.BigEndian.Uint16(pre[0:2]))
		hdrlen := int(pre[2])
		if hdrlen < 5 {
			log.Printf("[socks5] UDP-in-TCP 非法帧 hdrlen=%d", hdrlen)
			return
		}
		addrBuf := make([]byte, hdrlen-3)
		if _, err := io.ReadFull(ctl, addrBuf); err != nil {
			return
		}
		data := make([]byte, datlen)
		if _, err := io.ReadFull(ctl, data); err != nil {
			return
		}
		target, _, _, err := parseAddrPrefix(addrBuf)
		if err != nil {
			continue
		}
		verbose := first && s.logger
		first = false
		if verbose {
			log.Printf("[socks5] UDP-in-TCP 首个数据报 %s %dB", target, len(data))
		}
		release, ok := acquireUDPSlot()
		if !ok {
			continue
		}
		go func(target string, addrBuf, data []byte, verbose bool) {
			defer release()
			resp, err := s.udpRoundTrip(target, data, verbose)
			if err != nil {
				if verbose {
					log.Printf("[socks5] UDP-in-TCP %s %v", target, err)
				}
				return
			}
			if err := writeFrame(addrBuf, resp); err != nil {
				log.Printf("[socks5] UDP-in-TCP 回写失败: %v", err)
			}
		}(target, addrBuf, data, verbose)
	}
}
