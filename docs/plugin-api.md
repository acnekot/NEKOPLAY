# NEKOPLAY 插件接口（Plugin API v3）

NEKOPLAY 本体完全中立，不内置任何在线音源与重型特色扩展。**新功能默认用插件实现**：本体只提供稳定、通用的积木（播放控制、曲库读取、界面请求、定时器、入口与菜单挂载点、页面控件），只有确实需要原生能力的功能才改本体。在线音源、功能扩展、声明式页面与特色动效引擎均以 **JS 插件** 形式运行在跨端内置的 QuickJS 环境中（Android / Windows / macOS / Linux / iOS 一致），通过宿主注入的 `nk` 对象与系统交互。

---

## 插件类型（`@type`）

| `@type` | 注册入口 | 定位与职责 |
|---|---|---|
| `source`（默认） | `nk.register({...})` | 音源插件：曲库、搜索、取流、歌词、评论、歌单、登录等 |
| `feature` | `nk.registerFeature({...})` | 功能插件：槽位扩展（如 `@feature coverflow`、`@feature scrub`）、生命周期钩子、歌词后处理、热更新 `config()` |
| `page` | `nk.registerPage({...})` | 声明式页面插件：导出 `render(ctx)` 与 `onAction(action, payload)`，由原生 Compose 五端渲染 |
| `motion` | `nk.registerMotion({...})` | 动效引擎插件：导出 `profile()` 声明解析缓动曲线、通道时长与列表瀑布入场参数（多动效插件互斥生效） |

---

## 文件头元数据

脚本开头注释声明元数据，`@id` 必填（仅允许字母、数字、`_`、`-`），同 id 再次导入覆盖旧版本：

```js
// @id demo_plugin
// @name 示例插件
// @type feature
// @feature scrub
// @version 1.0.0
// @minHost 0.6.8
// @permissions player.control, storage
// @author 你的名字
// @desc 一句话说明
// @api 3                                    // 插件接口版本，新插件写 3
// @background true                          // 可选：常驻插件，App 启动时就运行（定时任务、后台记录）
// @hosts api.example.com, cdn.example.com   // 可选：只访问这些域名（及子域名），安装确认框会显示
// @search track,album,artist,playlist,user,lyric   // 仅 source 插件：支持的搜索类型
// @requires storage.secure, player.execute@2      // 可选：离了就没法用的本体能力（可带等级），缺了不让装
// @replaces demo_beta                       // 可选：已经并进这个音源的旧音源 id，见下
```

**多语言名字和简介（`meta.i18n`）**：`@name`、`@desc`、`@details` 后面可以加语言，界面按用户选的语言显示，依次找完整语言（`zh-TW`）→ 主语言（`zh`）→ 不带语言的原文。`@details` 是多行的，当前语言有就只用那一组。

```js
// @name 桌面歌词
// @name:en Desktop Lyrics
// @name:ja デスクトップ歌詞
// @desc 在桌面上显示当前歌词
// @desc:en Shows the current lyric line on your desktop
// @details 第一段介绍
// @details:en First paragraph
```

- 语言写法：`en`、`ja`、`zh`、`zh-TW`（大小写不限）。本体目前的界面语言是 `zh-CN`、`zh-TW`、`en`、`ja`。
- 旧版本体不认带冒号的键，会忽略这些行，照旧显示不带语言的原文；所以加上不会影响旧版本。
- 用 `nk.host.has('meta.i18n')` 可以判断本体是否支持（一般不需要：这是给界面看的）。

**接手旧插件（`plugins.replaces`）**：一个音源并进另一个时，新的写上 `// @replaces 旧插件id`（多个用逗号隔开）。

- 旧插件**没装或关着**时，用它存过的歌、歌单（`@旧插件id:编号`）改由新插件播放和取详情，编号原样传给新插件，所以两边要用同一套编号；首页来源选的是旧插件时也换成新的。旧插件还开着就照旧用它。
- 只管曲目归谁，不搬登录和设置。要搬的话由旧插件的最后一版在用户点了按钮后用 `nk.bus.send` 交过去，新插件核对 `from`。
- 订阅里的旧插件不再出现在「发现」和新手向导里，装着的照样能更新、有详情。`index.json` 的 `replaces` 由 `gen-index.py` 生成。
- 用 `nk.host.has('plugins.replaces')` 判断本体有没有这个能力；旧本体忽略这一行。

### 安全模型（v3 冻结）

插件是别人写的代码，本体的原则是：**能力给得足，但每一项都要用户知情、可以收回**。

**1. 权限 = 声明 ∩ 授予。** 插件在 `@permissions` 里声明要什么，用户授予了什么另外记在本机，两者都有才生效。用户可以在插件详情页逐项收回或重新授予，立即生效；被收回的能力调用时报错（`没有 xxx 权限`），插件可以用 `nk.perms.has('xxx')` 先判断再降级。

| 权限 | 风险 | 给什么 |
|---|---|---|
| `storage` | 低 | `nk.store`：插件自己的设置和缓存，与其它插件隔离 |
| `motion.profile` / `sensor.tilt` / `ui.sidebar` | 低 | 动效、重力感应、临时收起侧栏 |
| `network` | 中 | `nk.http` 访问公网；可用 `@hosts` 限定域名 |
| `player.read` | 中 | 播放状态、队列，以及 `onTrackChange` / `onPlayState` 事件 |
| `player.control` | 中 | 播放控制（包含 `player.read`） |
| `library.read` | 中 | 歌单、喜欢、最近播放，以及 `onLikeChange` 事件 |
| `lyric` | 中 | `transformLyric`：拿到歌词并修改 |
| `lan` | 高 | 访问本机 / 局域网地址（只要 `lan`、不要 `network` 也可以，适合只连自建服务器的插件）（`localhost`、`127.*`、`10.*`、`172.16–31.*`、`192.168.*`、`169.254.*`、`100.64–127.*`、`*.local`、`*.lan` 等）；也管 `nk.lan.discover` 搜索局域网设备 |
| `lan.serve` | 高 | `nk.lan.serve`：把本地、已下载或在线的歌临时放到局域网地址上，让音箱、电视来拉取（投放用，桌面端 0.7.1+；在线歌要有 `lan.serveOnline`） |

**2. 安装和更新时确认。** 低风险权限装上就给；中 / 高风险权限在安装前弹窗列出，用户可以逐项取消。更新时只对**新增**的中高风险权限再问一次，用户收回过的权限更新后不会自己回来；「全部更新」只自动更新不需要新权限的插件。插件既能读听歌数据又能联网时，确认框会单独提醒。不是从订阅安装的插件（网址、文件）额外提示来源无法核对。

**3. 网络守门（每一跳都查）。** 只允许 `http` / `https`；访问公网需要 `network`，本机 / 局域网地址需要 `lan`（两者各管各的）；声明了 `@hosts a.com, b.org` 时只能访问这些域名及其子域名（本机 / 局域网地址仍由 `lan` 决定）。重定向由本体逐跳跟随（最多 8 次），每个新地址都重新检查，重定向到另一个站点（注册域名不同）时不带 `Authorization` / `Cookie`，同一站点的子域名之间保留。本体只看地址字面，不做 DNS 解析。

**4. 事件也要权限。** 没有对应权限的插件收不到 `onTrackChange` / `onPlayState`（`player.read`）、`onLikeChange`（`library.read`），也不会进入歌词处理管道（`lyric`）。

**5. 界面不能被后台插件劫持。** `nk.ui.open` 和 `nk.ui.copy` 只在用户正在看这个插件的页面时生效；`nk.ui.openUrl` 一定先弹窗问用户。插件的页面只能用本体提供的原生控件，不能执行网页代码。

