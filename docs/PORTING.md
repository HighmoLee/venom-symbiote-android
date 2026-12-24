# Android 移植记录（126445dc → Android）

基线：`nongxl/venom_esp32` @ `126445dc1a830a7db8bfd04a756f6188a5697a32`（2026-12-16）。
本文件记录与上游的差异、设计取舍、验证证据与已知问题，方便后续维护/升级上游。

> **当前发布：v1.6.0 / versionCode 16**。功能与安装说明见 [README](../README.md)；
> 本文 §8 末尾是 v1.6.0 的符号全集、功耗优化和真机验证记录（v1.5.2 的三机验证记录紧邻其前）。

## 1. 目标设备与验证范围（v1.5.2）

| 设备 | 系统 / 规格 | 当前验证内容 |
|---|---|---|
| Sony Xperia 1 V `XQ-DQ72` | Android 17 / API 37；`wm size` 1644×3840；density 630；arm64-v8a（8 Gen 2）；120Hz | v1.0–v1.5.2：原生分辨率渲染、通用视口竖/横屏、触摸/IMU/麦克风/震动/存档、悬浮调试台、自动旋转、自动桌宠、通知动作 |
| RedMagic 12 Pro+ `NX819J` | Android 17 / API 37；`wm size` 1216×2688；density 520；120Hz | v1.5.2：竖屏 `logical 258×570, device 1216×2688`、横屏 `logical 570×258, device 2688×1216, exportStep=2`、游戏内约 120fps、普通彩色图标、Home 自动桌宠 |
| OPPO Find N2 `PGU110` | Android 16 / 36；物理 1920×1792；density 450；折叠屏 | v1.5.2：ColorOS 主题/单色图标风格下的 `monochrome` 自适应图标（修复后显示正常毒液剪影）；未做长时间性能/桌宠测试 |

- minSdk 29，target/compileSdk 36（本机装的是 android-36 平台）。
- **阅读提示**：§2–§6 保留了 v1.0.x 初次移植时的详细记录；其中的固定 `240×561`、`1644×3840`、`SettingsActivity` 等已经被 v1.1.0–v1.5.2 取代。当前实现以 §8 的 v1.4.0（通用视口）、v1.5.0（外点收起/自动桌宠/通知）和 v1.5.2（图标）条目为准。

> 注意：Android 17 的 window insets API 需在 `setContentView()` 之后才能拿到非空的
> `window.insetsController`（在 `onCreate` 中太早调用会 NPE）。

## 2. 分辨率方案：逻辑坐标与原生光栅化分离

**当前实现（v1.4.0+）**：`VENOM_LOGICAL_SHORT_SIDE=258`，长边 = `round(258 × 设备长边/短边)` 并向上对齐到 GRID 的 3 倍数；
`GRID_W=(SCREEN_W+2)/3`、`GRID_H=(SCREEN_H+2)/3` 动态计算（Metaball 场用 `std::vector` 按新 GRID 分配）。`SCREEN_W/H` 在
`venom_set_viewport(width,height)` 中按真实屏幕像素尺寸更新；`m5gfx_shim.h` 的 `g_venom_device_w/h` 为设备实际分辨率
（像素数 > 6,500,000 时等比封顶，由 View 缩放）。ARGB 桌宠导出取 `exportStep = clamp(frame/trace cell ratio, 1..3)`：
X1V=3、RedMagic 12 Pro+ 1216×2688=2、低分辨率=1。启动/旋转/尺寸变化都会重建世界并恢复状态；原文以下数值是初版固定方案（240×561）的历史记录：

- 上游 `config.h`: `SCREEN_W=240, SCREEN_H=135, GRID_SCALE=3`。
- 初版（v1.0–v1.3）曾用 `SCREEN_W=240, SCREEN_H=561, GRID_H=187`：`240:561 = 1644:3840` 的 21:9 竖屏比例；
  宽度仍保持 240，所以上游以像素为单位调的半径/速度/引力/阈值基本原样沿用。当前固定 258 短边（约 7.5% 缩小）见 §8 v1.4.0。
- 初版 `M5Canvas::createSprite(240,561)` 内部帧缓冲是 `VENOM_DEVICE_W×VENOM_DEVICE_H = 1644×3840`
  RGB565（12.6 MB），`sx=1644/240=6.85`, `sy=3840/561=6.8449`；当前数值为 X1V `sx=6.368, sy=6.372`（258×603），其他设备按比例。
- 所有图元直接绘制在设备框：`fillRect` 从逻辑矩形映射到设备像素区间；`fillCircle/fillEllipse`
  在设备坐标里用扫描线算（非整数半径也平滑）；`drawLine` 是带厚度的 Bresenham
  （逻辑 1px 线 → 约 3 设备 px，与旧 ESP32 480 版的相对线宽经验一致）；`fillTriangle`
  做设备坐标的扫描线填充；`drawString` 把 5×7/12×12 点阵的每个点画成 `round(sx*textSize)` 方块。
- HUD 面板压暗原本直接拿 `getBuffer()` 按 `SCREEN_W` 步进写；现在 `Renderer.cpp` 改用
  `M5Canvas::dimRect(逻辑矩形)`。`DisplayGlitch.cpp` 的整屏撕裂/隔行闪/RGB 分离改成在设备
  缓冲上按逻辑行带（每条逻辑行 ≈6.85 条设备行）做，位移/RGB 偏移也乘 sx。
- `GameView` 把帧缓冲 memcpy 到按 `nativeFrameWidth/Height` 动态重建的 `Bitmap.Config.RGB_565`（`AndroidBitmap_lockPixels`，按
  `info.stride` 逐行拷贝）；`onDraw` 按 View 当前尺寸 1:1 或等比绘制（初版 X1V 是 1644×3840 的 1:1；现在如 RedMagic
  1216×2688 原生 1:1，X1V 也按实际帧缓冲尺寸重建；超过 6.5M 像素时用缩放 dst）。不需要 GPU shader 或 SurfaceFlinger
  缩放，最终像素是 C++ 原生光栅化的结果。

### 为什么不做"整屏 1644×3840 的实体世界"

上游所有物理/行为/特效常数都是针对 240×135、短边约 100 的实体尺寸调的。把 `SCREEN_W/H`
直接设成 1644×3840 会让实体直径只有屏宽的 ~1.5%，所有像素速度/阈值失真几十倍。当前方案
等价于把原世界的**宽度尺度**完整保留（实体约占屏宽 40%，与上游在 240 宽的屏幕上观感一致），
只是把"高度方向的地板"从 135 延长到 561。垂直方向的巡游空间多了，所以实体在手机上是纵向
漫游的。若要更"铺满"，可以改 `SCREEN_H` 并逐项重标阈值（未做）。

## 3. 对上游引擎文件的修改清单（third_party/venom）

| 文件 | 修改 |
|---|---|
| `config.h` | 初版 `SCREEN_W=240, SCREEN_H=561`、GRID_H=187；v1.4.0 起改为 `VENOM_LOGICAL_SHORT_SIDE=258`、`SCREEN_W/SCREEN_H` 默认 258×603 并运行时动态更新，GRID_W/H 由 `(SCREEN_W+2)/3` 等计算；其余上游常量不动 |
| `SkeletonSystem.cpp` | init 起点 `(130,118)` → `(0.5W, 0.62H)`；NaN 兜底坐标 `(120,70)` → 中心 |
| `CreatureAI.h` | 默认 `enterState/triggerActionState` 的 `hy` 从 100 → `SCREEN_H*0.5`；`target_look_y/crawl_target_y/glass_impact_y` 默认值 → 561 世界中心附近；`target_look_x` 默认 120 已是中心 |
| `CreatureAI.cpp` | `triggerStartle` 的兜底局部 `hy=100` → 中心；`handleSingleTap` 里小模型决策落点 `(120,67)` → `(W/2,H/2)` |
| `TendrilBreakthrough.cpp` | 穿屏透视中心 `(120,67.5)` → `(W/2,H/2)`（6 处） |
| `FluidSymbolSystem.h` | `trigger()` 默认 center `(120,65)` → `(W/2,H/2)` |
| `ImpactPhysics.h` | `ImpactEvent` contact 默认 `(120,67.5)` → 中心 |
| `GlassBreach.h` / `BreachBehavior.h` | `GlassHole`/`ScreenAwareness` 的出生中心 → 280.5 |
| `Renderer.cpp` | 3 处 `getBuffer()` 直写面板压暗 → `canvas->dimRect(...)`；包含 `<mbedtls/base64.h>` 由 shim 提供 |
| `DisplayGlitch.cpp` | `apply()` 的显存操作设备分辨率化（见下） |
| `LLMClient.h/.cpp` | 重写为注入式传输（构造函数无、`init/update/requestConsciousnessUpdate/getLatestState/applyTransportReply`）；保留 126445dc 的 struct 字段、母星提示词、响应字段、4 组本地回退文案、20min/10min 节流与 30min/45min 调度语义 |
| 未编入 | `main.cpp`（由 `app/src/main/cpp/venom_bridge.cpp` 的 harness 替代）、`ConfigManager.*`、`WebConfigPortal.*`、`secrets_example.h` |

