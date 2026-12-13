# OurPlay 加速 · Mucha（新艺术运动）皮肤规范

参照阿尔丰斯·穆夏（Alphonse Mucha）海报语言：羊皮纸底、赭金双线框、藤蔓卷草角花、
人物背后的环状光环、赤陶与橄榄绿的柔和对撞。**不改任何布局结构与交互逻辑**，只改配色 + 背景 + 边饰。

## 1. 色板（values / values-night 各一套）

| token | 白天 | 夜间 | 用途 |
| --- | --- | --- | --- |
| bg_root | #F2E7D3 | #16120E | 羊皮纸底 / 深墨底 |
| bg_card | #FBF4E6 | #211A14 | 卡片（比底略亮，像贴上去的纸片） |
| bg_card_selected | #F6E7C8 | #2C231B | 选中卡片 |
| stroke_card | #D6C39A | #6B5732 | 卡片发丝边 |
| mucha_gold | #B08A3E | #D8B05A | 金线、角花、光环 |
| mucha_gold_deep | #8A6A2B | #EBCB86 | 亚光暗金：分组菱形、侧枝叶茎、纹章花蕊 |
| mucha_gold_soft | #D9C7A2 | #7A6435 | 外层发丝框 |
| text_primary | #3B2E22 | #F4E7D0 | 标题（褐墨） |
| text_secondary | #6E5C46 | #B7A488 | 副文本 |
| text_tertiary | #9A866B | #857153 | 弱文本 |
| brand_start | #C79A3E | #D8B05A | 图标/主色（赭金） |
| brand_end | #B06A4E | #C07F5F | 主色末端（赤陶） |
| btn_grad_start | #D2A64F | #D8B05A | 大圆按钮渐变起 |
| btn_grad_end | #AF6A50 | #C07F5F | 大圆按钮渐变止 |
| bg_btn_connected | #E9EFD9 | #1D1A13 | 已连接时按钮底（橄榄白） |
| state_idle | #8C7A5E | #8A7A62 | 空闲 |
| state_connecting | #C8873A | #E0A94F | 连接中 |
| state_connected | #6E8B4E | #93B36A | 已连接（橄榄绿） |
| state_error | #A5442F | #E08A75 | 错误 |
| dot_inactive | #8C7A5E | #4A3C2A | 分页点未选中 |

## 2. 画面结构（一屏纵向滚动，屏宽 393dp 参考）

```
┌ 24dp 边距 ────────────────────────────┐
│ OurPlay 加速            ● 已连接(药丸) │  ← 标题 24sp 粗 + 9sp 字距副标题
│ ───── 穆夏分隔纹（120×12dp 卷草+四瓣花）
│ 地区                                  │
│ [香港][日本][台湾][美国]…  ← 76×96dp 卡片，金线双框 + 四角卷草
│        · · · · · ·        ← 分页点
│            自动选择        ← 节点入口 16sp
│                                       │
│        ╭── 光环 ──╮       ← 160dp 画布：外环 r79 / 16 叶瓣 / 中环 r71.5 / 44 点环 r67
│        │  ⬤ 电源  │       ← 122dp（半径 61）实心圆：赭金→赤陶 315° 渐变，光晕 140dp 居中
│        ╰──────────╯
│            00:00:00  ↑0B ↓0B
│ [分应用代理 ›][外观 ›]     ← 并排 72dp 卡片，金线双框 + 角花
│ [连接模式 ›]               ← 全宽 72dp
│            v1.1.4-local    ← 14sp 弱文本
└──────────────────────────────────────┘
```

## 3. 纹理与边饰（v2「加密一档」，由 tools/mucha/gen_mucha_*.py 生成）

1. **羊皮纸纹理**：无缝平铺 tile，暖褐色（#8B6B3E）细颗粒 + 横向纸纤维，**alpha ≤ 20**（v1 是 16），
   生成在 `res/drawable-xxhdpi/`（288×288 = 96dp@3x），颗粒是 1 物理像素，`tileMode=repeat`。
