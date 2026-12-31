package main

// VMess（AEAD）客户端：TCP + AES-128-GCM chunk 流（最小可用，暂不支持 WebSocket / 非 AEAD alterId）。
//
// 请求头（AEAD 封装，v2ray-core proxy/vmess/aead）：
//
//	AuthID(16) || AES-GCM(len 2B) || nonce(8) || AES-GCM(明文头)
//
// 明文头：
//
//	ver(1)=1 | reqBodyIV(16) | reqBodyKey(16) | respHeader(1) | option(1)=ChunkStream
//	| (padLen<<4|security)(1) | 0(1) | cmd(1)=TCP | ATYP+ADDR+PORT | fnv1a32(4)
//
// 请求体（ChunkStream + AES-128-GCM）：[len u16 BE = 明文长+16][AES-GCM(chunk)]，
// nonce = 2B 计数器(BE) + IV[2:12]；响应体同理，用 sha256(reqBodyKey/IV)[:16] 派生。

import (
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/md5"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"hash"
	"hash/crc32"
	"hash/fnv"
	"io"
	"net"
	"strings"
	"sync"
	"time"
)

const (
	vmessKDFSalt = "VMess AEAD KDF"

	vmessAuthIDKeySalt     = "AES Auth ID Encryption"
	vmessHeaderLenKeySalt  = "VMess Header AEAD Key_Length"
	vmessHeaderLenIVSalt   = "VMess Header AEAD Nonce_Length"
	vmessHeaderKeySalt     = "VMess Header AEAD Key"
	vmessHeaderIVSalt      = "VMess Header AEAD Nonce"
	vmessRespLenKeySalt    = "AEAD Resp Header Len Key"
	vmessRespLenIVSalt     = "AEAD Resp Header Len IV"
	vmessRespHeaderKeySalt = "AEAD Resp Header Key"
	vmessRespHeaderIVSalt  = "AEAD Resp Header IV"

	vmessCmdTCP         = 0x01
	vmessSecAES128GCM   = 0x03
	vmessSecNone        = 0x05
	vmessOptChunkStream = 0x01

	vmessMaxChunk = 4096
)

// vmessKDF 是 v2ray 的嵌套 HMAC-SHA256 KDF（path 为空时 key 为 "VMess AEAD KDF"）。
func vmessKDF(key []byte, path ...string) []byte {
	var creator func() hash.Hash = func() hash.Hash {
		return hmac.New(sha256.New, []byte(vmessKDFSalt))
	}
	for _, v := range path {
		prev := creator
		val := []byte(v)
		creator = func() hash.Hash { return hmac.New(prev, val) }
	}
	h := creator()
	h.Write(key)
	return h.Sum(nil)
}

func vmessKDF16(key []byte, path ...string) []byte { return vmessKDF(key, path...)[:16] }

// vmessCmdKey = md5(uuid || "c48619fe-8f02-49e0-b9e9-edf763e17e21")，与 v2ray-core/Xray 的 protocol.NewID 一致。
func vmessCmdKey(uuid [16]byte) []byte {
	h := md5.New()
	h.Write(uuid[:])
	h.Write([]byte("c48619fe-8f02-49e0-b9e9-edf763e17e21"))
	return h.Sum(nil)
}

// vmessAuthID 生成 16 字节 AuthID：AES-ECB(KDF16(cmdKey,"AES Auth ID Encryption")) 加密
// [ts(8) | rand(4) | crc32(ts|rand)]。
func vmessAuthID(cmdKey []byte, ts int64) [16]byte {
	var in [16]byte
	binary.BigEndian.PutUint64(in[0:8], uint64(ts))
	_, _ = rand.Read(in[8:12])
	binary.BigEndian.PutUint32(in[12:16], crc32.ChecksumIEEE(in[:12]))
	block, _ := aes.NewCipher(vmessKDF16(cmdKey, vmessAuthIDKeySalt))
	var out [16]byte
	block.Encrypt(out[:], in[:])
	return out
}

func vmessGCM(key []byte) (cipher.AEAD, error) {
	b, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	return cipher.NewGCM(b)
}