### 新增文件

> 下表/清单保留初版记录；之后新增的 `ConsoleOverlay.kt`（v1.1.0 起替代 `SettingsActivity`）、`DesktopPetMode.kt`（v1.3.0）、
> 以及与通用视口/桌宠相关的 JNI、`ic_launcher_monochrome` 资源见 README「目录结构」与 §8 各版本条目。

- `app/src/main/cpp/venom_bridge.h/.cpp` — Android harness：
  - 按上游 `setup()` 初始化全部系统并构造初始实例；
  - `venom_tick(dt, ax, ay, az)` 实现上游 `loop()` 的 1:1 顺序（IMU 低通/死区/倒置 → shake sling/dizzy → IMU tap 分类 → 音频结果喂入 → rhythm → LLM 调度 → physiology/relationship/expression/symbols → bugs/predator → ai.updateSensors/ai.update → AI 玻璃撞击事件 → ImpactPhysics 状态机/接触事件 → Crack/Glitch/Breach/Tendril/BreachBehavior update → Skeleton update(…, &impact) → Skeleton 撞击事件 → voronoi/metaballs.computeField → tentacles/eye → save → renderer.render → 各新层 draw → display_glitch.apply → debug draw）；
  - `venom_tap_at` 直接分发为 `handleSingleTap/handleDoubleTap/handleMultiTapIrritate`；
  - `venom_toggle_hud_and_repair` 对应上游 BtnB 短按（toggleHUD + 5 个系统 reset + impact reset）；
  - `venom_trigger_impact_test` 对应上游 BtnA（jolt + agitation + ImpactPhysics.trigger to top-center）；
  - 事件位掩码返回 Kotlin 触发震动；
  - `SavedVenomState` 二进制落盘/读取（magic 0x56454E32，同上游字段顺序）；
  - 麦克风块用与上游 `processAudioBands()` 相同的算法（DC 消除、RMS/p2p、自适应底噪、dB 映射、5 频 Goertzel、快攻慢释）在 `venom_push_audio` 中算完，render 线程消费；
  - LLM reply 线程安全队列；
  - 调试诊断每 180 帧打一条 logcat（state/head/center/accel/g/fps）。
- `app/src/main/cpp/venom_jni.cpp` — JNI 表面 + `AndroidBitmap_lockPixels` blit + 静态 Java 回调 `onLlmRequest`。
- `app/src/main/cpp/shim/` — `m5gfx_shim.h`（重写，见上）、`arduino_shim.h`（chrono 计时、minstd RNG、logcat Serial、简化 String、esp_random）、`Arduino.h`/`M5GFX.h` 转发、`canvas_font.h`/`canvas_cjk_font.h`（旧移植资产，未改）、`mbedtls/base64.h`（最小 base64 编码桩，只为让 `Renderer::sendScreenshotSerial()` 能链接；实际没调用）。
- Kotlin 壳：`MainActivity`（全屏沉浸、KEEP_SCREEN_ON、权限、`--es demo/--ei hud/--ez settings/...` 调试 extra）、`GameView`（Bitmap 1:1、单指 1/2/3 连击 380ms 分类、600ms 长按 HUD+repair、双指撞击测试、三指换主题、四指设置、SensorManager 加速度计 → g、VibrationEffect 6 种模式、30s 自动降亮 0.12 + 首次触摸只唤醒）、`AudioReader`（AudioRecord 8000Hz 128 samples 直读，失败回退 48000→768 六取二抽取；需要 RECORD_AUDIO）、`LlmWorker`（HttpURLConnection POST，模型名 JSON 替换，读 choices[0].message.content 回填）、`VenomService`（FGS specialUse + 低优先级通知 + 「设置」action）、`SettingsActivity`（程序化 UI）。

### DisplayGlitch 设备化说明

上游 `apply()` 直接对 `getBuffer()` 按 `SCREEN_W` 步进做逐字节撕裂。移植版：`dw=canvas.deviceWidth()`、
`dh=canvas.deviceHeight()`、`sx/sy=canvas.scaleX/Y()`；外层仍遍历逻辑 `ly=0..560`，
映射到设备行带 `[floor(ly*sy), floor((ly+1)*sy))`，在同一逻辑行的设备子行里应用相同的随机
亮暗调制与水平位移（位移像素乘 sx，RGB 分离步长 `max(2, round(2*sx))`），`canvas.fillRect` 的
像素 corruption 仍走逻辑坐标原实现。

## 4. 与旧 ESP32 移植（v1.0.1，不在本仓库）的关系

本仓库**不**含旧 ESP32 线的源文件或二进制；仅借鉴了两样只读资产：
- `canvas_font.h` / `canvas_cjk_font.h` 两套点阵字库（原样拷贝）；
- 启动图标 `icon.png`（缩放成五种 mipmap）。
没有采用旧 480×480 世界里的尺寸/阈值魔改（半径 ×1.7、爬行/弹簧补丁等），因为本移植保持上游
240 宽的尺度；没有采用旧桥的 `venom_bridge.cpp`（其为旧基线 API），只借用了它事件位掩码/触控
分类/音频块喂入/pdf 这些设计思路。新 harness 按 126445dc 的 `main.cpp` 顺序重写。

## 5. 开发/测试环境（记录在案，不进入发布物）

- JDK 17（Corretto 17.0.20.1+1）、Android SDK（platform 36/build-tools 36.0.0/platform-tools 37.0.3）、
  NDK 28.2.13676358、CMake 3.22.1、Gradle 8.14.3、AGP 8.13.2、Kotlin 2.2.21。
- 首次 Gradle 依赖 ~6min（镜像 16 MB/s），之后 `--offline` 增量构建 3–20s。
- 设备通过 USB `adb`；AVB/root 未使用，应用完全普通安装。
- 本地 LLM 验证：PC 上的 Python `ThreadingHTTPServer` 假 OpenAI 兼容端点（127.0.0.1:8765），
  `adb reverse tcp:8765 tcp:8765`，把 `venom_settings` 的 `llm_url` 指到该端点；服务端记录到
  `model=test-model`、`auth=Bearer test-key-123`、user state 摘要；设备返回 `I/venom-llm: hivemind reply: 群星在玻璃外低语，宿主的脉动很温暖。`
  测试后应清除这个测试 prefs（release 验证前需清理应用数据）。

## 6. 验证记录（真机，初版 v1.0.x；v1.5.2 最新验证见 §8）

- `adb install -r app-debug.apk` 成功；`MainActivity` 获取焦点，PID 稳定。
- 引擎日志：`Venom engine ready: logical 240x561, device 1644x3840, scale 6.850x6.845`。
- `View.onDraw` 帧率计数：多次 10s 窗口实测 ~115–123 fps（120Hz 面板）。
- 截图（1644×3840）：`docs/screenshots/crawl.png`（爬行：黑色 blob + 眼白/血丝 + 触手 + 小虫）、
  `docs/screenshots/hud-swing.png`（HUD 模式 1 + 中文「意识心流」面板 + 悬挂状态）、`settings.png`。
- 状态机日志：观察/爬行/悬挂/窥视等状态按预期切换；`adb shell input tap` 的单点可被 View 捕获。
- 长按 800ms 的 `input swipe` 触发 `VenomGameView: long-press: HUD toggle + screen repair`，HUD 模式变化、裂纹/破洞系统 reset。
- 持久化：`run-as ... files/venom_state.bin` 存在 84 字节；重启后日志 `restored state energy=... trust=...`。
- LLM 假端点往返见 §5。
- 麦克风：`VenomAudio: microphone started @8000Hz`，状态页读数 ~31.3 dB；权限拒绝时降级为无音频。
- 前台服务：`startForegroundService` 成功（系统日志 `Background started FGS: Allowed`）。

