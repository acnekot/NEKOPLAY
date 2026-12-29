# 架构说明

## 总体

NEKOPLAY 是一份 Kotlin + Compose Multiplatform 代码运行在三大平台（Desktop / Android / iOS）：

```
            ┌─────────── shared/src（共用代码，建议单文件 ≤ 400 行）───────┐
            │  根布局 Root.kt    服务组装 AppGraph.kt    平台接口 Plat.kt  │
            │  核心依赖    Engine ──► Store ──► SourceApi ──► Plugins      │
            └───────────────────────────▲──────────────────────────────────┘
                                        │ PlatImpl
            ┌───────────────┬───────────┴───────┬──────────────────────────┐
            │ app（安卓）     │ desktop（桌面）     │ ios（iOS）               │
            │ ExoPlayer     │ libmpv            │ AVPlayer / CarPlay       │
            │ WebView       │ 扫码 / Cookie      │ WKWebView                │
            └───────────────┴───────────────────┴──────────────────────────┘
```

`shared/src` 以源码目录形式参与三端联合编译；iOS 缺失的最小 JVM 兼容层在 `ios/src/iosArm64Main` 补齐。每次提交均由 `./gradlew archCheck` 强制校验 **0 反向 UI 依赖**，共享 `.kt` 文件超过 400 行时给出提示。

## 分层职责

`shared/src/cc/catsuki/nekoplay/` 按职责分目录。移入子目录的文件保留 `package cc.catsuki.nekoplay`，三端继续用原来的包名引用它们。

| 目录 | 职责 | 代表文件或子目录 |
|---|---|---|
| 根目录 | 版本号、根布局、服务组装、平台接口 | `Version.kt`、`Root.kt`、`AppGraph.kt`、`Plat.kt` |
| `core/` | 通用工具、功能开关、更新与诊断 | `Hash.kt`、`Features.kt`、`Updater.kt`、`Perf.kt`、`Debug.kt` |
| `i18n/` | 多语言支持和翻译词典 | `I18n.kt`、`I18nDict.kt` |
| `data/` | 音源调用、数据存储、本地库、WebDAV、下载、统计、年度总结与备份 | `SourceApi.kt`、`Store.kt`、`LocalLib.kt`、`Dav.kt`、`Download.kt`、`Stats.kt`、`Recap.kt`、`Backup.kt` |
| `player/` | 播放引擎、队列、效果器、定时关闭与歌词处理 | `Engine.kt`、`EngineQueue.kt`、`Fx.kt`、`Sleep.kt`、`Lrc.kt` |
| `plugin/` | QuickJS 插件引擎、宿主接口、权限与订阅 | `Plugin.kt`、`Plugins.kt`、`PluginBridge.kt`、`PluginPerms.kt`、`PluginSubs.kt` |
| `remote/` | 投放、远程控制与跨设备接力 | `LanCast.kt`、`RemoteSession.kt`、`HandoffTx.kt` |
| `meters/` | 音频信号处理和仪表显示 | `MeterDsp.kt`、`MeterViews.kt` |
| `mix/` | 节拍分析和混音 | `BeatGrid.kt`、`MixPlanner.kt`、`MixDsp.kt` |
| `skin/` | 皮肤存储和编辑 | `SkinStore.kt`、`SkinStudioScreen.kt` |
| `ui/` | 导航、动效、播放界面、桌面歌词和各页面 | `RootNav.kt`、`Motion.kt`、`EngineScrub.kt`、`DeskLyric.kt`、`components/`、`player/`、`screens/`、`settings/` |

`desktop/build.gradle.kts` 中的 `archCheck` 检查核心单例的单向依赖。需要反向通知时，`AppGraph.wireCore()` 负责接好回调。界面层包括 `ui/`、`skin/`、根目录的 `Plat.kt` 和 `Root.kt`，以及 `meters/` 里在 `uiFiles` 登记的四个界面文件。其余共用文件默认接受界面依赖检查。

## 插件体系（Plugin API v3）

- 原则：新功能默认做成插件；本体只提供稳定的通用能力（播放控制、曲库读取、界面请求、定时器、入口 / 菜单挂载点、页面控件），能力名登记在 `PluginFeatures`（生成 `docs/plugin-features.json`），只增不减，插件用 `nk.host.has()` 探测。
- 插件里返回 Promise 的接口走 `PluginOps` 操作表：一行写清操作名、需要的权限和处理函数，再在 `PluginBase.prelude` 里包一层 JS；`PluginOpsTest` 检查两边对得上、权限名都存在。