2. **整页藤蔓水印**：`drawable-xxhdpi/mucha_watermark.png` 288×288 无缝（正弦藤带 + 玫瑰结 + 周期点），
   **alpha ≤ 12**，已并入 `bg_root_mucha`（在水印上再叠纸纹）；也可单独用 `@drawable/mucha_watermark_tile`。
3. **整页边框**：`mucha_page_frame` layer-list，页面内缩 10dp：外框 1.2dp `mucha_gold` @0.50、
   内框再缩 3dp（=13dp）0.7dp `mucha_gold_soft` @0.45，四角各一枚 **32dp** 大卷草
   （`mucha_frame_corner_*`，64×64 视口，四角互为镜像）。内部完全空白，不压正文。
4. **金线双框卡片**：外框 1dp（选中 1.5dp）alpha **0.75**，内框内缩 **4dp**、0.75dp alpha 0.45（选中 0.55），
   圆角 18dp / 内框 14dp。底色单独一层（`android:alpha` 只作用在描边层，否则卡片底会一起变半透明）。
5. **卡片角花**：四角各一枚 whiplash 曲线 + 第二笔短须 + 叶芽 + 端点小点，**14dp**（24 视口，
   故 1 unit = 7/12 dp、strokeWidth 2.0 = 实物 1.17dp），主卷草 alpha **0.70**，
   **距边 7dp**：最外 ink 距 18dp 弧心 15.21dp < 17dp（卡片描边内缘），余量 1.79dp。
6. **光环**（大圆按钮背后，160dp 画布）：所有装饰在按钮（半径 61dp）之外。
   由内到外：**52 点环** r=67（点半径 1.0、alpha .55）→ 中环 r=71.5（0.55dp、alpha **.34**）→
   **20 片**放射叶瓣 r=72.5→**77.5**（半宽 1.2、alpha .32；叶尖距外环内缘 78.55 留 1.05dp）→
   外环 r=79（0.9dp、alpha **.50**）。
7. **按钮贴边内环** `mucha_ring_inner`（画在按钮**之上**）：r=61 环 0.8dp alpha 0.35、
   24 枚 0.55dp 小点贴 r=57.8「朝内」、上半 180° 0.5dp 细弧 r=58.9 alpha 0.26；整层 alpha ≤ 0.35。
8. **标题纹章** `mucha_crest`（200×26dp，替换旧 140×14 分隔纹当页首主视觉）：中心四瓣花 + 上下盾形叶 +
   左右长卷草（各两条主枝 + 细须 + 三叶）+ 小圆点，左右几何严格镜像（path 镜像误差 0.00000）。
   旧 `mucha_divider`（120×12 视口 / 渲染 140×14）保留，卷草上叠了一层细叶与短须。
9. **标题侧枝叶** `mucha_sprig_left/right`（18×28dp）：主枝 + 三枚叶 + 枝头花苞，左右互为镜像。
10. **分组小装饰** `mucha_group_rule`（56×8dp）：横向双线 + 端点圆点 + 中间菱形，设置页分组标题左侧。
11. **底部导航图标** `ic_nav_connect`（电源符）/ `ic_nav_settings`（齿轮）：24dp 视口、stroke 1.6、
    单色 `@color/text_secondary`（不 tint 也有对比度，需要选中态时用 `android:tint` 覆盖）。

## 4. 硬约束

- minSdk 33，可用 `layer-list` 的 `android:width/height/gravity`、`drawable-night/`、`vector`。
- 不新增第三方依赖、不联网取图；全部矢量 XML 或程序生成的 PNG。
- 所有颜色走 `@color`，白天/夜间两套；不允许在 layout 里写死颜色（现有 `#FFFFFF` 按钮文字除外）。
- 文字与可读性优先：**所有装饰 alpha ≤ 0.75**（`mucha_ring_inner` 那一层 ≤0.35 属于按钮之上的特例），
  纹理 ≤20、水印 ≤12，装饰不画进大圆按钮半径 61dp（除 `mucha_ring_inner`）。
- 卡片角花内缩 ≥7dp，整盒必须落在 18dp 圆角内（6dp 会顶到描边内缘）。
- 生成脚本在 `tools/mucha/`，路径相对仓库根，重跑幂等；不要手改生成物。