**6. 沙箱与资源上限。**

| 项目 | 上限 |
|---|---|
| 单次方法调用 | 60 秒（`myPlaylists` / `playlist` / `cloud` / `transformLyric` 120 秒，`login*` 180 秒） |
| 同步代码连续运行 | 8 秒，超过视为死循环，打断并停止插件 |
| JS 内存 | 每个插件 256MB |
| 同时进行的网络请求 | 每个插件 8 个，多的排队 |
| `nk.http` 响应 | 文本 8MB，`binary: true` 32MB |
| `nk.store` | 键 ≤ 200 字符，单个值 ≤ 1MB |
| 定时器 | 每个插件 32 个；间隔 ≥ 50ms |

插件之间互相隔离：各自独立的 JS 环境、独立的存储，没有插件间调用。插件不能读写文件、不能读剪贴板、不能执行原生代码。

**7. 订阅校验。** 订阅清单里的 `sha256` 是脚本的 SHA-256；本体下载后核对，对不上拒绝安装（防止镜像被篡改或未同步）。官方订阅由 `gen-index.py` 自动生成。

**旧版兼容**：`@api 1` 脚本中，音源插件或没写 `@permissions` 的脚本视为声明了 `network` 和 `lan`；`@api 2` 起必须显式声明。老版本装的插件第一次运行时按「声明的都已授予」迁移。

## 接口版本与兼容规则（v3 冻结）

**Plugin API v3 已冻结**：下面列出的元数据、注册对象字段、`nk.*` 接口、页面控件、权限名和返回值格式，含义不再改变、不会删除。之后只会**新增**能力（在 `nk.host.features` 里多一个名字），旧插件不用改。真有不兼容的改动时会出 `@api 4`，`@api 3` 插件继续按本文档运行。


| 规则 | 说明 |
|---|---|
| `@api` | 插件用到的接口版本。高于本体支持的版本时，本体拒绝导入并提示更新；订阅里的插件显示「需要更新 NEKOPLAY」 |
| `@minHost` | 插件要求的最低本体版本，和 `@api` 同时检查 |
| 只增不减 | 同一个大版本内，本体只会新增能力，不会删除或改变已有能力的含义；旧插件不用改 |
| 能力探测 | 插件用 `nk.host.has('名字')` 判断本体有没有某个能力，没有就降级或提示，不要靠版本号猜 |
| 能力等级 | 同一个能力后来加了新用法时等级 +1：`nk.host.has('名字@2')` 要求至少 2 级，`nk.host.level('名字')` 返回等级（没有是 0）。见下方「能力等级与 `@requires`」 |
| `@requires` | 头注释列出离了就没法用的能力（可带等级），缺了本体拒绝安装并说明是要更新本体还是这台设备不支持 |

`nk.host.has` 可查询的能力名（新能力会继续往后加）。完整清单以 [`plugin-features.json`](plugin-features.json) 为准：`base` 是各平台都有的，`conditional` 是要看平台的（写了哪些平台会有、条件是什么），`snapshots` 是历史版本本体的能力。这份文件由本体代码生成，插件仓的冒烟测试直接读它。

音源的独立登录槽与仅在线取流见 [独立播放会话](plugin-source-sessions.md)。

| 分类 | 能力名 |
|---|---|
| 播放 | `player.read`、`player.control` |
| 曲库 | `library.read` |
| 界面 | `ui.toast`、`ui.open`、`ui.openUrl`、`ui.refresh`、`ui.float`（应用内悬浮窗）、`page.route` |
| 挂载点 | `entries.nav`、`entries.home`、`actions.track`、`menu.track`（菜单项定位 / 按来源显示 / 隐藏内置项） |
| 局域网 | `lan.serve`、`lan.discover`（只有桌面端有，见「局域网投放」） |
| 私信 | `account.messages`、`messages.image`、`messages.folders`（音源插件实现，见「私信」那几行）、`messages.compose`、`opens`，见 [插件底座接口](plugin-api-base.md) |
| 底座（多设备） | `player.snapshot`、`events.player`、`player.mode`、`player.resolveTrack`、`player.handoff`、`events.on`、`ui.confirm`、`ui.prompt`、`ui.choose`、`net.pair`、`net.session`、`backup.transport`、`credentials.sync`、`bus`、`player.items`、`player.execute`、`player.queues`、`player.handoffTx`、`player.localRefs`、`backup.snapshot`、`ui.qr`、`device.identity`、`events.lifecycle`、`player.remote`、`player.cast`、`accounts.migrate`、`storage.secure`（有系统密钥库时），见 [插件底座接口](plugin-api-base.md) |
| 事件 | `events.track`、`events.play`、`events.like` |
| 页面控件 | `nodes.switch`、`nodes.slider`、`nodes.select`、`nodes.input`、`nodes.image`、`nodes.item`、`nodes.progress`、`nodes.tracks`、`nodes.status`、`nodes.page`、`nodes.queue`、`nodes.bubble` |
| 其它 | `timer`、`lyric.transform`、`crypto.sha`、`crypto.hmac`、`ui.copy`、`net.hosts`、`perms.query`、`plugins.replaces` |

### 能力等级与 `@requires`（`features.levels`）

能力名只增不减，但同一个能力以后可能加新用法（新字段、新返回值、新选项）。这时本体把它的**等级**加 1，插件不用再等一个新名字：

```js
if (nk.host.has('player.execute@2')) { /* 用 2 级才有的写法 */ } else { /* 退回 1 级写法 */ }
nk.host.level('player.execute');   // 2；没有这个能力时是 0
```

- 没写等级的能力都是 1 级；`nk.host.has('名字')` 等同于 `has('名字@1')`。当前各能力的等级见 [`plugin-features.json`](plugin-features.json) 的 `levels`（没列出的是 1）。
- 旧版本体不认 `@` 写法，`has('名字@2')` 一律返回 `false`，正好走退回的分支。

离了某个能力就完全没法用的插件，在头注释里写 `@requires`，本体安装前就会检查：

```js
// @requires storage.secure, player.execute@2
```

- 缺了能力时本体拒绝安装：要求的能力本体不认得、或等级比本体高，提示「需要更新的 NEKOPLAY」；本体认得但这台设备没有（比如没有系统密钥库时的 `storage.secure`），提示「这台设备不支持」。订阅里的插件在详情页就会显示原因，不用下载。
- 只是「有更好、没有也能用」的能力不要写进 `@requires`，用 `nk.host.has()` 降级。
- 旧版本体忽略 `@requires`，插件里该探测的仍要探测。

### 什么时候需要改本体
- **用插件做**：新页面、设置页、工具、统计、和第三方服务对接、歌词处理、播放列表生成、菜单里的新动作、定时任务。
- **改本体**：需要新的原生能力（新的系统接口、音频处理、新的界面挂载点或控件）。改的时候按上面的规则加一个能力名，之后同类功能就都能用插件做了。

---

## 挂载点（API v3）

在注册对象里声明，本体启动插件后会记住，插件没在运行时入口也照常显示。

```js
nk.registerFeature({
  // 入口：出现在侧栏（手机在曲库页）或主页「发现」卡片里，点了打开插件页面
  entries: [{ id: 'later', title: '稍后再听', icon: 'clock', where: ['nav'], route: 'later' }],
  // 曲目菜单动作：列表长按（电脑上右键也一样）、播放页「更多」里多出一项，点了调 onAction(id, { track })
  actions: [
    { id: 'add', title: '稍后再听', after: 'queue' },              // 插到「加入播放队列」后面
    { id: 'tag', title: '查看本地标签', sources: ['local'] },       // 只对本地歌显示
  ],
  // 隐藏曲目菜单的内置项（宿主 0.7.1+，用 nk.host.has('menu.track') 判断）
  menu: { hide: ['vst'] },
  render(ctx) { /* ctx.route 是入口里的 route，默认等于入口 id */ },
  async onAction(action, payload) { /* … */ },
});
```