## 7. 尚未做 / 后续可改进

- 已完成通用视口（v1.4.0）、自动旋转、桌宠、悬浮调试台与 OPPO 主题图标修复；当前完整真机验证为 X1V 与 RedMagic 12 Pro+，
  OPPO Find N2 仅验证 ColorOS 主题图标兼容。其他厂商的 overlay/后台服务/传感器限制仍可能不同；物理屏超过约 6.5M 像素时走等比封顶后缩放。
- 上游新特效阈值没有按 258 短边/21:9 等比例的长边重新标定（见 README 已知限制 2/9）；个别触发频率/视觉尺寸与上游实机可能不同。
- 可在 `Renderer::renderFieldAndVoronoi` 用双线性 `field` 采样来消除格点锯齿/让原生边缘更细（未做）。
- 可把 12×12 中文点阵换成矢量/系统字体（现字体为旧移植资产，来源为 Windows SimHei；再分发注意授权）。
- 可把 `venom_push_audio` 的 `g_audio_bands` 也暴露给设置页做可视化（目前只显示 dB）。
- 可选交互增强（未做，等需求决定）：调试台透明度/尺寸做成可调设置；离开自动桌宠开关（当前默认开启）；最近任务划掉 App 的行为；
  通知增加「彻底退出」动作。当前主题已保存到 `venom_settings`，重启保留。
- 功耗方面已做 v1.6.0 的帧率/刷新率/清屏优化；后续仍可探索：把游戏 Bitmap 上传/合成改为 SurfaceView/硬缓冲来降低 RenderThread 占用、
  桌面 overlay 的变化区域脏矩形更新、或提供「画质（渲染分辨率）档位」。
- 上游 `WebConfigPortal`、串口命令、`sendScreenshotSerial`、`M5.Speaker` 等硬件专属路径未移植/为空实现（见 README 已知限制 5/6）。

## 8. 更新日志

### v1.0.1

- 设置页新增 LLM 服务预设：**DeepSeek**（自动填 `https://api.deepseek.com/chat/completions`、模型 `deepseek-chat`）、**DeepSeek 推理模型**（`deepseek-reasoner`）、智谱 GLM（上游默认）、自定义；
- 增加「打开 DeepSeek 开放平台 → 申请 API Key」快捷链接；
- `venom_settings` 新增 `llm_provider` 记录当前预设；其它行为与 v1.0.0 相同。

### v1.0.2

- LLM 网络/DNS/解析失败后 **30 秒自动重试**（不再等 20 分钟节流 / 30 分钟调度；成功仍按正常低频节奏）；
- 设置页「状态」里新增 `LLM:` 行，直接显示最近一次请求状态（已发起 / HTTP 错误 / 成功字数 / DNS 失败原因 / 未配置 Key 等），方便排查。

### v1.0.3

- **应用图标换成「像素裂隙」**（6 个候选中的第 5 个）：128px 像素画风黑色共生体 + 白眼 + 青/品红像素描边 + 水平故障错位。
- 生成 Android 自适应图标：`mipmap-anydpi-v26/ic_launcher.xml`（background + foreground + monochrome 层）及各密度 `drawable-*` 位图；旧式 `mipmap-*/ic_launcher.png` 同步更新；通知栏小图标改为新的白色单色 `ic_stat_venom` 剪影。
- 自适应图层由 `make_pixel_adaptive.py` 生成（前景是透明 blob，背景是带抖动/光晕的钴蓝渐变）。

### v1.0.4（触手渲染修复）

- **原因**：上游用「在 1 逻辑像素偏移的位置各画一条 drawLine」来拼出粗触手；导出 shim 的
  `drawLine` 线宽只有约 3 设备像素（≈0.44 逻辑像素），相邻偏移线之间留下约 4px 空隙——
  在 1644×3840 屏上每条触手就裂成一束平行细丝，看起来像一绺绺头发。
- **修复 A**：`M5Canvas::lineThickness()` 改为 `round(sx)`（≈7 设备像素，即 1 逻辑像素的线宽）；
  `drawLine` 改用统一线宽。多根相邻偏移线因此连成一整条，不再透出背景。
- **修复 B**：新增 `M5Canvas::fillRibbon(pts, n, w0, w1, color)`：沿设备坐标折线按渐变半径
  连续 stamp 圆盘（圆头、连续收细，无接缝）。`TentacleRenderer` 的以下部位改用它：
  - 秋千吊索（10→5 逻辑像素）、普通爬行/抓握触手（11→6.6）；
  - 自发探索触手（`tentacles[]`，`base_thickness`→×0.4）；
  - 6 条表皮腹足微触手（3.2→0.7）；
  - 抓握掌心利爪（3.4→0.9）。
- **效果**：触手从一束 3–5px 的平行线变成一根约 20–35px 宽、从根部到末端平滑渐细的连续
  肉触手，带圆头；真机 SWING 截图实测线宽 29→13px 平滑变化（原先为多段 3–8px 且彼此隔开）。
  实测帧率仍约 104–120 fps。

### v1.0.5（共生体白色描边）

- 新增 `M5Canvas::beginOutlineTrace()/endOutlineTrace(color)`：在 2× 逻辑分辨率
  （480×1122）的掩码上记录 Renderer 在 `renderFieldAndVoronoi → tentacles.draw →
  predator.draw → eye.draw` 期间绘制的全部肉身/触手/捕食特效/眼睛像素；
  结束后对掩码做 8 邻域膨胀，把外扩的 1 个 trace 格（≈3.4 设备像素，约 0.5 逻辑像素）
  以冷白色 `0xEFFF` 画回原生帧缓冲。
- 因为描的是**并集轮廓的外部**，触手从身体长出的根部不会出现内部白线；眼睛在身体内部，
  也不会被额外描边。肉身本体、触手（秋千吊索/爬行抓握/探索触手/腹足微触手/爪子）以及
  捕食特效统一有白色描边。
- 在纯黑主题（`THEME_PURE_BLACK`）实机验证：黑色身体/触手在黑底仍清晰可辨；设计蓝主题下
  也保留描边。实测约 97–100 fps（描边掩码增加了约 10–20% 的每帧开销）。

### v1.1.0（半透明悬浮调试台）

- **设置从全屏 Activity 改为游戏内半透明悬浮窗** `ConsoleOverlay`：作为根 FrameLayout
  的子 View，无 `SYSTEM_ALERT_WINDOW` 权限；收起时停靠右侧边缘成一条细长「● 调试台」标签，
  点击展开；按住标题栏可拖动；「收起 ▸」/ 返回键贴边隐藏；面板外触摸会穿透回游戏。
- UI 参考 ESP-Mosaico 网页调试台的 CRT 绿终端风：`#05070A` 墨黑半透明、`#8DFF2A` 霓虹绿、
  `#D8E6C8` 骨白、圆角描边分区、胶囊状状态徽章、3 列按钮网格、等宽字体 + 中文 fallback。
- **VITAL SIGNS**：状态 + fps、麦克风 dB、LLM 状态、网络 NET ON/OFF、主题徽章；能量、睡眠、
  小模型情绪/欲望/行为（新增 JNI getter）、当前模型、LLM 最近结果、最新心声。
- **BEHAVIOUR**：12 个 demo 按钮（crawl/creep/swing/ball_play/peek/sleep/bounce/roll/bat_hang/catch_dust/irritate/stim）
  + 「喂一条心声」输入框（经正常 consciousness JSON 管线注入 notes/渲染方向）。
- **HUNT**：投放虫子 + 长舌/触手/粘液；为此在 `PredatorSystem` 增加 `forceHunt(action, bugs, skeleton)`（移植自旧 ESP32 线的调试接口）。
- **LLM**：旧设置页的全部配置项搬进悬浮窗（URL / Key / 模型 / 启用 / 智谱 / DeepSeek / 自定义 / chat / reasoner / 保存 / 申请 Key 链接）。
- **DEBUG**：HUD+修复、换主题、吐爱心/问号/音符/晕圈（`FluidSymbolSystem.trigger`）、撞击测试、
  「问模型一次」（`LLMClient::forceNextRequest` + 强制当帧发起，绕过 20min 节流）、麦克风开关、
  四个主题快捷切换（`venom_set_theme`；`theme` 写入 `venom_settings`，启动时恢复）。
