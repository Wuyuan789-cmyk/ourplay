# 本机（手机端 Ubuntu）编译说明

这份文件是**本机可复现的编译步骤**，不是上游文档；上游说明见 `README.md`。

- 源码：`callacat/ourplay-cli` 上游 `main`（当前版本见 `VERSION`：1.4.0）
- 位置：`/root/workspace/ourplay-cli`（手机存储备份：`/sdcard/Download/DSH-Go/ourplay-cli`）
- 本机已实测：`go vet` 通过、`go test` 通过、6 平台交叉编译通过

---

## 1. 编译 CLI（Go 内核，零外部依赖）

```bash
cd /root/workspace/ourplay-cli
CGO_ENABLED=0 go vet ./...
CGO_ENABLED=0 go test ./...          # 含抓包实测向量断言
CGO_ENABLED=0 go build -trimpath -buildvcs=false -ldflags "-s -w -X main.version=1.4.0" -o ourplay-cli .
./ourplay-cli -version               # → ourplay-cli 1.4.0
```

产物 `./ourplay-cli` 已被 `.gitignore` 忽略，重建不会污染仓库。

**本机是 arm64**，所以直接跑出来的就是可用二进制；`x86_64` 那份只能在模拟器/PC 上用。

一键六平台（与 CI 同参数，产物进 `dist/`）：

```bash
cd /root/workspace/ourplay-cli && V=1.4.0 && mkdir -p dist
for t in linux/amd64 linux/arm64 windows/amd64 windows/arm64 darwin/amd64 darwin/arm64; do
  os=${t%/*}; arch=${t#*/}; ext=""; [ "$os" = windows ] && ext=".exe"
  CGO_ENABLED=0 GOOS=$os GOARCH=$arch go build -trimpath -ldflags "-s -w -X main.version=$V" \
    -o "dist/ourplay-cli-$os-$arch$ext" .
done
cd dist && sha256sum * > SHA256SUMS
```

## 2. 编译 APK（Android 壳）

Go 核心在 Android 上是**当 .so 用**的（`jniLibs` + `nativeLibraryDir` exec，绕 SELinux），
所以 APK 构建前必须先把 `libourplay.so` 交叉编译进 `jniLibs`：

```bash
cd /root/workspace/ourplay-cli && V=1.4.0
mkdir -p android/app/src/main/jniLibs/arm64-v8a android/app/src/main/jniLibs/x86_64
CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -trimpath -buildvcs=false -ldflags "-s -w -X main.version=$V" \
  -o android/app/src/main/jniLibs/arm64-v8a/libourplay.so .
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -trimpath -buildvcs=false -ldflags "-s -w -X main.version=$V" \
  -o android/app/src/main/jniLibs/x86_64/libourplay.so .
```

`libhev-socks5-tunnel.so` 是仓库自带的预编译库，不用管。
两个 `libourplay.so` 被 `android/.gitignore` 忽略（上游 CI 也是现编），**不要提交它们**。

### 三个 arm64 手机专属坑（都已在本机踩平）

1. **JDK**：本机默认 `java` 是 21，容器里起不了 VM（`Failed to mark memory page as executable`），
   必须用 17：`JAVA_HOME=/usr/lib/jvm/java-17-openjdk`（`~/.gradle/gradle.properties` 里也写了
   `org.gradle.java.home=/usr/lib/jvm/java-17-openjdk`）。
2. **aapt2**：Google 只发布 linux **x86_64** 版 aapt2，arm64 上 daemon 起不来
   （`AAPT2 aapt2-8.5.2-... Daemon startup failed`）。本机用 qemu-x86_64 转译：
   `/root/workspace/aapt2-shim/aapt2` 是个 shell 包装脚本
   （`exec qemu-x86_64 -L /root/workspace/x86-sysroot .../aapt2-real "$@"`，二进制从 AGP 的
   `aapt2-8.5.2-11315950-linux.jar` 里解出，文件名必须叫 `aapt2`），
   gradle 通过 `android.aapt2FromMavenOverride` 指向它。
   - **shim 文件名必须以 `aapt2` 结尾**：AGP 8.5.2 的 `Aapt2FromMaven` 会校验
     `customAapt2.endsWith("aapt2")`，叫 `aapt2-box64.sh` 会抛
     `Custom AAPT2 location does not point to an AAPT2 executable`。
   - 版本要跟 AGP 对齐（2.19-11315950）；compose-test 里那份 2.19-12006047 偏新，别用。
   > 运行时它会先打一行 `Error: Symbol nftw not found ...`（走 stdout，版本号走 stderr）—— 无害，忽略即可。
