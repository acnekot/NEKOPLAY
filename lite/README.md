# NEKOPLAY Lite

NEKOPLAY 的离线轻量精简版，放置在独立目录 `lite/` 中，不改动主线工程，面向老设备与现代系统的全周期兼容：

| 平台 | 最低支持 | 现代系统兼容 | 技术栈 | 输出产物 |
|---|---|---|---|---|
| **Android** | Android 5.0 (API 21) | 已适配至 targetSdk 35 (Android 15) | Java 8 + 系统原生 API + 离线 ES5 WebView UI | `lite/android/build/NEKOPLAY-Lite.apk` |
| **iOS** | iOS 10.0 (`armv7` + `arm64`) | 支持 64 位现代 iOS（需有效签名） | Objective-C (ARC) + `AVAudioEngine` / `AVAudioUnitEQ` / `WKWebView` + 离线 ES5 UI | `lite/ios/build/NEKOPLAY-Lite-unsigned.ipa` |
| **Windows** | Windows XP SP3 (32-bit x86, PE 5.1) | 支持现代 Windows (Win7–Win11 x86/x64) | C + Win32 / GDI / GDI+ / WinINet + `miniaudio` (DirectSound / WinMM + 10 段 EQ) | `lite/windows/build/NEKOPLAY-Lite.exe` |

---

## 功能范围（对齐 NEKOPLAY 0.8.6 主线 `86a0087`）

面向本地与自建 WebDAV 网盘听歌场景，版本号与核心交互规范全面对齐最新主线 **NEKOPLAY 0.8.6**，去掉了 JS 音源插件与重型渲染框架，以控制安装包体积与老设备内存占用：

- **统一视觉、主题与播放页样式**：
  - 移动端内置 3 套外观主题（`深色` / `浅色` / `YT Music`）与 4 种播放页样式（`经典` / `封面沉浸` / `黑胶唱片` / `YT Music`），支持「显示顶栏」开关（关闭后在曲库底部和子页提供搜索/设置入口）。
  - Windows 端支持深/浅色主题与 4 档留白调节（`紧凑` / `稍松` / `适中` / `宽松`，对齐 `#308`），复用原版字体与图标。
- **曲库与 WebDAV 网盘**：
  - 主页（继续播放、每日推荐、统计概览）、本地曲库（按标题 / 歌手 / 专辑 / 时长排序 + 定位当前播放）、我喜欢、最近播放（支持一键清空）、3 列专辑/歌手网格卡片、搜索、自建歌单（新建 / 重命名 / 删除；Windows 端首次自动扫描「音乐」目录、M3U8 导入导出与拖拽）。
  - **三端 WebDAV 网盘音乐（含 `#310` 中文目录修复）**：支持 HTTP / HTTPS WebDAV、Basic Auth、幂等 UTF-8 路径编码（`encPath` 防中文目录双重编码与自身重复列出）、自动拆分「歌手 - 歌名」、按需缓存播放（移动端 256 MB LRU）与同名 `.lrc` 自动拉取。
  - **统一 0.8.6 交互规范**：点当前正在播放的歌曲行切换暂停/继续；支持「上一首直接切歌」开关（默认关：播放超 3 秒按上一首回到开头）；统一逐层返回规则（歌词 → 封面 → 退出播放页；WebDAV 子目录 → 上级目录）；移动端面板统一右上角 `×`、队列支持「存为歌单 / 清空待播」与 5 秒移出撤销；统一歌曲菜单顺序（下一首播放 → 加入播放队列 → 添加到歌单 → 歌手 → 专辑）与轻点播放页歌名直达菜单。
- **三端 10 段均衡器（对齐 `Fx.kt`）**：
  - 精确对齐原版 10 频点（`31 / 62 / 125 / 250 / 500 / 1k / 2k / 4k / 8k / 16k Hz`，±12 dB）与 9 组预设（默认 / 流行 / 摇滚 / 人声 / 古典 / 电子 / 低音 / 爵士 / 高音）：
    - Android：原生 `android.media.audiofx.Equalizer` 按对数频点映射设备频段。
    - iOS：原生 `AVAudioEngine` + 10 段 `AVAudioUnitEQ`（LowShelf + 8x Parametric + HighShelf）。
    - Windows：`miniaudio` 原生 `ma_loshelf_node` + 8x `ma_peak_node` + `ma_hishelf_node` 实时滤波链。