- 注销旧的全屏 `SettingsActivity`（文件与 manifest 条目删除）；`--ez settings true` / 通知栏按钮现在都打开悬浮调试台；
  四指轻点改为切换悬浮调试台。通知栏 action 文案改为「调试台」，指向 MainActivity + `console=true`。
- 新增权限 `ACCESS_NETWORK_STATE`（仅用于 VITAL SIGNS 显示 NET ON/OFF，普通权限无需弹窗）。
- 真机验证（XQ-DQ72）：打开、收起、点右侧标签重开、拖动至左上、滚动到 LLM/DEBUG 区、点击 CRAWL 按钮后日志状态变为 CRAWL，均正常；
  打开调试台时实测 ~85–92 fps（游戏照常渲染）。

### v1.2.0（横竖屏自动旋转适配）

- 去掉 `MainActivity` 的 `android:screenOrientation="portrait"`，保留 `configChanges`
  （不重建 Activity，由 `onConfigurationChanged` 自行处理）。
- `config.h` 的 `SCREEN_W/H`、`GRID_W/H` 从 `constexpr` 改为 C++17 `inline int` 运行时变量：
  竖屏 `240×561`（GRID 80×187），横屏 `561×240`（GRID 187×80）；两者 GRID 乘积同为 14960，
  `MetaballSystem::field_buffer` 改为固定 `187*80` 大小。所有引擎代码原本就按变量循环，无需别的尺寸改动。
- `M5Canvas::createSprite(w,h)` 现在按逻辑宽高选择设备帧缓冲：`vw>vh` → 3840×1644，
  否则 1644×3840；缩放 `sx/sy` 同步互换（横向 ≈6.845×6.850）。`GameView` 的 `frameBitmap`、
  `frameW/H`、`logicalW/H` 改成可随方向重建（旧的 1644×3840 Bitmap 会 recycle）。
- `venom_set_orientation(landscape)`（JNI `nativeSetOrientation`）：方向切换时先 `writeVenomState()`
  写入存档，设 `SCREEN_W/H`、`GRID_W/H`，重新 `init` 全部子系统并 `loadVenomState()` 还原生理/驱动/关系/记忆；
  若尚未 `venom_init` 则只设置尺寸。`nativeInit(filesDir, landscape)` 在首次初始化时带上当前方向。
- `DisplayGlitch::apply` 的行缓冲从 `VENOM_DEVICE_W`(1644) 扩到 3840（横屏一行有 3840 px）。
- 传感器按 `Display.rotation` 在 `GameView.onSensorChanged` 里重映射（加速度计固定于自然竖屏坐标轴）：
  `ROTATION_0:(x,y)`、`ROTATION_90:(-y,x)`、`ROTATION_180:(-x,-y)`、`ROTATION_270:(y,-x)`，z 不变。
  这样世界 +y 始终是当前显示的"下"，`FluidSymbolSystem` 的气泡、`PreyBugSystem`、`SkeletonSystem`
  的物理与 `VenomStudentNet` 的倒置判定都跟随横屏方向。
- `ConsoleOverlay` 在旋转时由 `MainActivity` 重建（保留展开/收起状态）：横屏面板 600dp 宽、
  94% 屏高、居中；竖屏维持 94%×74%（v1.5.1 起改为横屏 550dp 宽、90% 屏高；竖屏 90%×70%）。
  `GameView.onOpenConsole` 重新绑定。
- 实机验证（XQ-DQ72，强制 `user_rotation` 1/0/3）：`onConfigurationChanged` 日志出现
  `orientation change: landscape=true/false` 与 `orientation -> landscape: logical 561x240,
  device 3840x1644` / `orientation -> portrait: logical 240x561, device 1644x3840`；
  横屏截图 3840×1644 正常渲染、白描边/调试台均跟随；`acc=(-0.01,0.71,0.71) g=(0.0,3.1)`
  对应 ROTATION_270 时重力朝屏幕下；返回竖屏后状态恢复继续运行。测试后已把系统
  `accelerometer_rotation` 恢复为 1、`user_rotation` 恢复为 0。
- 关于"贴边看不见"：不是画布比屏幕大。画布与窗口尺寸完全一致（1644×3840 或 3840×1644）；
  `CreatureAI::updatePeek()` 的 `STATE_PEEK` 按设计把锚点设在屏幕边外
  （`anchor_x=-26-peek_submerge_offset` 等，offset 0..−14），身体缩回只露眼，状态时长 9–13s 后
  由 `decideNextState` 转入别的状态。因此属正常行为，未改动。

### v1.3.0（桌宠形态 Plan A：全屏透明悬浮层 + 跟随触摸窗）

- **新增 `DesktopPetMode`（object + Runner + 两个 overlay View）**：
  - `VenomDesktopDraw`：`TYPE_APPLICATION_OVERLAY` 全屏窗口，`FLAG_NOT_TOUCHABLE|FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCH_MODAL|FLAG_LAYOUT_IN_SCREEN|FLAG_LAYOUT_NO_LIMITS`，PixelFormat.TRANSLUCENT。显示层永不接收触摸 —— 窗口外触摸直接落回桌面/其他应用。
  - `VenomDesktopTouch`：同为 APPLICATION_OVERLAY，`FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCH_MODAL`，大小/位置每 tick 由可见剪影 bbox 更新，只在这里接收触摸。`ACTION_DOWN` 用 native hit-test 检查真实剪影；不在本体上的点击只被吞掉、不触发互动（不做 long-press / 多指）。命中后复用 380ms 单击/双击/三击计时 → `nativeTapAt`。
  - 渲染驱动从 `GameView.onDraw` 切到 `DesktopPetMode.Runner` 的 Handler：目标 ~30fps（按本次耗时调整 postDelayed），`NativeBridge.nativeTick` + `nativeBlitFrameArgb`。进入桌宠模式时 `DesktopPetMode.active=true`，GameView.onDraw 立即暂停 tick；`MainActivity.onResume()` 退出桌宠并 `GameView.resumeTicking()` 恢复，避免双 tick。
  - `DesktopPetMode.enter()` 检查 `Settings.canDrawOverlays()`；MainActivity 首次没有权限时跳 `ACTION_MANAGE_OVERLAY_PERMISSION`，`onActivityResult` 授权后进入，再 `moveTaskToBack(true)` 露出桌面。控制台 DEBUG 新增「桌宠形态 →」按钮；也可 `--ez desktop true`。
  - 通知更新：`VenomService.instance.refreshNotification()`；桌宠形态时标题「毒液共生体 · 桌宠形态」，文案「正在桌面漫游 · 点按返回应用」，action「返回应用」。点通知打开 MainActivity → `onResume` 退出桌宠并回游戏。Service.onDestroy 会清理 overlay。
  - `MainActivity.onDestroy` 在 `DesktopPetMode.active` 时**不**关原生引擎/不 stopService（只停 AudioReader 并清 console），因此 Activity 被销毁后前台 Service + overlay 仍持续跑；再次打开 App 重建时会复用仍在运行的 native 状态。Activity 回到前台（onResume）时退出桌宠；旋转或后台方向变化时 `syncOrientationFromDisplay` 重新同步游戏和 console。
  - 桌宠模式里 `DesktopPetMode` 自带 SensorManager 加速度计监听（同一套 ROTATION_* 映射到当前屏幕方向），也每 tick 检查 `resources.displayMetrics` 的宽高变化：旋转时调用 `nativeSetOrientation`、重建 ARGB Bitmap、更新 overlay 窗口尺寸；引擎的存档/恢复逻辑沿用 v1.2.0。
- **Native 透明导出 / 命中测试**（`venom_bridge` + JNI + NativeBridge）：
  - `M5Canvas::exportSilhouetteArgb(uint32_t*, strideWords)`：逐设备像素 RGB565→ARGB8888，alpha=0xFF 仅当该像素落在 `trace_mask_`（身体/触手/predator/eye）或 `trace_outline_`（白描边）内，其余 alpha=0。桌面浮层背景真透明（不是色键，pure black 主题也不会把身体抠掉）。
  - `M5Canvas::hitSilhouette(dx,dy)`、`silhouetteBBox(...)`：按 trace 2×逻辑掩码做真实命中测试与可见剪影 bbox（连 PEEK 只露眼睛/触角时也包含，故缩回只露眼也能点）。`venom_touch_bbox` 早期用 SkeletonNode 半径的方案已替换。
  - JNI：`nativeBlitFrameArgb(Bitmap)`（ARGB_8888 lockPixels → export）、`nativeTouchBBox(IntArray)`、`nativeHitTest(x,y)`。