3. **内存**：手机 proot 内存紧，`org.gradle.jvmargs=-Xmx1536m`、`kotlin.daemon.jvmargs=-Xmx1024m`、
   `org.gradle.parallel=false`，否则容易 OOM/卡死。

JDK 与 aapt2 两项本机覆盖放在容器自己的 `~/.gradle/gradle.properties`（不入库）；
项目 `android/gradle.properties` 只保留通用项（jvmargs / parallel）。

### SDK / Gradle / local.properties

```bash
cd /root/workspace/ourplay-cli/android
echo "sdk.dir=/root/workspace/android-sdk" > local.properties   # 已被 gitignore
```

- SDK：`/root/workspace/android-sdk`
- Gradle：系统 `gradle`（`/usr/bin/gradle`，8.11.1）。容器里 wrapper 下 8.9 只有 ~8KB/s，
  本地**不要用 `./gradlew`**，直接用系统 gradle（跑 AGP 8.5.2 没问题）；CI 里 wrapper 正常。
- 依赖解析：复用 `~/.gradle/caches`（845MB 旧缓存）即可，无需镜像

### 构建

```bash
cd /root/workspace/ourplay-cli/android
gradle assembleDebug --no-daemon \
  -PversionName=1.4.0-local -PversionCode=140 -PupdateFeedUrl=
```

产物：`android/app/build/outputs/apk/debug/ourplay-1.4.0-local-debug.apk`（约 47 MiB）。
文件名来自 `app/build.gradle` 的 `outputFileName = "ourplay-${versionName}-${buildType}.apk"`，
所以**不叫** `app-debug.apk`。首次要拉 AGP/Kotlin 依赖约 1–2 分钟，之后 clean 重建 38–47 秒。

**本机已实测通过**：`BUILD SUCCESSFUL`，APK 内含
`lib/{arm64-v8a,x86_64}/libourplay.so` 与 `libhev-socks5-tunnel.so`，
包名 `com.callacat.ourplay`，versionName `1.4.0-local`/versionCode `140`，应用名「OurPlay 加速」，
debug 签名（`C=US, O=Android, CN=Android Debug`，来自 `~/.android/debug.keystore`）。

> 想和 CI 的滚动包签名一致，往 `android/keystore/ourplay-debug.jks` 放一份 keystore
> （`storePassword/keyPassword=android`、alias `androiddebugkey`，不入库）。
> 装到手机：`adb install -r <apk>`，或在文件管理器里点开安装（需允许「安装未知应用」）。

## 3. 本机网络注意

| 目标 | 直连 | 可用方案 |
| --- | --- | --- |
| github.com / codeload | ✗ TLS 握手被切断 | `https://gh-proxy.com/https://codeload.github.com/...` |
| services.gradle.org | ✗ | 用本机 gradle 8.11.1，或换腾讯/阿里 gradle 镜像 |
| Google Maven / Maven Central | 不稳 | `https://maven.aliyun.com/repository/google`、`/central`、`/gradle-plugin` |
| npm | ✓ | 已配 registry.npmmirror.com |

拉更新（重新取上游源码）：

```bash
cd /tmp && python3 -c "
import urllib.request
u='https://gh-proxy.com/https://codeload.github.com/callacat/ourplay-cli/tar.gz/refs/heads/main'
open('/tmp/op.tgz','wb').write(urllib.request.urlopen(u, timeout=60).read())"
```

## 4. 跑起来（CLI）

```bash
./ourplay-cli -list-regions                 # 看服务端地区
./ourplay-cli -list-nodes -json -region hk  # 列节点 + 探活，同时写 ~/.ourplay/nodes.json
./ourplay-cli -listen 127.0.0.1:1080 -region hk
curl -x socks5h://127.0.0.1:1080 https://www.cloudflare.com/cdn-cgi/trace
```

开放监听（`0.0.0.0` 等非回环地址）**必须**带 `-auth user:pass`，否则拒绝启动。
## 5. 穆夏皮肤（UI 主题层）

