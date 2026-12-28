// mihomo 内核的 Android JNI 入口（go build -buildmode=c-shared）。
//
// 为什么不用 gomobile：项目里已有的 datapath.aar 也是 gomobile 产物，
// 两个 AAR 会各自带 go.Seq 与 libgojni.so，类与库名冲突。
// 改用 c-shared 输出 libmihomo.so，JNI 胶水自己写（见 jni.c）。
package main

/*
#include <stdlib.h>
extern int protect_fd(int fd);
*/
import "C"

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/common/utils"
	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/config"
	Cc "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/hub/executor"
	LC "github.com/metacubex/mihomo/listener/config"
	"github.com/metacubex/mihomo/listener/sing_tun"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
	"github.com/sirupsen/logrus"
)

var (
	mu       sync.Mutex
	listener *sing_tun.Listener
)

func init() {
	// 每个出站 socket 在 connect 前交给 App 调 VpnService.protect，
	// 否则内核自己的连接会被本 App 的 TUN 捕获，自环到超时。
	dialer.DefaultSocketHook = func(_, _ string, conn syscall.RawConn) error {
		return conn.Control(func(fd uintptr) {
			C.protect_fd(C.int(fd))
		})
	}
}

func main() {}

//export MihomoStart
func MihomoStart(configPath, stack, address, dns *C.char, tunFd C.int) *C.char {
	mu.Lock()
	defer mu.Unlock()

	if int(tunFd) <= 0 {
		return C.CString("TUN fd 无效")
	}
	// 从这里开始 fd 归本进程所有：失败路径必须关掉，否则 TUN 接口无人读取会断网
	fail := func(msg string) *C.char {
		_ = syscall.Close(int(tunFd))
		return C.CString(msg)
	}
	raw, err := readFile(C.GoString(configPath))
	if err != nil {
		return fail(err.Error())
	}
	// mihomo 默认 home 是 /sdcard/.config/mihomo（应用不可写），
	// 用配置文件所在目录作 home：缓存、geodata 都落在 App 私有目录里
	if dir := filepath.Dir(C.GoString(configPath)); dir != "" {
		Cc.SetHomeDir(filepath.Join(dir, "mihomo"))
	}
	cfg, err := config.Parse(raw)
	if err != nil {
		return fail("解析配置失败: " + err.Error())
	}
	// 先加载分流/代理/DNS，再接管 TUN，顺序反了会拿到空路由表。
	// 用 hub.ApplyConfig 而不是 executor.ApplyConfig：后者不启动 external-controller
	// （REST API：实时连接 / 内存等），hub 版本会额外 applyRoute → ReCreateServer。
	hub.ApplyConfig(cfg)

	tunStack, ok := Cc.StackTypeMapping[strings.ToLower(C.GoString(stack))]
	if !ok {
		tunStack = Cc.TunSystem
	}
	var prefix4, prefix6 []netip.Prefix
	for _, a := range strings.Split(C.GoString(address), ",") {
		a = strings.TrimSpace(a)
		if a == "" {
			continue
		}
		prefix, perr := netip.ParsePrefix(a)
		if perr != nil {
			return fail(fmt.Sprintf("TUN 地址非法 %q: %v", a, perr))
		}
		if prefix.Addr().Is4() {
			prefix4 = append(prefix4, prefix)
		} else {
			prefix6 = append(prefix6, prefix)
		}
	}
	// any:53 = 拦下所有进入 TUN 的 DNS 查询（FlClash/ClashMeta 同款）。
	// 只劫持 VpnService 登记的那个 DNS 地址会漏掉系统解析器实际用的其它地址，
	// 漏掉的查询会被当作普通流量往网关发，结果就是 UnknownHostException。
	dnsHijack := []string{"any:53", "tcp://any:53"}

	options := LC.Tun{
		Enable:              true,
		Device:              "ourplay",
		Stack:               tunStack,
		DNSHijack:           dnsHijack,
		AutoRoute:           false, // 路由由 VpnService 建
		AutoDetectInterface: false, // 出站靠 protect_fd 绕开 TUN
		Inet4Address:        prefix4,
		Inet6Address:        prefix6,
		MTU:                 9000,
		FileDescriptor:      int(tunFd),
	}
	// 自检：TUN 建好之后，分别用「挂了 protect 钩子的 dialer」和「裸 net.Dialer」各连一次。
	// 两者都超时 = protect 没生效；只有裸的连接超时 = 钩子正常。
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 12*time.Second)
		defer cancel()
		if c, e := dialer.DialContext(ctx, "tcp", "223.5.5.5:443"); e != nil {
			logrus.Warnf("[selftest] hooked dial 223.5.5.5:443 -> %v", e)
		} else {
			c.Close()
			logrus.Infof("[selftest] hooked dial 223.5.5.5:443 ok")
		}
		var d net.Dialer
		if c, e := d.DialContext(ctx, "tcp", "223.5.5.5:443"); e != nil {
			logrus.Warnf("[selftest] plain dial 223.5.5.5:443 -> %v", e)
		} else {
			c.Close()
			logrus.Infof("[selftest] plain dial 223.5.5.5:443 ok")
		}
	}()

	ln, err := sing_tun.New(options, tunnel.Tunnel)
	if err != nil {
		return fail("启动 TUN 失败: " + err.Error())
	}
	listener = ln
	log.Infoln("[mihomo] TUN 已接管 fd=%d stack=%s", int(tunFd), C.GoString(stack))
	return nil
}