- **权限/生命周期**：manifest 加 `SYSTEM_ALERT_WINDOW`（特殊权限，不弹普通弹窗；测试用 `adb shell appops set ... SYSTEM_ALERT_WINDOW allow` 授予，本机保留 allow）。`VenomService.onStartCommand` 的 `--es demo crawl` 自动化钩子因 service 未导出而 shell 不可用（保留无副作用代码）。
- **已知取舍/系统限制**：
  - Android 会把 `TYPE_APPLICATION_OVERLAY` 的窗口 alpha 限制为 0.8（即使 `lp.alpha=1.0`，dumpsys 仍显示 alpha=0.8）。所以桌宠本体是 80% 不透明，白描边/眼睛仍清晰；这是系统安全限制，不是 bug。
  - 触摸窗是**包围盒**：本体轮廓/触手长条外的四角透明区域收不到，点在那里不会互动、但会吞掉该点的底层点击；窗口外触摸完全穿透（实测误点桌面图标能打开 Settings）。像素级只让本体命中需隐藏 touchableRegion API 或大量小窗，Plan A 暂不做。
  - 部分银行/DRM 应用会隐藏 overlay 或过滤触摸；锁屏界面/系统状态栏/输入法仍在浮层上方，属系统限制。
  - 桌宠模式实测：全屏 ARGB 导出在 ~30fps 调度下 `venom` dbg fps≈29–30，常驻时手机耗电会比游戏内高。
- **真机验证摘要**（v1.3.0 构建期间逐轮测试）：
  - 进入后焦点回到 Lawnchair 桌面，Wallpaper 完整可见；毒液呈透明剪影（黑体+白描边+眼睛）显示在壁纸上；横屏/竖屏自动转时 overlay 重排、引擎切世界。
  - 用 mask-bbox 在 1644×3840 竖屏下找到 touch window（PEEK 时最长约 398×2106），`adb input tap` 和人工点按均触发 `VenomDesktop: touch down ... hit=true` / `tap x1/x2/x3 at (...)` 日志；期间还看到 `VenomLlm: LLM HTTP 200` 与 `hivemind reply`，说明交互能一路走到 LLM 更新。
  - `adb shell am start .../.MainActivity` 返回游戏：`VenomDesktop: desktop pet mode exited`，两个 overlay 从 dumpsys 消失，焦点回 MainActivity，游戏继续渲染。`SYSTEM_ALERT_WINDOW` appop 保持 allow。
  - 长 PEEK 是 student-net 常返回 hide 所致，本次未改；测试看到 PEEK 可连续 1 分钟以上再回 OBSERVE。

### v1.3.1（整体审查修复：颜色 / 小虫 / 触摸 / 旋转重置）

- **ARGB 通道顺序修复**：`M5Canvas::exportSilhouetteArgb` 之前把 RGB565 展开后打包成 `0xAARRGGBB`，但
  `AndroidBitmap` 的 `RGBA_8888` 是小端字节序 R,G,B,A（数值上是 `0xAABBGGRR`），导致红蓝互换
  （眼睛血丝显示成蓝色）。现在打包为 `0xFF000000 | (b8<<16) | (g8<<8) | r8`，实机截图红色像素计数
  `reddish=106, blueish=0`（修复前满屏蓝色血丝）。
- **小虫显示修复（甲虫 + 飞虫）**：上游 `Renderer::render` 在 `beginOutlineTrace()` **之前**画
  `PreyBugSystem::draw`，这些像素不在之前导出的 alpha mask 里，桌面模式下完全透明。现在：
  - `M5Canvas` 新增独立 `trace_bug_mask_`、`beginBugTrace()/endBugTrace()`；`fillDevice/hlineDev` 在
    bug trace 激活时同步记录到 bug mask。`Renderer.cpp` 把 `bugs->draw(*canvas)` 包在
    `beginBugTrace/endBugTrace` 之间。
  - `exportSilhouetteArgb` 的 alpha = `trace_mask_ || trace_outline_ || trace_bug_mask_`，所以
    `BUG_CRAWLER`（甲虫，`drawCrawler`）和 `BUG_FLYER`（飞虫，`drawFlyer`）都会显示；两者共用同一
    `PreyBugSystem::draw` 路径，mask 记录所有 `drawLine/fillCircle/drawPixel`。
  - `hitSilhouette` / `silhouetteBBox` **不包含** bug mask：点小虫不算点本体，触摸窗也不会被小虫扩大。
- **返回应用的 1.5s 死窗口修复**：移除 `desktopExitArmedAt` 时间阈值。权限页返回改为
  `pendingDesktopEntry=true`，在 `MainActivity.onResume` 里消费后再 `enterDesktopPetMode()`（避免
  同一次 onResume 立即退出）；`onNewIntent` 时若 `DesktopPetMode.active` 则立刻 `exit` 并
  `gameView.resumeTicking()`。因此无论通知/App 图标在多早（<1.5s）打开，都能退出桌宠并恢复主循环。
- **触摸窗按比例换算 + 取消逻辑**：native bbox / hit-test 是帧缓冲像素（1644×3840 或 3840×1644），
  Runner 现在用 `screenW/nativeFrameWidth`、`screenH/nativeFrameHeight` 换算；`DesktopTouchView`
  `onTouchEvent` 会记录 down 点/时间/pointerCount：移动超过 24dp、多指、按住 >600ms、UP 时未命中
  真实剪影都取消点击（`ACTION_CANCEL` 也清理）。此前只检查 DOWN 的 hit，拖出本体/双指也会误算单击。
- **无剪影时触摸窗不再吞左上角**：`DesktopTouchView` 初始带 `FLAG_NOT_TOUCHABLE`，不在有 bbox 时
  一直保持 1×1 + NOT_TOUCHABLE；有 bbox 时清掉 NOT_TOUCHABLE 并放到缩放后的屏幕坐标。避免之前
  无剪影时 1×1 可触摸窗在 (0,0) 吞点击。
- **旋转时状态完整重置**：
  - `SkeletonSystem::init()` 补全 reset：`is_hanging/is_bouncing_ball/is_rolling/is_bat_hang/is_peeking/
    is_creeping_motion`、各 anchor/phase/bounce/roll/peek 参数、`launch_grace_timer`、
    `flip_cooldown`、`active_motor_intent` 等全部归零；`CreatureAI::init()` 清 `demo_transitioning/
    demo_target_state/demo_action_name`、pending/hesitation、`glass_impact_pending`、bounce/roll/peek
    过渡量等。旋转（v1.2 的 `venom_set_orientation` 重用对象重 init）不再残留旧世界物理。
  - `venom_tick` 内 IMU LPF、dizzy/tap 计数、prev_raw、prev_swallow、audio seq、dbg frames 加
    `g_reset_motion_filters` 一次性复位（方向切换后首个 tick 清），避免旧轴向滤波/敲击误触发。
- **BtnA 生理/神经副作用对齐**：上游 `main.cpp` 的 BtnA 会把 `btn_a_pressed` 传给
  `physiology.update` 和 `ai.updateSensors`；Android `venom_trigger_impact_test` 现在设置一次性
  `g_btn_a_pulse`，在下一 tick 以 true 传入两处并在用后清掉（物理双指/撞击测试路径补齐
  triggerShock / triggerInteraction）。
- **生命周期收尾**：`MainActivity.alive` 标记；`VenomService.onDestroy()` 在没有 Activity 时补
  `AudioReader.stop()` + `NativeBridge.nativeShutdown()`（有 Activity 时保持原行为，不误关前台引擎）。
- **审查确认的上游替代项（非回归）**：`WebConfigPortal` / `ConfigManager`（网页配网/网页控制台）未移植，
  由悬浮调试台 + 系统联网/SharedPreferences 代替（不展示上游 `/api/neural` 的全部 8 维遥测，只显示
  当前小模型 emotion/desire/behavior、能量、睡眠、LLM、网络等）；`main.cpp` 的串口 CLI（leak、
  stim shake/sound、任意 symbol、screenshot、drive）没有等价 Android 命令（符号/演示/HUD 等由调试台
  覆盖）；`M5.Speaker` 上游仅 setVolume 无播放逻辑；物理 BtnB/长按配网→触摸长按 HUD/四指调试台。