// vmessSealHeader 把明文请求头封装成 AEAD 头（AuthID + 加密长度 + nonce + 加密头）。
func vmessSealHeader(cmdKey, data []byte) ([]byte, error) {
	authID := vmessAuthID(cmdKey, time.Now().Unix())
	nonce := make([]byte, 8)
	if _, err := rand.Read(nonce); err != nil {
		return nil, err
	}
	lenGCM, err := vmessGCM(vmessKDF16(cmdKey, vmessHeaderLenKeySalt, string(authID[:]), string(nonce)))
	if err != nil {
		return nil, err
	}
	lenIV := vmessKDF(cmdKey, vmessHeaderLenIVSalt, string(authID[:]), string(nonce))[:12]
	var lenBuf [2]byte
	binary.BigEndian.PutUint16(lenBuf[:], uint16(len(data)))
	encLen := lenGCM.Seal(nil, lenIV, lenBuf[:], authID[:])

	gcm, err := vmessGCM(vmessKDF16(cmdKey, vmessHeaderKeySalt, string(authID[:]), string(nonce)))
	if err != nil {
		return nil, err
	}
	iv := vmessKDF(cmdKey, vmessHeaderIVSalt, string(authID[:]), string(nonce))[:12]
	enc := gcm.Seal(nil, iv, data, authID[:])

	out := make([]byte, 0, 16+18+8+len(enc))
	out = append(out, authID[:]...)
	out = append(out, encLen...)
	out = append(out, nonce...)
	out = append(out, enc...)
	return out, nil
}

// vmessChunkNonce：12 字节 nonce = 2B 计数器(BE) + IV[2:12]。
func vmessChunkNonce(iv []byte, counter uint16) []byte {
	n := make([]byte, 12)
	binary.BigEndian.PutUint16(n[0:2], counter)
	copy(n[2:12], iv[2:12])
	return n
}

// parseVmessUUID 解析 UUID（复用 VLESS 的 16 字节 hex 解析）。
func parseVmessUUID(s string) ([16]byte, error) { return parseVlessUUID(s) }

type vmessConn struct {
	net.Conn

	reqKey   [16]byte
	reqIV    [16]byte
	respHdr  byte
	security byte

	respKey [16]byte
	respIV  [16]byte
	wNonce  uint16
	rNonce  uint16
	wmu     sync.Mutex
	rmu     sync.Mutex
	rbuf    []byte
	hdrDone bool
}

// dialVmess 建立 VMess（AEAD、TCP、AES-128-GCM chunk）连接并完成请求/响应头握手。
func dialVmess(ctx context.Context, n node, target string) (net.Conn, error) {
	raw, err := dialTCP(ctx, n.addr())
	if err != nil {
		return nil, err
	}
	if n.TLS {
		serverName := n.SNI
		if serverName == "" {
			serverName = n.Host
		}
		tlsConn := tls.Client(raw, &tls.Config{
			ServerName:         serverName,
			InsecureSkipVerify: n.Insecure,
			MinVersion:         tls.VersionTLS12,
		})
		dctx, cancel := context.WithTimeout(ctx, 10*time.Second)
		defer cancel()
		if err := tlsConn.HandshakeContext(dctx); err != nil {
			raw.Close()
			return nil, fmt.Errorf("vmess TLS 握手失败: %w", err)
		}
		raw = tlsConn
	}
	switch n.Net {
	case "", "tcp", "ws":
	default:
		raw.Close()
		return nil, fmt.Errorf("VMess 不支持 net=%s（仅支持 tcp/ws）", n.Net)
	}
	if n.Net == "ws" {
		wsHost := n.HostHdr
		if wsHost == "" {
			wsHost = n.SNI
		}
		if wsHost == "" {
			wsHost = n.Host
		}
		ws, err := dialWS(raw, wsHost, n.Path)
		if err != nil {
			raw.Close()
			return nil, err
		}
		raw = ws
	}
	uuid, err := parseVmessUUID(n.Password)
	if err != nil {
		raw.Close()
		return nil, fmt.Errorf("vmess UUID: %w", err)
	}
	security := byte(vmessSecAES128GCM)
	if strings.EqualFold(n.Scy, "none") {
		security = vmessSecNone
	}

	var reqIV, reqKey [16]byte
	if _, err := rand.Read(reqIV[:]); err != nil {
		raw.Close()
		return nil, err
	}
	if _, err := rand.Read(reqKey[:]); err != nil {
		raw.Close()
		return nil, err
	}
	var rb [1]byte
	_, _ = rand.Read(rb[:])
	respHdr := rb[0]

	host, portStr, err := net.SplitHostPort(target)
	if err != nil {
		raw.Close()
		return nil, fmt.Errorf("vmess 目标地址格式错误: %w", err)
	}
	port, err := strconvAtoi(portStr)
	if err != nil || port <= 0 || port > 65535 {
		raw.Close()
		return nil, fmt.Errorf("vmess 目标端口非法")
	}
	addrPart, err := encodeProxyAddr(host)
	if err != nil {
		raw.Close()
		return nil, err
	}
	// VMess 地址格式：端口(2) + ATYP + ADDR（v2ray-core 的 PortThenAddress）
	addr := make([]byte, 0, len(addrPart)+2)
	addr = append(addr, byte(port>>8), byte(port&0xFF))
	addr = append(addr, addrPart...)
	hdr := make([]byte, 0, 64+len(addr))
	hdr = append(hdr, 0x01) // version
	hdr = append(hdr, reqIV[:]...)
	hdr = append(hdr, reqKey[:]...)
	hdr = append(hdr, respHdr)
	hdr = append(hdr, vmessOptChunkStream)
	hdr = append(hdr, security) // paddingLen=0
	hdr = append(hdr, 0x00)     // reserved
	hdr = append(hdr, vmessCmdTCP)
	hdr = append(hdr, addr...)
	h := fnv.New32a()
	_, _ = h.Write(hdr)
	var sum [4]byte
	binary.BigEndian.PutUint32(sum[:], h.Sum32())
	hdr = append(hdr, sum[:]...)

	sealed, err := vmessSealHeader(vmessCmdKey(uuid), hdr)
	if err != nil {
		raw.Close()
		return nil, err
	}
	if _, err := raw.Write(sealed); err != nil {
		raw.Close()
		return nil, fmt.Errorf("vmess 写请求头: %w", err)
	}

	c := &vmessConn{
		Conn:     raw,
		reqKey:   reqKey,
		reqIV:    reqIV,
		respHdr:  respHdr,
		security: security,
	}
	// 响应头也是懒发送的（服务端 SetFlushNext，等首次回程数据才刷），
	// 放到首次 Read 时再解，避免和「客户端先发数据」互相等待。
	return c, nil
}