App 的 Android 壳套了一层新艺术运动（穆夏）皮肤。**只改配色 + 背景 + 边饰，布局结构和交互零改动。**

### 改了什么

| 类别 | 文件 |
| --- | --- |
| 色板 | `res/values/colors.xml`、`res/values-night/colors.xml`（羊皮纸 `#F2E7D3` / 深墨 `#16120E`，赭金 `#B08A3E` / `#D8B05A`，新增 `mucha_gold`、`mucha_gold_soft`） |
| 纹理 | `drawable-xxhdpi/mucha_grain_day.png`、`mucha_grain_night.png`（288×288 = 96dp@3x 无缝纸纹，alpha ≤16）+ `drawable{,-night}/bg_root_mucha.xml`（纯色 + `tileMode=repeat`） |
| 卡片 | `bg_card.xml`（金线双框 + 四角卷草）、`bg_card_selected.xml`、`bg_region_card.xml` / `bg_region_card_selected.xml`（地区 chip，只双框不带角花）、`bg_status_pill.xml` |
| 装饰 | `mucha_page_frame.xml`（整页装裱框）、`mucha_crest.xml`（页首纹章）、`mucha_sprig_{left,right}.xml`（纹章两侧枝叶）、`mucha_halo.xml`（160dp 光环）、`mucha_ring_inner.xml`（按钮贴边金环）、`mucha_group_rule.xml`（设置分组小装饰）、`mucha_corner_{tl,tr,br,bl}.xml`、`mucha_frame_corner_*.xml`、`mucha_divider.xml` |
| 导航 | `menu/nav_main.xml`、`color/nav_item_tint.xml`、`drawable/bg_nav.xml`、`ic_nav_{connect,settings}.xml` |
| 布局 | `activity_main.xml`（页头 + 装裱框 + 两页容器 + 底栏）、`page_connect.xml`、`page_settings.xml`、`activity_nodes.xml`（装裱底）、`item_region.xml`（chip 背景） |
| 代码 | `MainActivity.kt` 一处：地区 chip 背景改指 `bg_region_card(_selected)` |
| 主题 | `values{,-night}/themes.xml` 的 `windowBackground` → `@drawable/bg_root_mucha` |

### 重新生成资源

drawable 和纹理都由脚本生成（改参数重跑即可，别手改生成物）：

```bash
cd /root/workspace/ourplay-cli
python3 tools/mucha/gen_mucha_assets.py      # 纸纹 PNG + 路径数据
python3 tools/mucha/gen_mucha_drawables.py   # 光环/角花/分隔纹/卡片/底纹 XML
```

设计口径与色板见 `tools/mucha/mucha-spec.md`。改完重新编译 APK 即可（步骤见第 2 节）。

### 几何约定（踩过的坑）

- 大圆按钮 122dp（半径 61dp）是不透明实心圆，**光环装饰必须全部落在半径 61dp 之外**，
  否则被按钮盖住白画。现方案：160dp 画布，装饰占 67–79dp 环带。
- 卡片圆角 18dp 时，距边 5dp 的对角点仍在圆角外（`18 - 18/√2 ≈ 5.3dp`），
  所以角花内缩取 **6dp**，否则金线会飘到卡片轮廓外。
- 角花视图是 12dp 渲染 / 24 视口的 0.5 缩放，**strokeWidth 要写 2.0** 才等于实物 1dp；内缩取 **7dp**。
- 光环叶尖要离外环内缘 ≥1dp（现 77.5 vs 78.55），否则 16 片叶与外环光栅后黏成一块。
- 纸纹 PNG 必须放 `drawable-xxhdpi/`：放 `drawable/` 会被当 mdpi，3x 屏上颗粒被放大、糊成软块。

### 预览图（无需安装 APK）

`/root/workspace/build-env/preview/` 下有白天 / 夜间 / 改造前对比图（Pillow 按真实 dp 渲染）。

### v2 加密（按「花纹再浓一点」做的第二档）

- 卡片角花 12 → **14dp**、alpha .55 → **.70**；卡片内框 inset 3 → 4dp，外框 alpha **.75**
  （注意：`android:alpha` 写在 layer-list 的 `<item>` 上会连带把卡片底色也变半透明，
  所以底色已拆成独立图层）