| 字段 | 说明 |
|---|---|
| `entries[].where` | `nav`（默认）：桌面 / 平板侧栏、手机曲库页；`home`：主页「发现」卡片 |
| `entries[].icon` | 内置图标名：`home` `library` `search` `radio` `chart` `disc` `heart` `clock` `moon` `cloud` `download` `user` `gear` `image` `comment` `queue` `play` `folder` `send` `plus`；也可以直接给一段图标路径数据（与内置图标同格式） |
| `entries[].sub` | 手机曲库里那一行的小字，不写时是插件名 |
| `entries[].route` | 打开页面时放进 `ctx.route`，一个插件可以有多个入口、各自对应不同页面 |
| `actions[].where` | 目前只有 `track`（默认） |
| `actions[].after` / `before` | 插到某个内置项后面 / 前面（id 见下表）；锚点不存在（被隐藏了、这首歌没有这一项）或不写时放到菜单最后。多个插件动作挂同一个锚点时按声明顺序排 |
| `actions[].sources` | 只对这些来源的歌显示：音源插件 id（如 `netease`），本地 / WebDAV 的歌是 `local`；不写都显示 |
| `actions[].danger` | `true` 时红字显示（删除类操作） |
| `entries[].visibleWhen` / `actions[].visibleWhen` | 条件成立才显示，写法和设置项的一样，比如 `'$store.together'`：插件自己的开关打开时才露出入口（宿主有 `entries.when`；旧本体忽略这一项，一直显示） |
| `menu.hide` | 要隐藏的内置项 id 列表；插件详情页会列出来，关掉插件就恢复 |

音源插件和功能插件都可以声明 `actions` / `menu`，点了都调插件自己的 `onAction(id, { track })`。

曲目菜单内置项 id（只增不减；有些项只在条件满足时出现）：

| id | 项 | id | 项 |
|---|---|---|---|
| `next` | 下一首播放 | `comments` | 查看评论 |
| `queue` | 加入播放队列 | `wiki` | 音乐百科（音源实现了 `songWiki`） |
| `like` | 喜欢 / 取消喜欢 | `card` | 歌词卡片 |
| `artist` | 歌手（每位歌手一项） | `offset` | 歌词偏移（正在播放的歌） |
| `album` | 专辑 | `effects` | 效果器 / 均衡器 |
| `addToPlaylist` | 添加到歌单 | `vst` | VST 插件 / 可视化仪 |
| `removeFromPlaylist` | 从这个歌单删除 | `similar` | 相似歌曲 |
| `download` / `deleteDownload` | 下载 / 删除下载 | `playlists` | 包含这首歌的歌单 |
| `quality` | 音质（只在播放页「更多」） | `style` | 播放页设置（只在播放页「更多」） |
| `sleep` | 定时关闭（只在播放页「更多」） | `playSettings` | 播放设置（只在播放页「更多」） |
| `mix` | 混音过渡（只在播放页「更多」，有下一首且设备支持时） | `pinTop` | 置顶（只在歌单里长按） |
| `manage` | 排序与多选（只在歌单里长按，进入歌单管理模式） | `lyricSource` | 歌词来源（有音源插件时） |
| `usbExclusive` | 独占 USB 通道（只在播放页「更多」，安卓） | `cloudUpload` | 上传到云盘（本机扫描到的歌，尝鲜功能打开时） |
| `dmShare` | 私信给好友（音源实现了 `shareMessage`，尝鲜功能里的「私信」打开时） | | |

播放页「更多」是分区面板：`addToPlaylist`、`download` 放在头部大按钮里（隐藏它们也会隐藏对应大按钮），列表里先排 `next` `queue` `artist` `album` `similar` `quality` `usbExclusive` `effects` `style` `mix` `sleep` `playSettings`，其余内置项按上表顺序跟在后面；插件的 `before` / `after` 以这个顺序为准。

长按菜单（电脑上右键也是它）的开头固定是 `next` `queue` `addToPlaylist` `artist` `album`，歌单里多出来的 `pinTop` `manage` 紧跟在后面，再往后是 `like` 和其它项。插件动作照样用 `before` / `after` 定位，不受顺序变化影响。

## 宿主能力（API v3）

| 接口 | 权限 | 说明 |
|---|---|---|
| `nk.player.state()` | `player.read` 或 `player.control` | `{ playing, loading, index, mode, position, queueSize, track }` |
| `nk.player.queue()` | `player.read` 或 `player.control` | 当前播放队列 |
| `nk.player.play()` / `pause()` / `toggle()` / `next()` / `prev()` / `seek(ms)` | `player.control` | 播放控制 |
| `nk.player.playTracks(tracks, start?, shuffle?)` | `player.control` | 用这些歌替换播放列表并开始播放 |
| `nk.player.enqueue(track, next?)` | `player.control` | 加入队列；`next: true` 时作为下一首 |
| `nk.library.playlists()` / `likedIds()` / `recent(n?)` | `library.read` | 歌单列表、喜欢的歌的 id、最近播放 |
| `nk.ui.toast(text)` | 无 | 弹一条提示 |
| `nk.ui.refresh()` | 无 | 让自己的页面重新 `render` |
| `nk.ui.open(target)` | 无 | 打开页面；只在用户正在看这个插件页面时生效，后台插件不能把用户带走 |
| `nk.ui.openUrl(url)` | 无 | 打开外部网址，本体会先弹窗问用户 |
| `nk.ui.copy(text)` | 无 | 复制到剪贴板；只在用户正在看这个插件页面时生效 |
| `nk.ui.float({ title, sub?, cover?, tone?, status?, open? })` | 无 | 应用内悬浮窗，浮在别的页面上；`nk.ui.float(null)` 收掉（`ui.float`，见下面「悬浮窗」） |
| `nk.crypto.sha1(data, enc?)` / `sha256(data, enc?)` / `hmac(alg, key, data, enc?)` | 无 | 摘要 / 签名，输出小写十六进制；`enc: 'base64'` 表示输入是 base64；`alg` 为 `sha1` / `sha256` |
| `nk.perms.has(name)` | 无 | 自己的某项权限是否生效（用户可能收回了） |
| `setTimeout` / `setInterval` / `clearTimeout` / `clearInterval` / `nk.sleep(ms)` | 无 | 定时器：间隔至少 50ms，每个插件最多 32 个；有定时器在跑时插件不会被空闲回收 |

| `nk.lan.serve(track, { peer?, accept? })` | `lan.serve` | 给一首本地、已下载或在线的歌开一个局域网地址，返回曲目对象加 `{ url, mime, size, ext }`，转过码时还有 `{ transcoded, from }`（见下面「局域网投放」） |
| `nk.lan.stop(url?)` | `lan.serve` | 收回一个地址；不给 `url` 收回自己开过的全部。返回收回了几个 |
| `nk.lan.stats(url)` | `lan.serve` | 接收端来取过几次：`{ hits, bytes }`（含 `HEAD`；在线歌不计 `bytes`）；地址已收回或不是自己开的返回 `null`（`lan.serve@2`） |
| `await nk.lan.discover({ st?, timeout? })` | `lan` | SSDP 搜索局域网设备，返回 `[{ location, st, usn, server }]` |