func (c *vmessConn) readResponseHeader() error {
	k := sha256.Sum256(c.reqKey[:])
	v := sha256.Sum256(c.reqIV[:])
	copy(c.respKey[:], k[:16])
	copy(c.respIV[:], v[:16])

	lenGCM, err := vmessGCM(vmessKDF16(c.respKey[:], vmessRespLenKeySalt))
	if err != nil {
		return err
	}
	lenIV := vmessKDF(c.respIV[:], vmessRespLenIVSalt)[:12]
	var encLen [18]byte
	if _, err := io.ReadFull(c.Conn, encLen[:]); err != nil {
		return fmt.Errorf("vmess 读响应头长度: %w", err)
	}
	decLen, err := lenGCM.Open(nil, lenIV, encLen[:], nil)
	if err != nil {
		return fmt.Errorf("vmess 解密响应头长度: %w", err)
	}
	length := int(binary.BigEndian.Uint16(decLen))

	gcm, err := vmessGCM(vmessKDF16(c.respKey[:], vmessRespHeaderKeySalt))
	if err != nil {
		return err
	}
	iv := vmessKDF(c.respIV[:], vmessRespHeaderIVSalt)[:12]
	enc := make([]byte, length+16)
	if _, err := io.ReadFull(c.Conn, enc); err != nil {
		return fmt.Errorf("vmess 读响应头: %w", err)
	}
	dec, err := gcm.Open(nil, iv, enc, nil)
	if err != nil {
		return fmt.Errorf("vmess 解密响应头: %w", err)
	}
	if len(dec) < 1 || dec[0] != c.respHdr {
		return fmt.Errorf("vmess 响应头校验失败")
	}
	return nil
}

func (c *vmessConn) Write(p []byte) (int, error) {
	c.wmu.Lock()
	defer c.wmu.Unlock()
	written := 0
	for len(p) > 0 {
		n := len(p)
		if n > vmessMaxChunk {
			n = vmessMaxChunk
		}
		chunk := p[:n]
		var lb [2]byte
		if c.security == vmessSecAES128GCM {
			gcm, err := vmessGCM(c.reqKey[:])
			if err != nil {
				return written, err
			}
			// 计数器是 uint16，回绕会复用 GCM nonce（破坏机密性与完整性）；
			// 保守处理：断链让上层重连（v2ray 的溢出语义是推进 IV 基值）。
			if c.wNonce == 0xFFFF {
				return written, io.EOF
			}
			nonce := vmessChunkNonce(c.reqIV[:], c.wNonce)
			c.wNonce++
			ct := gcm.Seal(nil, nonce, chunk, nil)
			binary.BigEndian.PutUint16(lb[:], uint16(len(ct)))
			if _, err := c.Conn.Write(lb[:]); err != nil {
				return written, err
			}
			if _, err := c.Conn.Write(ct); err != nil {
				return written, err
			}
		} else {
			binary.BigEndian.PutUint16(lb[:], uint16(len(chunk)))
			if _, err := c.Conn.Write(lb[:]); err != nil {
				return written, err
			}
			if _, err := c.Conn.Write(chunk); err != nil {
				return written, err
			}
		}
		written += n
		p = p[n:]
	}
	return written, nil
}