- 光环点环 44 → **52 点**、叶瓣 16 → **20 片**，中环 alpha .34 / 外环 .50
- 整页新增**装裱边框**（内缩 10dp 双线 + 四角 32dp 藤蔓）、页首**纹章**（200×26dp）+ 两侧枝叶、
  设置分组小装饰、按钮贴边金环（画在按钮之上，alpha .35）
- 背景在纸纹之外再叠一层**大花纹水印**（288×288 无缝，alpha ≤11）
- 新增色 `mucha_gold_deep`（白天 #8A6A2B / 夜间 #EBCB86），用于亚光金细节

### 回滚

```bash
git checkout <皮肤前的提交> -- android/app/src/main/res android/app/src/main/java/com/callacat/ourplay/MainActivity.kt
```

## 6. UI 结构：底栏两页（历史，v1.3.0 起为 Compose 版）

> 已被第 7 节 Compose 重写取代；当前底栏四页：连接 / 节点 / 共享 / 设置（`ui/AppScaffold.kt`）。

结构参考 FlClash 的「底栏分区」形态：加速相关控件留在连接页，设置项独立成页。

```
activity_main.xml            ← 页头（应用名+状态灯）+ 装裱框容器 + BottomNavigationView
├─ page_connect.xml          ← 连接页：地区卡 / 分页点 / 节点入口 / 160dp 连接区 / 时长流量 / 端口信息
└─ page_settings.xml         ← 设置页：分组「网络 / 外观 / 关于」+ 行式条目 68dp
```

- 两页在**同一个 MainActivity** 里切换（`include` + visibility + 淡入淡出），不重建 Activity，
  滚动位置与控件状态都保留；`showPage(settings)` 在 `MainActivity.kt`。
- 设置页按返回键先回连接页，再按才退出（`OnBackPressedCallback`）。
- 切「外观」会触发 Activity 重建（AppCompat 换夜间模式的标准行为），
  所在页用 `onSaveInstanceState` 的 `STATE_PAGE_SETTINGS` 恢复，不会把用户扔回连接页。
- 控件 id 与原单页保持一致（`perAppRow` / `appearanceRow` / `modeRow` / `versionText` 等），
  所以 MainActivity 的绑定与业务代码基本没动，只是把设置项搬到了 `page_settings.xml`。

### 加一个新页

1. 新建 `res/layout/page_xxx.xml`；
2. 在 `activity_main.xml` 的页面容器里 `<include android:id="@+id/pageXxx" android:visibility="gone" .../>`；
3. `menu/nav_main.xml` 加一项（图标 24dp）；
4. `MainActivity` 的 `navBar.setOnItemSelectedListener` 里加一个分支，`showPage(...)` 扩成三态即可。

## 7. UI：Jetpack Compose 重写（v1.3.0）

主界面已从 View/XML 迁到 Compose，**业务逻辑一行没挪**（VPN 控制、地区/节点、检查更新、计时流量都还在
`MainActivity`），只把「状态 → 界面」换成单向数据流。

```
MainActivity（业务 + 状态）
  ├─ ConnectUiState / SettingsUiState（ui/UiState.kt，纯数据）
  ├─ AppActions（回调集合，屏幕只喊动作）
  └─ setContent { OurplayTheme { AppScaffold(...) } }
        ├─ AppScaffold.kt        共享页头 + 穆夏装裱框 + 底栏（连接/设置）
        ├─ screens/ConnectScreen.kt   地区 LazyRow / 分页点 / 160dp 连接区 / 时长流量
        └─ screens/SettingsScreen.kt  分组「网络 / 外观 / 关于」+ 68dp 行式条目
```

- 主题：`ui/theme/Theme.kt`（穆夏色板与 `values{,-night}/colors.xml` 数值一一对应；改色两边一起改）
- 装饰：`ui/components/Mucha.kt`（背景纸纹+水印平铺、装裱框、卡片双金线+角花、纹章、光环、内金环、分组谱号）
- 图标：`ui/icons/AppIcons.kt` —— **底栏图标换成官方 Material Icons 的 24dp 路径**
  （Source/Apache-2.0 的 `action/power_settings_new` 与 `action/settings`），用 `PathParser` 转 `ImageVector`。
  上一版是手绘矢量，24dp 下线条糊，已废弃（`drawable/ic_nav_*.xml`、`menu/nav_main.xml`、
  `color/nav_item_tint.xml`、`drawable/bg_nav.xml` 现在都没被引用了，留着备查）。
