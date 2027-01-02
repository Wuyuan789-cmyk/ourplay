# Changelog

本项目的重要变更记录于此。格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [SemVer](https://semver.org/lang/zh-CN/)。

## [未发布]

### Changed

- 通知栏小图标跟随外观：新年档改用宫灯剪影 `ic_stat_newyear`（状态栏只能单色剪影），
  普通档仍用电源圈；VPN、订阅到期、共享会话、配对服务四处通知统一走
  `Appearance.statIconRes(context)`。
- 诊断日志页内容再收窄到 840dp 居中（日志是长行文本，1000dp 仍偏宽）。
- 平板/横屏（expanded）下共享页的「设备详情」进右栏：点设备列表任一行，左侧列表保持可见、
  右侧直接显示详情（不再整屏切换）；compact 仍走原来的 shared element 全屏过渡。
- 横屏/平板分栏（第一批）：`AdaptiveTwoPane` 改用官方 WindowSizeClass（expanded 才并排，
  medium 含 10" 平板竖屏 800dp 保持单列）；用量页「汇总+柱状图 / 每日明细」、
  共享页「主卡 / 设备列表」已按两栏排布（竖屏仍上下堆叠，共享页未共享时右栏给提示）。
- 自适应骨架：引入 `androidx.compose.material3.adaptive` 1.2.0 + `androidx.window` 1.5.1，
  判据从「`maxWidth < 600.dp`」换成官方 `currentWindowAdaptiveInfo()` 的 WindowSizeClass，
  并按 `windowPosture.isTabletop` 在悬停姿态回退到底栏；非 compact 下内容统一限宽 1000dp 居中，
  避免平板/横屏把卡片拉满整行。
  （adaptive 1.3.0 需要 AGP 9.1 + compileSdk 37，本轮先用 1.2.0——已含 ThreePaneScaffold
  与 predictive back。）
- 工具链跳级（为横屏/大屏改造铺路）：Gradle 8.14.3、AGP 8.13.2、Kotlin 2.2.21、
  compileSdk 36（targetSdk 仍 34）、Compose BOM 2026.02.01（UI 1.10.4 / Material3 1.4.0）。
  适配点：`material-icons-core` 需显式声明（M3 不再传递）；`Modifier.sharedElement` 的参数
  `state` 改名为 `sharedContentState`；移除写死的 kotlin-stdlib 1.9.24。

### Fixed

- 顶栏与状态栏之间的「分割感」：新年档的模糊原来套在 `statusBarsPadding()` 里，只盖住 56dp
  的栏、状态栏那一条不参与模糊，上下两截像被切开。现在模糊移到 padding 外层，整块一起模糊；
  普通档把渐变降到 45% 不透明，避免把模糊盖掉。

### Changed

- 顶栏真·背景模糊：引入 [Haze](https://github.com/chrisbanes/haze) 1.5.2（依赖 Compose UI 1.7.3，
  与当前 BOM 1.7.6 相容，无需升级 Compose）。内容滚动到栏下时被实时模糊，顶栏底色转半透明；
  普通档与新年版顶栏都生效。
- 数字字体：从 FlClash 取 JetBrains Mono（`assets/fonts/JetBrainsMono-Regular.ttf`，OFL-1.1），
  新增 `MonoDigits` / `TextStyle.digits()`，用量页、实时连接页、共享速率、延迟、时长、
  站内/站外 IP 一律用等宽数字；许可证入口补 `SIL Open Font License 1.1` 条目，
  原文随包放 `assets/licenses/JetBrainsMono-OFL.txt`。
- 物理手感第一批：
  - **按压物理**推广到全站：设置行（`rememberPressEffect`，缩放 + 阴影收敛）、
    Dock 图标、连接主按钮（缩放 + 投影）；共享页主按钮保留原按压缩放。
  - **触感反馈**（新增 `Haptics`，系统预置效果、尊重系统触感开关）：列表选择/开关切换用
    `tick`、连接与共享主操作用 `confirm`/`tick`。
  - **数字滚动**：共享页下载/上传速率改成 spring 补间 + 每帧格式化（`AnimatedSpeedText`），
    读数不再整数跳变。
- 新增 `android.permission.VIBRATE`（普通权限，仅用于上述触感）。

- 实时连接页改成「活动 + 刚结束」两态合并：`/connections` 只返回此刻还开着的连接，
  短连接（DNS/TLS 握手、单次 HTTPS）常在两次轮询之间就结束，原来的实现直接整表替换，
  表现就是「只闪出几条、立刻没了」。现在按连接 id 跨轮次合并：消失的行保留 6 秒、
  置灰并标注「已结束」，排在列表末尾；标题同时显示「N 条活动连接 · M 条刚结束」。
- 用量页柱状图改为自适应列宽并整行居中：原来用 `SpaceBetween` + 固定 36dp 列宽，只有两天数据时
  两根柱子会被顶到最左/最右，中间一片空白；现在列宽 = min(40dp, 可用宽/天数)，间距 8dp，
  天数少时聚在中间，7 天时自动收窄放得下。
- 图标去重（沿用 tools/icons/gen_material_icons.py 从官方 Material Icons 生成）：
  分流模式 → `call_split`、页面切换 → `swap_horiz`、减少动效 → `slow_motion_video`、
  节日主题 → `auto_awesome`（星光；`celebration` 礼花筒在 24dp 下辨识度差）、深色纯黑底 → `dark_mode`、实时连接 → `link`、
  许可证全文 → `article`、后台弹出界面权限 → `open_in_new`。之前这几组条目共用
  `ic_style` / `ic_theme` / `ic_refresh` / `ic_globe` / `ic_log`，容易看混。
- 权限检测里「电池优化豁免」的说明精简到一句：已豁免 → 「不被冻结」；MIUI 会撤销 →
  「不被冻结（MIUI 会撤销）」；已申请未生效 → 「已申请，待核对」；未申请 → 「设为「无限制」」。
- 「深色纯黑底」开关即时生效：改由 `Appearance.revision` 驱动 Compose 重算色板，不再
  `recreate()` 整个 Activity（那一下整窗重绘就是肉眼可见的闪烁）。

### Fixed

- 流量统计从「第一次有记录的那天」开始算，不再用 0 去填安装/使用之前的日子：
  `UsageStore.recent()` 以最早记录为起点、最多回看 7 天；无记录时返回空列表，
  用量页显示空态（「暂无记录」+ 说明），标题按实际天数显示「今天 / 最近 N 天」。

- 共享页主按钮文案改为「停止共享并关闭热点」：`stop()` 实际是 `finishSession(closeHotspot = true)`，
  会连系统热点一起关掉，原来只写「停止共享」与行为不符（通知里的动作按钮仍保持短文案）。
- 字符串加密：引入 [StringFog](https://github.com/MegatronKing/StringFog) 5.2.0（Apache-2.0；
  StringFogPro 的 LICENSE 是 PolyForm Noncommercial，禁用），只加密 `com.callacat.ourplay` 与
  `dev.shizzi` 两个包的字符串常量（不碰 AndroidX/Compose/第三方），每串随机密钥 + `bytes`
  形态（dex 里不出现 Base64 特征），仅 release 生效、debug 保持明文。
  验证：release dex 内 `api.ipify.org`、`com.callacat.ourplay.LauncherNewYear`、「无线调试不可用」
  等明文计数均为 0；APK +274KB（34,747,907 → 35,027,871）；冷启动对照组 150.5ms vs 加密组
  156ms（噪声内）；装机后起停 VPN、界面与日志字符串正常（解密链路 OK）。

### Fixed

- 自动选优（mihomo）下连接卡不显示延迟、站外 IP 为空：
  - 延迟：原来只取「手选节点」和「官方内核」两条路，自动选优没有数据源。现在把看门狗的探针
    结果缓存到 `MihomoEngine.lastProbeMillis`，卡片直接读缓存（抖动值在该模式下为空）。
  - 站外 IP：探测原先在 mihomo 刚接管 TUN 的瞬间就发车，url-test 组还没有测速结果，内核拿
    `proxies[0]`（可能是死节点）去拨，5 秒读超时 —— 日志里表现为 `probe: exitIp=-`。
    现在加了「预热」门控：带宽复选选好节点（或手选节点启动成功 / 首个探针成功）前不发探测，
    每 2.5s 重试；一轮拿不到出口 IP 时隔 3 秒自动补测一次。

## [1.5.7] - 2027-01-02

### Fixed

- MIUI 上「电池优化豁免」会自己掉：实为 `com.miui.powerkeeper` 里的 DeviceIdleController 按自家
  省电策略重写 deviceidle 白名单（logcat: `DeviceIdleController removeList=[10356]`，开共享时
  网络变化触发同步）。共享会话期间每 60s 检查一次，掉了就用 shell 通道
  `cmd deviceidle whitelist +pkg` 补回并写 SessionLog；权限行在小米 ROM 上补一句说明。

### Changed

- 共享页移除「错误详情 / 收起错误详情」入口（连同展开的原始异常文本）：错误仍以一句可行动的
  摘要提示展示，原始异常只写进 `vpn.log`（诊断日志里可导出）。主卡底部只留「重新配对」。
- 混淆加固（P0）：
  - CI 的 tag 发布与 ci-latest 滚动预览现在都附带 `ourplay-mapping.txt.gz`（release asset，
    sha256 一并写入清单）：混淆后的崩溃栈终于能还原。
  - proguard 规则收紧：服务/入口类由 `{ *; }` 改成 `-keepnames`（只保类名，成员照常压缩改名），
    新增 `-allowaccessmodification` 让 R8 能跨包优化。
  - 打包前用 NDK `llvm-strip` 处理第三方预编译库 `libgojni.so` / `libspake2.so`
    （9.0MB → 6.3MB / 32KB → 29KB），APK 36.9MB → 34.8MB；自研 `libourplay.so` /
    `libmihomo.so` 不动，`check_invariants` 的 .so 一致性校验仍通过。
- 不稳定列表参数收尾：AppScaffold / CustomNodesScreen / NavigationDock / PerAppScreen /
  UsageBars / ServiceProbeGrid / 新年顶栏渐变的 `List`/`Set` 参数全部换成
  `ImmutableList`/`ImmutableSet`（调用侧 `.toImmutableList()`），`ComposeUnstableCollections`
  lint 警告从 15 处清零。
- 新增「深色纯黑底」开关（设置 → 外观区下方）：默认关（新年深色保持暖黑 #110E0D），
  打开后夜间底与卡片换回 AMOLED 纯黑，保留朱砂/鎏金强调色。
- 划掉最近任务后不再无限期保留隧道：`onTaskRemoved` 只给 30 秒宽限，期间回到前台就继续
  （用 Activity 计数判断），否则自动断开 VPN；若正在共享会连共享会话一起停掉
  （VPN 一断，热点留着也没网）。此前是"永远保留"，只能靠通知栏或系统强停结束。
- UI 质感四项（模糊毛玻璃没做，评估后放弃）：
  - 卡片层次：浅色卡片加一档 55% 透明描边 + 1dp 抬升（白卡压 #E9EDF4 对比仅 1.2:1）；
    夜间与新年档保持原描边、不抬升。
  - 连接卡状态光晕：按钮底下铺状态色径向底光（未连 primary / 连接中琥珀 / 已连接绿），
    刚连上时底光亮度冲一下再回落（260ms 起 + 520ms 落，无几何形状；「减少动效」只留静态底光）。
  - 动效统一：切页 slide 改 shared-axis（淡入 + 1/6 宽度轻移）；分应用列表 item 动画曲线
    走 Motion 令牌（spring 0.85/380、淡入淡出 MICRO）。
  - 共享元素过渡：点「连接的设备」某一行进入新增的设备详情页（DeviceDetailScreen），
    行 ↔ 详情卡用 SharedTransitionLayout + sharedElement 连续变形；设备掉线自动退回列表。
- 工具链升级：Kotlin 2.0.21 + Compose Compiler Gradle 插件（去掉 `composeOptions`）、AGP 8.7.3、
  Compose BOM 2024.12.01（Compose 1.7 / Material3 1.3）、`compileSdk 35`。随之生效：
  strong skipping 默认开启（不稳定参数的可组合也能跳过重组）、`Modifier.animateItem`
  （分应用列表过滤/增删带位移过渡）、系统预测性返回动画（`enableOnBackInvokedCallback`，
  手势返回时能看到上一级预览）；`compose-lint-checks` 升到 1.4.2（lint 8.7 起可用）。
- 依赖仓库前置阿里云 Google/Central 镜像：官方 GCS 镜像在本机只有 ~60KB/s，Kotlin 编译器
  60MB 要下十分钟；镜像后同一构建 2–3 分钟。
- 动画与重组性能（不升级工具链）：
  - UI 状态类标 `@Immutable`，`SessionUiState.clients` 改用 `ImmutableList`——Kotlin 1.9 没有
    strong skipping，带 `List` 参数的可组合在父级重组时无法跳过，共享页每秒轮询会带着整页重跑。
  - 设备列表每行的流量文本去掉 `AnimatedValueText`（N 台设备 = 每秒 N 次过渡），速率卡保留。
  - 新年顶栏：宫灯摆动改为 `State<Float>` 在绘制阶段读取（之前每帧重组整个顶栏），祥云/星点
    路径用 `drawWithCache` 缓存。
  - 诊断日志 `LazyColumn` 行补 `key`。
  - 引入 `compose-lint-checks:1.3.1`（lint 8.5 能用 1.4.x 之前的版本）+ `lint.xml` 只保留稳定性
    检查，`ComposeUnstableCollections` 现在会在 lint 报告里提示剩下的 15 处 `List` 参数。
- 桌面图标跟随「新年」档：清单里两个 activity-alias（LauncherDefault / LauncherNewYear）
  各带一个 LAUNCHER 入口，运行时只启用与外观档一致的那个（LauncherIcon.sync，DONT_KILL_APP）；
  新年版是朱砂渐变底 + 鎏金盾牌；外廓沿用普通版（36×45，1:1.25），内部按黄金比分割
  （圆角 = 宽/φ⁵、肩线 = 高/φ²、下缘控制点 = 落差/φ；闪电高 = 盾高/φ、宽 = 闪电高/φ、
  臂厚 = 宽/φ²、台阶在 1/φ 与 1/φ² 处、居中于盾心）。生成脚本同步扩展。
- 分屏配对链路补过渡动画：PairingActivity 页内入场淡入上移；输入 ↔ 配对成功用 AnimatedContent
  （缩放 + 淡入，成功图标 spring 弹出）；「配对中」进度条淡入展开；状态行淡入淡出；共享页
  操作区（分屏配对 / 连接 ADB / 开始共享 / 共享中）改成垂直淡入 + 轻微位移的 AnimatedContent，
  分屏回来时状态变化不再硬切。系统分屏本身的窗口动画由系统控制，应用侧改不了。

## [1.5.6] - 2027-01-01

### Fixed

- 混合端口鉴权导致 App 内 HTTPS 探测全部失败（日志 `Failed to authenticate with proxy`）：
  Java 的代理认证在 CONNECT 隧道上不生效，改由 [ProxyFetch] 自己实现 SOCKS5（RFC 1929）
  用户名密码握手 + TLS 隧道，出口 IP / 站点延迟 / 带宽复选统一走它。
  实测带宽复选恢复正常：印尼 315ms→671 KB/s、日本 346ms→596 KB/s、香港 457ms→488 KB/s。

### Changed

- Toast 跟随「新年」档：朱砂渐变 + 金边的节日样式，与顶栏/按钮同一套视觉；只在应用处于
  前台时使用自定义样式，后台自动退回系统 Toast（Android 12+ 会忽略后台的自定义 view）。

## [1.5.5] - 2027-01-01

### Added

- 「新年」外观档（外观对话框第四档）：完整的新年色板 + 顶栏/连接卡节日装饰，明暗跟随系统。
  浅色「宣纸朱砂」（暖纸底 #F7F1E7 + 朱砂 #C9362B + 鎏金描边）、深色「漆墨鎏金」
  （暖黑底 #110E0D + 朱砂 #E86853 + 鎏金 #E9C06B）；金色只做图形/描边，正文强调一律用朱砂
  （金 #C58F32 压白仅 2.86:1）；错误色压成深绛色与品牌红拉开（浅 #8C1D18 / 深 #FF8A80）。
  顶栏换成朱砂渐变 + 金线 + 祥云/宫灯矢量（宫灯摆动跟随「减少动效」开关），
  二级页（实时连接 / 流量统计 / 诊断日志 / 分应用代理 / 开源许可）的顶栏与卡片描边同步覆盖；
  节令窗口内显示徽章（元旦 12/31–1/3 →「2027 元旦」，春节 1/25–2/24 →「岁启新春」）。
  窗口背景/启动首帧由 `Theme.Ourplay.NewYear` 与 `@color/*_newyear` 接管，冷启动不闪蓝。
  节令窗口逻辑抽到 `SeasonalWindow`（北京时间，含单元测试）。

### Changed

- 新年主题不再必须手动选：设置里新增「节日主题」开关（默认开），元旦/春节窗口内自动启用
  新年配色（明暗仍按原外观档走），外观行会标注「（节日）」；手动选「新年」仍可随时强制预览。
- 诊断日志正文改成逐行 `LazyColumn`：几千行日志不再一次性测量/布局，滚动不再卡；
  逐行文本无法跨行选中，复制走顶部的「复制当前页」。
- 节日顶栏宫灯按宽度自适应：<360dp 不绘制，宽屏也不越过右侧 200dp 保留区（状态药丸、
  二级页 actions 都在那儿）。
- 自动选优增加带宽复选：首轮延迟测速出结果后按延迟取前 3 个节点，各经混合端口下载 256KB
  实测吞吐，把最能跑的固定进组；节点掉线时 url-test 仍会自动回退，不会锁死。

### Security

- mihomo 混合端口 7890 增加 `authentication`（每次启动随机凭据），App 内出口 IP / 站点延迟
  探测补 `Proxy-Authorization`：此前本机任意 App 都能拿它当免鉴权代理借用户的节点出网。

### Fixed

- 实时连接 / 流量统计退到后台后仍在轮询（每 1.5s 打一次 mihomo REST、每 2s 读用量库）：
  改用 `repeatOnLifecycle(STARTED)`，页面不可见即停。
- 色板对比度回退：空闲灰 #6B6E76（4.34:1）、告警橙 #B45309（4.28:1）、新年三级文本
  #8C7A6B（3.66:1）压在页面底上不达 WCAG AA，分别调为 #63666E / #A44A08 / #7A695B；
  新增单测把四份色板的正文/次要/语义色对比度钉死，改色时自动拦。

- 全项目逻辑审查后的修复批次：订阅到期提醒/自动更新因 `termsAccepted` 读取顺序在每次
  正常启动被跳过；分屏退出后状态栏不恢复（hide→show 重试）；CC 源拨号泄漏连接、
  WebSocket pong 绕过写锁、VMess 计数器回绕复用 GCM nonce、protect 通道无超时阻塞、
  pool 共享状态竞态、非 SS 节点 UDP 被当 SS 加密、CC 探活 DNS 失败判全节点死亡、
  `ss://` method 未校验；内核 watchdog 线程重复、mihomo 启动失败 TUN fd 泄漏、
  保护通道未释放导致的重启循环、重建路径丢分流/CC 参数、`listNodes` 超时失效、
  底层网络可能指向 VPN 自身；连接卡在端口模式下探测错端口/无凭据；旋转重建触发
  强制探测；诊断页主线程读日志与同步打包；节点删除动作被动画协程取消吞掉；
  订阅卡重复渲染两套用量块；配对权限提示返回后不刷新；地区宫格空列表负高度；
  `check_invariants.sh` 引用的已删除文件与测试/lint 报告路径失效

- 低危加固批次：热点原本由用户开启时，启动失败不再顺带关掉；通知刷新限流（稳定
  连接期不再每秒 notify）；会话恢复与用户停止共用 sessionLock；订阅/节点卡仅在使用
  时创建常驻动画；`jni.c` 对 Null 字符串判空；诊断日志时间戳改线程安全的
  DateTimeFormatter；Go 侧 `-direct-all` 不再因规则文件读取失败失效、RFC1929 版本
  校验、SOCKS5 域名过滤换行注入、WS 握手校验 Sec-WebSocket-Accept 与 64 位帧长、
  UDP ASSOCIATE 绑定实际监听 IP 并校验数据报源、Xray UDP 回包校验 RSV/FRAG、
  reality 与非 tcp/ws 传输解析期拒绝、trojan query 解码、SS 握手写加 deadline、
  空载荷帧不再返回 (0,nil)；watchdog 停止时等待线程退出

- 修复开启「自动选优」后无法开启无线共享：共享入口与 SessionService 只认手选自定义节点，
  漏了自动选优（mihomo url-test 组）这一自定义节点路径

- 共享「连接的设备」按真实客户端分开列出：原先数据来自 datapath 统计，但下游流量被热点
  NAT 成 TUN 地址（192.0.2.2），所有设备合成一行；改从 dumpsys tethering 的 Client
  Information 取客户端 IP/MAC，流量用 iw station dump 的 rx/tx（rx=上传，tx=下载），
  空闲时间用 inactive time

- 热点共享改为 IPv4-only 下发：VPN 隧道（mihomo / 官方内核）只有 IPv4，而测试 TUN 上
  配了 IPv6 地址 + IPv6 DNS，热点会给客户端发 RA/DNS；iPhone 优先走 IPv6（含 IPv6 DNS）
  于是解析/连接全失败「连着但用不了」，安卓回退快才正常。去掉测试 TUN 的 IPv6 地址与
  IPv6 DNS（8.8.8.8），tethering 自动不再给下游发 IPv6

- 订阅卡显示流量用量与到期（subscription-userinfo 响应头）：FlClash 式进度条 +
  「已用 X / 总量 Y · 剩余 N 天」；用量 ≥90% 变红；机场没回该头时整段不显示
### Changed

- 共享页移除「去设置省电策略」引导（电池优化入口保留在权限页，不重复）

### Security

- 端口模式 SOCKS5 口令（0.0.0.0 监听凭据）从明文 prefs 迁入 SecurePrefs
  （Keystore AES-GCM）；旧明文值读取时自动加密迁移

### Added

- 配对备选输入通道：配对服务的「配对状态」通知新增 RemoteInput「输入配对码」action，
  ROM 拦截分屏时可直接在通知栏回码（PendingIntent 烤入 revision/port，服务被杀后可恢复）
- 订阅解析支持 hysteria://（v1，auth/peer/upmbps/downmbps/obfs-param 映射 mihomo up/down
  必填字段，缺省 100 Mbps）与 anytls://（password/sni/insecure/udp/fp）
- 共享设备表显示真实设备名：shell 进程内 mDNS 监听（224.0.0.251:5353）解析
  「<名字>.local」按报文源 IP 映射；MIUI/HyperOS 热点 dnsmasq 带 --dhcp-ignore-names
  且无租约文件，DHCP 路线拿不到主机名；Android 客户端不播 mDNS 时回退 MAC OUI 猜测

### Fixed

- 连接卡偶尔测试两次：Global 模式（默认）不查站内 IP、localIp 恒空，使「结果未完成」条件
  恒真，连接后 2.5s 补测 / 数据面广播 / 回前台补测都会再跑一轮；改以站外 IP 为准，
  只有规则分流才要求站内 IP
## [1.5.5] - 2026-12-29

### Added

- 实时连接页（设置 → 实时连接）：mihomo 开 external-controller（127.0.0.1:9091，每次
  启动随机 secret），1.5s 轮询活动连接——协议井 / 目标 host / 规则·节点 / ↓↑ 流量
- 每日流量统计（VPN 服务 2s 差分累计字节，按本地日期存 31 天）+ 流量统计页：汇总卡
  （大数字 + ↑/↓ 分解）+ 7 天堆叠柱状图（下行 primary / 上行同色系淡一档，点柱切换当日）
  + 每日明细分组列表
- 自动选优（节点页）：全部自定义节点进 mihomo proxy-groups url-test 组（interval 300、
  tolerance 50），内核自己测速选最快；手选节点与自动选优互斥
- 连接页状态卡：数据面异常（橙）/ 连接失败诊断（红）改为顶部状态条
- 诊断日志页「导出诊断包」：完整日志 + 设备信息 + logcat 打 zip，FileProvider 分享
- 权限检测新增「后台弹出界面」（MIUI 分屏配对必需），说明文案整体缩短；已授予的权限
  行不再可点

### Changed

- 对齐 FlClash / prism_ui 设计系统：卡片圆角 16dp、按压回弹弹簧（0.75/380）、宽屏
  页面边距 20dp、GroupLabel 为 headline/onSurfaceVariant 灰、文本域圆角 small、
  空态统一 EmptyState（图标井 + 标题 + 说明）、诊断日志 tab 改分段控件（6 合 3）
- 连接页地区/节点名改为 bodyMedium（12→15sp），与 SectionCard 标题 17、延迟 12 层级衔接
- 连接卡连接后详情分块（出口 IP → 站点连通性，块间 12dp）
- 分屏配对：PairingActivity 独立任务 + 返回拦截 + 分屏退出清理（Shizuku PR #2726 式）
- 延迟着色统一为 FlClash 规范（<600 绿 / ≥600 橙 / 失败红 / 未测灰）
- 全项目清理复述性次要说明（让布局自己说话）；共享页移除省电策略引导；共享页补动画；
  订阅卡显示用量与到期；共享设备真实名（mDNS 监听解析）
- 借鉴 FlClash 动画：底栏切页可选 滑动（300ms easeOut，按 tab 方向滑入滑出）/ 淡入淡出
  （220ms easeInOut，默认，FlClash TabAnimation 同款）；二级页 Activity 转场改为卡片式 push
  （新页右滑入、旧页左移 30%，返回反向）；应用列表加载改骨架屏 shimmer；连接页状态卡淡入展开
- 无线调试被系统因 Wi-Fi 网络变化自动关闭时（AdbDebuggingManager），共享会话中由
  shell 进程把 adb_wifi_enabled 写回 1，系统重启 adbd wifi 后自动重连恢复共享
- 热点共享页按 FlClash 仪表盘卡重做：56dp 状态井 + 状态标题/说明、三步进度、
  ↓/↑ 双 tile 速率卡（瞬时 + 累计）、设备列表改 FlClash 连接行（设备类型井 + 名称/IP +
  右侧流量）、空态「等待设备连接」、错误提示改 errorContainer 条；宽屏页边距按屏宽取
- 分屏配对返回后状态栏不显示：HyperOS 退出分屏不清 DynamicIsland 的
  STATUS_BAR_DISAPPEARANCE 临时隐藏（状态栏窗口留在屏幕外），回到主界面约 1.2s 后
  hide→show 切换一次 statusBars 可见请求强制 WMS 重算（未受理则重试）
- 热点共享：VPN 断线改为 fail-closed 暂停（停 datapath 进黑洞、热点与 test network 保留，
  VPN 回来自动 resume）；shell/ADB 链路意外断开时自动重连并重起共享（3 轮），失败才收尾报错
- 开源许可页更新：移除并不存在的 Shizuku API 依赖条目；补 Material Icons；
  新增「设计参考（不含其代码）」列出 FlClash / prism_ui / Shizuku；
  NOTICE.md 与 README 同步补齐 mihomo、hev-socks5-tunnel 等条目
- 分应用代理页重做：整页单列表（模式分段 → 分组 chips → 应用行），头部随列表滚走；
  搜索条默认收起（顶栏图标切换），全选/清空移到顶栏，应用行按段首尾圆角分组
- 底部导航换 FlClash 胶囊 Dock（悬浮胶囊 + 弹簧滑动 lens）；顶栏换 FlClash
  ScaffoldBar 样式（页名标题、72dp、页面底色渐变遮罩浮在内容上）；二级页
  PageHeader 统一 72dp 与主顶栏同高
- 全应用卡片选中态统一：secondaryContainer + primary 1.5dp 描边 + 名称 SemiBold

### Fixed

- 连接自定义节点触发两次测延迟：preflight 前取消官方区域探测，自定义/自动选优时
  跳过区域探测；预检期间按钮禁重复点击

## [1.5.1] - 2026-12-26

### Security

- 安全审计修复：SessionLog 只对 shell 侧 /data/local/tmp 日志放宽可读位（App 自己的
  session.log 不再 setReadable）；mihomo flow 映射的 server/sni/servername/fp/pbk/sid/
  flow/net/hostHdr 等字段全部加 YAML 引号且转义换行/控制字符；订阅下载响应体上限 4MB；
  自定义节点卡片与列表对 skip-cert-verify 节点显式标「跳过证书校验」
- 清理死配置：移除未实现的 updateFeedUrl（gradle 属性 / CI 传参 / README 检查更新段）；
  CI 的 ci-latest 与 release 改为有正式签名包时只发 release（debug 包不再公网分发）

### Performance

- CC 源目标域名解析加 60s TTL 缓存（此前每条 TCP 连接都查一次 DNS）
- CC XOR 中继 Write 就地异或（去掉每个 32KB 中继块的复制分配，短写时恢复未发部分）
- UDP 数据报并发上限 64（每包一个 goroutine，防本地洪泛耗尽 goroutine/fd）

### Changed

- 分屏配对改为 Shizuku PR #2726 式独立任务（`PairingActivity`，`taskAffinity=com.wuyuan.haveplay.pairing`、
  singleTask、excludeFromRecents、resizeable）：主界面任务不再参与分屏；配对页 onPause 后延迟 700ms
  确认仍可见（STARTED）且仍是半屏 multi-window、无焦点 → cancel 配对服务 + `finishAndRemoveTask`
  移除配对任务（不重启不抢前台），分屏根解散、主界面全屏回来；配对成功后不自动关闭配对页
  （否则系统会把开发者选项留在标题栏顶部一条），由用户返回退出设置页走同一条清理路径
- 权限页：电池优化豁免未授权且未申请过时注明「系统特殊权限：需在电池优化页手动设为无限制」；
  精确闹钟标注「仅端口模式的保活闹钟，VPN 模式不需要」，VPN 模式未开启时不计入「N 项未开启」、
  不用警示色（Android 不允许 App 弹窗申请这两项特殊权限，只能去系统设置页手动开）
- 应用更名为 havePlay，应用 ID 改为 `com.wuyuan.haveplay`（代码命名空间仍为 `com.callacat.ourplay`；
  新旧包名并存，旧版数据不迁移，确认新版可用后再卸载旧版）
- 开源许可页新增「二次打包声明」：基于 https://github.com/callacat/ 的开源项目二次打包修改

### Changed

- 配对通知：说清提交方式（「输入 6 位码后按键盘回车键发送」）与「别切回本应用」（配对弹窗一关，
  码就失效），新增「在应用内输入」退路；共享页提示同步，并在通知未开启时提示无法用通知栏输码
- 深色模式纯黑（AMOLED）：夜间卡片与页面同为纯黑，卡片轮廓改靠细描边（#2E3036）
  保住；分隔线随描边色调变暗，浅色模式不变
- 全应用 FlClash 化：SectionCard 升级为填充卡（去描边），标题 title-medium 配 primary 图标；
  连接页（连接/地区/节点/连接详情/端口模式）、共享页（无线共享/连接的设备）、自定义节点页
  （订阅/自定义节点）、分应用页（代理范围）、开源许可页（说明/许可证）、诊断日志页全部换上新样式；
  设置卡与日志卡同步去描边
- 共享页重构为 FlClash 式状态卡：主卡承载「配对→连接→共享」三步进度条 + 当前阶段标题 +
  该阶段唯一主操作（分屏配对/输码/连接 ADB/开始共享），次要操作（重新分屏/重新配对/错误详情）
  收进底部一行安静文字按钮；设备列表保持独立卡
- 「打开无线调试」也走分屏：LAUNCH_ADJACENT + 分区边界，与分屏配对同款
- 无线调试检测前置：状态行下面统一给「已关闭」提示 + 「去开启无线调试」入口（原来要点了
  开始共享/连接才发现）；无线调试关闭时「分屏配对」按钮禁用并说明原因；去掉重复提示
- 共享页层级：设备列表从共享会话卡拆成独立「连接的设备」卡片（附流量口径说明）
- 修主线程 ANR：seedBypassBeforeConnect 的 runBlocking（DNS 解析最多 1.5s）会把主线程 park 住，
  MIUIScout 判 APP_SCOUT_WARNING/ANR，会话刚建 2s 就死（summary active 2s）。改 lifecycleScope 后台协程
- 旧共享错误不再常驻：lastError 只在「正在开启共享」或「刚失败（10 秒内）」时展示，
  避免「ADB 已连接却挂着旧无线调试错误」的错觉；错误详情折叠改为 rememberSaveable，
  翻页不再重置
- 无线调试开关引导：已配对未连接且无线调试关闭时，ADB 卡给「去开启无线调试」一键跳系统设置页；
  用户开完回来后自动重连，不用再手点「连接 ADB 服务」
- 共享错误提示对齐上游：异常原文映射成一句可行动的提示（无线调试不可用/VPN 通道异常/ADB 连接
  不可用/热点操作失败/热点出口切换失败/共享失败），原文收进可折叠的「错误详情」（SelectionContainer 可复制）
- 连接的设备列表：共享页按客户端展示每台接入设备的类型（手机/电脑/设备，按 MAC 厂商前缀与
  随机 MAC 位猜测）、IP、MAC、累计上下行流量与实时速率；流量来自 datapath 按来源 IP 的统计
  （datapath.aar 重编，Session.StatsJSON），MAC 从 shell 侧 ip neigh 关联
- 开始共享按钮常驻：未满足条件（ADB 未连接 / VPN 未连 / 未选自定义节点）时禁用并逐条提示差什么，
  不再只在 ADB 已连接时才渲染按钮
- 共享会话卡加回来：共享页拆回「ADB 调试通道」+「共享会话」两张卡，共享会话的状态/开始共享/
  停止共享/流量速率/省电提示始终可见（重做页面时被并进连接后才显示的分支，未连接时看不到）
- 配对重试风暴：满 6 位自动提交只触发一次（按码 + 端口 revision 去重），失败后不再 30ms 一次连打
- 配对端口过期：系统每次打开配对窗口都换端口，Nsd 对同名服务不再回调 onServiceFound；
  配对失败后重新注册发现监听拿当前端口，新端口会触发一次自动重试；AdbDiscovery 的 resolve 加 3s 超时
- 共享页重做：只留「分屏配对 → 下半屏输码 → 连接 → 共享」，删掉通知栏输码、手动配对面板、
  连接步骤条、说明卡、开始配对（全屏）、重新打开配对窗口等旁路；配对中把输入框放到最上面，
  修掉「配对中却没有地方输码」；配对阶段不再误报「无线调试已关闭」
- 分屏配对（自动分屏）：Android 12L（API 32）起用 FLAG_ACTIVITY_LAUNCH_ADJACENT 把无线调试页
  直接拉到另一半窗口，系统自动进入分屏——配对码弹窗留在设置侧，应用侧输码，不用手点最近任务
- 应用内输入补成分屏可用的完整路径：分屏/小窗时提示「把配对弹窗留在另一侧」，非分屏时提示
  分屏方法（最近任务 → 长按图标 → 分屏）；输入框加「确认配对」按钮（仍保留满 6 位自动提交），
  从通知栏「在应用内输入」深链进来时自动聚焦输入框

### Added

- **第二个官方源（CC 内置节点）**：把 callacat/ccspeed 的公共节点池并入内核（`ccspeed.go`，
  内核参数 `-cc-nodes`），无需登录/取票即可用。连接页地区卡上方新增「OurPlay / CC」源切换：
  CC 源为自研 XOR 混淆隧道（明文 connect 帧 + 0x41 XOR 中继，UDP 为 14B XOR 帧），地区为香港/日本/
  美国/韩国/东南亚/欧洲，节点列表与延迟探活照常走 `-list-nodes`。限制：CC 链路会拦截
  Google/YouTube 等域名的 SNI（上游行为，ccspeed `fallback.go` 已记录），这些站点请切回 OurPlay 源
- **DNS 泄漏自查（设置 → 网络）**：验证 VPN 对系统 DNS 的接管状态，不依赖第三方测漏服务——
  检查 TUN 接口存在、系统里存在登记了 DNS 的 VPN 网络（其它应用的明文 53 全部进隧道
  被内核 any:53 劫持）、提示系统「私人 DNS」（DoT）模式；未连接 / 端口模式 / 隧道异常
  残留各有明确结论。本 App 自身被排除在 TUN 外，从本进程只能观测到 VPN 网络存在与
  DNS 登记，无法实测劫持包（已在实现里说明）
- **订阅到期提醒**：机场 subscription-userinfo 头里的 expire，到期前 3 天与已到期时
  发通知（同一个 expire 值只提醒一次，续费后重新进入提醒窗口）；没拿到通知权限时
  静默跳过，不阻塞任何流程
- **首页订阅额度行**：连接页「当前节点」卡里显示所属订阅的「剩 N 天 · 已用 X%」；
  已到期 / 剩余不足 3 天 / 已用 ≥80% 标警示色；订阅不回配额时不显示（无数据即无行）

- **横屏适配**：不再锁定竖屏。按官方窗口尺寸类与 FlClash 的做法：平板（宽 ≥840dp
  且高 ≥480dp）才用两栏（连接：连接+地区 ‖ 节点+详情；节点：订阅 ‖ 节点；共享：步骤+ADB ‖
  会话+说明；设置：网络+权限 ‖ 外观+关于），手机横竖屏都是单列、左侧自适应导航；
  旋转走系统默认的「重建 + 状态恢复」，停留在原页签、连接不中断
- **入口收敛到单一实例**：MainActivity 改 `singleTask`——通知、磁贴、桌面图标等任一入口
  都在同一任务里复用同一实例（此前 `standard` 模式下，App 已打开时从外部再次进入可能
  压出第二个实例，表现为「两种界面状态」、返回键露出旧界面）
- **字号字重对齐 FlClash（prism_ui / Apple Dynamic Type 阶梯）**：Typography 覆盖为
  FlClash 同款——页面标题 24/600、卡片标题 17/600、小节标题 15/600、列表行标题 17/400、
  节点名与详情值 15/400、副标题 13/400、宫格小字 12/400、徽章底字 11/600；层级靠字号
  不靠字重，全仓字重收敛到 400/600 两档（去掉所有 Medium，Bold 徽章降为 600），
  letterSpacing 归零、行高 = leading/size
- **修复首启弹窗期间后台已在跑网络**：条款未同意前不再启动任何后台活动——订阅自动
  更新、到期提醒、全区测速全部后置到点击「同意并继续」之后补跑（此前弹窗后面地区宫格
  已在「测速中」抖动加载）
- **免责弹窗键盘适配 + 阅读门槛**：decorFitsSystemWindows = false，键盘以 imePadding 让位
  而不是压缩窗口，弹窗不再被挤扁（键盘打开时头部自动收紧成一行）；条款必须滑动读到底
  才解锁输入框，未读完时禁用并提示（读完不自动弹输入法）
- **首启免责声明整屏化 + 条款深化**：从小弹窗改为整屏条款页——头部图标（primaryContainer
  圆底盾牌）+ 标题 + 分隔线 + 编号分节滚动区（01–10，每条独立标题与正文）+ 底部确认区；
  条款从 7 条扩到 10 条，新增线路元数据风险、未授权网络接入、条款变更与终止等章节
- **数字等宽（tabular figures）**：AnimatedValueText 统一 tnum 字形，延迟/时长/IP
  等频繁变化的数字不再宽度抖动

## [1.5.0] - 2026-12-24

### Added

- **首启免责声明与开源许可页**：首次启动弹出 7 条免责条款，必须输入「我同意」才能继续，
  拒绝则退出应用；设置页版本行进入开源许可页，随包内置 16 份许可证文本
- **分应用代理页改为卡片层级**：代理范围卡（全量 / 仅选中）+ 应用清单卡（全选 / 清空、搜索、
  第三方 / 系统分组），修完原实现里控件被列表盖住的问题
- **节点页「官方节点」入口**：自定义节点下可一键切回官方地区线路

### Changed

- **订阅与自定义节点配置加密落盘**：Android Keystore AES-256-GCM（alias `ourplay.config.v1`），
  密文形如 `v1:<iv>:<ciphertext>`；读到旧版明文时首读即原地加密回写，订阅 token、节点密码不再裸存
- **App 图标改为 Material 语言**：纯色 `#4C7DFF` 背景 + 白色盾牌 + 负空间闪电（两臂等粗），
  去掉渐变与柔光；单色层沿用同一几何，供 Android 13+ 主题图标着色
- **移除「界面风格」开关**，统一使用 FlClash 色板；间距收敛为 4/8/12/16/24/32 六档令牌
  （`D.s4`…`D.s32`），padding / Spacer / spacedBy 共 98 处改为引用令牌
- **系统字号放大适配**：字号 1.3 倍以上卡片标题与操作分行、操作自动换行；地区宫格 ≥1.4 倍降为
  两列且格高随字号放大；状态行标签列与步骤圆点随字号自适应；开源许可 / 诊断日志 / 分应用代理
  顶栏改用自适应 `PageHeader`（M3 `TopAppBar` 固定 64dp 会裁掉两行标题）

### Fixed

- **共享页 ADB 通道重启后卡在「连接中」**：无线调试关闭时立即失败并给出醒目提示卡，
  重连轮次结束后一定收尾，不再无限转圈
- **连接卡探测**：官方内核路径补发 VPN 状态广播（`on=true`），连接后补测出口 IP 与站点延迟，
  探测中再收到广播则在本轮结束后补测，最多重试 6 次

### Removed

- 移除 Xray 内核，自定义节点统一由 mihomo 承载
- 清理无调用代码：`Sparkline`、`CompatibilityController`、`HiddenApi` 探针、无引用的 Ui 组件与字符串
- 删除已废弃的穆夏设计规范文档（`tools/mucha/mucha-spec.md`），图标生成器只保留当前几何

## [1.4.0] - 2026-12-15

### Added

- **集成 Xray-core 外部内核（v25.10.15，libxray.so）处理自定义 VLESS/VMess 节点**：
  - 自定义 vless/vmess 节点的传输细节（ws/grpc、flow=xtls-rprx-vision、reality、allowInsecure、uTLS 指纹）交给 Xray；
    它在本地开 SOCKS5 入口（127.0.0.1:1081），Go 内核用 `-upstream-socks` 把目标转发过去（分流仍由 Go 内核负责）
  - `CustomNode` 新增 security/flow/serviceName/fp/pbk/sid 字段；解析 vless 的 flow/serviceName/fp/pbk/sid、
    vmess JSON 的 fp；vless 不再过滤 flow/reality 节点
  - CI 构建时下载 Xray v25.10.15 二进制为 libxray.so（arm64/x86_64）

- **VLESS / VMess 支持（自定义节点 + 推荐源）**：
  - App：`CustomNode` 增加 vless/vmess 字段（net/path/hostHdr/aid/scy/tls），`coreArg` 生成 vless:// / vmess:// URI；
    `SubscriptionParser` 新增 `parseVlessUri` / `parseVmessUri`，`parseLenient`、订阅导入与「添加节点」均接收
    `vless://`（TLS）与 `vmess://`（base64 JSON）
  - 内核：新增 `vmess.go`（VMess AEAD 请求头/响应头 + AES-128-GCM chunk 流，TCP/TLS，可选 WS）；
    `vless.go` 支持 `type=ws` 传输；新增 `ws.go`（RFC 6455 握手 + 掩码帧，VLESS/VMess 共用）
  - 测试：`TestVmessKDFVector`（v2ray 官方向量）、`TestParseVmessURI`、`TestVmessDialRoundTrip`、`TestWSDialAndEcho`

- **UDP 支持（hev 的 UDP-in-TCP / cmd=5）**：内核新增 SOCKS5 cmd=5 处理——回标准 SOCKS5 应答后，
  在同一条 TCP 流上按 `[datlen u16 BE][hdrlen u8][ATYP+ADDR+PORT][DATA]` 帧格式双向收发 UDP 数据报，
  每个数据报经 SS UDP（自定义节点走标准 SS UDP，无 preamble）往返；配套单测 `TestUDPInTCPFraming`。
  内置 zs 节点仍不回 UDP 包，需配合支持 UDP 的自定义 SS 节点使用

- **热点共享（移植自 VPN-share）**：底栏新增「共享」页，把本机 VPN 共享给热点设备。
  通过无线 ADB 自连接拉起 uid 2000 的 shell 服务（`dev.shizzi.adb.ShellServerMain`），
  在 shell 进程内创建测试网络 TUN + gvisor 数据面（`datapath.aar`，gomobile 编译），
  把每条转发 socket 钉到宿主 VPN 的 network handle，再交给 OurPlay 的 hev + 内核出网。
  仅 VPN 模式可用，需先连接 VPN；SPAKE2 配对走 `libspake2.so`（JNI）。
  新增 `:adb` 模块（LibADB）、`android/datapath/`（Go 数据面 + gomobile aar）、
  `dev/shizzi/**` 会话核心、`ui/screens/HotspotScreen.kt` 配对与共享页。

- **全局动效系统（`ui/theme/Motion.kt`）**：全应用统一的时长与缓动令牌——进入 300 / 退出 200 /
  微交互 150ms，Material `FastOutSlowIn` / `FastOutLinear` 曲线、按压与弹出 spring、呼吸贝塞尔；
  页面切换为穿透式淡入淡出（`pageTransition()`），按压缩放反馈 `rememberPressScale()`。所有动效
  受设置页「减少动效」约束（开启时持续动画停止、大位移变短淡入）。Activity 进出场统一 220ms 淡入淡出。

- **VLESS 节点导入**：自定义节点支持 `vless://` 链接（`parseVlessURI`），TLS 直连
  （`ServerName` 取 `sni`/`peer`，`allowInsecure` 可跳过证书校验）。当前覆盖 TCP + 普通 TLS；
  WebSocket / gRPC / REALITY / Mux / UDP 暂未支持。

### Added

- **诊断日志增强**：新增 `DiagnosticLogs` 统一读写 vpn/core/crash/session 日志并滚动截断；
  「设置 → 诊断日志」改为独立页面 `DiagnosticLogsActivity`（顶栏 返回/刷新/分享/清除 + Tab 分页：
  设备 / vpn.log / core.log / crash.log / 会话 / logcat），分享生成完整排障报告；crash.log 追加设备与版本信息
- 修复 `PredictiveBackHandler` 未消费 progress flow 导致的返回崩溃（`You must collect the progress flow`）

### Changed

- FAB 带状态色：图标随状态变色（主色 / 橙 / 绿），底色只叠 22% 状态色（保持默认 FAB 的视觉重量），
  颜色与图标切换都有过渡

- 连接页：FAB 改回默认样式（`FloatingActionButton`）并靠右下角；连接后的地区卡不再用蓝色选中底
  （改为中性 `surfaceContainerHigh`），只保留绿色状态文字

- 连接页：FAB 改为纯图标（电源 / 进度环 / 对勾，底色随状态渐变，图标按底色亮度自动黑/白）；
  连接/连接中时地区卡只显示当前地区、节点卡隐藏（都带淡入+高度动画）；修复节点卡选中态不可见
  （原来用展示文案判断「自动」是否选中，永远不成立；现在按 `pinnedNodeAddr` 比对并给选中项主色描边）

- 连接页：底部控制卡改为**扩展 FAB**（连接/连接中/断开，连接中显示进度环），内容为「地区卡 → 节点卡 →（连接详情卡）」
  的固定顺序；地区卡恒为宫格、节点卡固定 3 行，连接前后位置不再跳动；连接详情卡只在连接/连接中出现且追加在下方
- 共享页：新增「配对 → 连接 → 共享」三步进度条；未配对时一键「开始配对」（自动打开无线调试页并监听配对窗口）；
  配对码满 6 位自动提交、配对/连接/共享过程都有进度条；「重新配对」会真正清掉配对标记再重走配对（`AdbAccess.forgetPairing()`）

- 移除连接页顶部的「深空星场」装饰横幅（`SpaceBanner`）：深紫渐变+星点与全局卡片语言不一致，
  且与地区卡/底部控制卡的信息重复；连接态只保留统一的卡片层次。`D.cardRadius/chipRadius` 随之删除

- 连接页细节：大按钮空闲/已连接都改为渐变且亮度对齐（只换色相，消除蓝↔近白/浅蓝↔近黑的闪变）、图标统一白色；
  底部控制卡补 1dp 描边、与上方卡片的间距从 24dp 收到 12dp；状态/会话/时长文字改为淡入淡出；
  「节点」卡展开/收起补 AnimatedVisibility 高度动画

- **对比度按 WCAG AA 校准**：浅色语义色加深（成功 #34C759→#0F7A36 2.2→5.4:1、警示 #FF8D28→#B45309 2.3→5.0、
  错误 #FF383C→#C62828 3.6→5.6、空闲灰 #8E8E93→#6B6E76 3.3→5.1）、主色 #007AFF→#0061A4（4.0→6.5）、
  三级文本 #74777F→#5F636B（4.5→6.0）；页面底 #F7F9FF→#E9EDF4 与白卡拉开层次（1.05→1.17）、
  分隔线/描边去掉 60% 透明（1.29→1.99）；深色卡片 #1A1C1E→#202226（对纯黑 1.23→1.32）、描边 #44474F→#5A5D67（1.84→2.42）、
  三级/空闲灰提亮到 5.7:1；SectionCard / SettingsCard / 节点卡 / 地区格 / 节点胶囊 / 推荐卡 / 日志卡统一加 1dp 描边

- **动画补齐**：新增 `swapTransition()` / `AnimatedValueText` 两个通用助手（受「减少动效」门控）；
  共享页（ADB 阶段切换、会话详情增删、状态/流量数值）、分应用代理页（模式切换、列表增删重排 `animateItemPlacement`、
  统计与分组计数）、设置页（设置行值/尾部指示符）、节点页（卡片选中色、延迟值、收藏星、检查图标、推荐面板头部/源明细/结果网格）、
  连接页（详情行数值、节点胶囊选中色、空闲节点区空态↔列表）全部补上过渡动画
- **诊断日志页重做**：Tab 切换淡入淡出、每段日志一张卡片（标题 + 行数/体积元信息 + 等宽正文）、
  正文按级别着色（失败/异常红、超时/重试橙、成功/正常绿）、空态提示、复制当前页到剪贴板、刷新图标旋转；
  `xray.log` 纳入诊断页与分享报告

- 自定义节点全部协议（ss/trojan/vless/vmess）统一交给 Xray 内核（`-upstream-socks`）；推荐节点增加经 Xray 的真实 HTTP 探测，只展示真能通的节点

- **推荐节点源更新**：替换失效的默认源——去掉 4 个 404 / 1 个 2024 年后停更 / 2 个只剩 vless-vmess 的旧源，
  改为 2026-12 实测可用且持续更新的 6 个源（ermaozi、NoMoreWalls、V2RayAggregator、openproxylist、
  v2rayfree、radarhub），均只取其中的 ss:// 节点

- **Jetpack Compose 界面回归 Material 3 原生基线**：
  - 主题：`OurplayTheme` 把色板映射到完整 M3 `colorScheme`（含 `surfaceContainer*` 角色）、
    `Typography()` 默认排版与 `OurplayShapes`（4/8/12/16/28dp）；屏幕内不再硬编码颜色/字号/圆角
  - 骨架：`Scaffold` + `TopAppBar`（应用名 + 状态药丸）+ 自适应导航（compact 用 `NavigationBar`，
    medium/expanded 用 `NavigationRail`）；`PredictiveBackHandler` 在非连接页返回连接页；
    `MainActivity` / `PerAppProxyActivity` 启用 `enableEdgeToEdge()`，insets 交给 `Scaffold`
  - 组件：Card/ListItem/IconButton/FilledTonalButton/TextButton/SegmentedButton/OutlinedTextField/
    HorizontalDivider/AlertDialog/CircularProgressIndicator/LinearProgressIndicator 替换自绘表面；
    触控目标 ≥48dp，均带 Material indication
  - 公共组件 `Ui.kt` 改为 M3 实现（`Card`/`Surface`/`IconButton`/`HorizontalDivider`），
    间距令牌 `D` 对齐 M3 基线（16/12/16/56/24dp）

- **底栏改为四页**：连接 / 节点 / 共享 / 设置。原「热点共享」从设置页弹窗升级为独立页；
  图标重选——「节点」改三节点三角拓扑（`ic_tab_nodes.xml`）、「共享」用 Material Symbols
  tethering 热点弧（`ic_tab_tethering.xml`），不再与节点页共用同一枚分享图形。

- **连接页**：
  - 连接大按钮接入动效（强调色渐变、外圈扫光、描边、光晕、已连接呼吸、连接中弧线旋转），
    电源↔对勾图标滑动切换；地区格、刷新按钮、连接按钮均有按压反馈。
  - **地区按延迟排序**：地区卡片按实测延迟升序，未测出/失败的排最后（同级按地区码），
    测速结果陆续到达时实时重排。
  - **地区宫格翻转移位**：排序变化时各格从旧位置平滑滑向新位置（FLIP：渲染槽位固定按地区码、
    仅 `graphicsLayer` 平移），避免整列表重建。
  - **地区宫格 4+3**：列数 3→4，7 个地区正好两行（4+3）。
  - 空闲「节点卡」↔ 连接态「连接详情卡」穿透式切换并伴随尺寸形变。
  - 测速中刷新按钮禁用并显示「测速中…」；节点列表、延迟徽章数字变化用 `AnimatedContent` 过渡。
- **深色模式纯黑**：夜间根背景改 `#000000`（`Theme.kt` 与 `values-night/colors.xml` 同步，
  节点页/分应用页用 XML 色值，两处一致）。
- **自定义节点页**：
  - 层级调整：「已保存的自定义节点」上移至推荐面板之前，自己的节点成为页面主体。
  - 推荐面板瘦身：警示条收紧，「可用统计」与「源状态」合并为一行。
  - 节点卡片进出场/删除、推荐面板开合、测速旋转弧均接入动效。
- **分应用代理页**：
  - 「全部」页签按来源拆「第三方应用 (N)」「系统应用 (M)」；全量模式仅保留两张模式卡 + 说明。
  - 整页收紧：行高 60→52dp、模式卡 66→58dp、搜索框/返回键 44→40dp，行距与标题间距收紧；
    「仅选中」改全宽三等分分段按钮。
- **设置页分流模式改单行 + 弹窗**：分流模式从内联三段按钮改为与「连接模式 / 外观」一致的单行设置行
  （图标 + 当前模式 + 箭头），点击弹窗选择 全局代理 / 规则分流 / 全部直连；仅端口模式下该行显示
  「端口模式不生效」，明示分流规则只对 VPN 模式套用。
- **全应用间距统一走 D 令牌**：`object D` 新增 `groupTop=14dp`；分应用页边距 24/26→12dp
  （`D.screenH`，原本同页分裂按钮已用 12 而其余用 24/26）、页头左右边距 24→12dp 与内容对齐、
  设置页四组标题上边距统一 `D.groupTop`；行高：分应用应用行 52→48、模式卡 58→48（`D.rowH`）；
  圆角：连接页底部控制面板 18→14（`D.cardRadius`）、自定义节点页 4 处小胶囊/警示条 10→12
  （`D.chipRadius`）；自定义节点卡右侧内边距 6→12 对齐（`D.cardPad`）；删除连接页私有
  `SectionCard`（与共享版重复）改用 `Ui.kt` 共享实现；其余零散 12/10/8dp 一并改为
  `D.cardPad`/`D.gap`/`D.titleGap`。
- **内核转发缓冲池化**：relay 双向转发改用 `io.CopyBuffer` + 共享 32KB 缓冲池（`bufpool.go`），
  减少短连接密集时的缓冲分配与 GC 压力。

### Fixed

- 安全（审计后修复）：受保护出口代理加会话密钥（同设备任意 App 不能再借它绕出隧道）、
  Xray 本地入口改随机账号（不再是 noauth 开放代理）、节点密码与 SOCKS5 口令不再出现在进程参数、
  Xray 配置与节点快照用后即删、订阅链接在日志里脱敏、端口模式口令默认打码、
  取票回环免认证（修掉端口模式下订阅/推荐拉取必然失败）、CI 钉住 Xray 的 SHA-256、
  工作流权限收紧到各 job、release 缺密钥时界面标注「调试签名」
- 节点页升级为微型 FlClash 客户端：新增「订阅」区（增删订阅、手动更新、自动更新间隔、
  流量配额与到期时间），Clash/Mihomo YAML 订阅可解析 ss/vmess/vless/trojan（含 ws / reality 参数）
- 无线共享限定只走自定义节点：未选自定义节点时「开始共享」置灰并提示

- 连接页节点卡：恢复「测速中/空态 ↔ 节点列表」的淡入淡出（此前重写节点卡时漏掉，测速完成后节点会瞬间出现），
  并给节点芯片加 40ms 错峰淡入，测速结果一批到达时逐格出现

- 重新配对后通知栏残留旧「已配对」通知：`AdbPairingService` 在 `onDestroy` 显式 `stopForeground(REMOVE)` + `cancel(ID)`，
  CANCEL 分支不再先 `startForeground` 再 `stopSelf`；新增 `AdbPairingService.cancel()`，共享页「重新配对」前先撤掉旧通知

- **默认节点「数据面异常」**：部分机型 `VpnService.protect()` 返回 false，核心自己的取票请求
  （`http://<zs api>:8888/zsapi/v1`）会绕回本机 TUN 形成回环（hev.log 里 `res.rep 5`），取票失败后
  节点只建立 TCP 不转发数据。现在核心会打印 `[zs] api=<ip>:<port>`，App 学到后把该 IP 加入 TUN 排除表
  （下次建 TUN 生效），取票不再回环；另外连续两轮「探测失败重建」仍不通时，自动清掉固定节点与节点快照，换节点重试

- **自定义节点 UDP 走 Xray**：自定义节点 TCP 走 `-upstream-socks` 后，UDP（DNS/QUIC）仍在走旧的 SS-UDP 直发节点
  （`UDP-in-TCP 8.8.8.8:53 无回包: read udp ...->node:443 timeout`）。新增 `udpSocksRoundTrip` 经 Xray 的
  SOCKS5 UDP ASSOCIATE 转发；XrayRunner 的 socks inbound 打开 `udp: true`

- 推荐源里带 `flow=xtls-rprx-vision` 的 VLESS 节点（未实现）不再展示/选中；内核解析遇到 flow 直接报明确错误
- vmess:// JSON 支持 `allowInsecure` / `insecure` 字段（免费节点证书多为旧式 CN，需跳过校验）

- **VLESS/VMess 端到端修复**（用 Xray 26.11.9 搭本地服务端逐项验证）：
  - VMess cmdKey 推导：`md5(uuid || "c48619fe-8f02-49e0-b9e9-edf763e17e21")`（原来错写成 uuid||uuid，服务端报 `user do not exist`）
  - VLESS/VMess 目标地址格式：ATYP 是 1=IPv4 / 2=域名 / 3=IPv6（不是 SOCKS5 的 1/3/4）；
    VMess 地址是「端口在前」+ ATYP + ADDR（v2ray-core 的 PortThenAddress）
  - VMess security 枚举值：AES128_GCM=3、NONE=5（Xray 2023-06 起的编号）
  - VLESS/VMess 响应头改为首次 Read 时懒解析（服务端响应头懒发送，原先阻塞读会死锁）
  - VLESS 查询参数做 percent-decode（`path=%2Fws` 之前没解码，WS 请求 404）
  - 验证覆盖：VLESS TCP+TLS / WS+TLS、VMess TCP / WS+TLS / TCP+TLS，IP 与域名目标均通

- **vmess/vless 的 SNI 默认值**：URI 里 `sni` 为空时应优先用 ws 的 `host` 头（CDN 节点靠它路由），
  之前默认填了 `add`（IP），CDN 节点会 `tls: handshake failure`；App 解析与内核解析/dial 都改为 host 优先

- **自定义节点数据面异常**：`seedBypassBeforeConnect()` 只登记了内置节点 IP，自定义节点的 host 没进
  `VpnBypass`（excludeRoute），`protect()` 返回 false 时到节点的连接被自己的 TUN 捕获成回环（3500ms 超时 →
  `本地出口代理拒绝: ERR timeout` → 数据面异常）。现在连接前会把自定义节点 host（域名先解析）也加入排除表

- **自定义节点 UDP 必然失败**：内核 UDP 中继无条件拼 preamble 鉴权头，而标准 Shadowsocks
  服务端不认这个头，包发出去就被丢弃；TCP 侧对自定义节点走 `dialPlain` 不拼，两条路径不一致。
  已改为仅内置 zs 隧道拼 preamble。
- **全局路由模式下大面积「本地出口代理拒绝: ERR timeout」**：每条 App 连接都会新建一条节点
  隧道，不限流就会把节点与出口代理一起打满。两侧各加一道门：`ProtectedProxy` backlog
  64→512、并发上限 256（超限直接回 `ERR busy` 而不是等满 connect 超时）；内核限制同时建连
  32 条、排队 5s 超时，且拿不到名额时不再换候选继续砸。
- **数据面诊断一次定牛死**：hev 起后 3s 的单次探测在节点抖动时容易误报。现失败自动补两轮
  （间隔 1.5s）再下结论，日志带 `retry=N`；连接页文案改为「异常，正在自动重连…」，
  与看门狗的实际行为一致。
- **自定义节点操作重复注册广播**：`MainActivity` 里添加/选择/删除/收藏四个回调各被误插了一份
  `registerReceiver(dataPlaneReceiver, ...)`（初始提交带入），点击即重复注册（异常被吞）。
  已删除四处误插，保留 `onCreate` 里真正的那份。

- **节点列表重复地址闪退**：后端节点目录偶发返回重复 `addr`（同机多端口条目重复），连接页
  `NodeChips` 的 `LazyVerticalGrid` 以 `addr` 为 key，重复 key 抛
  `IllegalArgumentException: Key ... was already used` 闪退。`buildInlineNodes()` 先按 `addr`
  去重再取前 6（该函数是 `regionNodeList` 唯一消费方，同时兜住旧缓存里的重复条目）。
- **分应用代理分组切换不刷新**：`filtered` 的 `remember` 键漏 `group`，切换「全部/第三方/系统」
  分组时列表不重算。
- **仅端口模式误套分流规则**：数据面看门狗的「出口代理恢复」重启为 VPN/端口共用、不分模式，
  且重启内核时带 `-rules`/`-direct-all`；而仅端口模式从不创建出口代理（`protectedProxy` 恒为
  null），看门狗遂把 `proxyPort == 0` 误判为「代理失效」，带着出口代理 + 分流参数把端口内核
  重启一次——分流设为「全部直连」时更会让端口代理形同虚设。已对该恢复逻辑加 `vpn` 门控，
  只在 VPN 模式运行。

## [1.1.4] - 2026-12-01

### Fixed

- **VPN 模式断联不自愈 / UI 假绿（CMP-513，东哥真机三场景：前台长跑 / 切后台 / 换网）**：
  - VPN 模式补齐数据面看门狗：每 15s 经 SOCKS5 CONNECT `www.gstatic.com:443` 并做真实 TLS 握手
    端到端探活（总预算 8s；不用 80 端口——实测节点对 80 支持不一致会假失败），
    连续 3 次失败即**完全重建**（停 hev/关 TUN/停内核 → 重建 TUN → 重启内核）；
    此前该看门狗只在「仅端口模式」存在，VPN 模式完全没有覆盖。
  - 注册网络变化回调（`registerDefaultNetworkCallback` + 全量 INTERNET 网络回调兜底），
    换网（WiFi↔蜂窝）立即触发一次探测，失败立即重建，不再等 15s 轮询。
  - UI 真实健康态：新增 `OurplayRuntime.healthy`，连接判定改为「内核在听（ready）**且**数据面探测通
    （healthy）」；数据面死亡时显示「重连中（自动恢复）」而非「已连接」，延迟数字置「—」，
    不再出现「显示已连接、实际无网」。
  - 可观测：重建时打 `[watchdog] rebuild reason=<why> ok=<bool>` 并记录最近一次重建原因。

### Changed

- CI：ci-latest 滚动预览只保留最新 APK（此前历史资产按次 +22MB 无限堆积）。

## [1.1.3] - 2026-12-01

### Fixed

- **加速后地区卡片的延迟数字被裁切（东哥真机反馈）**：卡片内容（旗 22sp + 地区名 15sp +
  延迟 11sp + 内边距）实际需要约 91dp，1.1.2 把卡片压到 88dp 后 `LinearLayout` 把最后一行
  压成半个字高（实测 23px/44px）。卡片高度 88→**96dp**、行距 7/3→5/2dp，延迟行恢复完整高度。

### Changed

- **节点入口下移**：与地区分页点之间留白 4→**24dp**，不会紧贴地区卡片。

## [1.1.2] - 2026-12-01

### Changed

- **主界面尺寸与可点性调整（东哥真机反馈）**：
  - 连接开关圆按钮 150→**122dp**（外圈光晕 172→140dp，图标 30→26dp、文字 18→16sp）；
  - 地区卡片 88×102→**76×88dp**（滚动渐变遮罩同步），腾出首屏纵向空间；
  - 节点入口 12→**16sp**、版本号 10→**14sp**，两个入口触控高度均 **≥48dp**（原来字太小、难点中）。
  - **分应用代理 / 外观 两张卡片严格对齐**：等高（`match_parent`，行高由较高者决定）、
    标题强制单行（`ellipsize`，避免「分应用代理」换行把副标题顶下去）、文本列左右留白统一，
    两卡图标/标题/副标题/箭头逐项同基线。

## [1.1.1] - 2026-12-01

### Fixed

- **仅端口模式断连**（东哥 realme 实测）：
  - 保活改 **AlarmManager 系统级兜底**（每 30min 检查并拉起内核），不再依赖 App 主进程存活；
    这正是旧实现（进程内 watchdogThread）兜不住 ColorOS 杀进程的根因。
  - `BOOT_COMPLETED` 开机自启 + `MainActivity.onResume` 补挂（force-stop 清挂起闹钟是系统行为）。
  - 切回 VPN 模式自动取消闹钟，不与 VpnService 抢端口。
  - **去掉 WakeLock**（实测耗电明显），存活判定改用内核进程存在性（端口探测会被冻结内核误判为存活）。
  - 内核停止改强制 `pkill -9`（冻结内核占端口导致看门狗重启失败）。
- 长连接可持续性：accept 分级退避 / 并发上限 / relay 空闲超时 / 节点切换时断旧隧道。
- 「端口在听但不响应」：建连总超时、accept 退避、孤儿自退。


### Fixed

- **仅端口模式「用一段时间后连不上 / 端口在听但不响应」加固（CMP-493 复测打回）**：
  - SOCKS5 CONNECT 建连增加总预算 25s，单节点建连超时 5s（此前逐候选 10s、无总上限，
    节点抖动时可拖到分钟级，客户端表现与「卡死」无异）；握手/请求读取 15s 超时；
  - accept 错误分级：临时错误（fd 耗尽、连接被重置等）退避重试，只有 listener 真关闭才退出，
    退出前 `Close()`，不再留下「还在 LISTEN 但没人 accept」的假活状态；
  - 并发连接上限 256，超限快速拒绝并记日志（不再静默耗尽 fd）；
  - relay 增加整连接空闲超时（双向 10 分钟无数据即回收），半关闭/静默丢包不再永久占 fd；
  - 节点切换时主动断开所有在用隧道，逼客户端重连到新节点（对应「TG 用一阵子连不上、
    重建客户端才恢复」的症状）；
  - 内核检测父进程退出即自退（Android 壳注入 `OURPLAY_PARENT_WATCH=1`），杜绝孤儿内核占着端口不响应；
  - Android 仅端口模式加进程内内核看门狗（15s 探测、连续 3 次无响应自动重启内核）；
    停止内核 SIGTERM 2s 未退则 `destroyForcibly`。
  - 回归测试：dial 卡死快速回错、连→断→再连 10 次、长连接期间新连接可用、空闲回收、节点切换断隧道。
- **仅端口模式保活改 AlarmManager 兜底（CMP-499，移植 ccspeed CMP-495）**：
  进程内看门狗线程在主进程被 ColorOS 回收时一起死，round44 实测仍断。新增
  `PortKeepaliveReceiver` + `OurplayPortKeepalive`：`setExactAndAllowWhileIdle` 每 **30 分钟**
  （非唤醒型，ccspeed 实测 10min+WAKEUP 耗电明显）检查内核进程是否存活，掉了且模式仍是
  「仅端口」才重新拉起；被 ROM 拒绝起前台服务时降级只拉内核（关闭父进程监护防被收养自退）；
  切回 VPN / 用户断开时同步取消闹钟，绝不与 VpnService 抢端口；BOOT_COMPLETED 开机自启；
  精确闹钟被 Android 13+ 拒绝时自动退 `setAndAllowWhileIdle`。force-stop 清闹钟由
  `MainActivity.onResume` 补挂。同时去掉 452b606 引入的 `PARTIAL_WAKE_LOCK`（耗电主因）。

## [1.1.0] - 2026-11-30

### Added

- **开放 SOCKS5 端口给其他应用（CMP-493）**：
  - CLI：Windows 默认 `-listen 0.0.0.0:1080`（其它平台仍为 `127.0.0.1:1080`）；
    **非回环监听强制 `-auth user:pass`**，空认证直接拒绝启动（防开放代理）；
  - Windows 新增 `start-socks5.bat`：双击提示输入账号密码后以 `0.0.0.0:1080` 启动，
    **不修改系统代理**；`set-proxy.ps1` 保持为可选的系统代理开关；
  - Android 新增**仅端口模式**（首页「连接模式」卡切换，与 VPN 模式互斥）：
    只起 Go 内核监听 `0.0.0.0:<端口>`（默认 1080，可改），不启 VpnService；
    前台服务常驻通知显示端口；页面显示同机/同网可连地址与局域网 IP；
    开放监听强制认证（首次随机生成 `user:pass` 并持久化）；
  - CI：Windows smoke 增加「`0.0.0.0` 带认证可连 / 无认证拒绝启动」门禁，
    Release 附 `start-socks5.bat`。

## [1.0.3] - 2026-11-30

### Added

- **支持选择具体节点**（原来只能选地区，节点由客户端内部自选、用户不可见）：
  - CLI `-node <ip:port>`：固定节点，跳过自动选择（探活失败回退自动 + 明确日志）
  - CLI `-list-nodes -json`：机器可读输出 `{server, port, isp, region, alive, latency_ms}`，延迟为实测探活
  - App 节点列表页：地区卡片下「节点 · ip:port ›」入口 → 列表显示 ISP + ip:port + 实测延迟（颜色分级）
    + 「自动选择（默认）」；选择持久化，节点失效自动回退

## [1.0.2] - 2026-11-30

### Changed

- 分应用代理列表每项显示包名（名称下 12sp 灰色小字），同名应用可区分；搜索本就匹配包名。

### Fixed

- 设置入口改**并排两张卡**：原来两行全宽卡在 1080×1920@480dpi 下差约 100px，
  「外观」入口被挤出屏幕需滚动才能看到（实测 uiautomator）。并排后两张卡均完整可见，
  实测高度 55dp（≥48dp 触控底线），值文本单行省略。
- `PerAppConfig.summary()` 去掉与卡片标题重复的「分应用代理：」前缀。

## [1.0.1] - 2026-11-30

### Changed

- **设置入口改为整行卡片**：分应用代理 / 外观从 12sp 小字改成 `minHeight=72dp` 可点卡片
  （24dp 图标 + 15sp 标题 + 13sp 当前值 + 右箭头），触控目标 ≥48dp（CI AVD 门断言），
  解决「不明显、不好点、太小」。
- 新增 `ic_shield` / `ic_theme` vector 图标。

### Fixed

- 分应用代理页应用列表改后台加载，修复慢盘设备首次进入 ANR（CMP-491）。

## [1.0.0] - 2026-11-30

首个正式版：协议自研、全平台、Android 壳功能完整。

### Added

- **协议客户端（单文件 Go，纯 stdlib 零依赖）**
  - guest 会话 → 节点目录 → zs 票据 → Shadowsocks 2017 AEAD 隧道（完整链路见 README）
  - SOCKS5 TCP 出口；`-auth` 用户名口令；`-refresh` 定时换节点
  - 7 个地区：`hk` `jp` `tw` `us` `kr` `sea`（新加坡）`eu`（德国）
  - 节点抖动自愈：探活全失败退避重试、首连健康自检、启动失败不退出
- **Android 壳（VpnService 全流量接管）**
  - 深色 / 白天双主题，三档切换（跟随系统 / 白天 / 夜间），SharedPreferences 持久化
  - 地区卡片横向滑动 + 分页点提示（7 地区）
  - 检查更新：GitHub Release API，版本比较 + 一键跳转
  - 分应用代理：全量 / 白名单（`addAllowedApplication`），应用列表搜索
- **跨平台产物**：linux / windows / darwin × amd64 / arm64，静态交叉编译
- **CI**：`vet`（gofmt/vet/test）→ `build`（6 平台）→ `windows-smoke`（真 Windows runner 端到端）→ `android`（编 libourplay.so + gradle + 签名/版本三处断言 + AVD 硬门）→ tag `v*` 触发 `release`

### 已知限制

- 仅 TCP：服务端 `routeMode=tcp_only`，UDP 不可用（游戏联机/语音不支持）
- 仅 guest 会话：未实现账号登录（协议无登录端点，VIP 线路不可用）
- 节点为短租约：服务端存在整批抖动窗口，客户端已做退避重试