**曲目对象**：`{ id, title, artist, album, duration, cover, source }`。`id` 是本体里的 id，交回给本体时原样用；音源插件交给 `nk.player` 的曲目可以直接用自己的原始 id，本体会自动补上来源。

**打开目标**（`open` 返回值或 `nk.ui.open`）：`plugin:<id>`、`plugin:<id>/<route>`、`plugins`（插件中心）、`settings`、`coverflow`、`player`（播放页）、`search`。

**悬浮窗**（`nk.ui.float`，用 `nk.host.has('ui.float')` 判断）：正在进行的事（房间、同步、下载）离开页面后还想让用户看得到时用，不用申请权限，也不是系统悬浮窗，切到别的应用就看不到。
- 插件只给内容：`title` 一行大字、`cover` 小图、`tone` + `status` 状态灯和旁边的字（同 `status` 节点）、`sub` 灯后面的几个字；点了打开 `open`（只能是自己的页面，默认首页）。内容变了就整个再给一次。
- 位置由本体管：贴着左边或右边，用户能上下拖、能收起成一小条（收起后显示 `sub`，状态不正常时显示 `status`），位置和收没收起记在本机。
- 用户在看这个插件自己的页面、或者播放页开着时不显示。每个插件一个，同时只显示最后放上来的那个；插件停用、更新、卸载时自动收掉。

**局域网投放**（宿主 0.7.1+，只有桌面端，用 `nk.host.has('lan.serve')` 判断）：给 DLNA / UPnP 投放这类插件用，本体只管开地址和搜设备，让设备播放（AVTransport 之类）由插件自己用 `nk.http` 发（需要 `lan`）。
- `serve` 认本地歌（扫描到的本地音乐）和已下载的歌；WebDAV 上的歌会报错。格式按扩展名认：mp3、flac、m4a / mp4、aac、ogg / opus、wav、wma、ape。
- 没下载的在线歌（宿主有 `lan.serveOnline` 时）：本体用对应音源插件按当前音质取地址，接收端来拉时由本机代取再转过去。接收端只拿得到局域网地址，音源地址、请求头和登录信息都不出本机；音源地址过期时本体自己换新的。只有试听片段、取不到音频、格式不在上面的列表里时报错（`unsupported` / `network`），提示可以直接给用户看。在线歌的 `size` 拿不到时是 `-1`。音源插件不能投自己的在线歌。
- `accept`（`lan.serve@2`）写接收端收的类型，就是 DLNA `GetProtocolInfo` 返回的 `Sink` 里每项的第三段（如 `audio/mpeg`、`audio/L16;rate=44100;channels=2`）。原格式在里面（同一格式的不同写法、`*`、`audio/*` 都算）就原样给；不在里面时，宿主有 `lan.transcode` 就用本机播放内核整首转成设备收的格式再开地址，按 MP3、WAV、L16 的顺序挑，返回的 `mime` / `ext` 是转好的格式，`transcoded` 是 `mp3` / `wav` / `l16`，`from` 是原来的扩展名。转码要几秒到几十秒，调用前先给用户提示。设备收的里面一个都转不成、或者平台不能转码时报错（`unsupported` / `failed`），提示可以直接给用户看。不写或写空数组时不检查。
- `track` 也可以是曲目引用（`{ kind, … }`，远端会话命令里 `tracks` 的格式，`lan.serve@2`）。
- `peer` 写接收端的局域网地址（如 `192.168.1.8`），本体用对着它的那块网卡的地址拼 `url`；不写时挑一块像局域网的网卡。
- 地址带随机令牌，只回应本机和局域网来的连接，只认 `GET` / `HEAD`，支持单段 `Range`，带 `contentFeatures.dlna.org` 头（MP3 带 `DLNA.ORG_PN=MP3`，L16 带 `DLNA.ORG_PN=LPCM`）。
- 收回后立刻 404，正在传的连接也断开；每个插件同时最多 8 个地址，多的挤掉最早的；3 小时没人来拉自动收回；插件被关掉、删除或收回 `lan.serve` 时全部收回。转码出来的临时文件随地址一起删掉。
- 第一次开地址时本体才开端口（Windows 可能弹防火墙询问，要允许「专用网络」），全部收回后关掉。
- `discover` 每块局域网网卡各发一次 `M-SEARCH`，`st` 默认 `ssdp:all`，`timeout` 300–6000 毫秒（默认 2500）；只返回 `location` 是局域网地址的设备。

**事件**（在注册对象里导出同名函数即可，也可以用 `nk.on(事件, 函数)` 订阅）：`onTrackChange(track)`、`onPlayState({ playing, id })`、`onPlayerChange({ rev, changes, snapshot })`（需要 `player.read`）、`onLikeChange({ ...track, liked })`（需要 `library.read`）。播放快照、跨设备曲目引用和播放接力见 [插件底座接口](plugin-api-base.md)。

---

## 音源插件（`@type source`）

插件内所有 id 均为插件原始 id，宿主自动添加 `@插件id:` 前缀并在回调时剥离。

### 数据模型
| 类型 | 字段 |
|---|---|
| Track | `id`、`title`、`artist`、`album?`、`duration`（毫秒）、`cover?`、`artists?: [{id, name}]`、`albumId?`、`vip?` |
| Playlist | `id`、`name`、`count?`、`cover?`、`liked?`、`mine?`、`desc?`、`creator?`（创建者昵称）、`creatorAvatar?`（创建者头像，曲库里显示在封面右下角） |
| Album | `id`、`name`、`cover?`、`artist?`、`year?`、`count?` |

