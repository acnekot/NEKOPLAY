# 贡献指南

用 AI 写代码时，先让它读 [AGENTS.md](AGENTS.md)。

## 环境

- JDK 21
- Android SDK（compileSdk 37），用于安卓模块
- macOS + Xcode，只有编 iOS 时需要
- Node.js 和 Python 3，用于检查插件脚本和生成订阅列表

## 目录

```
shared/src/cc/catsuki/nekoplay/   三端共用的代码
  根目录    Version.kt（版本号）、Root.kt（根布局）、AppGraph.kt（服务组装）、Plat.kt（平台接口）
  core/     调试、性能、功能开关、网络、检查更新
  i18n/     多语言支持和翻译词典
  data/     音源调用、数据存储、本地库、WebDAV、下载、统计、备份
  player/   播放引擎、队列、音频输出、效果器、歌词处理
  plugin/   插件引擎、宿主接口、权限、订阅
  remote/   投放、远程控制、跨设备接力
  meters/   音频仪表的信号处理和界面
  mix/      节拍分析、混音规划和处理
  skin/     皮肤、皮肤编辑器
  ui/       导航、通用组件、各页面、桌面歌词、插件界面
jvm/        用到 iOS 没有的 JVM 类的代码，安卓和桌面一起编译（增量更新的拼装）
app/        安卓壳（ExoPlayer、通知、WebView）
desktop/    桌面壳（Compose Desktop、libmpv、WebView2 / JavaFX）和单元测试
ios/        iOS 壳（AVPlayer、iOS 缺的 JVM 类的替代实现）
docs/       插件接口、架构说明
```

按职责分目录，移入子目录的文件仍用 `package cc.catsuki.nekoplay`。更详细的模块关系见 [docs/architecture.md](docs/architecture.md)。

## 分支

| 分支 | 用途 |
|---|---|
| `main` | 主线，随时可以打包；Canary 和 Nightly 从这里出 |
| 功能分支 | 从 `main` 拉出来，名字写清楚做什么，比如 `feat/visualizer`、`fix/qq-login`；做完提 PR 合回 `main` |
| `PLUGIN` | 历史分支，目前和 `main` 保持一致 |
| `DEV` | 历史分支，不再更新 |

不要直接往 `main` 推没编译过的代码；改动大的功能先开分支。

## 提交说明

一行标题说清楚改了什么，必要时空一行再写细节。用中文，格式：

```
范围：做了什么

- 细节 1
- 细节 2
```

范围用模块或功能名，比如 `QQ 音乐插件 1.2.1：…`、`播放页：…`、`CI：…`。一次提交只做一件事，重组目录、格式化这类大改动单独提交。

## 提交前检查

```bash
# 桌面编译 + 单元测试 + 代码风格（shared 跟着桌面模块一起编译）
cd desktop && ./gradlew compileKotlin test ktlintCheck

# 安卓编译
./gradlew :app:compileReleaseKotlin

# iOS 编译（只能在 macOS 上，CI 打包时会编）
cd ios && ./gradlew compileKotlinIosArm64
```

推送后 GitHub Actions 的「检查」工作流会在 Linux 上自动跑上面除 iOS 外的检查。

代码风格不对时，`./gradlew ktlintFormat` 能自动修好大部分；规则在 `.editorconfig`。

## 代码约定

- 平台相关的能力放进共用代码根目录 `Plat.kt` 的 `PlatImpl` 接口，由三个壳各自实现。共用代码里不要直接写某个平台的 API
- 共用代码也会在 iOS 上编译，iOS 没有的 JVM 类在 `ios/src/iosArm64Main` 里有替代实现。用新的 JVM 类之前先确认 iOS 那边有没有
- 共用代码里不要通配导入 `kotlinx.coroutines.*`：iOS 上 `Dispatchers.IO` 是根包补的，会撞名
- 新增的纯逻辑（解析、计算、协议）写单元测试，放在 `desktop/src/test/kotlin`
- 注释写「为什么」，不写「做了什么」

## 插件

