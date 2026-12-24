# 毒液共生体 · Android 移植版

![License](https://img.shields.io/badge/license-MIT-green)
![Platform](https://img.shields.io/badge/platform-Android%2010%2B-blue)
![NDK](https://img.shields.io/badge/NDK-r28c-orange)
![Native](https://img.shields.io/badge/native-device%20resolution-brightgreen)
![Tested](https://img.shields.io/badge/tested%20on-X1V%20%C2%B7%20RedMagic%2012%20Pro%2B%20%C2%B7%20OPPO%20Find%20N2-success)
![AI](https://img.shields.io/badge/generated%20by-AI-purple)

> **这是一个移植作品。**
>
> 原作：[`nongxl/venom_esp32`](https://github.com/nongxl/venom_esp32)（MIT License）—— 一个跑在 M5StickS3（240×135）上、用 metaball 标量场实时渲染的"毒液共生体"电子宠物。
> 本仓库以原作 **`126445dc1a830a7db8bfd04a756f6188a5697a32`（2026-12-16）** 为唯一基线，移植到 Android；**不基于**此前 ESP32 移植版修改，也不改动 ESP32 仓库。
> 行为、小模型、美术表现与文案设计归功于原作者 nongxl。
>
> **本项目由 AI 编程助手（DeepSeek Harness）生成**，人类作者负责需求、真机验证与发布决定。
> **已在真实 Android 手机上验证**：Sony Xperia 1 V（XQ-DQ72，Android 17 / API 37，1644×3840）、RedMagic 12 Pro+（NX819J，Android 17 / API 37，1216×2688）上跑通原生分辨率渲染、通用视口、横竖屏旋转、悬浮调试台、桌宠形态与前台保活；OPPO Find N2（PGU110，Android 16）验证了 ColorOS 主题图标兼容。LLM 往返用本地假端点和真实请求都验证过。
>
> 喜欢它请先给原项目点 Star：<https://github.com/nongxl/venom_esp32>。

**当前版本：v1.6.0（versionCode 16）** — 最新 APK 与版本说明见 [GitHub Releases](https://github.com/HighmoLee/venom-symbiote-android/releases)。

| 悬挂 SWING + HUD / 意识心流 | 爬行 CRAWL |
|---|---|
| <img src="docs/screenshots/hud-swing.png" width="280"> | <img src="docs/screenshots/crawl.png" width="280"> |

| 半透明悬浮调试台（CRT 绿） |
|---|
| <img src="docs/screenshots/console.png" width="280"> |

## 这是什么

一团养在手机 OLED 玻璃后面的外星共生体：

- **原生分辨率画面**：引擎按设备实际分辨率（X1V 1644×3840、RedMagic 12 Pro+ 1216×2688）的 RGB565 帧缓冲逐图元直接光栅化（不是先画 480×480 再糊上去放大）；超过约 650 万像素才等比封顶；
- **完整的 126445dc 引擎**：端侧小模型大脑（40 维输入 → 2×64 MLP → 7 情绪 / 8 欲望 / 11 行为 + 7 动作参数）、撞击物理、程序化玻璃裂纹、破洞与碎玻璃、屏幕花屏、触手穿屏、破洞行为；
- **流体身体 / 触手 / 眼睛 / 小虫生态**：与上游相同的标量场、骨架动力学、捕食、睡觉、悬挂、翻滚等状态机；
- **感知**：加速度计（甩飞、眩晕、敲击、倒置）、麦克风（8 kHz 16-bit 麦克风块 → 5 频段 Goertzel + dB 自适应底噪）、触觉反馈（6 种上游震动模式 → Android `VibrationEffect` 近似）；
- **记忆**：与上游相同的 `VEN2` 状态结构体（生理、8 维驱动、关系、小模型长期记忆 EMA），每 90 秒按变化阈值落盘到应用私有文件；
- **母星共鸣 LLM**：沿用上游 126445dc 的"母星"提示词与解析语义（`notes` + `expression_urge` / `resentment_delta` / `trust_delta`），HTTPS 由 Kotlin 异步执行；未配置 Key 或请求失败时自动本地独白回退，网络/DNS 失败后 30 秒自动重试，悬浮调试台的 `LLM` 状态会显示最近一次请求状态；
- **Android 化**：沉浸式全屏、`FLAG_KEEP_SCREEN_ON`、前台服务常驻通知、30 秒无操作自动降亮 + 首次触摸只唤醒、应用内 **CRT 绿半透明悬浮调试台** 替代 `WebConfigPortal`（可拖动、可贴边收起、点面板外收起、更通透更小）。
- **通用视口适配（v1.4.0 起）**：不再写死 1644×3840。逻辑世界短边固定 **258** 单位（初版 240，本体/触手/眼睛等约缩小 7.5%），长边按设备宽高比推导并对齐 GRID；帧缓冲用实际设备分辨率（超过约 6.5M 像素自动等比封顶，View 再放大）。启动、旋转、分辨率变化时 `nativeInit(filesDir,w,h)` / `nativeSetViewport(w,h)` 重建世界并恢复状态。真机验证：X1V 1644×3840→258×603；RedMagic 12 Pro+ 1216×2688→258×570。传感器仍按屏幕旋转角重映射，符号气泡/重力/身体行为以当前屏幕下为准；调试台随方向重排。
- **桌宠形态（Plan A，v1.3.0 起、v1.5.0 完善）**：全屏真透明 `TYPE_APPLICATION_OVERLAY` 显示层 + 跟随身体剪影的透明触摸小窗。按 Home 或系统返回键离开主界面会自动进入桌宠（也保留调试台「桌宠形态 →」入口）；毒液继续在桌面/其他应用上方漫游；**只有点击本体（真实剪影命中）才互动**，支持单击/双击/三击；触摸小窗外照常穿透。需要 `SYSTEM_ALERT_WINDOW` 特殊权限。通知栏提供「返回应用」「关闭桌宠」两个动作。
- **完整符号集（v1.6.0）**：调试台新增独立的 **SYMBOL / 符号喷射（原版 13 种）** 分区，覆盖上游 `FluidSymbolSystem::trigger` 的全部类型：`help` `no` `heart` `o` `question` `eye` `splash` `warning` `bite` `zz` `dizzy` `music` `music_double`（此前只有爱心/问号/单音符/晕圈 4 种）。
- **功耗优化（v1.6.0）**：新增 `PowerPolicy` 帧率/刷新率/省电模式；默认「均衡 60」将游戏从每 VSYNC 重绘（X1V 约 80–120fps）限制到 60fps 并请求 60Hz 面板（Activity 实测生效），30 秒无触摸降亮后降到 30fps；桌宠 20 秒无触摸自动降到 30fps。原生全屏清屏由 32 位拷贝优化为 64 位 pattern store（约 6.8→2.0ms/帧），总 native tick 约 7.5→4.4ms。调试台可切「省电 30 / 均衡 60 / 性能最高」。

## 与上游的关系 / 移植范围

| 项 | 上游 `126445dc` | 本移植 |
|---|---|---|
| 目标硬件 | M5StickS3 / ESP32-S3，240×135 | Android 10+ 通用；真机验证 X1V 1644×3840、RedMagic 12 Pro+ 1216×2688、OPPO Find N2 1920×1792（按运行视口自适应） |
| 画布逻辑坐标 | `SCREEN_W=240, SCREEN_H=135` | **短边 258**、长边按设备宽高比（X1V 竖屏 258×603；较初版 240 的比例小 7.5%） |
| 显示后端 | M5GFX `M5Canvas` | `app/src/main/cpp/shim/m5gfx_shim.h`：直接写入设备分辨率 RGB565（可等比封顶），所有图元按原生像素绘制 |
| 平台服务 | M5Unified（Display/Imu/Mic/Speaker/Power） | Kotlin（View + Bitmap、SensorManager、AudioRecord、VibratorManager、WindowManager） |
| 设置 | `ConfigManager` + `WebConfigPortal`（53 KB 网页配网） | **未移植**；用游戏内半透明悬浮调试台替代（参考 ESP-Mosaico 网页调试台的 CRT 绿配色与分区布局） |
| LLM 传输 | WiFi + HTTPS + FreeRTOS 任务 | 注入式传输：C++ 组装请求 → JNI 回调 Kotlin → 后台线程 HTTPS → JNI 回填 |
| 存档 | `Preferences` 命名空间 `venom_state` / key `blob` | 同名同布局的 `SavedVenomState` 结构体 → `filesDir/venom_state.bin` |
| 主循环 | Arduino `loop()` + `delay(2)` | 游戏内：`Choreographer.FrameCallback` 按 `PowerPolicy` 定速（默认 60fps）→ `View.onDraw` native tick；桌宠：独立 `Choreographer.FrameCallback`（默认 60fps，空闲 30fps） |

> **上游同步状态（2026-12-24）**：检查 `nongxl/venom_esp32` 的 `git ls-remote` 与 GitHub API，`main` 仍为基线 **`126445dc`**，自 2026-12-16 后没有新提交、分支、tag、Release、PR 或 Issue；因此本版本没有需要合并的上游变更，`third_party/venom` 基线与上游一致。

### 引擎文件（`third_party/venom/`）

- **原样保留**：`PhysiologySystem`、`RelationshipSystem`、`ExpressionLayer`、`RhythmDetector`、`FluidSymbolSystem`、`VoronoiSurface`、`MetaballSystem`、`EyeSystem`、`TentacleRenderer`、`VenomStudentNet`、`venom_model_weights.h`、`ImpactPhysics`、`CrackSystem`、`DisplayGlitch`、`GlassBreach`、`TendrilBreakthrough`、`BreachBehavior` 等；
- **为通用视口/原生分辨率做了小改**（初版为 21:9 竖屏 240×561）：
  - `config.h`：`VENOM_LOGICAL_SHORT_SIDE=258`；`SCREEN_W/SCREEN_H` 默认 258×603 并在运行时按设备比例更新（不再写死 240×561），`GRID_W/GRID_H` 由视口计算并向上取整；上游的其余阈值常量不动；
  - `Renderer.cpp`：三处直接改写 `getBuffer()` 的半透明 HUD 压暗改为 `M5Canvas::dimRect()`（逻辑坐标 → 原生帧缓冲）；
  - `DisplayGlitch.cpp`：直接显存指针的水平撕裂 / RGB 分离改为在原生帧缓冲上按缩放行带执行（效果语义不变）；
  - `SkeletonSystem.cpp`：开局位置从 240×135 的 `(130,118)` 改到竖屏中部 `(0.5W, 0.62H)`；NaN 兜底坐标居中；
  - `CreatureAI.cpp/.h`：默认中心/注视/着地坐标从 `(120,67~100)` 改为 `SCREEN_W/2, SCREEN_H/2`（含轻点后小模型决策的落点）；其余行为、阈值未动；
  - `TendrilBreakthrough.cpp`：穿屏透视扭曲的中心从 `(120,67.5)` 改为 `(SCREEN_W/2, SCREEN_H/2)`；
  - 若干 `.h` 的默认中心值同步改为新屏幕中心（`ImpactPhysics` / `GlassBreach` / `BreachBehavior` / `FluidSymbolSystem`）。
- **替换**：`LLMClient.h/.cpp` 改为注入式传输（保留上游 126445dc 的母星提示词、字段与本地回退文案）；`main.cpp`、`ConfigManager.*`、`WebConfigPortal.*`、`secrets_example.h` 不编入（由 `app/src/main/cpp/venom_bridge.cpp` 的 Android harness 取代）。
- **供体**：`app/src/main/cpp/shim/m5gfx_shim.h`（原生分辨率 `M5Canvas`）、`arduino_shim.h`（计时/日志/随机/String）、`canvas_font.h`、`canvas_cjk_font.h`。

### 原生分辨率渲染方案

- 引擎逻辑空间仍是小坐标（短边 258 + 设备比例长边），行为/阈值基本原样；个别上游 240×135 量纲常量仍在（见已知限制）；
- `M5Canvas::createSprite(SCREEN_W,SCREEN_H)` 在内部申请**设备实际分辨率**的 RGB565 帧缓冲（X1V 1644×3840 约 12.6 MB；大屏超过约 6.5M 像素时等比缩小，再由 GameView 放大），X1V 缩放约 6.37×；
- `fillRect/fillCircle/fillEllipse/fillTriangle/drawLine/drawCircle/drawPixel/drawString` 等全部按缩放后的**设备像素**直接光栅化；文字（5×7 ASCII 与 12×12 中文点阵）同样按原生像素块绘制；
- `GameView` 通过 `nativeFrameWidth/Height` 动态重建 `RGB_565` Bitmap，在 `View` 上 1:1 或等比缩放绘制（视口变化会 recycle 旧图）。

## 构建

环境要求：

- JDK 17
- Android SDK：`platforms;android-36`、`build-tools;36.0.0`、`platform-tools`
- **NDK 28.2.13676358（r28c）**
- **CMake 3.22.1**（SDK 管理器版本）
- 不需要 Android Studio；纯 Gradle Wrapper 即可

```bash
# 示例：按你的 SDK 路径设置
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-17
export GRADLE_USER_HOME=/path/to/gradle-cache

./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

- `gradle/wrapper/gradle-wrapper.properties` 使用 Gradle **8.14.3**；distributionUrl 指向腾讯镜像并带官方 SHA-256 校验（官方源在开发机上只有 ~30 KB/s）；如该镜像不可用，可把 `distributionUrl` 换成 `https://services.gradle.org/distributions/gradle-8.14.3-bin.zip`（校验和相同）。
- **release 签名**：在仓库根目录放一个（不入库的）`signing.properties`：

```properties
storeFile=keystore/venom-release.jks
storePassword=***
keyAlias=venomsymbiote
keyPassword=***
```

  没有该文件时 `assembleRelease` 仍可构建，只是 APK 未签名；请用 `apksigner` 验证后再分发。签名密钥与密码不随源码发布。
- 可选：直接安装到已连接手机：`adb install -r app/build/outputs/apk/release/app-release.apk`。预编译 APK 见 [`dist/`](dist/) 与 GitHub Releases。

## 使用

首次启动会申请 **麦克风** 与 **通知** 权限。麦克风拒绝也能正常跑（只是没有声音感知）；通知权限用于前台常驻通知，拒绝也不影响画面（Android 13+ 仍会在任务管理器显示 FGS 条目）。

### 手势

| 手势 | 作用 |
|---|---|
| 单指轻点 | 互动（`handleSingleTap`） |
| 单指连点 2 次（380 ms 内） | `handleDoubleTap` |
| 单指连点 3 次 | `handleMultiTapIrritate` |
| 单指长按约 0.6 s | 切换 HUD 模式（0→1→2→0）**并修复屏幕**（reset 裂纹/破洞/花屏/触手穿屏/撞击物理），对应上游 BtnB |
| **双指轻点** | 触发一次撞击测试（jolt + agitation + ImpactPhysics，对应上游 BtnA） |
| **三指轻点** | 切换背景主题（设计蓝 → 纯黑 → 暗灰 → 霓虹紫） |
| **四指轻点** | 打开/收起 悬浮调试台 |
| 通知栏「调试台」按钮 | 打开悬浮调试台 |
| 摇动 / 甩动 / 倒置 / 敲击机身 | IMU 感知（与上游 main.cpp 的 shake/sling/dizzy/IMU tap 分类一致） |
| 系统自动旋转 | 整屏（引擎世界 + 悬浮调试台 + 触摸映射）跟随横竖屏；逻辑短边 258、长边按设备比例；X1V 竖 258×603 / 横 603×258；RedMagic 12 Pro+ 竖 258×570 / 横 570×258 |

> 双指/三指/四指轻点仅改变 `pointerCount`，不需要按住；三指以上瞬间抬起即可。

### 悬浮调试台

参考 ESP-Mosaico 网页调试端的 CRT 终端风格做的 **游戏内半透明悬浮窗**（不是系统级悬浮窗，不需要额外权限）：

- **收起态**：只在屏幕右侧留一条细长的绿色「● 调试台」贴边标签；点一下展开。
- **展开态**：半透明深色圆角面板盖在游戏画面上（能透出背后的共生体），顶部是标题栏，**按住标题栏可拖动**；右上角「收起 ▸」贴边隐藏；系统返回键也是收起；**点面板外的任意区域也会收起**（面板打开时全屏透明 scrim 拦截，收起后 scrim 消失，游戏触摸恢复）。
- **VITAL SIGNS / 生命体征**：状态+实时 fps、麦克风 dB、LLM 状态、网络在线/离线、当前主题徽章；下方显示能量、睡眠、小模型情绪/欲望/行为、当前模型、LLM 最近一次请求结果、最新心声。
- **BEHAVIOUR / 行为注入**：12 个上游演示动作按钮 — 潜行 CRAWL / 蠕动 CREEP / 荡摆 SWING / 玩球 BALL / 窥视 PEEK / 休眠 SLEEP / 弹跳 BOUNCE / 翻滚 ROLL / 倒挂 BAT / 捕尘 DUST / 激怒 IRRITATE / 触碰应激 STIM；「喂一条心声」输入框 → 注入渲染器意识心流。
- **HUNT / 捕食**：投放虫子、长舌 TONGUE、触手 TENTACLE、粘液 MUCUS（forceHunt 直接指定捕食动作）。
- **SYMBOL / 符号喷射（原版 13 种，v1.6.0）**：与上游 `FluidSymbolSystem::trigger` 的全部分支一一对应，按钮文字带原版触发条件提示；点击后在头顶喷出对应液态符号。覆盖：叹号 `help`、拒止叉 `no`、爱心 `heart`、水墨圆环 `o`、好奇问号 `question`、观察之眼 `eye`、泼墨图腾 `splash`、放射警示 `warning`、剧毒咬痕 `bite`、睡眠 `zz`、晕圈 `dizzy`、单音符 `music`、双音符 `music_double`（原版主循环/ExpressionLayer/AI 随机可触发的全部 13 种；原版串口 `symbol <type>` 的别名如 `! ? ♥ ♫ song` 也由同一 `trigger()` 支持）。
- **LLM / 母星共鸣**：与旧设置页相同的配置项，全部搬进悬浮窗 — OpenAI 兼容 URL、API Key、模型名、启用开关、智谱 GLM / **DeepSeek** / 自定义预设、`deepseek-chat` / `deepseek-reasoner` 快捷选择、「保存设置」、「申请 DeepSeek Key ↗」链接。
  - 默认配置仍是上游内置的智谱 `https://open.bigmodel.cn/api/paas/v4/chat/completions` / `GLM-4.7-Flash`；请求 JSON 的 `model` 字段会被替换为你选的模型名；预设保存到 `venom_settings` 的 `llm_provider`。
  - 每次请求节流与上游一致：普通 ≥20 分钟，强制事件 ≥10 分钟；清醒每 30 分钟 / 睡眠每 45 分钟检查一次；首次有传输时约开机 20 秒提前拉一次（方便观察）。
- **DEBUG / 调试**：切换 HUD·修复屏幕、换主题、撞击测试、问模型一次（强制立刻发起 LLM 请求并绕过节流）、桌宠形态入口、**性能模式按钮（省电 30 / 均衡 60 / 性能最高）**、麦克风开关、**主题快捷切换（设计蓝 / 纯黑 / 暗灰 / 霓虹紫，会保存到 prefs）**。
- 所有设置都在 `venom_settings` 中，API Key 明文存在应用私有 SharedPreferences，不上传到除你填的 URL 以外的任何地方；应用没有统计/遥测。
- **v1.5.1 外观**：面板更通透（面板 α176 + section α22，整体约 72% 不透明，比原来约 95% 更能透出后方毒液/壁纸），尺寸收小为横屏 550dp 宽×90% 高、竖屏 90%×70%。
- **v1.5.2 图标修复（OPPO ColorOS 等单色/主题图标）**：之前 `<monochrome>` 误用了 24dp 的通知小图标，ColorOS 单色图标模式把它放大裁切后变成奇怪色块；新增正确的 108dp `ic_launcher_monochrome` 自适应层（与前景同画布/同位置/同大小），并把 manifest 加上 `roundIcon`。已在 OPPO Find N2（PGU110，Android 16）主题图标模式下验证恢复正常毒液剪影。
- **RedMagic 12 Pro+ 真机验证（v1.5.2）**：`initial viewport 1216x2688 rotation=0` → `logical 258x570, device 1216x2688, scale 4.713x4.716`，游戏内 fps≈120；强制旋转到横屏后 `viewport change: 2688x1216 landscape=true` → `logical 570x258, device 2688x1216, exportStep=2`，画面/调试台正常；按 Home 自动进入桌宠并显示正确像素图标。测试后 `accelerometer_rotation=1 / user_rotation=0` 已恢复。

### 功耗与性能模式（v1.6.0）

- `PowerPolicy` 是全应用唯一的帧率/刷新率/省电策略来源，保存在 `venom_settings` 的 `power_mode`：
  - **均衡 60（默认）**：游戏 60fps、桌宠 60fps；Activity 通过 `preferredRefreshRate` + `preferredDisplayModeId` 请求 **60Hz 面板模式**（X1V 实测进程内 `peak-refresh-rate 60.00 Hz`，原来 120Hz）；游戏 30 秒无触摸降亮后 30fps（首次触摸唤醒后恢复 60fps）；桌宠 20 秒无触摸自动 30fps，下一次触摸立即恢复 60fps。桌宠 overlay 也在 API35+ 调用 `View.setRequestedFrameRate` 请求 60Hz，但 launcher/系统触摸 boost 仍可能把面板峰值拉回 120Hz（X1V 实测出现过），overlay 的刷新率请求不保证强制生效。
  - **省电 30**：游戏/桌宠上限 30fps（桌宠空闲 20fps）；同样请求 60Hz 面板（最低可用刷新）。
  - **性能最高**：不封顶，跟随 VSYNC（X1V 120Hz 档实测 ~112fps）；桌宠空闲也保持 60fps。
- 切换方式：调试台 DEBUG →「性能：…（点击切换 省电→均衡→性能）」；或 `adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ei power 0|1|2`。切换立即生效并持久化。
- **帧调度结构**：`GameView` 从 `postInvalidateOnAnimation()`（每 VSYNC 重绘）改为 `Choreographer.FrameCallback` + 目标帧间隔；`MainActivity.onPause` 停止 GameView 的 VSYNC 回调和加速度计，`onResume` 恢复；普通后台/外部页面暂停麦克风，进入桌宠时保留麦克风供音频反应。桌宠仍由自己的 `Choreographer` 循环驱动，使用按模式计算的阈值。
- **原生每帧优化**：`M5Canvas` 清屏从逐 32-bit `memcpy` 改为对齐的 64-bit pattern store（纯黑主题直接 `memset`），X1V 实测 `Renderer::render` 的 clear 约 **6.78ms → 2.01–2.19ms**，整个 native `venom_tick` 约 **7.5–8.0ms → 4.2–4.4ms**（同一台 X1V、60fps 档）；`GameView` 的 `RenderThread` 仍占一部分 GPU 上传，主要靠帧率与 60Hz 面板策略降低。
- **结构整理**：新增 `PowerPolicy.kt`（帧率/刷新率/模式持久化）、`SymbolCatalog.kt`（13 种符号单一来源）；Android 生命周期集中处理 `pauseTicking/resumeTicking`；调试台符号区独立成节，性能按钮与主题/麦克风按钮复用同一状态刷新。
- 说明：真机 `Scene` 的瓦数还包括屏幕亮度/刷新率、系统负载等，开发者环境无法直接读 Scene 数据；本项目记录的是可复现的帧率、面板刷新率、native tick 时间。默认模式的目标是「日常 60fps + 60Hz + 空闲降帧/降亮」，需要极限续航可手动切省电 30。

### 桌宠形态（Plan A）

- 入口：悬浮调试台「DEBUG / 调试」→「桌宠形态 →」。第一次会跳到系统「显示在其他应用上层」页，允许后自动退回桌面；已授权则直接开启。也可以 `adb shell am start ... --ez desktop true`（测试）。
- **现在离开应用自动进入桌宠**：按 Home/手势回桌面、或按系统返回键离开主界面（无权限时回退到旧行为/权限设置），都会自动进入桌宠形态；按返回键时若调试台展开，仍优先收起调试台。Android 13+ 使用 `OnBackInvokedCallback`（predictive back），旧系统用 `onBackPressed()`，两者同一处理；应用自己启动的系统权限页/浏览器链接不会误触发（通过 startActivity 抑制）。
- 开启后 `VenomService` 继续前台保活，`DesktopPetMode` 接管引擎 tick、加速度计和两个 overlay 窗口：桌宠 tick 用 `Choreographer.FrameCallback` 做 VSYNC 对齐（120Hz 隔帧、60Hz 每帧，约 60fps；熄屏/下拉通知栏时随系统节流）；全屏绘制层完全不可触摸（`FLAG_NOT_TOUCHABLE`），只有显示；小触摸窗随当前可见剪影的 bbox 移动。
- 互动只在本体：`nativeHitTest(rawX, rawY)` 用 2× 逻辑剪影掩码判定，点击眼睛/身体/触手/白描边才算；无剪影或 bbox 外时触摸窗设为 `FLAG_NOT_TOUCHABLE`，触摸直接落到下层桌面/应用，不会被空白窗口吞掉。单击/双击/三击走原来的 380ms 连击计时 → `nativeTapAt`。不做长按、多指等游戏内手势。
- 透明输出：`nativeBlitFrameArgb` 按 `nativeArgbStep()` 的步长（X1V=3、RedMagic 12 Pro+ 1216×2688=2、低分辨率=1）把 RGB565 + trace mask/outline 采样导出为 ARGB8888 后再由 View 放大，mask 外 alpha=0；背景/壁纸/其他应用都真实透出。PEEK 只露眼或触须时，bbox 也按实际可见剪影给出。
- 会显示在桌面上的：毒液本体/触手/眼睛/白描边、捕食特效、**所有小虫（甲虫 crawler 与飞虫 flyer 都在 `PreyBugSystem::draw` 里，已单独纳入 bug mask）**。玻璃裂纹/破洞/穿屏触手/游戏 HUD/意识心流只在游戏主画面里渲染，不进桌面浮层（桌面模式不破坏其他应用画面）。
- v1.3.1 修复：ARGB 导出红蓝通道反了（眼睛血丝此前显示成蓝色，现为红/粉色）；小虫此前落在 trace 外而完全透明，现在可见；触摸窗按屏幕/帧缓冲比例换算并支持取消（移动/多指/长按不算点击）；无剪影时触摸窗设为 `FLAG_NOT_TOUCHABLE`；方向重置更彻底。
- v1.3.2 修复桌宠抖动：对照上游主循环确认所有系统 update 都在；根因是桌宠循环只有 ~30fps，每帧约 21ms（其中 ARGB 导出 13.3ms）。现在 ARGB 导出改为 1/3 分辨率（1280×548 / 548×1280）后在 View 里放大 3×，导出降到 ~3.4ms；桌宠循环目标提到 ~60fps（实机 `venom` fps 58–61，dt 平均 16.7ms，tick 7.3ms + blit 3.4ms + touch 0.8ms）。另修复方向重置时 `prev_raw` 归零导致的假敲击（现在用当前样本初始化）。
- v1.4.0：新增通用 Viewport 框架（见上）；短边 240→258 让本体/游戏内所有实体缩小 7.5%；`MetaballSystem::field_buffer` 改 `std::vector` 按动态 GRID 分配；ARGB 导出步长动态（X1V=3、RedMagic 12 Pro+ 1216×2688=2、低分辨率=1）并预计算 x 查找表；轨迹 mask 增量 bbox 让 outline/touch bbox 只扫轮廓范围；桌宠循环改为 `Choreographer` VSYNC 对齐（120Hz 隔帧 / 60Hz 每帧）。先在 X1V 用 `wm size 1216x2688` 模拟验证，后在 RedMagic 12 Pro+ 真机验证：`viewport 2688x1216 -> logical 570x258, device 2688x1216, exportStep=2`。桌宠正常使用约 60fps；熄屏/下拉通知栏时系统会节流到 25–35fps，不算正常帧率。
- 退出：点通知或重新打开 App（`onResume` 检测 `DesktopPetMode.active` 后退出并 `GameView.resumeTicking()`）；通知文案变为「毒液共生体 · 桌宠形态 / 正在桌面漫游 · 点按返回应用」。
- 通知栏在桌宠形态提供两个动作：**「返回应用」**（回到游戏并退出桌宠）与 **「关闭桌宠」**（只关闭桌宠浮层，不切回应用，通知恢复普通状态）。
- 已知系统限制：Android 会把 application-overlay 的 alpha 限制在 **0.8**（本人已实测 `lp.alpha=1.0` 也被系统压到 0.8），所以桌宠是 80% 不透明；银行/DRM 等应用可能隐藏 overlay 或过滤触摸；锁屏/状态栏/输入法仍在上面；常驻 ~60fps 会比游戏内更耗电。
- 仍需授权 `SYSTEM_ALERT_WINDOW`：正常入口自动跳设置；开发调试可 `adb shell appops set com.highmolee.venomsymbiote SYSTEM_ALERT_WINDOW allow`。

### adb 调试钩子（可选）

`MainActivity` 支持用于自动化验证的 intent extra（普通使用无需关心）：

```bash
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --es demo swing
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ei hud 1
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez settings true
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez console true
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez impact true
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ei theme 1
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ei power 1   # 0=省电30, 1=均衡60, 2=性能最高
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez desktop true
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez demo crawl --ez desktop true
adb shell am start -n com.highmolee.venomsymbiote/.MainActivity --ez bug true --ez desktop true
```

`demo` 可取：`peek` `bounce` `ball_play` `swing` `roll` `catch_dust` `crawl` `creep` `sleep` `bat_hang` `irritate`。

## 目录结构

```
app/
  build.gradle.kts
  src/main/AndroidManifest.xml
  src/main/java/com/highmolee/venomsymbiote/
    MainActivity.kt       # 全屏沉浸、权限、生命周期
    GameView.kt           # 原生 Bitmap 显示、触摸手势、IMU、震动、自动降亮
    NativeBridge.kt       # JNI 外部函数
    LlmWorker.kt          # 后台 HTTPS 母星共鸣
    AudioReader.kt        # AudioRecord 8kHz（或 48k→抽取）→ 原生 DSP
    VenomService.kt       # 前台常驻通知服务
    ConsoleOverlay.kt     # CRT 绿半透明悬浮调试台（拖动 / 贴边 / 全部分区）
    DesktopPetMode.kt     # 桌宠 overlay 显示层 + 触摸小窗 + Choreographer 循环
    PowerPolicy.kt        # 帧率/刷新率/省电模式统一策略（power_mode 持久化）
    SymbolCatalog.kt      # 上游 13 种 FluidSymbolSystem 符号目录
  src/main/cpp/
    CMakeLists.txt        # NDK 构建（arm64-v8a，c++_static）
    venom_bridge.h/.cpp   # Android host harness（对应上游 main.cpp 的 update/draw 顺序）
    venom_jni.cpp         # JNI：帧缓冲 blit、触摸/音频/LLM 桥
    shim/                 # M5Canvas 原生渲染 shim、Arduino shim、字库、base64 桩
third_party/venom/        # 上游 126445dc 的引擎源码（冻结快照 + 上述小改）
docs/                     # 移植说明、截图
dist/                     # 预编译已签名 release APK
```

更详细的移植记录与改动清单见 [`docs/PORTING.md`](docs/PORTING.md)。

## 已知限制

1. **通用视口已在两台真机验证**：Xperia 1 V（1644×3840）与 RedMagic 12 Pro+（1216×2688）都验证了竖/横屏视口、旋转与桌宠；OPPO Find N2（1920×1792，折叠屏）验证了 ColorOS 主题图标兼容，但未做长时间性能/桌宠验证。不同 SoC 性能不同，帧率可能低于测试机；某些机型可能对 overlay/后台服务/传感器/GMS 有厂商限制。若物理屏特别宽/高，帧缓冲会按 6.5M 像素封顶后由 View 等比放大。
2. 上游的新系统阈值（裂纹/破洞/花屏/触手）是按 240×135 量纲调的，本移植只做了坐标居中与缩放适配，**没有逐项重新标定**；个别触发频率/视觉尺寸与上游实机可能不同。
3. 身体/触手边缘仍是上游的格点 metaball 渲染（原生像素光栅化的实心块状）；HUD/中文为 5×7 与 12×12 点阵字体（非矢量/抗锯齿字体）。
4. 性能：v1.5.2 在 RedMagic 12 Pro+ 实测约 120fps（默认以前不封顶）；X1V 120Hz 档曾约 80–120fps。v1.6.0 默认「均衡 60」把 X1V 稳定到 60fps 并请求 60Hz 面板，v1.6.0 实测「性能最高」X1V 约 112fps、「省电 30」约 30fps；原生 tick 从 7.5–8.0ms 降到 4.2–4.4ms。低端机/持续高负载发热未测。
5. 上游的 `WebConfigPortal`（网页配网、Web 控制台、串口命令、截图串口）未移植；对应功能由悬浮调试台/Intent extra 取代。
6. `sendScreenshotSerial()`、串口调试命令、`M5.Speaker`（上游 setup 只设了音量，没有实际播放逻辑）等硬件专属路径不参与编译或为空实现。
7. 麦克风 8 kHz 采集在测试机上由 AudioRecord 直接支持；若设备不支持会自动回退到 48 kHz 并 6:1 下采样（已有代码路径，但非测试机未验证）。
8. LLM 用本地假端点验证过完整往返（请求 JSON、模型名替换、HTTP 响应解析、`notes` 回填）；真机上也配置真实 DeepSeek 端点观察到 HTTP 200 与回复回填（日志见 PORTING 的验证摘要），但没有做系统性模型质量评测；模型质量取决于你选的端点。
9. 中点/阈值仍含少量上游的 240×135 量纲常量（例如符号在头上的偏移 45 px、`hy>65` 判定），在 258 短边、按设备比例得到的逻辑世界里（X1V 258×603 / RedMagic 258×570）这些位置关系会有细微差异，但不会崩溃/越界。
10. 应用没有联网遥测；但默认背景主题是上游的亮蓝色 `THEME_DESIGN_BLUE`（0x0116）。OLED 常亮建议用三指轻点切到纯黑主题（`THEME_PURE_BLACK`）；共生体本体/触手带冷白色外描边，切到纯黑主题也清晰可见。30 秒无操作会降亮到 12%，首次触摸仅恢复亮度不触发互动。

## 许可与致谢

- 上游项目 [`nongxl/venom_esp32`](https://github.com/nongxl/venom_esp32) 在 README 中声明 **MIT License**，版权归原作者 nongxl 所有；本仓库 `LICENSE` 保留了上游版权与 MIT 许可文本。
- 移植部分（Android 壳、JNI、harness、shim 改动、构建脚本）同样以 MIT License 发布。
- 中文点阵字形表 `canvas_cjk_font.h` 来自此前 ESP32 移植资产，共 3758 字、12×12 1bpp，由 Windows `SimHei` 字体经脚本生成；再分发时请自行确认字体授权，或替换成你拥有分发权的点阵/系统字体渲染。
- 图标来自此前 ESP32 移植的 `icon.png`（本项目沿用作 Android 启动图标）。
- 上游 README 的英文/中文说明、设计稿 `design.png` 等版权归原作者所有；本仓库未包含上游 README 与设计稿。

## English summary

An Android port of [nongxl/venom_esp32](https://github.com/nongxl/venom_esp32) at commit `126445dc` (MIT). NDK C++ engine + Kotlin shell + JNI. The engine derives a generic viewport: a 258-unit logical short side (7.5% smaller symbiote than the first port) and an aspect-derived long side, rendered directly into a device-resolution RGB565 framebuffer (capped around 6.5M pixels; ARGB desktop export step adapts per device). Includes auto-rotation, touch gestures, accelerometer, microphone DSP, vibration, persistence, foreground service, a translucent draggable CRT debug console (collapses when tapping outside or pressing Back), a complete 13-symbol debug palette matching every upstream `FluidSymbolSystem::trigger` branch, adaptive desktop-pet overlay mode (enters automatically on Home/Back, with notification actions "Return to app" and "Close desktop pet"), and the upstream "Mother Planet" LLM protocol. Current release: v1.6.0 (versionCode 16). Validated on a Sony Xperia 1 V (1644×3840), a RedMagic 12 Pro+ (1216×2688) and OPPO Find N2 (ColorOS themed icon compatibility); the proper 108dp monochrome adaptive layer avoids ColorOS icon artifacts. v1.6.0 adds `PowerPolicy`: default balanced 60fps + 60Hz panel preference, 30fps after OLED dim or desktop 20s idle, selectable power modes (saver 30 / balanced 60 / performance max) and a 64-bit pattern-store framebuffer clear (native tick ~7.5–8.0ms → ~4.2–4.4ms on X1V). Upstream main was still at the same baseline on 2026-12-24, so no upstream merge was needed. Generated with AI assistance; verified on real hardware by the publisher. Code and signed APK are in this repository; see [Releases](https://github.com/HighmoLee/venom-symbiote-android/releases) for the built APK.
