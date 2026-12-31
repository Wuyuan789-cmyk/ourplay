//go:build !windows

package main

// Android 上 VPN 应用自己的 socket 会被自己的 TUN 捕获（addDisallowedApplication
// 在多数 ROM 上并不生效），出站连接于是回环到本进程，表现为每条连接都挂到超时。
// 唯一可靠的办法是 FlClash / ClashMetaForAndroid 的做法：
// 每个出站 socket 在 connect 之前把 fd 通过 SCM_RIGHTS 交给 App，由 App 调
// VpnService.protect(fd) 打上「绕过 VPN」的标记。
//
// 内核是独立进程，所以用抽象命名空间的 Unix socket（@ourplay-protect）跟 App 通信：
// 发一个 fd → App protect 后回一个字节 → 内核继续 connect。

import (
	"fmt"
	"log"
	"net"
	"os"
	"sync"
	"syscall"
	"time"
)

var (
	protectMu   sync.Mutex
	protectFile *os.File
	protectFail int
	protectSent int
)

// openProtectChannel 连接 App 端 LocalServerSocket 暴露的抽象命名空间地址。
// 连不上不算致命：记一条日志，出站走老路（可能自捕获）。
func openProtectChannel(name string) {
	if name == "" {
		return
	}
	d := net.Dialer{Timeout: 3 * time.Second}
	c, err := d.Dial("unix", "@"+name)
	if err != nil {
		log.Printf("[protect] 保护通道连接失败: %v（内核出网可能被 TUN 自捕获）", err)
		return
	}
	uc, ok := c.(*net.UnixConn)
	if !ok {
		_ = c.Close()
		return
	}
	f, err := uc.File()
	_ = uc.Close()
	if err != nil {
		log.Printf("[protect] 保护通道取 fd 失败: %v", err)
		return
	}
	// File() 拿到的副本继承 O_NONBLOCK，阻塞模式下 Sendmsg/Read 才不会返回 EAGAIN
	if err := syscall.SetNonblock(int(f.Fd()), false); err != nil {
		log.Printf("[protect] 保护通道设置阻塞模式失败: %v", err)
	}
	protectFile = f
	log.Printf("[protect] 保护通道已建立: @%s", name)
}

// protectFd 把 fd 交给 App 保护，并等它回 ack（必须保护完成才能 connect）。
func protectFd(fd int) {
	protectMu.Lock()
	defer protectMu.Unlock()
	f := protectFile
	if f == nil {
		return
	}
	rc, err := f.SyscallConn()
	if err != nil {
		return
	}
	if protectSent < 3 {
		protectSent++
		log.Printf("[protect] 发送 socket fd=%d", fd)
	}
	var serr error
	if err := rc.Control(func(cfd uintptr) {
		// App 端一次卡顿/JNI 阻塞不应把所有出站拨号永久挂死，2s 内收不到 ack 就放弃这次保护。
		_ = syscall.SetsockoptTimeval(int(cfd), syscall.SOL_SOCKET, syscall.SO_RCVTIMEO, &syscall.Timeval{Sec: 2})
		serr = syscall.Sendmsg(int(cfd), []byte{1}, syscall.UnixRights(fd), nil, 0)
		if serr != nil {
			return
		}
		var buf [1]byte
		n, rerr := syscall.Read(int(cfd), buf[:])
		if rerr != nil {
			serr = rerr
			return
		}
		if n != 1 {
			serr = fmt.Errorf("protect ack short read: %d", n)
		}
	}); err != nil {
		serr = err
	}
	if serr != nil {
		protectFail++
		if protectFail == 1 || protectFail%100 == 0 {
			log.Printf("[protect] 保护失败（第 %d 次）: %v", protectFail, serr)
		}
	}
}

// protectControl 是 net.Dialer.Control：在 socket() 之后、connect() 之前执行。
func protectControl(_, _ string, c syscall.RawConn) error {
	if protectFile == nil {
		return nil
	}
	var cerr error
	if err := c.Control(func(fd uintptr) { protectFd(int(fd)) }); err != nil {
		cerr = err
	}
	return cerr
}

// newDialer 返回带保护钩子的 dialer；所有出站连接都必须用它。
func newDialer(timeout time.Duration) *net.Dialer {
	return &net.Dialer{Timeout: timeout, Control: protectControl}
}
