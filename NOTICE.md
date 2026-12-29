# 来源与许可证

## 热点共享（移植自 VPN-share）

[VPN-share](https://github.com/yufenghub/VPN-share)，Copyright (c) 2026 yufenghub，MIT 许可证。
`android/app/src/main/java/dev/shizzi/`、`android/adb/`、`android/datapath/` 与共享页移植自该项目，
MIT 许可文本见 `android/app/src/main/assets/licenses/VPN-share-MIT-LICENSE.txt`。

## Shizzi

热点共享上游基于 carlelieser 的 [Shizzi v0.4.0-rc.3](https://github.com/carlelieser/shizzi/tree/v0.4.0-rc.3)，
提交 `4f8f049a2090db25fa7346c1581d9d4b59351d2a`。保留原作者权利与源文件中的版权声明。

## 应用内核

- [mihomo](https://github.com/metacubex/mihomo) v1.19.35（GPL-3.0）：自定义节点与订阅的
  代理内核；`androidcore/` 为其 JNI 胶水。
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) 2.20.0（GPL-3.0）：
  官方节点 TUN 流量到本地 SOCKS5 的隧道。

## 第三方组件

- LibADB Android 3.1.1：Apache-2.0，见 `android/adb/NOTICE.md` 与 `android/adb/LICENSES/`。
- SPAKE2 Java/Android JNI 包装及相关组件：LGPL-3.0-or-later；SPAKE2-C 的源文件另外保留 ISC、MIT 等原始声明。
- Go、gomobile、gVisor、AndroidX、Jetpack Compose、Material Components、Kotlin/kotlinx.coroutines、
  SnakeYAML 2.2、HiddenApiBypass、Material Icons 等组件：保留其原始版权和许可证（Apache-2.0 /
  BSD-3-Clause 等）。

## 设计参考（不含其代码）

- [FlClash](https://github.com/chen08209/FlClash)（GPL-3.0）：界面规范与交互设计参考（延迟配色阈值、
  流量卡与列表版式、自动选优思路等）。
- [prism_ui](https://github.com/chen08209/prism_ui)（GPL-3.0）：FlClash 的 UI 设计库，字号刻度、间距、
  形状与动效规范参考。
- [Shizuku](https://github.com/RikkaApps/Shizuku)（Apache-2.0）：分屏配对与 ADB 配对流程的设计参考
  （PR #2726）；本项目未包含 Shizuku 代码或依赖。

许可证文本见 `android/app/src/main/assets/licenses/` 与 `android/adb/`。
