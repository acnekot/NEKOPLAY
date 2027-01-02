# AGENTS.md：给接手 NEKOPLAY 的 AI 看的规范

Claude、Gemini、Codex 等写代码的 AI 都按这份来。`CLAUDE.md` 和 `GEMINI.md` 只是指向这里，**规则只改这一份**。
细节以 [CONTRIBUTING.md](CONTRIBUTING.md)、[docs/architecture.md](docs/architecture.md) 和 `.github/workflows/` 为准；这里写的是最常用的和容易踩的。

## 这是什么

- NEKOPLAY：Kotlin + Compose Multiplatform 写的本地音乐播放器，安卓 / Windows / macOS / Linux / iOS 共用一套界面
- 本体**不内置任何在线音源**。在线音源和功能扩展都是 JS 插件，在独立仓库 [acnekot/NEKOPLAY_PLUGINS](https://github.com/acnekot/NEKOPLAY_PLUGINS)，本仓库没有 `plugins/` 目录
- 和维护者沟通、提交说明、PR 标题和描述、`CHANGELOG.md` 都用**简体中文**

## 目录

```
shared/src/cc/catsuki/nekoplay/   三端共用代码（package 一律是 cc.catsuki.nekoplay）
  Version.kt  APP_VERSION，版本号只在这里改
  Plat.kt     平台接口 PlatImpl，三个壳各自实现
  core/ i18n/ data/ player/ plugin/ remote/ meters/ mix/ skin/ ui/
jvm/        安卓和桌面共用、iOS 没有的 JVM 代码
app/        安卓壳（ExoPlayer、通知、WebView）
desktop/    桌面壳（Compose Desktop、libmpv），单元测试也在这里：desktop/src/test/kotlin
ios/        iOS 壳（AVPlayer；iOS 缺的 JVM 类的替代实现在 ios/src/iosArm64Main）
docs/       插件接口（plugin-api*.md、plugin-features.json）、架构、测试说明
.github/    检查、打包、Canary、Nightly 的工作流和脚本
```

各子目录的职责见 CONTRIBUTING.md「目录」一节。

## 环境和检查命令

JDK 21；安卓需要 Android SDK（compileSdk 37）。仓库根目录、`desktop/`、`ios/` 各有自己的 `gradlew`。

```bash
# 桌面编译 + 单测 + 架构检查 + 代码风格（shared 跟着桌面一起编译）
cd desktop && ./gradlew compileKotlin test archCheck ktlintCheck
# 代码风格不对时自动修
cd desktop && ./gradlew ktlintFormat
# 安卓编译（仓库根目录）
./gradlew :app:compileReleaseKotlin
# iOS 只编译不链接，Linux 上也能跑（ios/gradle.properties 开了 klib 跨编译）
cd ios && ./gradlew compileKotlinIosArm64
# 官方插件在真实运行环境里跑一遍（插件仓放在本仓库旁边）
cd desktop && NEKOPLAY_PLUGINS_DIR=../../NEKOPLAY_PLUGINS ./gradlew test --tests '*PluginRepoTest*'
```

CI（`.github/workflows/check.yml`）在每个 PR 和推 `main` 时跑：`style`（archCheck + ktlintCheck）、Linux 和 Windows 桌面单测各分 3 片、安卓编译、iOS 编译（在 Linux 上）。**这些全过才算检查通过。**

## 写代码的规矩

- 平台相关的能力放进 `Plat.kt` 的 `PlatImpl`，共用代码里不要直接写某个平台的 API
- 共用代码也在 iOS 上编译：用新的 JVM 类之前，先确认 `ios/src/iosArm64Main` 有没有替代实现
- 共用代码里不要 `import kotlinx.coroutines.*`：iOS 上 `Dispatchers.IO` 是根包补的，会撞名
- `archCheck` 的规则：`shared/src` 单个 `.kt` 超过 400 行会提示拆分；核心层（`Engine` / `Plugins` / `Store` 等）不能依赖界面代码；单行不超过 200 字符；`T("…")` 里的中文要包 `tr()`。存量记在 `shared/arch-baseline.txt`，只能减不能增，清理后在 `desktop/` 跑 `./gradlew archBaseline`
- 界面文字的英文、日文译文放进 `shared/src/cc/catsuki/nekoplay/i18n/` 里对应的词典
- 高频写的状态文件用 `File.writeTextAtomic()`，防止强杀写坏
- 新的纯逻辑（解析、计算、协议）写单元测试，放 `desktop/src/test/kotlin`
- 注释写「为什么」，不写「做了什么」
- 能做成插件的新功能先做成插件；本体给插件的新能力登记在 `PluginFeatures`（生成 `docs/plugin-features.json`），只增不减。还在试的功能放「尝鲜功能」（`core/Labs.kt`），默认关。细节见 docs/architecture.md

## 界面约定（维护者定的）

- 设置里新加的项**只放标题，不加副标题**
- 设置页的间距和分隔线不要改；首页图标保留
- 改了界面的 PR，在描述里附截图

## 分支、提交和 PR

- 从 `main` 拉分支，**一个改动一个 PR**，做完合回 `main`，不要直接推 `main`。`PLUGIN`、`DEV` 是历史分支，不用管
- PR 标题（也就是合并后的提交标题）：一句中文，说清楚用户能感觉到的变化，比如「点迷你播放条的切歌按钮不再同时打开播放页」。以「新增」「加」开头算新增，「去掉：」「移除：」开头算去掉，「修」开头算修复，更新页按这个分类
- PR 描述按 `.github/pull_request_template.md` 填：一两段话说清楚改了什么、为什么，关联的 issue 写「关联 #编号」
- 用户能感知的改动都写进 `CHANGELOG.md` 的「未发布」。小标题只用「新增 / 移除 / 改进 / 变更 / 修复」，每条用 `- ` 开头，第一句说清楚变了什么（更新页只显示第一句）。格式细节见 CONTRIBUTING.md「更新日志怎么写」
- 用 squash 合并，**检查全过才合**
- 不要提交 `*.keystore`、`*.jks`、`local.properties` 等密钥和本机文件

## 发布通道和版本号

- **Canary**：每个 PR 合进 `main` 就自动打一份，不等测试，测试结果由 `canary-check.yml` 写回。只改文档、测试的合并不打；**合并提交说明里带 `[skip ci]` 的也不打，`main` 上的检查同样跳过**，只想合不想出包时用它。Canary 不含 iOS。所有 Canary 都在标签 `canary` 的同一个 Release 里，**不要另建 `v…-canary.…` 标签，也不要把它改成 Pre-release 或 Latest**
- **Nightly**：`nightly.yml` 每晚 23:00（北京时间）先跑全量测试，过了才打包发布；上一个 nightly 之后没改动就跳过。不打 iOS
- **Beta**：改 `Version.kt` 的 `APP_VERSION`，把 CHANGELOG 的「未发布」改成版本号和日期，再推 `v版本号` 标签，「打包全部版本」（`build.yml`）打全平台（含 iOS）并发 Release
- Apple 芯片 Mac 的包常排不到机器：Canary 和 Nightly 先发其他平台，`mac-arm.yml` 之后补进同一版
- 构建版本号形如 `canary.20261228.3`（北京时间日期 + 当天第几个），由 `.github/scripts/canary.py build-number` 定，写进 `BuildMeta.BUILD`；在应用 设置 → 关于 点版本号能看到。Beta 的构建版本号写在 Release 说明末尾的 `<!-- build … -->` 里，改说明时别删
- 发版、打标签、改 Release，都要维护者说了才做

## Issue 和公开评论

- 看完 issue 先起草回复给维护者看，**维护者同意后才发**；草稿给出后，代码可以同时开工
- 在 GitHub 上发的任何评论、review 都要维护者先点头。草稿里不用感叹号

## 不碰的东西

- 网易云的会员支付接口
- 用共享 Cookie 之类的办法解锁会员（VIP）内容。插件只按服务对用户本人账号开放的权限取内容，不破解、不绕过付费、会员和试听限制（见 README「插件」一节）
- 参考 AGPL 等开源项目时只参考功能，不抄代码
- 安卓签名密钥和仓库 Secrets（见 CONTRIBUTING.md「安全」）