//export MihomoStop
func MihomoStop() {
	mu.Lock()
	defer mu.Unlock()
	if listener != nil {
		_ = listener.Close()
		listener = nil
	}
	executor.Shutdown()
}

//export MihomoVersion
func MihomoVersion() *C.char {
	return C.CString(Cc.Version)
}

func readFile(path string) ([]byte, error) {
	if path == "" {
		return nil, errors.New("配置路径为空")
	}
	return osReadFile(path)
}

// MihomoProbe 让内核自己去测一个节点的延迟（Wall clock 内的真实链路），
// 返回毫秒数；-1=没有这个代理，-2=测速失败。
//
// 为什么不让 App 建 socket 探测：为了内核出网，App 进程必须排除出 TUN，
// 于是 App 的 socket 走底层网络，压根测不到隧道。
//
//export MihomoProbe
func MihomoProbe(name *C.char) C.int {
	all := tunnel.Proxies()
	p, ok := all[C.GoString(name)]
	if !ok {
		// 名字对不上就退到我们配置里唯一的代理组；再不行取任意一个非直连代理
		p, ok = all["PROXY"]
	}
	if !ok {
		for k, v := range all {
			if k == "DIRECT" || k == "REJECT" || k == "PASS" || k == "COMPATIBLE" {
				continue
			}
			p, ok = v, true
			break
		}
	}
	if !ok {
		names := make([]string, 0, len(all))
		for k := range all {
			names = append(names, k)
		}
		logrus.Warnf("[probe] 找不到可测的代理，现有 %d 个: %v", len(all), names)
		return -1
	}
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	// 必须做真实 HTTP 请求，不能只 DialContext：
	// 节点服务器拒绝 UUID 时 TCP/TLS 握手照样成功，DialContext 会误报"正常"。
	delay, err := p.URLTest(ctx, "http://cp.cloudflare.com/generate_204",
		utils.IntRanges[uint16]{utils.NewRange[uint16](200, 204)})
	if err != nil {
		return -2
	}
	return C.int(delay)
}

// MihomoTraffic 返回内核自启动以来累计的上/下行字节数（"up,down"）。
//
// 注意只能用 Total()：Now() 是每秒瞬时值（每秒清零），按秒级以外的时间点采样
// 大概率读到 0，用它判断"有没有流量"会一直误报。
// 用它判断数据面是否真的在工作，比主动探测可靠：探测目标可能被节点屏蔽，
// 但只要有业务流量在走，隧道就是通的。
//
//export MihomoTraffic
func MihomoTraffic() *C.char {
	up, down := statistic.DefaultManager.Total()
	return C.CString(fmt.Sprintf("%d,%d", up, down))
}