- 接口文档：[docs/plugin-api.md](docs/plugin-api.md)
- 官方插件在独立仓库 [acnekot/NEKOPLAY_PLUGINS](https://github.com/acnekot/NEKOPLAY_PLUGINS)：改了插件要升 `@version`，然后在那边运行 `python3 gen-index.py` 更新 `index.json`（CI 会检查两者是否一致）
- 插件里不要放账号、密钥；登录信息用 `nk.store` 存在用户本机

## 代码规范检查（`archCheck`）

提交前在 `desktop/` 下运行 `./gradlew archCheck test`，CI 也会跑同样的检查：

- `shared/src` 里每个 `.kt` 文件超过 400 行时提示拆分，不阻断构建，核心层（`Engine` / `Plugins` / `Store` 等）不能依赖界面代码
- **单行不超过 200 字符**、**`T("…")` 里的中文要包 `tr()`**：存量记在 `shared/arch-baseline.txt`，每个文件的数量只能减少不能增加；清理了存量后运行 `./gradlew archBaseline` 更新基线

## 版本和发布

1. 改 `shared/src/cc/catsuki/nekoplay/Version.kt` 里的 `APP_VERSION`
2. 把 `CHANGELOG.md` 的「未发布」改成版本号和日期
3. 提交后打标签并推送：`git tag v0.6.0 && git push origin v0.6.0`
4. 「打包全部版本」工作流会自动打包并发布 GitHub Release，软件里「Beta」频道就能检测到

### 构建版本号

`APP_VERSION` 是对外的版本号；每个包另外写着一个构建版本号 `日期.当天第几个`（北京时间）加频道，应用里平时不显示，查问题时用来对上是哪天的哪一份包。

- 「打包全部版本」在打包前定好（`.github/scripts/canary.py build-number`），用环境变量 `NEKOPLAY_BUILD`（如 `canary.20261228.3`）传给每个平台，写进 `BuildMeta.BUILD`
- Canary 和 Nightly 的跟发布页上的编号一样；Beta 的标签没有日期，按当天已经发过几个带版本号的发布往下数，写在 Release 说明末尾的 `<!-- build … -->` 里（网页上看不到），给这一版补包时从那里读，**改说明时别删**
- 自己编译的只有当天日期，显示「本地构建」；只打包不发布的显示「未发布」
- 安卓的 `versionCode`、安装包的版本和检查更新都只看 `APP_VERSION`，不受它影响

### 安卓的增量包

打包时给前几版各生成一份增量包（`.github/scripts/patch.py`），应用内升级只下它，和本机装着的安装包拼出这次的完整安装包，核对过 SHA-256 和签名才装。

- 放在同一个 Release 里，文件名是 `<安装包名>.from-<旧安装包 SHA-256 前 12 位>.patch`，手动安装用不到
- 这一步失败不影响发布；应用找不到对应的增量包、拼不出来或核对不上，都会改下完整的包
- Canary 只有最新两版带增量包，更旧的由 `canary.py sync` 清掉
- 改格式时要换掉开头的 `NKPATCH1`，老版本的应用认不出就去下完整的包。`desktop/src/test/resources/patch/` 里的样本用 `python3 .github/scripts/test_patch.py sample desktop/src/test/resources/patch` 重新生成

### 更新日志怎么写

软件更新页把更新日志按 `+` 新增、`-` 去掉（划掉）、`~` 改动、`*` 修复一行一条列出来，只认下面的格式：

- `CHANGELOG.md` 每一节用这几个小标题：`### 新增`、`### 移除`、`### 改进`、`### 变更`、`### 修复`。放在「新增」「移除」「修复」下面的分别记成 `+`、`-`、`*`，其余都算 `~`；真的把功能去掉了才放「移除」
- 每条用 `- ` 开头，第一句说清楚变了什么（页面上只显示第一句，超过 56 个字时停在冒号），细节放后面
- 每个用户能感知的改动都写进「未发布」：Canary 和 Nightly 的摘要也从这里来，没写的只会显示提交标题
- 合并后的提交标题（一般就是 PR 标题）以「新增」「加」开头算新增，「去掉：」「移除：」开头算去掉，「修」开头算修复

另外两个更新源是自动的：

- **Canary（先发后测）**：每个 PR 合并进 `main` 就打一份，不等测试；`check.yml` 跑完后 `canary-check.yml` 把结果写回去。只改文档、测试的合并不打，**合并提交里带 `[skip ci]` 的也不会打**。连着合几个 PR 时各打各的，互不取消
- **Nightly**：`nightly.yml` 每晚 23:00（北京时间）先跑全量测试，通过了才打包发布；没通过这次运行显示失败，不发。上一个 nightly 之后应用没有改动就跳过。随时可以在 Actions 里手动运行它；想跳过测试直接打，就手动运行「打包全部版本」，勾选发布并填 `v版本号-nightly.日期.序号`

Canary 的包都放在同一个 Release（标签 `canary`）里，只留最近 8 版，应用读里面的 `canary.json`。**不要给它单独建 `v…-canary.…` 标签，也不要把这个 Release 改成 Pre-release 或 Latest**：老版本的应用把所有预发布都当 Nightly，把 Latest 当 Beta，会收到没测过的包。细节见 `.github/scripts/canary.py` 开头。

Canary 同样不等 Apple 芯片 Mac 的包：其他平台先发，打好后补进同一版。没排上机器时自动再排，最多 2 次；还是没有时，在 Actions 里打开那次「打包全部版本」，点「Re-run failed jobs」就会补进原来那一版，不会多发一版。

nightly 不等 Apple 芯片 Mac 的包（GitHub 的机器常常排不到）：

1. 其他平台打好就发布
2. 发布后自动运行「补 Apple 芯片 Mac 的包」（`mac-arm.yml`），打好后把 arm64 的 dmg 和免安装 zip 连同签名补进同一个 Release，并更新 `SHA256SUMS`，已经发布的包不动
3. 没排上机器时自动再排，最多 2 次；还是没有就空着，要补的话在 Actions 里手动运行这个工作流，「Use workflow from」选那个版本的标签

带版本号的发布（Beta）仍然等所有平台都有结果才发布，不会自动补；缺 Apple 芯片 Mac 的包时可以用上面的办法手动补。

## Microsoft Store 版

商店版与直装版是同一份代码，打包时用环境变量 `NEKOPLAY_CHANNEL=store` 切换渠道（见 `shared/src/cc/catsuki/nekoplay/core/Edition.kt`）：

- 首次启动**不默认订阅任何插件源**，由用户自行添加；不内置任何音源插件
- 关闭应用内检查更新，设置页显示「由 Microsoft Store 自动更新」
- 「打包全部版本」工作流在 Windows 上会额外产出 `store-msix` 构建产物（`NEKOPLAY-store-x64.msix`，未签名，上传 Partner Center 后由微软签名），**不会**进入 GitHub Release
- MSIX 身份信息在仓库 **Variables**（不是 Secrets）里配置，值取自 Partner Center → 产品管理 → 产品标识：
  - `MSSTORE_IDENTITY_NAME`：Package/Identity/Name
  - `MSSTORE_PUBLISHER`：Package/Identity/Publisher（形如 `CN=XXXXXXXX-XXXX-…`）
  - `MSSTORE_PUBLISHER_DISPLAY`：Package/Properties/PublisherDisplayName
  - 未配置时用占位身份打包，只能验证结构，不能上传
- 商店要求版本号单调递增：MSIX 版本为 `1.次版本.修订.0`（与 msi / exe 相同），同一版本号只能提交一次，因此只用正式版提交商店
- 隐私政策页面：`docs/privacy.html`（官网 `/privacy.html`），设置 → 关于 中有入口

## 安全

- 不要提交 `*.keystore`、`*.jks`、`local.properties` 等密钥和本机配置（`.gitignore` 已经排除）
- 安卓正式签名用仓库 Secrets（`ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASS` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASS`），见 `.github/workflows/build.yml`
  - 缺少密钥时打包直接失败；打包后会校验 APK 证书 SHA-256 指纹必须是 `e1b0261b…87ea9d`（完整值见工作流），防止误用每次都不同的 debug 签名导致用户无法覆盖升级
  - 密钥库原件只保存在维护者本机并离线备份，**丢失后将永远无法发布可覆盖升级的安卓版本**，切勿提交到仓库