- **元数据、逐曲歌词偏移、桌面悬浮歌词与封面**：
  - 同步双语 LRC 歌词（UTF-8 / GB18030、同时间戳翻译分行、3px 左侧高亮条）；对齐 `LyricOffset.kt` 实现**逐曲独立 ±10 秒偏移**（移动端含实时三句预览与 `-0.5s / -0.1s / 归零 / +0.1s / +0.5s` 面板；Windows 端按曲目哈希持久化至 `settings.ini` 并在播放页提供微调键）。
  - **Windows 桌面悬浮歌词**：独立置顶半透明无边框双语歌词条（原生 `WS_EX_LAYERED`），支持自由拖动、记忆位置、右键隐藏、双击唤起、右键「桌词」或 `Ctrl+D` 锁定穿透。
  - Windows 端内置 ID3v2.3/2.4、ID3v1 与 FLAC Vorbis Comment 标签读取与真实采样率/声道展示；三端均支持内嵌封面与同目录外置封面回退。
- **系统集成、省电优化与 CI**：
  - Android：`MediaSession` 锁屏/通知栏控制与专辑封面、拔出耳机自动暂停、音频焦点、Android 8+ 暂停态通知栏前台服务恢复、Android 13+ `READ_MEDIA_AUDIO`、Android 15 边到边 Insets 与三主题状态栏同步。
  - iOS：`AVAudioSession` 后台播放、`MPNowPlayingInfoCenter`（含锁屏封面）与 `MPRemoteCommandCenter`、主线程安全中断处理、iTunes 文件共享、iOS 11+ 横竖屏安全区与三主题状态栏同步。
  - Windows：进度条 / 音量条 / 10 段 EQ 滑杆鼠标捕获拖拽、鼠标悬停音量条滚轮 ±5%、`Ctrl+Q` 切换队列、静态帧脏检查不重画省电（对齐 `#312`）、非阻塞轻提示与多档定时倒计时。
  - GitHub Actions CI：`.github/workflows/lite.yml` 在 `lite/**` 改动时自动构建三端、运行全量校验并归档产物。

---

## 目录结构

```text
lite/
├── ui/          # Android 与 iOS 共用的纯离线 ES5 界面（index.html, style.css, core.js, app.js）
├── android/     # Java 原生壳与构建脚本（无 AndroidX、无 Gradle、无 .so 拆分）
├── ios/         # Objective-C 原生壳、Info.plist、SDK 预处理与构建脚本
├── windows/     # Win32 C 原生播放器、miniaudio 封装、GDI+ 封面与 LRC 解析、XP 链接脚本
└── tests/       # 单元、Headless Chrome 交互、miniaudio 解码与三端产物校验脚本
```

---

## 构建说明

所有构建产物均输出至 `lite/*/build/`（已被仓库根目录 `.gitignore` 忽略）。

### 1. Android

依赖：JDK 17+，Android SDK Build-Tools 35.0.0（含 `aapt2`、`d8`、`zipalign`、`apksigner`、`aapt`）与 `android-35/android.jar`。

```bash
export BUILD_TOOLS=/path/to/android-sdk/build-tools/35.0.0
export ANDROID_JAR=/path/to/android-sdk/platforms/android-35/android.jar
# 可选：正式签名参数（不设置时会在 lite/android/build/ 生成本地测试密钥 test.jks）
# export LITE_KEYSTORE=/path/to/release.jks LITE_PASSWORD=... LITE_ALIAS=...
./lite/android/build.sh
```

### 2. iOS

依赖：macOS Xcode Command Line Tools（`clang`、`lipo`、`otool`、`codesign`、`sips`）及包含 `armv7` 与 `arm64` 桩库的 iOS Device SDK。

如果使用 Theos `sdks` 仓库中的 `iPhoneOS10.3.sdk`，请检出以下固定提交并使用预处理脚本生成本地副本（用于兼容较新版本的 Apple 链接器与 `armv7` `_objc_msgSend_stret` 符号）：

- 固定提交：`4e758fde09452752d94494591eba65624e4aa56e`

```bash
python3 lite/ios/prepare-sdk.py /path/to/theos-sdks
export IOS_SDK="$PWD/lite/ios/build/iPhoneOS10.3.sdk"
./lite/ios/build.sh
```