- `MainActivity` 新增 `--ez bug true` 自动化钩子（启动时投一只小虫，便于验证桌宠 bug mask）。
- **真机回归**（XQ-DQ72）：
  - v1.3.1 安装后横屏（rotation 3）桌面模式启动，截图可见**洋红色飞虫**（`0xF81F`）显示在桌面上；
    修复前相同构型小虫完全不可见。
  - 进入桌宠后 0.45s 立即发送 `MainActivity` intent：日志 `desktop pet mode entered` → `desktop pet
    mode exited`，焦点回 MainActivity，`dbg ... fps=112.2` 恢复，overlay mentions=0（无死窗口）。
  - 触摸回归：3840×1644 横屏下日志确认 `hit raw=(2103,248) -> frame=(2103,248)`、`frame=3840x1644`、`screen=3840x1644`（缩放恒等，与 v1.3.0 已实机 `hit=true` 的路径一致）；移动/多指取消逻辑通过编译检查，未单独逐分支手测。

### v1.3.2（桌宠抽搐：30fps 节拍 + ARGB 导出重负载）

- **先排除“漏更新”**：逐段对照上游 `main.cpp` 的 loop（约 825–988 行）与 Android `venom_bridge.cpp::venom_tick`（约 563–758 行），
  physiology/relationship/expression/symbols/rhythm/bugs/predator/AI/impact/cracks/glitch/breach/tendril/breach_behavior/skeleton/
  voronoi/metaball/tentacles/eye/renderer 全部顺序一致，没有缺系统级 update；`VenomService` 的 demo 钩子只是额外入口。
- **实测差异**（`adb logcat` + 临时 tick stats）：游戏内 GameView ~100–125fps；桌宠 Runner 只有 ~30fps。
  30fps 每帧 `dtAvg≈34ms`（偶发 47–93ms），`spentAvg≈21ms` = `nativeTick 7.5ms + ARGB 导出 13.3ms + touch 0.7ms`。
  低频率 + 每帧重导出阻塞主线程导致骨架 micro-springs 抖动/抽搐（不是漏掉 source update）。
- **修复：ARGB 导出降采样**：
  - `M5Canvas::exportSilhouetteArgbScaled(dst, strideWords, step)`：每 `step` 设备像素在块中心采样一次；trace mask 是 2×逻辑分辨率，
    每格覆盖 ≥3 设备像素，所以 `step=3` 的中心采样仍保证每个 trace 格至少覆盖一次（不会漏掉细描边/小虫的点）。
    新增 `exportSilhouetteArgbThird`，JNI `nativeBlitFrameArgb` 现在识别 1/1、1/2、1/3 三种尺寸；`DesktopPetMode` 用
    `Bitmap.createBitmap(fw/3, fh/3, ARGB_8888)`，`DesktopDrawView` 按 view 尺寸放大 3×（最近邻）。
  - 实测（XQ-DQ72，横屏 3840×1644）：`blit` 13.3→3.4ms，`spentAvg` 21→11.5ms，tick 调度 `13ms - spent`；
    `dtAvg=16.7ms (min12.2 max26.9)`，`venom` dbg `fps=58–61`。
- 修复方向重置的假敲击：`g_reset_motion_filters` 里原先 `prev_raw_* = 0`，首 tick 的 `jerk=~1g` 会被敲击检测器误判为一次单击；
  现在用当前 `raw_ax/raw_ay/raw_az` 作为 prev。
- 调试用的 tick stats 日志在确认后已移除；`venom` 每 180 帧的 dbg 行仍保留。

### v1.4.0（通用 Android 视口框架 + 本体缩小 7.5%）

- **去掉写死的 1644×3840/561×240**：
  - `venom_set_viewport(int width, int height)` 接收当前显示像素宽高（随横竖屏）。逻辑短边固定为 `VENOM_LOGICAL_SHORT_SIDE=258`
    （原 240 → 屏幕上的本体/触手/眼睛/小虫/符号全部缩小 7.5%），长边按 `short * longPx / shortPx` 取整并对齐到 GRID_SCALE=3 的倍数
    （X1V 竖 258×603，横 603×258；模拟 1216×2688 竖 258×570，横 570×258）。
  - `GRID_W/H` 用 ceil 覆盖屏幕；`MetaballSystem::field_buffer` 由 `uint8_t[187*80]` 改成 `std::vector<uint8_t>`，`init()` 根据动态 GRID 分配
    （X1V 201×86 = 17286 格，比旧 14960 多约 15%），不再假定竖横 GRID 乘积相同。
  - `g_venom_device_w/h`（`m5gfx_shim.h` inline 全局）由视口函数设置：帧缓冲用设备实际像素；若像素数 > 6,500,000 则等比缩小
    （GameView/DesktopDrawView 会按 View 大小放大）。`M5Canvas::createSprite` 不再按 vw/vh 硬选常量而是直接用 g_venom_device_w/h。
  - `DisplayGlitch` 行缓冲与 ARGB 全分辨率导出的 xmap 都放大到 8192，避免将来超宽设备越界。
  - JNI/Kotlin：`nativeInit(filesDir, width, height)` / `nativeSetViewport(width,height)`（替换旧 nativeSetOrientation(bool)）；
    新增 `nativeLogicalWidth/Height`、`nativeArgbStep`。`MainActivity.currentViewportSize()` 用 `currentWindowMetrics.bounds`（API30+，
    fallback DisplayMetrics.realMetrics）在启动和 onConfigurationChanged/onResume 传入真实视口；`GameView.applyDisplayOrientation`
    从 native 读取 frame/logical 尺寸并动态 recycle/重建 RGB565 Bitmap。`DesktopPetMode` 开始/尺寸变化时调用 nativeSetViewport；
    用它自己的传感器监听和屏幕尺寸检测覆盖桌宠态旋转。
- **ARGB 导出步长自适应**：`M5Canvas::desktopExportStep()` = clamp(floor(w_/tw_), floor(h_/th_), 1..3)（tw=2×逻辑），
  X1V 3、1216×2688 模拟 2、720p 级 1；`DesktopPetMode` 按 nativeArgbStep() 建 bitmap（fw/step×fh/step），JNI 兼容全/半/三分支。
- **trace 轮廓加速**：`M5Canvas` 增量维护 `trace_min/max_x/y`（traceRectTo/HLineTo 仅对 body mask 记录）；`endOutlineTrace`
  只扫描轮廓 bbox 及其外扩一格；`silhouetteBBox()` 不再全屏扫描 O(tw*th) 而直接用 bbox。实测 touch 检时从 ~1.0ms → ~0.1ms，
  native tick 约从 8.6 → 7.2ms（1680p 竖/横不同）。这是为了让 7.5% 更大的逻辑世界仍能维持 ~60fps。
- **帧节拍与导出加速**：桌宠 Runner 从 `Handler.postDelayed(13ms)` 改成 `Choreographer.FrameCallback`（VSYNC 对齐，120Hz 隔帧 tick、
  60Hz 每帧 tick）；屏幕熄灭/进入 Doze 时 Choreographer 随系统暂停，不再空转。`exportSilhouetteArgbScaled` 的 trace x 查找表移到内循环外
  （原来每像素一次 64 位除法，竖屏 1280×548 内循环代价明显）。实测醒屏横屏桌宠 `venom fps` 50–62（最初 62.1，随后 50–55 波动）；
  熄屏/通知栏下拉时系统会节流到 ~25–35fps，不代表正常使用帧率。
- **验证**：
  - X1V 真机首次启动日志：`initial viewport 3840x1644 rotation=3`、`Venom engine ready: logical 603x258, device 3840x1644,
    scale 6.368x6.372`；旋转到竖屏：`viewport 1644x3840 -> portrait: logical 258x603, device 1644x3840 ... exportStep=3`；
    `GameView` 重新建 bitmap，截图 3840×1644/1644×3840 正常。
  - 用 `adb shell wm size 1216x2688` 模拟 RedMagic 12 Pro+ 分辨率：日志 `viewport 2688x1216 -> landscape: logical 570x258,
    device 2688x1216, scale 4.716x4.713, exportStep=2`，桌宠 tick stats `spentAvg=7.7ms (tick2.9+blit4.7+touch0.0), dtAvg=16.8ms`
    → ~60fps；截图正常显示 2688×1216 的壁纸+剪影。测试后 `wm size reset` 已恢复 1644×3840。
  - 说明：RedMagic 12 Pro+ 真机结果尚待用户确认；不同厂商 ROM 的窗口/传感器限制未逐一测试。测试用的临时 tick stats 日志已移除。