- 本体不内置任何在线音源，官方插件托管于独立 MIT 仓库 `acnekot/NEKOPLAY_PLUGINS`。
- 划分四大插件类型：`source`（音源）、`feature`（功能槽位，如 `coverflow` / `scrub`）、`page`（声明式原生页）、`motion`（外置动效引擎，如瀑布入场与长留尾缓动）。
- 权限守门：声明 `@permissions` 的非音源插件未包含 `network` 时自动拦截 `nk.http`。
- 并发调度：`JsSource` 内建事件循环，慢速网络请求在 QuickJS 锁外异步并发执行；`Plugins` 使用单一托管 `SupervisorJob` 作用域并对并发刷新去重。
- 详细接口规范见 [plugin-api.md](plugin-api.md)。

## 功能开关集群（`Features`）

全部内置可选模块统一对齐为 5 大关联集群（支持「关联集群」一键总控与「单功能」精细开关，并在功能管理页同步总控外置功能插件）：
1. **曲库与存储**：本地音乐 / WebDAV 音乐 / 本地下载
2. **音频增强**：效果器与均衡器（按平台 `supportsFx` 门控） / 外部音频插件宿主（桌面）
3. **播放与歌词**：桌面歌词（桌面） / 通知栏歌词（移动） / 歌词偏移 / 歌词卡片 / 定时关闭
4. **外观与动效**：自定义背景 / 动态取色 / 动效与曲线
5. **数据与扩展**：听歌统计 / WebDAV 备份 / 侧拉模式（桌面） / Discord 状态（桌面）

## 尝鲜功能（`Labs`）

设置 → 尝鲜功能 放还在试的功能，每个单独开关，默认全关，关着时不露出任何入口；一项都没有时设置首页不显示这一行。

- 本体的功能：在 `core/Labs.kt` 的 `ALL` 加一行（靠音源插件的写上 `cap`），用到的地方判断 `Labs.on(id)`，名字的英日译文放 `i18n/I18nLabsDict.kt`。
- 功能自己的小选项写在 `opts` 里，功能打开时才列在它下面，同样默认关；用到的地方判断 `Labs.on(选项 id)`，功能关着时一律是关，也不计入设置首页的数字。
- 插件的功能：在注册对象里写 `settings: [{ section: 'labs', key, type: 'switch', title, default: false }]`，开关自动出现，不用改本体；头注释加 `@labs true`，没装的人在这一页也能看到、点了去安装。

## 数据与可靠性

- 所有高频 JSON 状态文件（`stats.json`、`locallib.json`、`store` 缓存、插件脚本）统一使用 `File.writeTextAtomic()`（同目录 `.tmp` + 原子替换）防止强杀损坏。
- 备份支持可选口令 AES-256-CBC + MAC 完整性校验加密，涵盖设置、主题、统计、本机曲库、插件脚本与可选凭证。

- 资料缓存（`data/InfoCache.kt`）：音源插件只读接口的返回原文按「音源 / 接口 + 参数」存在 `files/cache/info/`，`InfoCache.saved { 平时联网的那段代码 }` 用存下的原文走同一套解析。页面用 `rememberPageData`（先显示存下的、后台刷新、失败自动再试）或 `PagedList`（翻页列表）。新增只读接口要缓存时，把名字加进 `InfoCache.READ`；属于登录账号自己的再加进 `PERSONAL`。登录、播放地址、私信、评论、搜索不进这份缓存。
- 数据缓存一共 2 GB（`Covers.TOTAL`）：歌曲 1 GB（安卓、iOS），其余给图片。

## 构建与质量守门

- `.github/workflows/check.yml`：每次推送与 PR 自动执行 `archCheck`、桌面单测、Android 与 iOS 三端编译校验。
- 官方插件在真实运行环境里的检查（`PluginRepoTest`）：`check.yml` 会拉官方插件仓，把每个插件装进 QuickJS 跑一遍——装得上、跑得起来、音源导出了接口、浮窗 `layout(ctx)` 在播放中和空闲两种状态下都算得出合法节点树、`nk.host.has()` 探测的能力名本体认得、声明的权限本体认得。本体改动把官方插件弄坏时在这里就会红；插件仓的 CI 也会拉本体跑同一个测试。本地跑：`NEKOPLAY_PLUGINS_DIR=../NEKOPLAY_PLUGINS ./gradlew test --tests '*PluginRepoTest*'`（在 `desktop/` 下；不设时自动找本体仓库旁边的插件仓，找不到就跳过）。
- `.github/workflows/build.yml`：支持全平台标签发版、按平台勾选的 `workflow_dispatch` 预发布构建，推 `main` 时自动打 Canary（先发后测；放在固定的 Release `canary` 里，由 `.github/scripts/canary.py` 维护，测试结果由 `canary-check.yml` 写回）。`nightly.yml` 每晚跑完全量测试再调用它发 nightly。桌面端的打包步骤在 `desktop.yml`；nightly 的 Apple 芯片 Mac 包由 `mac-arm.yml` 在发布后补进同一版。