### 常用能力方法
| 方法 | 说明 |
|---|---|
| `search(q, type, page)` | 按 `@search` 声明的类型分页搜索 |
| `stream(id, quality)` | 返回 `{url, ext?, kbps?, level?, trial?, message?}` 或 `{error}` |
| `lyric(id)` | 返回 `{lrc, tr?, yrc?}`。曲目菜单「歌词来源」会用每个音源的 `search(q, 'track')` 找同一首歌（按歌名、歌手、时长打分），再调它的 `lyric`，所以实现了这两个、`@search` 里有 `track` 的音源都会出现在歌词来源里 |
| `playlist(id)` / `album(id)` / `artist(id)` / `artistAlbums(id, page)` | 歌单、专辑、歌手详情。没有这位歌手（id 不存在、已下架）时 `artist(id)` 返回 `null`，本体显示「歌手不存在」页；网络出错照常抛错 |
| `toplists()` / `newAlbums()` / `newSongs()` / `daily()` / `fm()` / `recPlaylists()` / `square(cat, page)` | 首页与发现模块 |
| `historyDates()` / `historySongs(date)` | 历史日推（可选）：日期列表（`YYYY-MM-DD`）和那天的歌。实现了就会在每日推荐页出现「历史日推」 |
| `dailyStyles()` / `dailyStyleSongs()` / `setDailyStyle(group, tags)` | 风格日推（可选）：`dailyStyles()` 返回 `[{id, name, tags: [{id, name}]}]`，一组是曲风、情绪这类分类，一次只能选同一组里的标签；`dailyStyleSongs()` 返回 `{items: [Track], picked: {group, tags: [id]} \| null}`；`setDailyStyle` 保存选择。实现了就会在每日推荐页出现「风格日推」 |
| `fmModes()` | 私人 FM 电台模式（可选）：返回 `[{id, name}]`，比如「推荐」「熟悉」「探索」。实现了就会在私人 FM 页标题旁出现模式拨轮，用户选了以后宿主调 `fm(mode)`，`mode` 是选中项的 `id`（没选过就照旧调 `fm()`，插件自己按默认推荐给歌）；没实现的插件也照旧调 `fm()`。换模式时当前这首接着放，后面排着的换成新模式的歌 |
| `heartbeat(id, playlistId)` | 心动模式（可选）：以歌曲 `id` 为起点从歌单里挑歌并夹着相似推荐，返回 `[Track]`，不在歌单里、推荐进来的曲目加 `rec: true`（队列里标「荐」）。实现了并且宿主找得到这个音源的「我喜欢」歌单时，播放模式里会多出「心动模式」；快放完时宿主以最后一首为起点再要一批 |
| `comments(id, page)` / `commentFloor(...)` / `commentLike(...)` / `commentPost(...)` | 评论与楼中楼互动 |
| `track(id)` | 单曲信息（可选）：返回曲目对象；没有这首返回 `null`，要登录返回 `{ error: 'login' }`。跨设备接力时本体用它确认歌曲存在，见 [插件底座接口](plugin-api-base.md) |
| `songWiki(id)` | 歌曲百科（可选）：返回 `{items: [{title, values?: [string], text?}], url?}`。`values` 是短值（曲风、语种、BPM…），`text` 是长文字（简介）；`url` 是完整百科网页。实现了就会在歌曲菜单里出现「音乐百科」 |
| `playlistInfo(id)` / `updatePlaylist(id, {name, desc})` / `playlistCover(id, jpegBase64)` / `reorderPlaylist(id, ids)` | 编辑自己建的歌单（可选，宿主 `playlist.edit`）：`playlistInfo` 返回 `{name, cover?, desc}`；`updatePlaylist` 改名称和简介；`playlistCover` 收到长边不超过 800 的 jpg（base64），自己上传并设成封面；`reorderPlaylist` 收到完整的新曲目顺序。实现了哪项，歌单编辑页就显示哪项；删歌和删除歌单仍用 `editPlaylist(id, 'del', ids)` / `deletePlaylist(id)` |
| `profileInfo()` / `updateProfile(change)` / `avatarUpload(jpegBase64)` / `regions()` | 编辑自己的资料（可选，宿主 `profile.edit`）：`profileInfo` 返回登录账号的 `{name, avatar?, signature, gender}`，`gender` 是 0 保密 / 1 男 / 2 女；还可以带 `uid`（显示成用户 ID）、`birthday`（毫秒，0 是没填）、`province` / `city`（地区代码）和 `region`（地区名）、`createTime`（注册时间，显示成村龄）、`level`（等级）、`ipLocation`（IP 属地），以及 `fields`：能改的那几项（`name` / `signature` / `gender` / `birthday` / `region`，不给时是前三项）。编辑页一行一项，能改的带箭头，点进去改这一项；`updateProfile` 只收到这次改的键（`name`、`signature`、`gender`、`birthday`，或 `province` + `city`），没传的要照原样保留；`regions()` 返回地区选择器的 `[{code, name, cities: [{code, name}]}]`；`avatarUpload` 收到边长不超过 640 的正方形 jpg（base64），自己上传并设成头像。实现了 `updateProfile` 或 `avatarUpload`，「我的主页」和「我的歌单」就出现「编辑资料」 |
| `recentPlays(limit)` | 账号里的最近播放（可选，宿主 `account.recentPlays`）：返回 `[Track]`，每首另带 `playedAt`（毫秒）和 `device`（在哪台设备上听的，可空，显示前 20 个字）。登录着、并且用户在 设置 → 尝鲜功能 打开了「账号最近播放」时，「最近播放」页顶上多一个切到这个账号的标签 |
| `cloudUpload(file)` | 把一首本机的歌传到账号的云盘（可选，宿主 `cloud.upload`）。`file` 是 `{handle, name, ext, mime, size, md5, title, artist, album, duration}`：文件内容用 `nk.http({ …, bodyFile: file.handle })` 发出，脚本拿不到内容和路径。成功返回 `{id?, existed?}`，`existed: true` 表示服务器上已经有这个文件、没有真的传；失败抛错，错误文字直接给用户看。最长 30 分钟。只在用户打开了 设置 → 尝鲜功能 →「云盘上传」、并且自己点了「上传」时才调，一次一首 |
| `songChorus(id)` | 副歌起止（可选，宿主 `song.chorus`）：返回 `[{start, end}]`，毫秒，没有就返回空数组，最多用前 8 段。用户打开了 设置 → 尝鲜功能 →「副歌标记」时，播到这首歌才调，标在进度条上 |
| `dynamicCover(id)` | 动态封面（可选，宿主 `song.dynamicCover`）：返回 `{url}`（`https` 的短视频，单个最大 20MB），没有就返回 `null`。用户打开了 设置 → 尝鲜功能 →「动态封面」、播放页露着这首歌的大封面时才调；宿主下到缓存里循环放、不出声，按流量计费的网络上不下。电脑版没有这一项 |
| `messageThreads(offset, limit)` / `messages(uid, before, limit)` / `sendMessage(uid, text)` / `messageContacts()` | 私信（可选，宿主 `account.messages`）。用户打开了 设置 → 尝鲜功能 →「私信」、并且登录着时才调。`messageThreads` 返回 `{items: [{user: {uid, name, avatar?}, text, time, unread}], more}`，新的在前；`messages` 返回 `{items: [{id, mine, text, time, song?, playlist?, album?, artist?, radio?, mv?, image?, sticker?, video?, link?, open?, emojis?, debug?}], more}`，`before` 是已经有的最早一条的时间（毫秒，0 从最新的开始），前六种是平常的曲目、歌单、专辑、歌手、电台、MV 对象，带上就能直接点开，一条只画一种；图片、视频和卡片的写法见下一行；`sendMessage` 可以不实现，那样对话只能看、没有输入框；实现了的只在用户点了发送时才调，一次一个人，失败就抛错，插件不要自己重发或换接口再试；`messageContacts` 返回最近联系的人 `[{uid, name, avatar?}]`，没有时用会话列表里的人。`open` 是交给别的插件打开的卡片：`{plugin, action, name, title, button, value}`，见 [插件底座接口](plugin-api-base.md) 的「私信」。内容不写进调试记录，插件也不要用 `nk.log` 打出来；消息里的链接不要自动打开 |
| `shareMessage(uid, kind, id, text)` / `messageVideo(id)` 和 `messages` 里的图片、视频 | 私信的可选部分。`shareMessage` 把一首歌（`kind` 是 `'song'`）或一张歌单（`'playlist'`）发给一个人，`text` 是附的一句话、可以是空的；只在用户点了发送时才调，规矩和 `sendMessage` 一样；实现了，歌曲菜单、歌单菜单、分享面板会多一项「私信给好友」。`image` / `sticker` 是 `{url, w?, h?, gif?}`；`video` 是 `{id, name?, cover?, ms?, w?, h?}`，用户点开时才调 `messageVideo(id)` 拿播放地址；`link` 是网页卡片 `{title, sub?, cover?, url?}`，用户点了才用系统浏览器打开，没有 `url` 时只显示。`emojis` 是 `{'[大笑]': 图片地址}`，正文里的这几个字换成图。`sendCard(uid, card)` 是插件请用户发的卡片，见 [插件底座接口](plugin-api-base.md) 的「私信」。`debug` 只写消息类型和字段名，不能有内容、名字和地址，用户长按这条消息可以自己复制出来。这些地址都要是 `https`，域名要在 `media` 里声明过，不然当没有 |
| `uploadImage(image)` / `sendImage(uid, ref)` | 私信发图片（可选，两个都有才算支持，宿主能力 `messages.image`）。用户选好图、看过预览、点了发送才调，两步各只试一次。`image` 是 `{base64, w, h}`，内容是 jpg，长边不超过 1600；`uploadImage` 只上传，不能发给任何人，返回的 `ref`（字符串或对象）原样交给 `sendImage`。分成两步是为了没发成时能说清楚是哪一步：上传没成就不会发；传好了没发成时，用户再点发送只会重调 `sendImage` |
| `messageThreads` 里的 `folder` / `messageFolder(id)` | 会话列表里的文件夹（可选，宿主能力 `messages.folders`，用前先 `nk.host.has`，没有时别给）。平台把一批会话收在一起（比如「官方号消息」）时，给这一行加上 `folder`（文件夹的 id）和 `items`（里面的会话，写法和外面一样），里面的会话不要在外面再列一遍，未读由宿主把里面的加起来。点开后宿主再调 `messageFolder(id)` 刷新，返回 `{items}`，一次给全。收走了几条会让一页变少，所以 `messageThreads` 要带上 `next`：下一页的 `offset` |
| `markRead(uid, time)` | 告诉平台和这个人的对话看过了（可选）。用户打开对话、内容显示出来以后才调，`time` 是看到的最后一条的时间（毫秒）；同一条只调一次，没成时最多再试两次，不提示用户。只能清这一个会话；平台只有「全部标为已读」时不要拿来用，可以自己用 `nk.store` 记下来，下次 `messageThreads` 不再标 |
| `vipInfo()` | 登录账号的会员（可选）：返回 `{name, level?, expireAt?}`，`name` 是会员名（如「黑胶 VIP」），`level` 是会员等级，`expireAt` 是到期时间（毫秒）；不是会员返回 `null`。实现了，曲库顶上的个人资料会显示会员标识。`user(uid)` 返回里可以带 `createDays`（注册天数），显示成「村龄」；`listened` 不是听歌首数时用 `listenedLabel` / `listenedUnit` 改格子的名字和单位（如「投稿」「个」） |
| `userFollows(uid, offset, limit, cursor)` / `userFans(uid, offset, limit, cursor)` | 用户的关注 / 粉丝列表（可选）：返回 `{items, more, cursor?}`，`items` 里每项是 `{uid, name, avatar?, signature?}`；是歌手的写 `{kind: 'artist', id, name, cover?}`，点了进歌手页。`offset` 是已经拿到的条数；接口按游标翻页的，把下一页的游标放进 `cursor`，本体下次原样传回来。实现了，用户主页上的「关注」「粉丝」就能点进去 |
| `account()` / `user(uid)` / `myPlaylists()` / `like(id, on)` / `signin()` | 账号、主页、收藏与签到。`account()` 返回 `{uid, name, avatar}` 表示登录着，返回 `null` 表示**没登录**；**抛错**表示这次没查成（网络、风控），宿主会继续显示上次的账号和歌单并自动重试，所以登录失效要返回 `null`，不要抛错 |
| `loginModes()` / `loginQr(mode)` / `loginCheck(key)` / `loginWeb(opt)` / `loginWebDone(url, cookie?)` / `setCookie(raw)` / `logout()` | 扫码 / 内嵌网页（支持地址拦截 `done` 或自动捕获 `cookieUrl` + `cookieMatch` + `clearCookie`）/ Cookie 通用登录 |

