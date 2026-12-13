package main

// IP 级分流规则：国内直连、其余走隧道、可拒绝。
//
// 规则文件每行一条：`IP-CIDR,1.2.3.0/24,DIRECT|PROXY|REJECT`
// 以 # 开头的行是注释。目标不是 IP（域名）时无法匹配，按默认 PROXY 处理。
//
// 为什么只做 IP 级：hev 送进 SOCKS5 的目标已经是 IP（没有 fake-ip / DNS 嗅探），
// 想做域名规则必须先实现 fake-ip 体系，那是另一个量级的工程。

import (
	"bufio"
	"fmt"
	"net"
	"os"
	"strings"
)

type routeAction int

const (
	actionProxy routeAction = iota
	actionDirect
	actionReject
)

type routeRule struct {
	net    *net.IPNet
	action routeAction
}

type routeTable struct {
	rules     []routeRule
	directAll bool
}

func parseAction(s string) (routeAction, error) {
	switch strings.ToUpper(strings.TrimSpace(s)) {
	case "DIRECT":
		return actionDirect, nil
	case "PROXY":
		return actionProxy, nil
	case "REJECT":
		return actionReject, nil
	}
	return actionProxy, fmt.Errorf("未知动作 %q", s)
}

// loadRouteTable 读取规则文件；文件不存在按「全部走隧道」处理。
func loadRouteTable(path string, directAll bool) (*routeTable, error) {
	t := &routeTable{directAll: directAll}
	if path == "" {
		return t, nil
	}
	f, err := os.Open(path)
	if err != nil {
		return t, err
	}
	defer f.Close()

	sc := bufio.NewScanner(f)
	lineNo := 0
	for sc.Scan() {
		lineNo++
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		parts := strings.Split(line, ",")
		if len(parts) < 3 {
			continue
		}
		if strings.ToUpper(strings.TrimSpace(parts[0])) != "IP-CIDR" {
			continue
		}
		_, ipnet, err := net.ParseCIDR(strings.TrimSpace(parts[1]))
		if err != nil {
			continue
		}
		act, err := parseAction(parts[2])
		if err != nil {
			continue
		}
		t.rules = append(t.rules, routeRule{net: ipnet, action: act})
	}
	return t, sc.Err()
}

// decide 返回目标地址应走的动作（首个匹配生效）。
func (t *routeTable) decide(target string) routeAction {
	if t == nil {
		return actionProxy
	}
	if t.directAll {
		return actionDirect
	}
	host, _, err := net.SplitHostPort(target)
	if err != nil {
		return actionProxy
	}
	ip := net.ParseIP(host)
	if ip == nil {
		// 域名：没有 fake-ip 就无法按 IP 规则判断，走隧道
		return actionProxy
	}
	for _, r := range t.rules {
		if r.net.Contains(ip) {
			return r.action
		}
	}
	return actionProxy
}
