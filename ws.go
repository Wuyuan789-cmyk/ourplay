package main

// WebSocket 客户端传输（RFC 6455）：VLESS / VMess 的 net=ws 共用。
// 握手完成后把 WS 二进制帧当成普通字节流（net.Conn）：写时加掩码，读时剥掉帧头。

import (
	"bufio"
	"crypto/rand"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
)

// maxFramePayload：单个 WebSocket 帧的最大字节数。
// 代理转发的单帧远小于这个量级（TCP 负载会被拆帧），限制它是为了防止
// 服务端报一个假的大长度把进程直接 OOM 掉。
const maxFramePayload = 4 << 20 // 4 MiB

type wsConn struct {
	net.Conn
	br   *bufio.Reader
	wmu  sync.Mutex
	rmu  sync.Mutex
	rbuf []byte
}

// dialWS 在已建立的连接（TCP 或 TLS）上做 WebSocket 升级。
// host 是 Host 头（空则用连接目标 host），path 是请求路径（默认 "/"）。
func dialWS(conn net.Conn, host, path string) (net.Conn, error) {
	if path == "" {
		path = "/"
	}
	if !strings.HasPrefix(path, "/") {
		path = "/" + path
	}
	if host == "" {
		host = conn.RemoteAddr().String()
		if h, _, err := net.SplitHostPort(host); err == nil {
			host = h
		}
	}
	key := make([]byte, 16)
	if _, err := rand.Read(key); err != nil {
		return nil, err
	}
	req := "GET " + path + " HTTP/1.1\r\n" +
		"Host: " + host + "\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Key: " + base64.StdEncoding.EncodeToString(key) + "\r\n" +
		"Sec-WebSocket-Version: 13\r\n\r\n"
	if _, err := conn.Write([]byte(req)); err != nil {
		return nil, fmt.Errorf("ws 写握手: %w", err)
	}
	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, &http.Request{Method: "GET"})
	if err != nil {
		return nil, fmt.Errorf("ws 读握手响应: %w", err)
	}
	if resp.StatusCode != http.StatusSwitchingProtocols {
		return nil, fmt.Errorf("ws 握手失败: HTTP %d", resp.StatusCode)
	}
	// RFC 6455：校验 Sec-WebSocket-Accept，避免把非 WS 响应（或中间设备改写）当成帧流解析
	sum := sha1.Sum([]byte(base64.StdEncoding.EncodeToString(key) + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"))
	expected := base64.StdEncoding.EncodeToString(sum[:])
	if !strings.EqualFold(strings.TrimSpace(resp.Header.Get("Sec-WebSocket-Accept")), expected) {
		return nil, fmt.Errorf("ws 握手响应缺少/错误的 Sec-WebSocket-Accept")
	}
	return &wsConn{Conn: conn, br: br}, nil
}

func (c *wsConn) Write(p []byte) (int, error) {
	c.wmu.Lock()
	defer c.wmu.Unlock()
	written := 0
	for len(p) > 0 {
		n := len(p)
		if n > 32*1024 {
			n = 32 * 1024
		}
		if err := c.writeFrameLocked(0x2, p[:n]); err != nil {
			return written, err
		}
		written += n
		p = p[n:]
	}
	return written, nil
}

// writeControlFrame 控制帧（pong）写入口：与数据帧共用同一把写锁，
// 否则 Read 侧回 pong 会插入 relay 正在写的数据帧中间，整条流失步。
func (c *wsConn) writeControlFrame(op byte, data []byte) error {
	c.wmu.Lock()
	defer c.wmu.Unlock()
	return c.writeFrameLocked(op, data)
}

// writeFrameLocked 调用方必须已持有 wmu；帧头与掩码载荷合并为一次 Write，
// 避免两段写之间被其它 goroutine 插帧。
func (c *wsConn) writeFrameLocked(op byte, data []byte) error {
	hdr := make([]byte, 0, 14)
	hdr = append(hdr, 0x80|op)
	n := len(data)
	switch {
	case n < 126:
		hdr = append(hdr, 0x80|byte(n))
	case n <= 0xFFFF:
		hdr = append(hdr, 0x80|126, byte(n>>8), byte(n))
	default:
		hdr = append(hdr, 0x80|127)
		var lb [8]byte
		binary.BigEndian.PutUint64(lb[:], uint64(n))
		hdr = append(hdr, lb[:]...)
	}
	var mk [4]byte
	if _, err := rand.Read(mk[:]); err != nil {
		return err
	}
	hdr = append(hdr, mk[:]...)
	masked := make([]byte, n)
	for i := 0; i < n; i++ {
		masked[i] = data[i] ^ mk[i%4]
	}
	_, err := c.Conn.Write(append(hdr, masked...))
	return err
}

func (c *wsConn) readFrame() (byte, []byte, error) {
	var h [2]byte
	if _, err := io.ReadFull(c.br, h[:]); err != nil {
		return 0, nil, err
	}
	op := h[0] & 0x0f
	masked := h[1]&0x80 != 0
	ln := int(h[1] & 0x7f)
	switch ln {
	case 126:
		var b [2]byte
		if _, err := io.ReadFull(c.br, b[:]); err != nil {
			return 0, nil, err
		}
		ln = int(binary.BigEndian.Uint16(b[:]))
	case 127:
		var b [8]byte
		if _, err := io.ReadFull(c.br, b[:]); err != nil {
			return 0, nil, err
		}
		// 先按 uint64 比较再转 int：32 位构建上 int 截断会绕过 maxFramePayload 检查
		raw := binary.BigEndian.Uint64(b[:])
		if raw > maxFramePayload {
			return 0, nil, fmt.Errorf("ws 帧过长: %d", raw)
		}
		ln = int(raw)
	}
	// 帧长上限：服务端（或中间人）报一个超大长度时，直接 make 会把进程 OOM 掉。
	// 代理转发的单帧远小于这个量级，超出即视为协议异常。
	if ln < 0 || ln > maxFramePayload {
		return 0, nil, fmt.Errorf("ws 帧过长: %d", ln)
	}
	var mk [4]byte
	if masked {
		if _, err := io.ReadFull(c.br, mk[:]); err != nil {
			return 0, nil, err
		}
	}
	payload := make([]byte, ln)
	if _, err := io.ReadFull(c.br, payload); err != nil {
		return 0, nil, err
	}
	if masked {
		for i := range payload {
			payload[i] ^= mk[i%4]
		}
	}
	return op, payload, nil
}

func (c *wsConn) Read(p []byte) (int, error) {
	c.rmu.Lock()
	defer c.rmu.Unlock()
	for len(c.rbuf) == 0 {
		op, payload, err := c.readFrame()
		if err != nil {
			return 0, err
		}
		switch op {
		case 0x1, 0x2, 0x0: // text / binary / continuation
			c.rbuf = payload
		case 0x8: // close
			return 0, io.EOF
		case 0x9: // ping → pong
			_ = c.writeControlFrame(0xA, payload)
		case 0xA: // pong
		}
	}
	n := copy(p, c.rbuf)
	c.rbuf = c.rbuf[n:]
	return n, nil
}