> 说明：脚本生成的 `NEKOPLAY-Lite-unsigned.ipa` 使用 ad-hoc 临时签名（`codesign --sign -`），装机前需使用个人或开发者证书重签（如 Xcode、AltStore、Sideloadly 等工具）。

### 3. Windows (XP SP3+)

依赖：Zig 0.11.0（通过 `ZIG` 环境变量指定路径，默认使用 `PATH` 中的 `zig`）与 Python 3。构建脚本会自动拉取并按 SHA-256 校验 `miniaudio.h` 0.11.21，然后使用 `lld-link` 生成 `OS=5.1`、`Subsystem=WINDOWS 5.01` 的 32 位 GUI 可执行文件。

```bash
export ZIG=/path/to/zig-0.11.0/zig
./lite/windows/build.sh
```

---

## 自动化测试与产物校验

```bash
# 1. JS 语法、移动端 core.js 与 C 原生 LRC 解析单元测试
./lite/tests/check.sh

# 2. Headless Chrome 端到端交互测试（含万首曲目分页队列、搜索、歌单、主题与截图）
./lite/tests/browser.sh

# 3. 宿主机 miniaudio 解码与 Seek 校验（中文名 WAV / MP3 / FLAC）
./lite/tests/audio.sh

# 4. 三端安装包结构、最低版本、签名与 XP 导入表白名单审查
BUILD_TOOLS=/path/to/build-tools/35.0.0 python3 lite/tests/packages.py
```

---

## 验证范围说明

- **已在本机自动验证**：
  - `check.sh`：JS / C 双语歌词解析、时间格式化、每日推荐算法、Windows C 原生 ID3v2.3/ID3v1/FLAC 元数据解析与 WebDAV `PROPFIND` XML / 百分号解码解析。
  - `browser.sh`：96 步 Headless Chrome 模拟桥接交互（首页、播放页、双语歌词跳转、逐层返回、喜欢、定时关闭、歌单新建/重命名/播放、搜索、本地排序、万首队列分页与移出撤销、逐曲歌词偏移面板、3 列专辑/歌手网格展开、`上一首直接切歌` 与 `显示顶栏` 开关、3 主题与 `YT Music` 样式、10 段均衡器预设与滑杆、WebDAV 目录浏览与缓存播放、HTML 转义）。
  - `audio.sh`：同一份 `miniaudio.h` 0.11.21 对 WAV（含中文路径）、MP3、FLAC 的解码与跳转。
  - `packages.py`：
    - APK：`versionName=0.8.6`、`minSdkVersion=21`、`targetSdkVersion=35`、universal `dex 035`、无 `.so`、含 `INTERNET` 权限（用于 WebDAV）、v1 + v2 + v3 签名校验通过、前端资源逐字节一致且无测试脚本/密钥混入。
    - IPA：`CFBundleShortVersionString=0.8.6`、`MinimumOSVersion=10.0`、`UIBackgroundModes=audio`、`armv7` + `arm64` 双架构、`LC_VERSION_MIN_IPHONEOS 10.0`、无私有框架依赖。
    - EXE：PE32 (`x86`)、`Subsystem=WINDOWS (2)`、`OS=5.1` / `Subsystem=5.1`、导入表仅包含 XP 原生 9 个系统 DLL（`kernel32`、`msvcrt`、`user32`、`gdi32`、`gdiplus`、`ole32`、`comdlg32`、`shell32`、`wininet`）且不含已知 Vista+ 独占 API（如 `GetTickCount64`、`AcquireSRWLockExclusive` 等）。
- **需在真实设备 / 系统上最终确认**：
  - **Android 5.0–15 实机**：老设备自带 WebView 实际渲染帧率、不同机型系统 `MediaPlayer` 对 FLAC/ALAC 的支持、锁屏与后台暂停后从通知栏恢复播放。
  - **iOS 10+ 实机（32 位如 iPhone 5 / iPad 4 与 64 位现代机型）**：重签安装、iTunes 文件共享导入与锁屏控制、后台音频中断恢复。
  - **Windows XP SP3 & Windows 11 实机**：DirectSound / WinMM 声卡输出、GDI+ 封面绘制、中文路径与拖拽交互。
