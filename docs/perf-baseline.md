# NEKOPLAY 性能与资源基准（0.6.0 前基线）

- **采集时间**：2026-11-22
- **基线提交**：`4460b7e` + Perf 埋点（冷启动 / RSS / 堆内存）
- **采集方法**：
  - 桌面端：`NEKOPLAY_BENCH=1 /Applications/NEKOPLAY.app/Contents/MacOS/NEKOPLAY`（输出至 `~/.nekoplay/perf-bench.log`）
  - 指标口径：
    - `coldStartMs`：进程入口 `Perf.markLaunch()` 到 `Root` 首页首帧 `withFrameNanos { Perf.markHomeReady() }`
    - `rssMB`：进程真实常驻内存（macOS `ps -o rss=` / Linux `/proc/self/status VmRSS` / Windows `WorkingSet`）
    - `heapMB`：JVM `totalMemory - freeMemory`
    - `cpu`：`OperatingSystemMXBean.processCpuLoad * 100`

## 1. macOS 基准（Apple Silicon arm64 / macOS 27.2.1 / 16 GB RAM）

> JVM 参数：`-Xms96m -Xmx384m -XX:+UseZGC -XX:+ZGenerational -XX:ReservedCodeCacheSize=96m -XX:MaxMetaspaceSize=128m`

| 指标 | 基线（0.6.0 前） | 0.6.0 优化后实测 | 变化 | 备注 |
| --- | --- | --- | --- | --- |
| 冷启动到首页首帧（`coldStartMs`） | **1160 ms** | **749 ms** | **-35.4%** | 已达成 ≥30% 目标（延后非关键启动 + 插件 caps 缓存按需拉起） |
| 启动瞬间 RSS（t=2s） | **401 MB** | **313 MB** | **-21.9%** | 统一 `SerialGC + C2 + 256M`（避开 ZGC 多视图映射膨胀） |
| 首页稳态空闲 RSS（t=10s） | **540 MB** | **393 MB** | **-27.2%** | 直降 147 MB；最小化 30s 后自动清空 Coil 内存缓存 |
| 首页空闲堆已用（t=10s） | **48 MB**（峰值 148 MB） | **26 MB**（峰值 26 MB） | **-45.8%**（峰值 **-82.4%**） | 按需启动插件 + 空闲 5 分钟自动回收 QuickJS |
| 首页静止空闲 CPU（暂停、未操作） | **1.14% ~ 1.98%** | **0.88% ~ 1.08%** | 下降约 35% | `Engine` 暂停挂起 + `mpv-poll` 降频至 500~800ms |
| `.app` 免安装体积 | **195 MB** | **155 MB** | **-20.5%**（-40 MB） | 移除 macOS 端 JavaFX 依赖与未使用 `java.sql` 模块 |

### 优化后采样序列（`NEKOPLAY_BENCH=1`，`SerialGC + C2 + 256M`）

```text
t=2s  coldStartMs=749 rssMB=313 heapMB=18 cpu=0.00%
t=4s  coldStartMs=749 rssMB=313 heapMB=21 cpu=4.28%
t=6s  coldStartMs=749 rssMB=392 heapMB=25 cpu=1.19%
t=9s  coldStartMs=749 rssMB=393 heapMB=26 cpu=0.88%
t=10s coldStartMs=749 rssMB=393 heapMB=26 cpu=1.08%
```

### 原始采样序列（`NEKOPLAY_BENCH=1`）

```text
t=2s  coldStartMs=1160 rssMB=401 heapMB=112 cpu=0.00%
t=3s  coldStartMs=1160 rssMB=401 heapMB=56  cpu=3.49%
t=4s  coldStartMs=1160 rssMB=401 heapMB=136 cpu=4.40%
t=5s  coldStartMs=1160 rssMB=542 heapMB=146 cpu=2.31%
t=8s  coldStartMs=1160 rssMB=540 heapMB=148 cpu=1.14%
t=10s coldStartMs=1160 rssMB=540 heapMB=48  cpu=1.22%
```

> 上面「静止空闲 CPU」和采样序列是性能计数器自己逼着界面满帧重画时量的，偏高。0.8.6 之后电脑版只数窗口真正画了几次，要和新版本比得在同一台 Mac 上重测。

### 播放时的 CPU 和重画次数（2026-12-25，Linux，软件渲染）

- **改前**：`44448bc`；**改后**：进度线走满一个像素才画、桌面歌词不扫光时停下来（见 `ui/components/PlayLine.kt`、`DeskLyricSweep.kt`）
- **条件**：GitHub Actions 的 ubuntu-latest、xvfb、`SOFTWARE_FAST`、1 倍缩放、模拟播放进度、216 秒的歌；宽屏 1280×800，手机布局 412×892，桌面歌词 860×140 单独一个窗口。没有显卡，绝对值比真机高，只用来比改前改后
- **口径**：CPU 是占单个核的百分比，重画是窗口每秒真正画了几次；每个场景热身 4 秒、量 8 秒，每个场景改前改后在同一台机器上先后跑
- **重测**：`cd desktop && PERF_OUT=/tmp/perf.tsv xvfb-run -s "-screen 0 1600x1000x24" ./gradlew test --tests '*PlaybackPerfBench'`，`PERF_ONLY` 按正则挑场景