---

### 媒体规则（`media`，宿主 0.6.9+）

宿主不内置任何平台的 CDN 规则。如果音源的封面、音频或视频地址需要特定请求头（否则返回 403），或者封面可以通过改地址取不同尺寸的缩略图，在注册对象里声明 `media`：

```js
nk.register({
  media: [
    { hosts: ['img.example.com', 'cdn.example.net'],
      headers: { Referer: 'https://www.example.com/', Origin: 'https://www.example.com' },
      image: { query: 'size={s}x{s}', sizes: [160, 256, 512, 768] } },
    { hosts: ['pic.example.org'], image: { from: '/480/', to: '/{s}/', sizes: [150, 240, 480] } },
  ],
  async search(q, type, page) { /* … */ },
});
```

- `hosts`：按域名后缀匹配（`example.net` 也匹配 `a.example.net`），不能是本机或局域网地址。
- `headers`：只允许 `Referer`、`Origin`、`User-Agent`，用于图片加载、音频 / 视频播放和离线下载。
- `image`：封面缩略图改写方式。`from` / `to` 为子串替换（地址里要包含 `from`）；没有 `from` 时用 `query` 替换原查询串。`{s}` 会换成 `sizes` 中不小于显示像素的最小值。可选 `contains` 进一步限定地址必须包含的子串；`keepHttp: true` 时不把 `http` 升级为 `https`。同一域名有多条 `image` 规则时按声明顺序取第一条命中的。
- 规则在插件首次启动时读取并缓存，插件未运行时封面请求也能使用；只对已启用的音源插件生效。

## 功能 / 页面 / 动效插件（API v2）

### 1. 功能槽位（`@feature <slot>`）与热更新 `config()`

| 槽位 | 说明 | `config()` 支持字段 |
|---|---|---|
| `coverflow` | 解锁 3D 封面墙入口与手机横屏自动展开 | `wingAngle`（25–80）、`maxOpenScale`（1.0–2.0）、`spinDeg`（0–45）、`spineRatio`（0.06–0.18）、`thicknessDp`（0–14）、`reflectionAlpha`（0–0.55）、`portraitExpand`（bool）、`desktopSidebarToggle`（bool） |
| `scrub` | 解锁切歌按钮长按变速快进 / 快退 | `preset`（string）、`pitchShift`（bool，是否随转速变调）、`holdMs`（长按触发延迟 ms）、`minRate` / `maxRate`（倍率区间）、`accelMs`（电机加速时长 ms） |

### 2. 生命周期与管道钩子
- `onTrackChange(track)`：切歌回调
- `onPlayState(state)`：播放状态变化回调
- `transformLyric(track, lyric)`：歌词后处理管道
- `action(track)`：自定义快捷动作，返回 `{ toast?, open? }`（`open` 见上文「打开目标」）
- `onLikeChange(track)`：喜欢 / 取消喜欢（API v3，`track.liked` 为新状态）

### 3. 声明式页面（`render(ctx)` / `onAction(action, payload)`）
- 宿主传入 `ctx`：`{ hostVersion, api, route, platform, lang, wide, landscape, playing, track?, playlistCount, recentCount }`
- 支持 10 种原生 Compose 节点（跨五端一致渲染）：
  - 容器：`column` / `row` / `flow` / `card`（支持 `pad`, `gap`, `wrap`, `action`, `payload`, `grow`, `children`；`row` 在不含 `grow` 子项时默认自动换行，避免窄屏选项被裁切，亦可通过 `wrap: false` 强制单行）
  - 展示：`tag`（`text`）、`text`（`text`, `size`, `tone: "primary"|"sub"|"bad"`, `weight`, `lines`, `mono`）、`cover`（`url`, `size`, `title`, `revealKey?`, `geomPreview?`）、`divider`、`spacer`（`size`）
  - 交互：`button`（`text`, `primary`, `action`, `payload`, `input?: { title, hint }`：先弹输入框，输入值放进 `payload.value`）
- API v3 新增控件（带值的控件把用户选的值放进 `payload.value` 再派发 `onAction`）：