- 已删除的 View 层残留：`res/layout/{activity_main,page_connect,page_settings,item_region}.xml`
  （节点列表 `activity_nodes.xml` / `item_node.xml` 仍是 View，`NodesActivity`、`PerAppProxyActivity` 未迁移）
- 新增依赖：`androidx.compose:compose-bom:2024.06.00`（ui / foundation / material3 / activity-compose /
  lifecycle-runtime-compose），`composeOptions.kotlinCompilerExtensionVersion = 1.5.14`（配 Kotlin 1.9.24）

> 注意：APK 体积从 23MB 涨到 37MB（Compose runtime；release 走 R8 会小很多）。
> 编译命令与第 2 节相同，只需把 versionName 换掉。

### 未迁移 / 已知取舍

- 节点列表页（`NodesActivity`）与分应用代理页（`PerAppProxyActivity`）仍是 View 实现，尚未 Compose 化。
- 连接页的「左右边缘渐变遮罩」（旧 XML 的 regionFade）在 Compose 版未实现；
  分组标题、行式条目等已按 FlClash 风格重排。
- 状态文字/状态灯只在共享页头显示（端栏药丸），连接页内不再重复。

### v1.3.1：地区宫格 + 全区自动测速 + 删冗余小字

- **地区改成 3 列宫格**（`chunked(3)` 手动分行，避免在 `verticalScroll` 里嵌套 `LazyVerticalGrid` 崩掉）；
  单元格 84dp 高、8dp 间距，末行不足 3 格用等宽 `Spacer` 补齐，保证每格等宽。
- **全区自动测速**：进前台时逐区调 `<libourplay.so> -list-nodes -json -region <code>` 取真实探活延迟
  （每区 ~0.7–1.0s，取该区可用节点最低值），边测边刷进宫格，测速中显示「测速中」。
  **10 分钟内不重复测**（`PROBE_TTL_MS`）——服务端对高频拉节点目录会把地址换成占位 `10.0.0.1`，必须限频。
  已连接且健康时，选中地区改用隧道端到端 RTT（更贴近实际）。
- **删除「节点 · 自动选择」入口行**（`ConnectUiState.nodeEntryText` 与 `AppActions.onNodeEntryClick` 一并移除）；
  节点列表仍可通过**长按地区宫格**进入（`NodesActivity` 未动）。
- **删除冗余小字**：页头与设置页的「OURPLAY ACCELERATOR」副标题、连接页「选择加速地区」小标题、
  空闲/连接中的会话提示行（如「选择地区后点击连接」）、分页指示点（宫格不再需要）。

## 8. 正式版（release）：R8 混淆 + 资源压缩 + 自有签名

```bash
cd /root/workspace/ourplay-cli/android
gradle assembleRelease --no-daemon --console=plain \
  -PversionName=1.4.0 -PversionCode=140 -PupdateFeedUrl=
# 产物：app/build/outputs/apk/release/ourplay-1.4.0-release.apk
# 混淆映射：app/build/outputs/mapping/release/mapping.txt（排查线上崩溃必须留着，按版本归档）
```

- **R8**：`minifyEnabled true` + `shrinkResources true` + `proguard-android-optimize.txt` + `app/proguard-rules.pro`。
  实测体积 **37.8MB(debug) → 13.8MB(release)**，dex 从 10 个合成 1 个（2.2MB）。
- **必须 keep 的面**（规则已在 `proguard-rules.pro`）：`hev.htproxy.**`（JNI 按名字绑定 native）、
  `-keepclasseswithmembernames class * { native <methods>; }`、`OurplayVpnService/OurplayRuntime/OurplayApp`。
  改动 native 调用面后要重新验证 release 包能起隧道（R8 破坏 JNI 的典型表现是 `UnsatisfiedLinkError`）。
- **签名**：`android/keystore/ourplay-release.jks`（alias `ourplay`，口令在 `android/keystore/keystore.properties`）。
  该目录被 `android/.gitignore` 忽略，**密钥与口令都不入库**。缺失密钥时 release 回退 debug 签名（构建不中断）。
  自签证书指纹 SHA-256：`EC:CF:29:DC:09:38:C4:C6:CF:18:45:65:07:6A:5A:18:C2:B4:5E:92:CD:7F:24:15:07:3C:01:DA:0F:48:59:1F`