func (c *vmessConn) Read(p []byte) (int, error) {
	c.rmu.Lock()
	defer c.rmu.Unlock()
	if !c.hdrDone {
		if err := c.readResponseHeader(); err != nil {
			return 0, err
		}
		c.hdrDone = true
	}
	if len(c.rbuf) > 0 {
		n := copy(p, c.rbuf)
		c.rbuf = c.rbuf[n:]
		return n, nil
	}
	var lb [2]byte
	if _, err := io.ReadFull(c.Conn, lb[:]); err != nil {
		return 0, err
	}
	size := int(binary.BigEndian.Uint16(lb[:]))
	buf := make([]byte, size)
	if _, err := io.ReadFull(c.Conn, buf); err != nil {
		return 0, err
	}
	if c.security == vmessSecAES128GCM {
		if size == 16 { // 空 chunk = EOF
			return 0, io.EOF
		}
		gcm, err := vmessGCM(c.respKey[:])
		if err != nil {
			return 0, err
		}
		// 同上：接收侧计数回绕时主动断链，避免复用 nonce。
		if c.rNonce == 0xFFFF {
			return 0, io.EOF
		}
		// 同上：接收侧计数回绕时主动断链，避免复用 nonce。
		if c.rNonce == 0xFFFF {
			return 0, io.EOF
		}
		nonce := vmessChunkNonce(c.respIV[:], c.rNonce)
		c.rNonce++
		plain, err := gcm.Open(nil, nonce, buf, nil)
		if err != nil {
			return 0, fmt.Errorf("vmess 解密响应块: %w", err)
		}
		c.rbuf = plain
	} else {
		if size == 0 {
			return 0, io.EOF
		}
		c.rbuf = buf
	}
	n := copy(p, c.rbuf)
	c.rbuf = c.rbuf[n:]
	return n, nil
}

// vmessURIParams 是 vmess://base64(JSON) 里的字段（与 v2rayN 一致）。
type vmessURIParams struct {
	V    string `json:"v"`
	PS   string `json:"ps"`
	Add  string `json:"add"`
	Port any    `json:"port"`
	ID   string `json:"id"`
	Aid  any    `json:"aid"`
	Scy  string `json:"scy"`
	Net  string `json:"net"`
	Type string `json:"type"`
	Host string `json:"host"`
	Path string `json:"path"`
	TLS  string `json:"tls"`
	SNI  string `json:"sni"`
}

func anyToString(v any) string {
	switch t := v.(type) {
	case string:
		return t
	case float64:
		return fmt.Sprintf("%.0f", t)
	case bool:
		if t {
			return "true"
		}
		return "false"
	}
	return ""
}

// parseVmessURI 解析 vmess://base64(JSON)。
func parseVmessURI(uri string) (node, error) {
	body := strings.TrimPrefix(uri, "vmess://")
	body = strings.TrimSpace(body)
	if i := strings.Index(body, "#"); i >= 0 {
		body = body[:i]
	}
	raw, err := base64.RawStdEncoding.DecodeString(strings.TrimRight(body, "="))
	if err != nil {
		raw, err = base64.StdEncoding.DecodeString(body)
		if err != nil {
			return node{}, fmt.Errorf("vmess base64 解码失败: %w", err)
		}
	}
	var p vmessURIParams
	if err := json.Unmarshal(raw, &p); err != nil {
		return node{}, fmt.Errorf("vmess JSON 解析失败: %w", err)
	}
	host := strings.TrimSpace(p.Add)
	port := 0
	_, _ = fmt.Sscanf(anyToString(p.Port), "%d", &port)
	if host == "" || port <= 0 || port > 65535 {
		return node{}, fmt.Errorf("vmess 地址非法: %s:%s", p.Add, anyToString(p.Port))
	}
	aid := 0
	_, _ = fmt.Sscanf(anyToString(p.Aid), "%d", &aid)
	netw := strings.ToLower(strings.TrimSpace(p.Net))
	if netw == "" {
		netw = "tcp"
	}
	n := node{
		Host: host, Port: port, Password: strings.TrimSpace(p.ID),
		Protocol: "vmess", Region: "custom", ISP: "自定义",
		Name: strings.TrimSpace(p.PS), Scy: strings.ToLower(strings.TrimSpace(p.Scy)),
		Aid: aid, Net: netw, Path: p.Path, HostHdr: p.Host,
		SNI: strings.TrimSpace(p.SNI),
	}
	if n.Scy == "" {
		n.Scy = "auto"
	}
	if strings.EqualFold(strings.TrimSpace(p.TLS), "tls") {
		n.TLS = true
		if n.SNI == "" {
			if n.HostHdr != "" {
				n.SNI = n.HostHdr
			} else {
				n.SNI = host
			}
		}
	}
	return n, nil
}