| 节点 | 字段 | `payload.value` |
|---|---|---|
| `switch` | `label`, `sub?`, `value`, `action` | 新的开关状态（布尔） |
| `slider` | `label`, `sub?`, `value`, `min`, `max`, `step?`, `unit?`, `action` | 松手时的数值 |
| `select` | `label?`, `options: ['a', …] 或 [{ value, label }]`, `value`, `action` | 选中项的 `value` |
| `input` | `label?`, `value?`, `hint?`, `submit?`（按钮文字）, `action` | 输入的文本 |
| `image` | `url`, `aspect?`（宽 / 高，默认 1.6）, `alt?`, `action?` | — |
| `item` | `title`, `sub?`, `cover?` 或 `icon?`, `trailing?`, `tone?`（`trailing` 前面的状态灯，`nodes.page` 起）, `action?` | — |
| `progress` | `label?`, `value`（0–1） | — |
| `status` | `tone`（`ok` 绿 / `busy` 黄 / `bad` 红）, `text`（灯旁边的短字，要写，别只靠颜色） | — |
| `tracks` | `tracks: [曲目]`, `action?` | 没有 `action` 时点一首直接从它开始播放整列；有 `action` 时派发，`value` 是序号。长按出曲目菜单 |

- 整页布局（`nodes.page`）：`render` 返回 `{ type: 'page', header?, children, footer?, stick?, gap?, key? }`。
  - `header` 钉在上面，`footer` 钉在下面，中间的 `children` 一行一行地画，几百行也不卡；每一项写 `key`，内容变了位置不会跳。`page` 只能是最外面一层。
  - `footer` 是 `input` 时画成聊天那种输入栏，点发送就清空；`max` 是最多几个字（默认 500）。没发成时把原文放回 `value`、`rev` 加一，会重新填上。
  - `stick: 'end'`：贴着底部排，新的在最下面，往上翻是更早的，适合对话。换标签这类整段换内容时换一个 `key`，从头看起。
- `queue`（`nodes.queue`，只能直接放在 `page` 的 `children` 里，一页一个）：`{ type: 'queue', id, source?, notes? }`，画自己那份播放队列（`queues` 里的 `id`），点歌、拖动排序、移除、长按菜单和播放列表里一样。行尾时长下面能写小字：`source: true` 写这首来自哪个音源，`notes` 是 `{ 歌的 id: 短字 }`，有的话优先。
- `bubble`（`nodes.bubble`）：一句话，`text`、`name`、`mine`（自己说的靠右）；`system: true` 是中间一行小字。长按复制。
- `onAction(action, payload)` 返回 `{ toast?, open?, replace?, refresh?, reloadLyrics? }`（`refresh` 默认 `true`，触发重新渲染并刷新 `config()`/`profile()`；`replace: true` 时 `open` 的页面换掉现在这一页，前面开过就退回去，`nodes.page` 起）。

### 4. 动效引擎（`@type motion` · `profile()`）
```json
{
  "name": "示例动效",
  "presetLabel": "标准",
  "quick": { "easing": "outExpo", "ms": 140 },
  "standard": { "easing": "outQuint", "ms": 300 },
  "page": { "easing": "outQuint", "ms": 420 },
  "crossfade": { "easing": "outQuint", "ms": 460 },
  "hero": { "easing": "spring", "damping": 0.82, "stiffness": 420 },
  "effects": {
    "hoverShiftDp": 5, "hoverTint": true, "pressScale": 0.985, "pageScale": true,
    "listStaggerMs": 24, "listSlideDp": 36,
    "originExpand": true, "originRipple": true, "originInherit": true,
    "originCornerDp": 18, "selectCoverScale": 1.10, "selectFontScale": 1.06,
    "geomReveal": true, "geomLineRatio": 0.34, "geomLineDp": 2.4,
    "geomReverse": true, "geomContainer": false, "geomAccent": true
  }
}
```
支持缓动名称：`outQuad` / `outCubic` / `outQuart` / `outQuint` / `outExpo` / `outExpoTail` / `outPow10` / `outCirc` / `outBack` / `outElasticHalf` / `outElasticQuarter` / `bezier`（配 `x1,y1,x2,y2`） / `spring`（配 `damping,stiffness`）。
`effects` 可选列表入场字段：`listKeepRatio`（`0–1`，屏幕上方这一比例高度内的条目直接显示、不播瀑布动画；`1` 等于关闭入场动画）、`listMinAlpha`（`0–1`，入场动画起始透明度，避免整片空白）、`listScrollInstant`（`true` 时滚动中新进入的条目直接显示）。
`effects` 可选源点空间字段：`originExpand`（源点容器展开与原路回缩）、`originRipple`（列表点击邻近物理波纹联动）、`originInherit`（多级跳转与目标页内容动量继承）、`originCornerDp`（展开圆角变形 0–36dp）、`selectCoverScale` / `selectFontScale`（选中项封面与字体微放大倍率）。
`effects` 可选点线面几何展开字段：`geomReveal`（启用封面从左上角原点先拉顶边光束线再向下扫面展开）、`geomLineRatio`（拉线阶段时长占比 `0.18–0.55`，默认 `0.34`）、`geomLineDp`（光束线宽 `1–6dp`，默认 `2.4`）、`geomReverse`（切歌与收起时是否先反向「面 → 线 → 点」缩回左上顶点）、`geomContainer`（是否同步作用于子页面与播放页容器展开/收起）、`geomAccent`（扫描光束跟随主题强调色或前景色）。

---

### 5. 音频仪表（`@type meter` · `nk.registerMeters`，宿主 0.7.1+）

MiniMeters 式实时仪表。插件**只做声明**（有哪些仪表、参数、颜色、怎么排），采样、分析（FFT、BS.1770 响度、相关性）和绘制都在本体原生一侧完成：插件拿不到原始音频，也不需要额外权限。宿主能力名 `meters.bar`。

```js
// @type meter
nk.registerMeters({
  meters: [
    { id: 'spec', type: 'spectrum', title: 'Spectrum', options: { range: [-84, -6], slope: 4.5, style: 'bars' }, colors: { line: '$accent' } },
    { id: 'lufs', type: 'loudness', options: { target: -14, big: 'S' } },
  ],
  presets: [
    { id: 'mix', title: '混音监听', bar: [ { meter: 'spec', w: 4 }, { stack: [ { meter: 'lufs' } ], w: 1.5 } ],
      mobile: { strip: ['spec'] } },
  ],
});
```

| 积木 `type` | `options` | `colors` |
|---|---|---|
| `spectrum` | `range` [低, 高] dB、`slope` dB/oct（默认 4.5）、`release` dB/s、`hold`、`style` `bars` 柱状（默认）/ `curve` 曲线 / `mirror` 倒影 / `line` 只画曲线（老的 `fill` 等于 `curve`）、`bands` 柱状和倒影每倍频程几根柱（默认 `auto` 按宽度挑）、`axis` 底部频率刻度（默认够高才画） | `line` `fill` `hold` `grid`（不写就跟主题：强调色、文字色、分隔色） |
| `spectrogram` | `range`、`colWidth` 每列像素 | `map`：色带，2 个以上颜色 |
| `waveform` | `seconds`、`color` `bands`（低 / 中 / 高三段混色）/ `mono` | `low` `mid` `high` / `line` |
| `oscilloscope` | `window` 毫秒（过零点触发） | `line` `grid` |
| `stereometer` | — | `dot` `grid` `good` `bad`（相关性条） |
| `loudness` | `target` 目标 LUFS、`big` 大号数字 `M` / `S` / `I` | `bar` `over` `track` |