- 校验：`apksigner verify --print-certs` 通过（v2 方案），包名 `com.callacat.ourplay`、1.4.0(140)。


## 最低 Android 版本与 API 约束

- **minSdk 31（Android 12）/ targetSdk 34**。改 minSdk 后必须跑
  `bash tools/check_invariants.sh`（INV-9 用 Android Lint 的 NewApi 判定
  「是否存在没有 SDK_INT 守卫的高版本 API 调用」），否则低版本会崩。
- **`VpnService.Builder.excludeRoute(IpPrefix)` 与 `addRoute(IpPrefix)` 是 API 33+**，
  Android 12 上没有等价 API。低版本的路由排除因此完全不可用，替代保障是：
  1. `ProtectedProxy` 的 `VpnService.protect(fd)`（与 API 无关）——内核 TCP 出网绕过 TUN；
  2. 内核 DNS 走 **DNS-over-TCP 经同一个受保护出口代理**（`resolver.go`），
     不依赖「把 DNS 服务器 IP 从路由里排除」；
  3. Java 侧出网（订阅 / 推荐源抓取）经内核 SOCKS5（`TunnelFetch`），
     由内核远端解析域名，绕开 Android 12 上会被 TUN 吃掉的 UDP DNS。
- 其余 API 33+ 用法（`POST_NOTIFICATIONS`、`RECEIVER_NOT_EXPORTED`、
  `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`、`TileService.startActivityAndCollapse(PendingIntent)`）
  都已用 `Build.VERSION.SDK_INT` 守卫。

## 9. 热点共享（`:adb` / datapath / dev.shizzi）

热点共享新增了两个本地产物，必须在常规 APK 构建前准备好：

| 产物 | 位置 | 生成方式 |
| --- | --- | --- |
| `datapath.aar` | `android/datapath/datapath.aar` | `gomobile bind -target=android/arm64 -androidapi 24`（Go 模块在 `/root/vpnshare-ref/datapath`，容器内用 Go 1.26.3 + 打过 arm64 宿主补丁的 gomobile） |
| `libspake2.so` | `android/adb/src/main/jniLibs/arm64-v8a/libspake2.so` | 原生 clang 编译 `adb/src/main/cpp`（见下） |

本容器的 NDK 只有 x86_64 prebuilt，跑不动 SDK 自带 CMake，因此 `:adb` 模块**不再走
externalNativeBuild**；`CMakeLists.txt` 保留给常规构建机。重新生成 `libspake2.so`：

```bash
B=/root/workspace/android-sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin
CPP=android/adb/src/main/cpp
$B/aarch64-linux-android30-clang -O2 -fvisibility=hidden -fstack-protector-strong -fPIC \
  -I$CPP/spake2-c/include -I$CPP -c $CPP/spake2-c/sha512.c   -o /tmp/sha512.o
$B/aarch64-linux-android30-clang -O2 -fvisibility=hidden -fstack-protector-strong -fPIC \
  -I$CPP/spake2-c/include -I$CPP -c $CPP/spake2-c/spake2.c   -o /tmp/spake2.o
$B/aarch64-linux-android30-clang -O2 -fvisibility=hidden -fstack-protector-strong -fPIC \
  -I$CPP/spake2-c/include -I$CPP -c $CPP/spake2_jni.c        -o /tmp/spake2_jni.o
$B/aarch64-linux-android30-clang -shared -Wl,-z,max-page-size=16384 -Wl,-z,relro -Wl,-z,now \
  -o android/adb/src/main/jniLibs/arm64-v8a/libspake2.so /tmp/{sha512,spake2,spake2_jni}.o
```

注意：本容器里 `aarch64-linux-android*-clang` 这些包装脚本指向**原生 Alpine clang 19**
（带 `--target/--sysroot/-resource-dir`），不是 qemu 转译；`.real/clang-19` 的 qemu 老链路已弃用。

R8 需要保留 ADB shell 进程按类名加载的入口（`app/proguard-rules.pro` 已加）：
`dev.shizzi.adb.ShellBootstrap#main`、`dev.shizzi.adb.ShellServerMain#main`、
`dev.shizzi.TetherService`、`go.**`、`datapath.**`、`io.github.muntashirakon.crypto.spake2.**`。