| 场景 | 改前 CPU | 改前重画 | 改后 CPU | 改后重画 |
| --- | --- | --- | --- | --- |
| 主页 暂停 | 0% | 0 | 0% | 0 |
| 主页 播放 | 110% | 60 | 10% | 4 |
| 主页 暂停 开性能浮窗 | 107% | 61 | 0% | 0 |
| 主页 播放 开性能浮窗 | 106% | 61 | 9% | 4 |
| 私人 FM | 104% | 19 | 80% | 14 |
| 手机布局 NEKOPLAY 主页 | 56% | 66 | 4% | 3 |
| 手机布局 唱片 主页 | 56% | 66 | 12% | 12 |
| 手机布局 Spotify 主页 | 2% | 4 | 1% | 2 |
| 手机布局 YT Music 主页 | 1% | 4 | 1% | 2 |
| 播放页 经典 没歌词 | 104% | 66 | 11% | 3 |
| 播放页 封面沉浸 没歌词 | 112% | 28 | 18% | 3 |
| 播放页 唱片 没歌词 | 108% | 65 | 106% | 66 |
| 播放页 YT Music 没歌词 | 106% | 42 | 9% | 3 |
| 播放页 Spotify 没歌词 | 106% | 33 | 9% | 2 |
| 播放页 经典 逐行歌词 | 106% | 48 | 45% | 18 |
| 播放页 经典 逐字歌词 | 104% | 47 | 105% | 47 |
| 手机布局 播放页 Spotify | 87% | 66 | 5% | 3 |
| 桌面歌词 没歌词 | 13% | 66 | 2% | 0 |
| 桌面歌词 逐行 | 18% | 66 | 21% | 66 |
| 桌面歌词 逐字 | 15% | 66 | 13% | 55 |
| 桌面歌词 逐行 关逐字高亮 | 16% | 66 | 4% | 5 |

唱片播放页的大唱片、逐行 / 逐字扫光和私人 FM 的红点本来就在动，每动一下整个窗口都要重画，所以还高。`PlaybackIdleTest` 守着：主页播放时每秒重画超过 5 次就报错。

### 没用上显卡时的私人 FM（2026-12-28，Linux，软件渲染）

- **改前**：`8f62d1b`；**改后**：整窗底色和光晕各存成一张图（`ui/components/PaintOnce.kt`），后两张封面只画露出来的右边，红点的帧数按原定的一秒 20 / 30 次封顶
- **条件和口径**同上一节，改前改后在同一台机器上先后跑；「有封面」用 1024×1024 的图，「跟拍」是 120 BPM
- 每重画一次，有封面时从 54 毫秒降到 8 毫秒：光晕的 19 段渐变原来占 26，浅色主题的整窗渐变占 10，三张封面占 11
- 只对软件渲染生效（设置里开了，或显卡驱动用不了自动退回来）；有显卡时照旧直接画，占用要在真机上另测

| 场景 | 改前 CPU | 改前重画 | 改后 CPU | 改后重画 |
| --- | --- | --- | --- | --- |
| 私人 FM | 74% | 15 | 14% | 23 |
| 私人 FM 有封面 | 78% | 13 | 22% | 21 |
| 私人 FM 有封面 跟拍 | 101% | 18 | 46% | 50 |
| 主页 播放 | 9% | 4 | 5% | 4 |
| 手机布局 NEKOPLAY 主页 | 3% | 3 | 1% | 3 |

改前一帧太慢，红点来不及画够次数；改后画够了，所以重画次数反而多了。`FmSoftRenderTest` 逐像素比存图和直接画，差超过 2 级（满级 255）就报错。

## 2. 代码结构基准（`shared/src`）

| 指标 | 基线（0.6.0 前） | 0.6.0 目标 |
| --- | --- | --- |
| 共享 `.kt` 文件数 / 总行数 | 38 文件 / 8,610 行 | 按 `core / data / player / ui` 单向分层 |
| 超过 400 行的文件数 | **6 个**（`Screens` 880 / `People` 792 / `Player` 759 / `Ui` 562 / `Root` 468 / `Wide` 407） | **0 个**（单文件 ≤ 400 行） |
| 逻辑文件混写 `@Composable` | 7 个核心逻辑文件（`Backup` / `Features` / `Debug` / `Dav` / `Download` / `Stats` / `LocalMusic`）+ `Fx` / `Sleep` / `DeskLyric` 等 | **0 个**（全部迁至 `ui/`） |
| 全局 `object` 单例数 | 49 个 | 核心有状态服务收进 `AppGraph` |
| 反向依赖（`core/data/player → ui`） | 待分包后由 `ArchTest` 精确计数 | **0 处**（CI 守门） |

## 3. Windows / Linux / Android / iOS 基准

> 待在对应真机或 CI 跑完同一剧本后补充。