- 所有仪表：`options.label: false` 隐藏左上角标题。颜色写 `#RRGGBB` / `#RRGGBBAA`，或主题变量 `$accent` `$k` `$s` `$l1` `$l2` `$l3` `$bg` `$sheet` `$bad`（跟随皮肤和深浅色）。
- `presets[].bar`：一排格子，`w` 是宽度权重；`{ stack: [...] }` 在一格里竖着叠几个仪表。未知类型的仪表、空布局会被忽略。
- `presets[].mobile.strip`：手机播放页仪表带里左右滑的仪表；不写就取布局里除响度以外的前 4 个。响度表固定显示在仪表带右边。
- 显示位置由本体决定：桌面是吸附屏幕上 / 下边缘的置顶仪表条；手机是播放页仪表带、全屏仪表页（横屏铺成一排）和可选的迷你播放条波形。用户拖动改的宽度单独保存，插件更新不会覆盖。
- 响度：K 计权 → 100ms 小块 → M（400ms）/ S（3s）/ I（-70 LUFS 绝对门限 + -10 LU 相对门限），换歌或用户点响度表时重新积分；通过 EBU Tech 3341 测试 1、3。

## 宿主 API（`nk`）

```js
const r = await nk.http({ url, method, headers, json, form, body, bodyBase64, bodyFile, redirect, binary, timeout });
// bodyBase64：二进制请求体（上传图片这类），宿主解码后原样发出，Content-Type 默认 application/octet-stream（net.bodyBase64）
// bodyFile：把宿主给的文件原样发出（net.bodyFile），值是宿主交来的句柄（见 cloudUpload），内容从磁盘流式发，不经过脚本；句柄只有这个插件能用，这次调用结束就作废
// r = { status, url, headers: { [lowerName]: string[] }, body | bodyBase64 }
// 便捷方法：r.header('content-type') / r.cookies() / r.json()

nk.md5(text);
nk.md5Base64(b64);
nk.aes({ data, dataBase64, key, iv, mode: 'cbc', padding: true, decrypt: false });
nk.base64.encode(s); nk.base64.decode(b64);
nk.store.get(k); nk.store.set(k, v);
nk.log(...args);
nk.host; // { version, platform, lang } — lang 为当前界面语言（zh-CN / zh-TW / en / ja）
```

### 错误码（`errors.code`）

本体接口报的错（同步抛出或 Promise 拒绝）除了给人看的 `e.message`，还带一个固定的 `e.code`。按 `e.code` 分支处理，换了界面语言也不会失效；文字以后可能调整，不要拿它做判断。

```js
try { await nk.player.execute({ op: 'play' }); }
catch (e) {
  if (e.code === 'permission_denied') nk.ui.toast('请在插件详情里打开「播放控制」权限');
  else if (e.code === 'network') retryLater();
  else throw e;
}
```

| `e.code` | 含义 |
|---|---|
| `permission_denied` | 没声明或被收回了需要的权限，或访问了没声明的域名 |
| `unsupported` | 这个平台、这台设备或这个插件不支持这个操作 |
| `invalid_argument` | 参数不对：格式、取值、缺字段，或数据不是本体认得的 |
| `not_found` | 要的东西不存在：插件没装、会话没了、没有提供这个功能的插件 |
| `limit_exceeded` | 超过数量、大小或频率上限 |
| `network` | 网络请求失败（连不上、HTTP 出错、返回内容不对） |
| `not_paired` | 服务器还没配对或已解除配对，或者备份还没绑定 |
| `login_required` | 需要先登录，或登录信息不对 |
| `busy` | 同一个插件已经有一个本体弹窗在等回答 |
| `failed` | 其它操作失败 |
| `internal` | 本体内部出错（请反馈） |
| `aborted` | 插件自己用 `signal` 取消了这次调用（见下一节） |
| `timeout` | 超过了 `timeoutMs`，或网络请求等待超时 |

- 插件自己 `throw` 的错误不会被加上 `code`。
- 这份表只增不减；遇到不认识的 `code` 按 `failed` 处理。用 `nk.host.has('errors.code')` 判断本体是否支持。

### 取消和超时（`async.cancel`）

本体的异步接口（返回 Promise 的 `nk.http`、`nk.player.execute`、`nk.secureStorage.*`、`nk.auth.status` 等）最后一个对象参数都可以多带两个字段：

| 字段 | 作用 |
|---|---|
| `signal` | `AbortSignal`。调用 `abort()` 后 Promise 马上拒绝，本体那边的工作（比如网络连接）一起停掉 |
| `timeoutMs` | 毫秒，最长 600000。到时没完成就以 `e.code === 'timeout'` 拒绝，本体那边同样停掉 |

```js
const c = new AbortController();
onLeavePage(() => c.abort());                 // 离开页面就不等了
try {
  const r = await nk.http({ url, signal: c.signal, timeoutMs: 8000 });
} catch (e) {
  if (e.code === 'aborted') return;           // 自己取消的，不用提示
  if (e.code === 'timeout') nk.ui.toast('服务器太慢了');
  else throw e;
}
```

- 运行环境提供 `AbortController`、`AbortSignal.abort()`、`AbortSignal.timeout(ms)`、`AbortSignal.any([...])`，用法和浏览器一样。`AbortSignal.timeout` 靠 `setTimeout` 计时，占一个定时器名额；只要限时的话用 `timeoutMs` 更省。
- 没传 `abort(原因)` 时拒绝的错误是 `name: 'AbortError'`、`code: 'aborted'`；传了原因就原样拒绝那个原因。`AbortSignal.timeout` 到时是 `name: 'TimeoutError'`、`code: 'timeout'`。
- 参数本来不是对象的接口（如 `nk.auth.status(slot)`）在后面多传一个对象：`nk.auth.status(slot, { signal })`。
- `nk.http` 原有的 `timeout`（秒，只管等响应的时间）照旧；它到时现在报 `timeout`（以前是 `network`）。`timeoutMs` 管整次调用，包括重定向和读完响应体。
- 用 `nk.host.has('async.cancel')` 判断本体是否支持；不支持的本体会忽略这两个字段，Promise 照常等到底。

---

## 许可与责任说明

- NEKOPLAY 本体遵循仓库根目录 [LICENSE](../LICENSE)（保留全部所有权）；官方插件仓库 [`acnekot/NEKOPLAY_PLUGINS`](https://github.com/acnekot/NEKOPLAY_PLUGINS) 独立采用 **MIT** 开源许可证，两者边界清晰互不影响。
- 用户导入第三方插件或订阅时，客户端将展示首次安全与责任确认提示；第三方插件的内容与合规责任由其作者及使用者自行承担。

---

## 插件订阅（`index.json`）

官方插件仓库独立托管于 [`acnekot/NEKOPLAY_PLUGINS`](https://github.com/acnekot/NEKOPLAY_PLUGINS)（MIT 协议），默认订阅地址指向其 `index.json`（并自动以 jsDelivr 作为镜像兜底）：

```json
{
  "name": "订阅名",
  "plugins": [
    { "id": "demo", "name": "示例插件", "type": "feature", "version": "1.0.0", "api": 3, "sha256": "…", "author": "…", "desc": "…", "url": "demo.js",
      "requires": "storage.secure", "i18n": { "en": { "name": "Demo", "desc": "…", "details": "…" } } }
  ]
}
```

`requires` 可选，抄头注释的 `@requires`，本体在详情页提前判断能不能装。`labs: true` 可选，抄头注释的 `@labs true`：开关写在 `labs` 分区的插件用，没装时 设置 → 尝鲜功能 里也会列出来，点了进详情页安装。`i18n` 可选，键是语言（同上），值里可以有 `name`、`desc`、`details`；没写的字段用外面的原文。官方仓库的 `gen-index.py` 会按脚本头注释里的 `@name:语言` 等自动生成。