- README 已同步：不再声称 240×561/1644×3840 固定，更新了「通用视口适配」「桌宠形态」「已知限制」等段落。

### v1.5.0（调试台外点收起 + 离开自动桌宠 + 通知关闭桌宠）

- **调试台点外部收起**：`ConsoleOverlay` 新增全屏透明 `scrim` View，次序在 `edgeTab`/`panel` 之下（index 0）。`show()` 时
  `scrim VISIBLE`；`collapse()`/`handleBack()` 时 GONE。scrim `isClickable=true`，点击即 `collapse()`；折叠状态 GONE，
  不影响四指调试台边缘 tab、拖拽 panel 或游戏触摸。无需改 GameView 的手势分发。
- **离开主界面自动进入桌宠**：
  - `MainActivity.onUserLeaveHint()`：非 finishing/非桌宠已激活/非权限流程/非自家外跳时，若已有 `SYSTEM_ALERT_WINDOW`
    权限就调用 `enterDesktopPetMode()`（`DesktopPetMode.enter` + `moveTaskToBack`）。覆盖 Home 键、手势返回桌面、切换其他 app。
  - `onBackPressed()`：调试台展开时先收起（不变）；否则不再 `super.onBackPressed()` 结束 Activity，而是 `requestDesktopPetMode()`；
    已有权限 → 进入桌宠；无权限 → 跳权限页，授权返回后 `pendingDesktopEntry` 在 onResume 进入桌宠。
  - Android 13+（target36 / 本机 Android 17）：系统默认走 predictive-back，`onBackPressed()` 不一定被调用，实测按 Back 直接回桌面且未进入桌宠。
    已加 `OnBackInvokedCallback`（`onCreate` 注册、`onDestroy` 注销）并把 `android:enableOnBackInvokedCallback="true"` 写入 application；
    旧系统保留 `onBackPressed()` fallback，两者都调用同一个 `handleSystemBack()`。实测 Back 后 `VenomDesktop: desktop pet mode entered`，
    焦点回 launcher，overlay 存在。
  - 新增 `suppressAutoDesktopOnLeave`：覆盖 `startActivity(Intent)` / `startActivityForResult(Intent,int)` 时置 true，`onResume` 末尾清 false；
    因此从调试台打开 DeepSeek Key 链接/权限页等自家跳转不会因为 onUserLeaveHint 误触桌宠。
  - 注意：桌宠激活时 `onBackPressed` 不调用 finish；Activity 留在后台，Service/overlay 持续，返回应用仍走 `onResume` 退出桌宠。
- **通知栏「关闭桌宠」**：`VenomService` 新增 `ACTION_EXIT_DESKTOP="com.highmolee.venomsymbiote.EXIT_DESKTOP"`；
  `buildNotification()` 在桌宠状态增加第二个 action「关闭桌宠」（PendingIntent.getService requestCode=2 → onStartCommand 收到 action
  后 `DesktopPetMode.exit(applicationContext)`，不拉回 Activity）；原「返回应用」action 仍打开 MainActivity → onResume 退出桌宠。
  两动作使用同一 `ic_stat_venom` 小图标。
- 版本：v1.5.0 / versionCode 13；编译验证后需在 X1V 实测（调试台外点、Home/返回自动桌宠、通知栏 action、桌宠关闭后通知复原）。
- 真机验证（XQ-DQ72 / Android 17）：点调试台面板外左侧 → 面板收起只剩右侧调试台标签（截图确认）；按 Home → `desktop pet mode entered`/Launcher焦点/overlay在；
  返回 App 后按系统 Back → 自动进入桌宠（overlay在/Launcher焦点）；通知栏展开「静音」区可见「毒液共生体 · 桌宠形态」+「返回应用」「关闭桌宠」两个按钮，
  点「关闭桌宠」→ `desktop pet mode exited`、overlay mentions=0、聚焦仍为 NotificationShade（没有切回 App），通知恢复正常文案。

### v1.5.1（调试台更通透 + 尺寸缩小）

- `ConsoleOverlay` 面板背景 alpha 232→**176**（约 69% 不透明），section 背景 alpha 120→**22**
  （约 9%）；叠加后约 72% 不透明，比原 ~95% 通透很多，面板后方的毒液轮廓/白色描边能透出来，文字仍可读。
- 面板尺寸缩小：
  - 横屏：宽 `min(screenW, 550dp)`（原 600dp）、高 90% 屏高（原 94%）；
  - 竖屏：90% 屏宽 × 70% 屏高（原 94% × 74%）。
  - 面板依然可拖标题栏、内容可滚动、右侧边缘标签和外部点击收起不变。
- 版本 v1.5.1 / versionCode 14；X1V 真机截图确认透出墙纸/毒液且面板更小。

### v1.5.2（OPPO ColorOS 单色/主题图标修复）

- **现象**：OPPO Find N2（PGU110，1920×1792，Android 16）在 ColorOS 单色/主题图标风格下，应用图标显示成浅灰圆角方块 + 深灰不规则色块（旧 icon 资源在 X1V/Lawnchair 的普通彩色图标下正常）。截图见 `android-prep/logs/oppo_home.png` / `oppo_icon_crop2.png`。
- **根因**：`mipmap-anydpi-v26/ic_launcher.xml` 的 `<monochrome>` 使用了 `@drawable/ic_stat_venom`——那是 **24dp 的通知栏小图标**（96px @xxxhdpi）。Android 的 adaptive icon 图层按 108dp 画布处理，ColorOS 主题图标把它放大到 108dp 并裁切中央，只显示剪影的局部 → 看起来像迷彩色块。
- **修复**：
  - 用 `ic_launcher_foreground.png` 的 alpha 通道生成新的 `drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_monochrome.png`，尺寸与原前景一致（108dp：108/162/216/324/432px），剪影位置完全对齐；
  - `ic_launcher.xml`：`<monochrome android:drawable="@drawable/ic_launcher_monochrome" />`；
  - `AndroidManifest.xml` 的 `<application>` 增加 `android:roundIcon="@mipmap/ic_launcher"`，兼容用 roundIcon 的启动器。
  - 同步更新了 `android-prep/icons/make_pixel_adaptive.py`（生成 monochrome 图层并替换 XML 引用），以后重新生成不会退回旧图。
- **验证**：OPPO Find N2 重装 v1.5.2 后在 ColorOS 主题图标模式下，图标显示为深灰圆角方形 + 正常毒液剪影（标签「毒液共生体」），不再是色块；`aapt2 dump badging` versionCode=15 / versionName=1.5.2。
- **X1V 重测（v1.5.2）**：Xperia 1 V 重新接入后重装 v1.5.2：`initial viewport 1644x3840 rotation=0` → `logical 258x603, device 1644x3840, scale 6.372x6.368`（普通自适应图标正常）；
  `user_rotation=1` → `viewport 3840x1644 -> landscape: logical 603x258, device 3840x1644, exportStep=3` 正常；当次 `venom dbg fps≈64`（本机当时处于约 60Hz 档）；按 Home 自动 `desktop pet mode entered`，焦点回到 Lawnchair，overlay 在；再打开 App 后 `desktop pet mode exited`。
  测试后 `accelerometer_rotation=1 / user_rotation=0` 已恢复。
- 版本 v1.5.2 / versionCode 15。

#### v1.5.2 真机验证补充：RedMagic 12 Pro+（NX819J，Android 17，1216×2688）

- 该机 ROM 的包安装器（`ZswPackageInstallerServiceImpl`）默认阻止 adb 安装：`adb install -r` 报
  `SecurityException: Caller has no access to session -1` / log `disallow adb install`。在开发者选项把
  「监控 ADB 安装应用」（使用 ADB 安装应用时需用户确认）打开后，`adb install -r` 输出 `Success`；
  `dumpsys package` 确认 versionCode=15 / versionName=1.5.2。
- 竖屏首启：`initial viewport 1216x2688 rotation=0`、`Venom engine ready: logical 258x570, device 1216x2688,
  scale 4.713x4.716`、`VenomMain window bounds=Rect(0,0-1216,2688)`；`I/venom dbg ... fps=120.1/120.4` → 游戏内渲染正常。
- 强制 `user_rotation=1` 旋转：`VenomMain viewport change: 2688x1216 landscape=true rotation=1`；
  `viewport 2688x1216 -> landscape: logical 570x258, device 2688x1216, scale 4.716x4.713, exportStep=2`；
  截图 2688×1216 画面/调试台边缘标签正常。随后恢复 `user_rotation=0`、`accelerometer_rotation=1`，确认 `display.rotation=0`。
- 按 Home（`KEYCODE_HOME`）自动进桌宠：`VenomDesktop: desktop pet mode entered`；焦点
  `com.zte.mifavor.launcher/...QuickstepLauncher`；`VenomDesktopDraw/Touch` 窗口存在；桌面截图显示正确像素图标、
  桌宠本体叠在壁纸上、Toast「桌宠形态已开启」正常。打开 MainActivity 返回后 `desktop pet mode exited`、overlay mentions=0。
- 该机有系统游戏助手悬浮球（位于屏幕右侧），属于系统自己的 UI，与本应用 overlay 无关。

### v1.6.0（上游复查 + 符号全集 + 功耗/结构优化）

#### 上游复查（2026-12-24）

- `git ls-remote https://github.com/nongxl/venom_esp32.git`：`HEAD` 与 `refs/heads/main` 都是
  `126445dc1a830a7db8bfd04a756f6188a5697a32`；GitHub API 显示自 2026-12-16 后无新提交，
  branches 仅 main，无 tags / releases / opens PR / issues。**上游 main 仍等于我们的基线，没有可合并的新变更**，
  因此本版没有改动 `third_party/venom` 的基线代码（只有后续说明的 Android 侧性能实现）。

#### 调试台符号全集（13/13）

- 审计上游 `src/FluidSymbolSystem.cpp::trigger()`：13 个分支分别映射到
  `help(!/exclamation), no(stop/x), heart(love), o(yes/agree), question, eye(watch), splash(doodle),
  warning, bite(teeth/jaw), zz(sleep/zzz), dizzy(spiral/coil/swirl), music(note), music_double(song/dance)`；
  ExpressionLayer/CreatureAI/main.cpp 实际会触发其中全部类型（含随机 `music_double`）。
- v1.5.2 调试台只有 `heart/question/music/dizzy` 4 个。v1.6.0 新增 `SymbolCatalog.kt` 作为单一来源，
  在 `ConsoleOverlay` 增加独立的 `SYMBOL / 符号喷射（原版 13 种）` 分区，并加回原生 `emit symbol type=...` 日志。
- X1V 实测：自动定位并依次点击 13 个按钮，logcat 依次得到
  `help, no, heart, o, question, eye, splash, warning, bite, zz, dizzy, music, music_double`（count=13）全部触发；
  截图可见 13 个按钮 + 原版触发条件提示。

#### 功耗与结构

- 新增 `PowerPolicy.kt`：`power_mode` 保存于 `venom_settings`；三档（0=省电30，1=均衡60，2=性能最高）。
  - 游戏间隔：30fps / 60fps（阈值 15ms）/ 跟随每 VSYNC（阈值 8ms，X1V 120Hz≈120fps）。
  - 游戏 30s 无触摸降亮后固定 30fps（`GAME_DIMMED_INTERVAL_NS=33ms`）。
  - 桌面：均衡/省电上限 30fps 或 60fps，空闲（`DESKTOP_IDLE_AFTER_MS=20s`）降为 30/20fps；性能档桌面空闲仍 60fps；下次触摸立刻恢复活动帧率。
- 窗口刷新率：均衡/省电请求 60Hz 面板（`preferredRefreshRate` + `preferredDisplayModeId` 选择同分辨率最近模式），性能档请求 120Hz。
  X1V 支持 mode3=1644×3840@60、mode4=1644×3840@120；实测进程内均衡 `mActiveModeId=3 / peak-refresh-rate=60.00 Hz`，
  性能 `peak-refresh-rate=120Hz`、`venom fps≈112`。桌面 overlay 上 `preferredRefreshRate`/`preferredDisplayModeId` 单独设置不生效（peak仍120Hz）；
  Android 15+（本机 API37）增加 `View.setRequestedFrameRate(60)` 后有一次进入桌面实测 `peak-refresh-rate=60.00 Hz`，但在触摸唤醒后再次进入时观察到系统仍拉回120Hz
  （launcher/系统触摸 boost）；因此 overlay 的刷新率请求是 best-effort，不能保证强制生效。桌宠帧率仍由 Choreographer 阈值控制。
- `GameView` 改用 Choreographer.FrameCallback 定时 invalidate（不再用 `postInvalidateOnAnimation` 无限追120Hz），
  支持 `dim` 状态切换；`MainActivity.onPause` 调用 `gameView.pauseTicking()`（停 Choreographer 注册 + 注销加速度计），
  `onResume`/`resumeTicking()` 重启；普通后台/外部页面暂停 AudioReader（进桌宠保留麦克风），回前台再恢复。
- `DesktopPetMode` 的 `DesktopTouchView` 回调触摸时间，Runner 在每次 VSYNC 按 `PowerPolicy.desktopIntervalNs()`
  或 `desktopIdleIntervalNs()` 计算阈值；触摸后恢复 active cadence。
- **原生渲染最大热点是清屏**：临时加计时（每隔180帧 log，随后已删除）测得 X1V 60fps 下
  `Renderer::render` 的 `fillSprite` 清屏 6.78ms，整 native tick 7.5–8.0ms。`m5gfx_shim.h` 新增对齐 64-bit pattern store
  `fillSpan16`（纯黑主题走 memset），清屏降到 2.0–2.2ms，整个 native tick 4.2–4.4ms（同一台 X1V；临时 instrumentation 已删净）。
  这属于修掉原本 32-bit `memcpy` 循环的低效实现，不改变渲染语义；`field / tentacles+eye / outline` 合计约2–3ms。
- 结构：新增 `PowerPolicy.kt`、`SymbolCatalog.kt`；`GameView` 常量 fallback 更新为258×603；调试台把符号区从 DEBUG 拆出；
  DEBUG 增加性能按钮（状态刷新统一走 `refreshStatus()`）；`--ei power` 调试 extra 可切模式。

#### v1.6.0 真机验证（Xperia 1 V / QV77007VFD，Android 17）

- `adb install -r` v1.6.0 成功（versionCode=16 / versionName=1.6.0）。
- 均衡：`peak-refresh-rate 60.00 Hz`、`mActiveModeId=3`、`VenomGameView frames=602 in 10.01s -> 60.1 fps`、`venom fps=60.0`；
  `prof avg total=4.25ms`（清屏优化后、profiler 删除前）；dim 后/空载路径 fps 降到30fps（最终代码保留30s后dim降30fps）。
- 省电30：`venom fps=30.0`、`VenomGameView frames=302 in 10.01s -> 30.2 fps`；
  battery stats UID 估算（20s：均衡活跃0.272mAh vs 省电0.175mAh，相对值，不是 Scene 瓦数）。
- 性能最高：`peak-refresh-rate 120Hz`、`venom fps=112.2`；120Hz档手机负载高属预期，适合需要高刷/游戏流畅时手动选。
- 桌面：`desktop pet mode entered`；设置 API35 `setRequestedFrameRate` 后一次新进入测得 `peak-refresh-rate=60.00 Hz`（触摸唤醒后再次进入仍观察到120Hz，系统/桌面拉高）；20s 后 `venom fps≈30.2`；
  触摸/返回应用恢复/退出与 `VenomDesktop` 日志正常。
- 注意：`top` 的 `%CPU` 受调频影响（例如均衡60主线程+RenderThread仍会显示高占比），不能直接等同 Scene 功率；
  本轮没有在 Scene 应用里读取7–8W的原始读数，只能报告帧率/刷新率/native计时/CPU占比的相对变化。RedMagic 与 OPPO 未接入本轮 v1.6.0 复测（上一版 v1.5.2 已验证过）。
- 版本 v1.6.0 / versionCode 16；APK 与 GitHub Release 在发布时同步。
