# 插件底座接口

给多设备接力、同步服务器这类插件用的宿主能力（#55）。和 [插件接口](plugin-api.md) 一样只增不减，`@api 4` 不变；每个能力都用 `nk.host.has('能力名')` 探测，没有就降级。

本体只管「本机能确认的事」：读一致的播放状态、把引用解析成本机曲目、确认引擎准备好了。设备之间谁先谁后、什么时候切换，由插件和它的服务器协调。

| 能力名 | 接口 | 权限 |
|---|---|---|
| `player.snapshot` | `nk.player.snapshot({ queue? })` | `player.read` |
| `events.player` | `onPlayerChange` 事件 | `player.read` |
| `player.mode` | `nk.player.setMode(mode)` | `player.control` |
| `player.resolveTrack` | `nk.player.refOf(track)`、`await nk.player.resolveTrack(ref)` | `player.read` |
| `player.matchTrack` | `await nk.player.matchTrack(ref)` | `player.read` |
| `player.handoff` | `await nk.player.handoff.prepare / release / start` | `player.control` |
| `events.on` | `nk.on(事件, 函数)`、`nk.off(事件, 函数)` | 和事件本身相同 |
| `ui.confirm`、`ui.prompt`、`ui.choose` | `await nk.ui.confirm / prompt / choose` | 不需要 |
| `net.pair` | `await nk.net.pair(url)`、`nk.net.paired()`、`nk.net.unpair(url?)` | `network`（局域网地址要 `lan`） |
| `net.session` | `nk.net.session(url, options)` | 同上，且服务器已配对 |
| `backup.transport` | `await nk.backup.bind / upload`、`nk.backup.state()`、`nk.backup.unbind()` | `backup`（新，中风险），服务器已配对 |
| `credentials.sync` | `await nk.credentials.export()`、`await nk.credentials.import(envelope)` | `credentials.sync`（新，高风险） |
| `player.items`、`player.execute` | 快照里的 `sessionId` / `itemId` / `items`，`await nk.player.execute(命令)` | `player.read` / `player.control` |
| `player.queues` | 注册对象的 `queues`，`snapshot` / `execute` 的 `slot`（见「自己的播放队列」） | `player.control` |
| `messages.compose`、`opens` | `await nk.messages.compose(o)`，注册对象的 `opens`（见「私信」） | 不需要，每次都由用户在本体弹窗里挑人、点发送 |
| `player.handoffTx`、`player.localRefs` | `nk.player.handoff.prepareTx / freeze / commit / abort / status / takeover`，本地曲目引用 | `player.control`（`status` 只要 `player.read`） |
| `backup.snapshot` | `await nk.backup.create / inspect / restore` | `backup.snapshot`（新，中风险）；`inspect` 不需要 |
| `ui.qr` | `await nk.ui.qr.show(text, o)`、`await nk.ui.qr.read(o)`、`nk.ui.qr.close()` | 不需要 |
| `device.identity` | `nk.device.identity()` | 不需要 |
| `storage.secure` | `await nk.secureStorage.get / set / remove / keys` | `storage` |
| `events.lifecycle` | `nk.on('onLifecycle', fn)` 或导出 `onLifecycle(e)` | 不需要 |
| `player.remote` | `await nk.player.session.registerProvider / update / unregister / target`，导出 `onRemoteCommand(cmd)` | `player.remote`（新，中风险） |
| `player.cast` | 导出 `castDevices()`、`onCast({ id })`，在「播放设备」面板列出投放设备 | 不需要 |
| `accounts.migrate` | `await nk.accounts.list / recipient / exportEncrypted / importEncrypted` | `accounts.migrate`（新，高风险） |
| `bus` | `await nk.bus.send(插件id, topic, data)`、`nk.bus.peers()`，接收方导出 `onPluginMessage` | 不需要 |

`player.control` 包含 `player.read`。

---

## 播放快照：`player.snapshot`

```js
const s = nk.player.snapshot();          // 带整条队列
const lite = nk.player.snapshot({ queue: false });
```

一次读出来的字段互相一致（同一时刻的队列、索引和进度）：

| 字段 | 说明 |
|---|---|
| `rev` | 修订号。播放状态每发生一次有意义的变化加一；进度自然走动不加 |
| `queueRev` | 队列修订号。队列内容（增删、换列表、私人 FM 开关）变了才加一 |
| `at` | 读这份快照时本机的时间（毫秒）。播放中的远端位置可以按 `position + (现在 - at)` 估算 |
| `playing` / `loading` | 正在出声 / 正在缓冲 |
| `want` | 用户想不想放（`player.snapshot@2`）：在应用里按了暂停是 `false`；来电、拔耳机、定时关闭这类打断时仍是 `true` |
| `ended` | 这首自己放完、停在末尾（`player.snapshot@2`，只有 `advance: 'plugin'` 的队列会这样） |
| `failed` | 放到一半出错停住了（`player.snapshot@2`，同上）；这时 `want` 也是 `false`，靠它和用户按暂停分开 |
| `ready` | 当前这首已经打开、不在缓冲（接力时用来确认「准备好了」） |
| `index` / `track` | 当前索引和曲目（曲目对象见插件接口文档） |
| `mode` | `loop_all` / `loop_one` / `shuffle` / `heartbeat`（心动模式） |
| `fm` | 是否私人 FM |
| `position` / `duration` | 进度、时长（毫秒） |
| `queueSize` / `queue` | 队列长度；`queue: false` 时不带 `queue` |
| `queueSource` | 当前队列从哪来，私人 FM 或不知道时是 `null`。`kind`：`playlist`（另有 `listKind`）/ `daily` / `album` / `artist` / `search` / `style` / `local` / `dav` / `dl` / `stats` / `history` / `plugin`（另有 `route`）/ `home` / `other`；还有 `id`、`name`、`label`（界面上显示的「歌单：xxx」）、`cover` |

### 变更事件：`onPlayerChange`

只在有意义的变化时通知，不逐帧推送；120 毫秒内的连续变化合并成一次。

```js
nk.on('onPlayerChange', ({ rev, changes, snapshot }) => {
  // changes 是这次合并的变化：track、index、play、loading、seek、queue、mode
  // snapshot 不带整条队列；changes 里有 queue 时再调 nk.player.snapshot() 取
});
```

事件可能比快照晚到：拿 `rev` 比一下，比手上的小就丢掉。

### 队列项 ID 与会话：`player.items`（#57）

快照多三个字段：

- `sessionId`：每次启动 App 换一个；变了说明对方重启过，修订号从头算。
- `itemId`：当前这一项的 ID。
- `items`：和 `queue` 一一对应的队列项 ID（`snapshot({ queue: true })` 时才有）。

同一首歌在队列里出现多次时，每一项的 ID 不同。队列改动后，没动的项 ID 不变，被移动的项尽量沿用原 ID，新加的项拿新 ID。ID 只在本机这次运行里有效，不要存下来跨重启用。

### 带回执的命令：`player.execute`（#57）

```js
const r = await nk.player.execute({ op: 'remove', item: 'q1f', expect: { queueRev: 12 } });
// 成功：{ ok:true, settled, rev, queueRev, snapshot }
// 失败：{ ok:false, reason, message, snapshot }，reason 是 conflict / not_found / invalid / empty / load_failed / superseded
```

| `op` | 参数 | 说明 |
|---|---|---|
| `play` / `pause` / `toggle` | | 显式播放、暂停（缓冲中暂停会取消自动播放） |
| `next` / `prev` | | 切歌 |
| `seek` | `position` | 跳到毫秒位置 |
| `playItem` | `item`，`position?` | 播放指定队列项 |
| `add` | `tracks`，`after?`：`'end'`（默认）/ `'current'` / 队列项 ID | 加到队列里，不打断当前播放 |
| `remove` | `item` | 移除一项（不能移除正在放的那项） |
| `move` | `item`，`to`（目标下标） | 移动一项 |
| `clearUpcoming` | | 只留正在放的这首 |
| `replace` | `tracks`，`index?`，`position?`，`mode?`，`play?`（默认 true） | 换整个队列；随机模式下不会重新洗牌 |
| `mode` | `mode` | 精确设置播放模式 |

- `expect`：`{ queueRev }` 队列修订号不符、`{ item }` 当前项不符时返回 `conflict`，不执行。改队列和切歌的命令建议都带上，避免旧指令作用到新队列。
- `wait: true`：会触发加载的命令（`next`、`prev`、`playItem`、`replace`）等到加载结束再返回，`settled` 为 true；不等时返回「已接受」（`settled:false`），最终结果看后续的 `onPlayerChange`。
- 现有的 `nk.player.play()` 等调用照旧可用。

### 播放模式：`player.mode`

`nk.player.setMode('loop_all' | 'loop_one' | 'shuffle' | 'heartbeat')`，需要 `player.control`。当前这首开不了心动模式（音源不支持或找不到「我喜欢」）时 `heartbeat` 不生效。

---

## 跨设备曲目引用：`player.resolveTrack`

本机的曲目 id 只有本机认识。要交给另一台设备，先转成引用：

```js
const ref = nk.player.refOf(track);      // 不支持的曲目返回 null
// 另一台设备上
const r = await nk.player.resolveTrack(ref);
if (r.ok) nk.player.playTracks([r.track]);
else nk.ui.toast(r.message);             // r.reason 见下表
```

引用有三种，都不带本地绝对路径、播放地址和账号密码：

```js
{ kind: 'plugin', plugin: 'qqmusic', id: '原始曲目 id', title, artist, album, duration, cover? }
{ kind: 'webdav', library: '曲库标识', path: '相对起始路径的路径', title, artist, album, duration }
{ kind: 'local', title, artist, album, duration, size? }
```

- `plugin`：音源插件 id 加插件自己的原始曲目 id。
- `webdav`：`library` 是「服务器主机名 + 起始路径」的摘要，两台设备连同一个 WebDAV 地址时相同；`path` 不能以 `/` 开头，不能有 `..`。
- `local`（#57）：本地文件只带显示信息和文件大小。目标设备在自己的本地曲库里找同一副本：歌名一致、歌手一致（引用里有时）、时长差 2 秒以内，有大小时优先选大小一致的；结果里 `exact: true` 表示大小也一致。

`resolveTrack` 的结果：

| 结果 | 说明 |
|---|---|
| `{ ok: true, track, verified }` | `verified: true` 表示音源插件或 WebDAV 服务器确认过这首歌存在 |
| `reason: 'plugin_missing'` | 没装这个音源插件 |
| `reason: 'plugin_off'` | 装了但关着 |
| `reason: 'not_source'` | 不是音源插件 |
| `reason: 'login_required'` | 音源插件说要先登录 |
| `reason: 'not_found'` | 音源插件或 WebDAV 服务器说没有这首 |
| `reason: 'library_missing'` | 这台设备没连同一个 WebDAV 曲库 |
| `reason: 'no_local_copy'` | 本机本地曲库里没有对应的歌 |
| `reason: 'unreadable'` | 找到了但文件读不到（被删、移走） |
| `reason: 'invalid_ref'` | 引用格式不对 |
| `reason: 'error'` | 其他错误（网络、插件出错），看 `message` |

### 音源插件：`track(id)`（可选）

音源插件实现了 `track(id)` 时，本体用它确认歌曲存在并取最新信息：

| 返回 | 含义 |
|---|---|
| 曲目对象 | 找到了 |
| `null` 或 `{ error: 'notFound' }` | 没有这首 |
| `{ error: 'login' }` | 要先登录 |
| `{ error: '其他', message }` | 其他错误 |

没实现 `track` 时，本体用引用里的歌名等信息直接拼出曲目，`verified` 为 `false`。

### 在这台设备上找能放的同一首：`player.matchTrack`

`resolveTrack` 只认原来的音源；对方用的音源本机没有时，用这个在本地音乐和别的音源里找。

```js
const r = await nk.player.matchTrack({ kind: 'plugin', plugin: 'netease', id: '123', title, artist, album, duration });
// kind / plugin / id 可以不给，只给歌名、歌手、专辑、时长
if (r.level === 'same' || r.level === 'sure') play(r.track);   // r.via 是音源名，本地音乐是空的
```

| `level` | 含义 |
|---|---|
| `same` | 原来的音源、原来的编号，本机能放整首 |
| `sure` | 本地音乐或别的音源里的同一版：歌名、歌手、版本标记一致，时长差 3 秒以内，而且能放整首 |
| `maybe` | 没有把握，`track` 是 `null`，`candidates` 是最像的几首（`{ track, score, why, via }`，`why` 是差在哪：`version` / `duration` / `title` / `artist`），要由用户挑 |
| `none` | 没找到。`reason` 是原音源放不了的原因（同 `resolveTrack`，另有 `unplayable`）或 `not_found`，`message` 是给人看的说明 |

- 版本标记指 Live、伴奏、翻唱、Remix、加速这些字，歌名和专辑名都看；对不上就不会是 `sure`。
- 每次会到用户开着的每个音源里各搜一次，还会取一次播放地址。只在快要用到时调，结果自己记着，不要整张列表一起找。

---

## 自己的播放队列（`player.queues`）

插件可以在播放列表里开自己的一份队列，和用户的列表并排，来回切换，互不影响。适合「列表由别处决定、但用户还想随时听自己的」这类功能。

```js
nk.registerFeature({
  // 播放列表顶上多一个切换；visibleWhen 和 entries 的写法一样，route 默认等于 id；
  // route 写成 '' 时列表上面不画插件那块，只有歌（player.queues@4）
  queues: [{ id: 'room', title: '一起听', visibleWhen: '$store.on' }],
  // 切过去以后，列表上方画的是 render(ctx)，ctx.route 是上面的 route
  render(ctx) { return { type: 'text', text: '…' }; },
});

await nk.player.execute({ slot: 'room', op: 'openQueue', from: 'current' }); // 照着正在放的开一份并用上，声音不断
await nk.player.execute({ slot: 'room', op: 'replace', tracks, index: 0, position: 12000 });
const s = nk.player.snapshot({ slot: 'room' });   // 多带 open（开没开）和 active（是不是正用着）
```

| 命令（都要带 `slot`） | 作用 |
|---|---|
| `openQueue` | 开一份。`from: 'current'` 照着正在放的开；不写就是空的。`use: false` 先不用上；`locked: true` 时用户不能改里面的歌，点了别的歌就回到自己的列表。`apart: true`：里面照样能改、能切，在别处点了一张列表时回到自己的列表，不把这份整个换掉。`advance: 'plugin'`：放完或放不了时停住，不自己进下一首（也不提前接、不混音过渡），由插件切。后两个 `player.queues@3` 起 |
| `swap` | 换掉列表但不打断正在放的：`tracks`、`index`，`index` 那首必须就是正在放的，不是就返回 `conflict`。`player.queues@3` 起 |
| `useQueue` / `leaveQueue` | 换上这份 / 换回用户自己的，`play: true` 时换过去就放 |
| `queueStatus` | 报这份队列的状态：`tone`（`ok` 绿 / `busy` 黄 / `bad` 红，空的不显示）、`text`（灯旁边的短字，最多 8 个字）、`live`（要不要在后台保持同步）。每次整个换掉。`player.queues@2` 起 |
| `closeQueue` | 关掉。正用着时回到用户自己的列表和位置；`from: 'current'` 开的、这首也在自己列表里时接着放不断 |

- 其余命令和平常的 `nk.player.execute` 一样，只是带上 `slot`。用户切走以后这份停着：没有声音，正在放的话进度按时间走、到头进下一首，命令只改这份的数据，用户在听的一点不动；切回来从走到的地方接着出声。停着时放不放得了要等切回来才知道。
- `queueStatus` 的灯画在播放列表的标签上，用户在看别的列表时也看得到；页面里自己再放一个 `status` 节点。
- `live: true` 表示这份要一直和别处同步：应用在后台时本体尽量不让系统断网、停计时。在放歌时一直保持；没在放歌时最多 30 分钟，之后停下，回到前台再接上。用完要报 `live: false` 或关掉队列。各平台不一样：
  - 安卓：开着时有一条常驻通知，写着队列名和 `text`；厂商自己的省电限制仍然可能停掉应用。
  - iOS：只有正在出声时系统才让应用在后台运行，停着时几秒后就会断，没有办法保持。
  - 桌面：窗口关到托盘、最小化都不影响；电脑睡眠时会断。
- 不管哪个平台都要当作随时会断来写：听 `onLifecycle` 的 `network`（`online: true`）和 `foreground`，来了就立刻重连，别等退避。
- 停着的那份 `items` 是临时编号，列表一变就失效，用之前重新取快照。
- 切换时会收到 `onPlayerChange`，再用 `snapshot({ slot }).active` 判断用户在听哪份。
- `snapshot({ slot: '@own' })` 是用户自己的列表，正在用插件那份时也读得到；只能读。`player.queues@3` 起。
- 用户的列表和进度一直单独保存，重启应用后恢复的是用户自己的；插件停用、更新或卸载时它开的队列一起关掉。
- 控制别的设备时不显示插件的队列。

## 私信（`messages.compose`、`opens`）

插件想把一段文字（比如邀请链接）用私信发给用户的朋友时，请本体弹一个窗：

```js
const r = await nk.messages.compose({ source: 'netease', title: '私信邀请', text: '来和我一起听歌：https://…' });
// { ok: true, name: '对方的名字' } 或 { ok: false, reason, message }
```

- `card`（可选，对象，最多 2000 字）和 `cardText`：想发成平台自己的卡片时带上，例如 `{ card: { type: 'together', roomId }, cardText: '卡片上的字' }`。音源插件实现了 `sendCard(uid, card)` 时，弹窗里多一个「发卡片 / 发文字」的选择，默认发卡片；没实现就只发 `text`。`cardTitle` 是卡片的标题，发送途中先照着 `cardText` 和它画一张，平台那边有了再换。卡片没发出去不会自己换成文字再发，由用户改选。返回里的 `as` 是 `card` 或 `text`。
- `source` 是用哪个音源插件的账号发（要实现 `sendMessage`）。弹窗写明来自哪个插件、要发的全文，列出最近联系的人和关注的人，能按名字找；用户挑一个人、点了「发送」才发，一次一个人。
- 插件拿不到名单，也不能自己发：只知道发没发成、对方叫什么。和「私信」这个尝鲜开关开没开无关。
- `reason`：`cancelled` 用户取消；`not_found` 没有这个音源插件；`unsupported` 它还不能发私信；`login_required` 没登录；`failed` 没发成，`message` 写着原因；`unknown` 没等到回应，可能已经发出去。
- 「私信」这个尝鲜开关开着时，用户点了发送弹窗就收起、在后台发，没发成的留在和对方的对话里由用户重发；没开时弹窗等到有结果才关。两种情况都等有结果才返回。

反过来，音源插件在私信里认出了能交给别的插件处理的内容时，给那条消息带上 `open`。接收的插件要在注册对象里声明：

```js
nk.registerFeature({
  opens: [{ id: 'join', visibleWhen: '$store.on' }],   // visibleWhen 和 entries 的写法一样
  onAction(action, payload) { if (action === 'join') return join(payload.value); },
});
```

- 私信里画成一张卡片，用户点了按钮才调 `onAction(open.action, { value: open.value })`，返回值和平常的 `onAction` 一样。没声明过的动作不会被调。
- `open.cover` 是卡片左边的小图；`open.value` 是空的表示认出了是什么、但打不开，卡片上写「到官方 App 里点开」，不给按钮。这条消息的 `text` 照常显示，里面的链接会去掉。
- 插件没装、关着、`visibleWhen` 没满足时，卡片上写清楚差哪一步，按钮带用户过去，不替用户安装或打开。

## 播放接力：`player.handoff`

三步，每一步都等引擎真的到位才返回：

```js
// 目标设备：准备队列和进度，但不出声
const p = await nk.player.handoff.prepare({ tracks, index: 3, position: 61000, mode: 'loop_all' });
if (!p.ok) return report(p.reason);       // 告诉原设备：准备失败，继续放

// 原设备：确认暂停，拿到最终进度
const { position } = await nk.player.handoff.release();

// 目标设备：从最终进度开始
await nk.player.handoff.start({ position });
```

| 接口 | 说明 | 结果 |
|---|---|---|
| `prepare({ tracks, index?, position?, mode?, timeout? })` | 换成这组歌、停在 `index` 的 `position`，不出声；等到当前这首打开再返回。`tracks` 里可以是曲目对象，也可以是引用（有 `kind` 字段的会先 `resolveTrack`）；解析不出来的歌跳过，要放的那首解析不出来就失败。`timeout` 1–30 秒，默认 15 秒 | `{ ok, skipped, snapshot }` 或 `{ ok:false, reason, message }`；`reason` 可能是 `invalid`、`load_failed`、`timeout`、`superseded`（准备期间被换掉了），以及 `resolveTrack` 的原因 |
| `release()` | 暂停（缓冲中的就取消自动播放），等引擎确实停下再读进度 | `{ ok, position, snapshot }` |
| `start({ position? })` | 跳到 `position`（不给就从当前进度），开始放，等到出声再返回 | `{ ok, snapshot }` 或 `{ ok:false, reason:'empty' / 'load_failed' }` |

目标设备准备失败、或者等不到它的回应时，原设备调 `nk.player.play()` 接着放。

---

### 接力事务：`player.handoffTx`（#57）

需要「有确认、有取消、可查询」时用这一组；上面的 `prepare / release / start` 照旧可用。事务 ID 由目标设备生成，插件和服务器把它带给原设备。

```js
// 目标：只解析并检查当前这首能不能在本机放（音源插件会实际取一次播放地址），不动自己的播放队列
const p = await nk.player.handoff.prepareTx({ tracks: refs, index: 3, ttl: 60000 });
// { ok, txId, expiresAt, track, warning? }；warning: 'trial_only' 表示本机只能放试听片段

// 原设备：核对期望后停止出声，返回实际停下时的状态
const f = await nk.player.handoff.freeze({ txId, expect: { item: lastItemId } });
// { ok, txId, wasPlaying, position, index, mode, itemId, tracks: [引用或 null], snapshot }；期望不符返回 reason:'conflict'，不停

// 目标：按最终快照提交（原来暂停的接力后仍暂停）；重复提交返回同一个结果
const c = await nk.player.handoff.commit({ txId, snapshot: f });   // { ok, state:'committed' / 'failed', ... }

await nk.player.handoff.abort({ txId, role?, resume? });   // 原设备 resume:true 时接着放
await nk.player.handoff.status(txId, role?);               // { state: prepared / expired / frozen / committing / committed / failed / aborted / unknown }
```

- 后面的歌按原顺序放进队列，到播放时再由本机的音源、WebDAV、本地曲库解析；只有当前这首在准备和提交时验证。
- 准备好的事务默认 60 秒过期（`ttl` 5 秒–5 分钟）；过期、取消后不能提交。
- 事务只在内存里：App 重启后查询为 `unknown`，表示结果不明，应该提示用户，不要自动恢复原设备。
- 原设备失联时：`await nk.player.handoff.takeover({ tracks, index, position, mode })` 会先弹本体提醒「无法确认原设备已经停下」，用户确认后才在本机从这个进度开始放。正常接力不要走这条路。

## 事件订阅：`events.on`

```js
const off = nk.on('onPlayerChange', (e) => { … });
off();                                   // 或 nk.off('onPlayerChange', fn)
```

和在注册对象里导出同名函数等价（两种写法可以同时用，导出的函数先跑），一个事件可以挂多个函数。权限和导出函数一样：`onTrackChange`、`onPlayState`、`onPlayerChange` 要 `player.read`，`onLikeChange` 要 `library.read`。

---

## 本体弹窗：`ui.confirm` / `ui.prompt` / `ui.choose`

弹窗由本体画，标题上方固定写「来自插件 · 插件名」，插件改不掉。同一个插件同时只能有一个弹窗在等回答（再弹会报错）；5 分钟没人理、插件被关掉时当作取消。

```js
const ok = await nk.ui.confirm('清空同步记录？', '清空后其他设备也会看不到', { ok: '清空', danger: true });   // true / false
const name = await nk.ui.prompt('给这台设备起个名字', { value: '客厅电脑', hint: '名字', password: false }); // 字符串，取消为 null
const id = await nk.ui.choose('同步到哪台设备', [{ id: 'pc', label: '书房电脑', sub: '在线' }, 'phone'], { selected: ['pc'] });
const ids = await nk.ui.choose('同步哪些内容', ['喜欢', '歌单', '播放进度'], { multi: true });                  // 数组，取消为 null
```

选项可以是字符串（id 和文字相同）或 `{ id, label, sub? }`，最多 50 个。标题最长 80 字，正文最长 1000 字，按钮文字最长 12 字。

### 二维码：`ui.qr`（#57）

```js
// 显示二维码（本体画），下面可以配一行文字配对码；用户点「完成」返回 true，插件调 close() 或超时返回 false
const shown = nk.ui.qr.show('https://sync.example.com/pair?c=8F3K', { title: '用手机扫码加入', sub: '5 分钟内有效', code: '8F3K-2Q' });
// 对方配对成功后插件自己关掉
nk.ui.qr.close();          // 关掉这个插件当前的本体弹窗（nk.ui.close() 同义）

// 读配对码：用户输入文字，或点「从图片识别二维码」选一张截图 / 照片；取消为 null
const code = await nk.ui.qr.read({ title: '输入另一台设备上的配对码' });
```

- 内容最长 1024 字符。文字配对码是各端都能用的入口；从图片识别在安卓、iOS、桌面都支持。
- 和其它本体弹窗一样，同一插件同时只能有一个。

### 设备身份：`device.identity`（#57）

```js
nk.device.identity();   // { id: '32 位十六进制', name: '书房电脑', platform: 'desktop' / 'android' / 'ios', app: '版本号' }
```

- `id` 每个插件不同（本机随机密钥 + 插件 id 算出），重启、更新插件都不变；不进备份和配置快照，所以换机后是新 id。
- `name` 是电脑名 / 手机型号，用户在系统里改了这里跟着变。设备改名、移除、在线状态由插件和服务器自己管。
- 设备凭证（配对后服务器发的令牌）存进 `nk.secureStorage`，见下一节。

### 设备凭证：`storage.secure`（#57）

```js
if (nk.host.has('storage.secure')) {
  await nk.secureStorage.set('deviceToken', token);   // 值是字符串，null 等于删除
  const t = await nk.secureStorage.get('deviceToken'); // 没有就是 null
  await nk.secureStorage.keys();                       // ['deviceToken']
  await nk.secureStorage.remove('deviceToken');
}
```

- 存进系统密钥库：Windows DPAPI、macOS 钥匙串、Linux Secret Service（要装 `secret-tool`）、Android Keystore、iOS 钥匙串。没有密钥库的设备不报这个能力。
- 每个插件只能读写自己的。需要 `storage` 权限。
- 键名只能用字母、数字和 `_ . -`，最长 64 个字符；每个插件最多 32 项，每项最多 16384 个字符。
- 不进备份、配置快照和账号迁移；卸载插件时一起删掉。换设备、重装系统后要重新配对。
- 适合放配对令牌、设备密钥这类小东西；普通设置和缓存继续用 `nk.store`。

### 生命周期通知：`events.lifecycle`（#57）

```js
nk.on('onLifecycle', (e) => {
  // e.type: 'foreground' | 'background' | 'network' | 'disable' | 'uninstall'
  // network 时还有 e.online、e.kind（'wifi' / 'cellular' / 'ethernet' / 'other' / 'none'）、
  // e.blocked（网络是好的，但系统不让应用在后台用；只有安卓会有）
});
```

- 只发给**正在运行**的插件，不会为了这个把闲置插件拉起来。
- 网络恢复或换了网络时，本体管理的长连接（`net.session`）会立刻重连，不用等退避时间。手机上从一个网络换到另一个时，连着的也会断开重开（旧网络上的连接很快就不通了）；回到前台时，正在等退避的马上重连。
- `disable` / `uninstall`：插件被停用或删除前发，给 1.5 秒收尾（比如告诉服务器「我下线了」），之后照常关闭。删除时插件的权限已经收回，只适合本地清理和已有长连接上的告别。

---

## 长连接：`net.pair` / `net.session`

本体管理的 WebSocket。插件只能连**用户配对过**的服务器，每次连接（包括重连）都重新检查 `network` / `lan` 权限和 `@hosts`。

```js
if (!(await nk.net.pair('wss://sync.example.com'))) return;   // 第一次弹本体确认框，之后直接返回 true

const ws = nk.net.session('wss://sync.example.com/v1/ws', { protocols: ['nk-sync.1'], headers: { Authorization: 'Bearer …' } });
ws.onOpen = () => ws.send({ hello: nk.player.snapshot({ queue: false }) });   // 对象会转成 JSON
ws.onMessage = (data, binary) => { … };                                       // binary 为 true 时 data 是 Base64
ws.onClose = ({ code, reason, willRetry }) => { … };
ws.onState = (state) => { … };   // connecting / open / reconnecting / suspended / closed
ws.close();                       // 插件主动关闭后不再重连
```

**配对**：按「协议 + 主机 + 端口」记，`https://` 和 `wss://` 算同一个（`ws://` 和 `http://` 同理）。确认框里写着服务器地址；地址没加密（`ws://` 且不在局域网）时额外提醒。配对记录在插件详情页「已配对的服务器」里，用户可以逐个解除；插件也可以调 `nk.net.unpair(url)`（不给地址就全部解除）。解除后这个服务器上的连接立刻断开。删除插件时配对记录一起删掉。

**重连**：断线后按 1、2、4……最长 60 秒（带一点随机）退避重连，连上后计数清零。服务器用 **4000–4999** 关闭表示「别再连」（比如令牌失效）；`reconnect: false` 时也不重连。插件收到 `onClose` 时看 `willRetry` 就知道会不会再连。

**前后台**：App 在前台、或正在放歌时保持连接；手机切到后台且没在放歌，30 秒后本体主动以 1001 断开（服务器上显示离线），状态变成 `suspended`，回到前台或开始放歌时自动重连。插件自己的播放队列报了 `live: true` 而且还在后台保持时（见「自己的播放队列」）不断开（`net.session@2`）。桌面端一直算前台。

**断开时机**：插件被停用、删除、因空闲被回收（有长连接的插件不做空闲回收）、收回 `network` 或 `lan` 权限、解除配对。

**限制**：每个插件最多 4 个连接；单条消息最大 1 MB（超出的收到时丢掉，发送时报错）；30 秒一次 ping；不跟随重定向。`send` 在没连上时返回 `false`，不排队。

---

## 备份绑定：`backup.transport`

「配对一次，备份也连上」：插件把**已配对**的服务器设成「设置 → 备份」的上传目标，之后可以替用户触发上传。备份内容、加密口令、是否带账号登录都按用户在备份页的设置；插件拿不到加密口令，也**不能恢复**（恢复只能用户在设置里点）。

```js
await nk.net.pair('https://sync.example.com');
const r = await nk.backup.bind({ url: 'https://sync.example.com/backup/', token: '…' });  // 弹本体确认框
// r = { ok, bound, available, host, last, encrypted, withLogin }；用户取消时 ok:false, reason:'cancelled'
await nk.backup.upload();     // { ok:true, at } 或 { ok:false, reason:'too_soon', retryAfter } / { ok:false, reason:'failed', message }
nk.backup.state();            // 同 bind 的结果（不含 ok）；不是这个插件绑定的只有 { bound:false, available }
nk.backup.unbind();
```

- 上传是 `PUT <url>/nekoplay-backup.json`，带 `Authorization: Bearer <token>`（不给 `token` 就不带认证头）；内容和 WebDAV 备份完全相同，设了加密口令就是密文信封。服务器只要能存取这一个文件。
- 绑定时原来的 WebDAV 地址和账号先存起来，解除时还原。用户在备份页能看到「已绑定到插件配对的服务器」并随时解除。
- 插件触发上传最多一分钟一次；每次都重新检查 `network` / `lan` / `@hosts`。
- 自动解除：收回 `backup`、`network` 或 `lan`，解除这个服务器的配对，删除插件。
- 一台设备同时只有一个绑定；别的插件再绑定会替换（确认框里会写明）。

---

## 登录数据同步：`credentials.sync`

本体负责选账号、加密和导入；插件只触发、搬运密文、显示结果。插件在任何一步都拿不到明文 Cookie 或令牌。

```js
const out = await nk.credentials.export();
// 本体弹框：勾选账号（装了且登录过的音源插件、配好的 WebDAV 曲库）+ 设一个至少 8 位的密码
// out = { ok:true, envelope, accounts:['网易云音乐', …] } 或 { ok:false, reason:'cancelled' / 'nothing' }

const res = await nk.credentials.import(envelope);   // 对象或 JSON 字符串都行
// 本体弹框：输入密码（错了留在弹框里重输）→ 勾选要导入的账号
// res = { ok:true, imported:['网易云音乐'], skipped:['本机没装的插件 id'] } 或 { ok:false, reason:'cancelled' / 'nothing', skipped }
```

- 信封格式和加密备份相同（AES-256-CBC + 校验），外层带 `kind: 'nekoplay-credentials'`；不是这个格式的直接报错，不弹框。
- 导入只写进**本机已安装的音源插件**的存储和 WebDAV 曲库，整份替换；写完重启这些音源插件让新登录生效。本机没装的插件跳过并在结果里列出。
- 信封最大 2 MB。

---

## 远端会话：`player.remote`（#57）

插件把**另一台设备**的播放状态发布到本机。用户在播放条或播放页的「播放设备」按钮里选中它后，播放条、播放页、队列、进度条、桌面歌词、Windows 系统媒体控件、媒体键和托盘菜单都改为显示那台设备，并把操作转给插件。本机实际在放的歌不受影响，用户随时可以切回本机。

```js
const sid = await nk.player.session.registerProvider({
  name: '客厅电脑',             // 必填，最多 40 字
  platform: 'windows',
  connected: true,
  ops: ['play', 'pause', 'toggle', 'next', 'prev', 'seek', 'playItem', 'add', 'remove', 'move', 'clearUpcoming', 'replace', 'mode'],  // 省略 = 全部
  actions: [{ id: 'here', label: '在此设备播放' }],   // 设备列表里这台设备下面的按钮，最多 6 个
  snapshot,                     // 那台设备 nk.player.snapshot({ queue: true }) 的结果
});
await nk.player.session.update(sid, { snapshot });             // 只带变化的字段；snapshot 不带 queue 时沿用上次的队列
await nk.player.session.update(sid, { connected: false, error: '网络断了' });
await nk.player.session.unregister(sid);
await nk.player.session.target();   // { kind:'local' } / { kind:'remote', session, name, connected } / { kind:'other' }

nk.registerFeature({
  // 用户在这里操作时调用；cmd 和 nk.player.execute 的格式相同，另外带 session
  async onRemoteCommand(cmd) {
    // cmd = { session, op:'next' } / { op:'seek', position } / { op:'playItem', item } / { op:'add', tracks:[引用…], after } / { op:'action', id } …
    const r = await sendToThatDevice(cmd);   // 那台设备收到后调 nk.player.execute(cmd)
    return { ok: r.ok, message: r.message, snapshot: r.snapshot };   // 带 snapshot 会立刻刷新显示
  },
  onSessionTarget(e) { /* { session, selected } 用户选中 / 取消这台设备，可以用来调整同步频率 */ },
});
```

- **快照**：格式和 `nk.player.snapshot({ queue: true })` 相同。队列项可以是 `refOf` 给的引用（带 `kind`），本机能认出时显示本机曲目（歌词、喜欢都能用），认不出只显示歌名、歌手和封面。进度按收到快照的时间往前推，不受两台设备时钟差影响。队列保留全部项目，本体按需解析。
- **长队列**：默认仍发送完整的 `replace`。插件可在 `ops` 额外声明 `replacePage`。超过 500 项时本体会依次发送 `{op:"replacePage", transfer, offset, total, tracks, index, mode?}`，每页最多 500 项，`index` 为全局序号。插件按会话和 transfer 暂存，校验 offset 连续，每页返回 `{ok:true}` 后才会发下一页。收齐后一次执行 `replace`。遇到新传输、失败、断连或超时请丢弃未完成的暂存。
- **命令**：`tracks` 里是跨设备引用（本机曲目能转成引用时）或曲目信息；播放设备把命令原样交给 `nk.player.execute`，执行的是本机入口，不会再被转走。`seek` 会先在本机把进度挪过去。插件返回 `{ ok:false, message }` 时本体把 `message` 提示给用户；8 秒没回应提示「设备没有回应」。
- **断开**：`connected:false` 时保留选中、显示「已断开」，用户的操作不发出，也不会落到本机；恢复后插件推最新快照，断开期间的操作不会重放。
- **结束**：插件调 `unregister`、被停用、删除或收回权限时，它发布的会话全部撤掉；正在控制的话切回本机并提示。
- 私人 FM 等只有本机能做的操作，在控制远端时会提示先切回本机。
- 各平台的系统控件：

| 平台 | 控制远端时 | 说明 |
| --- | --- | --- |
| Windows | 系统媒体浮窗（SMTC）、媒体键、全局快捷键、托盘菜单显示并控制远端 | 本机不出声也能用 |
| 安卓 | 通知栏、锁屏、耳机 / 蓝牙按键、小部件显示并控制远端 | 媒体会话换成远端播放器，本机播放器不动；App 被系统结束后要重新打开才会恢复 |
| iOS | 锁屏 / 控制中心、耳机按键控制远端 | iOS 只给持有播放音频会话的 App 显示锁屏信息：本机从没出过声时锁屏可能不出现，需要先在本机放过歌；App 被挂起后插件也停止同步 |
| macOS、Linux | App 内的播放条、播放页、桌面歌词、快捷键 | 没有接系统媒体控件 |

- **音量**（`player.remote@2`，#107）：`ops` 里写了 `volume` 的会话，「播放设备」面板会显示音量条，拖完发 `{ op:'volume', volume: 0~1 }`；快照里带 `volume`（0~1）时面板显示那台设备当前的音量。`volume` 要明确写进 `ops` 才算支持，省略 `ops` 时不包括它。
- 以上都依赖同步插件保持运行；`@background true` 只代表 App 启动时就加载插件，App 在后台被系统挂起或结束时插件也会停。
- **投放会话**（`player.remote@3`，#143）：投放插件（DLNA 之类）把「本机投到一台设备上」发布成远端会话，界面跟着设备走：
  - `registerProvider({ ..., cast: true })`：注册后直接切到这个会话（不用用户再去面板里选），本机正在放的歌暂停，电脑不出声。面板和播放条上写「正在投放」。
  - 快照的 `track` 里写 `served: url`（`nk.lan.serve` 返回的地址）时，本体认回本机那首歌，歌词、喜欢照常能用；只认自己开过的地址。
  - 快照带 `positionKnown: false` 表示设备这次报不出可靠进度：时间显示 `--:--`，进度不往前推，歌词不高亮。不写时沿用上次的值，默认可信。
  - `unregister(sid, { message })`：给结束原因（如「设备停止了播放」），本体提示「原因：设备名」；不给时投放会话提示「投放已结束」，其它会话照旧提示切回本机。

```js
const sid = await nk.player.session.registerProvider({
  name: '小米音箱', platform: 'dlna', cast: true, ops: ['play', 'pause', 'toggle', 'seek'],
  actions: [{ id: 'stop', label: '停止投放' }],
  snapshot: { track: { served: s.url, title: s.title, artist: s.artist, duration: s.duration },
    playing: true, position: 12000, duration: s.duration, positionKnown: true },
});
// 每秒问一次设备（AVTransport GetTransportInfo / GetPositionInfo）再 update；设备停了：
await nk.player.session.unregister(sid, { message: '设备停止了播放' });
```

---

## 投放设备：`player.cast`（#107）

让「播放设备」面板列出插件找到的投放设备（DLNA 音箱、电视……），本体不认任何具体协议。不需要额外权限，导出两个函数即可：

```js
nk.registerFeature({
  // 用户打开「播放设备」面板时调用，可以在这里搜一遍；最多等 8 秒，超时或出错沿用上次的列表
  async castDevices() {
    return [{ id: 'uuid:xxx', name: '客厅电视', sub: 'DLNA', active: false }];   // 也可以返回 { devices: [...] }
  },
  // 用户点了其中一台
  async onCast({ id }) {
    return { ok: true, toast: '已选用客厅电视' };  // toast 可选，成功时提示；{ ok:false, message } 时本体提示 message
  },
});
```

- 每个插件最多列 16 台，`id`、`name` 都不能为空，`name` 最多 40 字、`sub` 最多 60 字。`active: true` 的设备标成「正在投放」。
- `onCast` 返回后本体会再调一次 `castDevices()` 刷新列表（返回里带 `refresh: false` 可以跳过）。
- 投放是另起一路：不改变面板上方「正在哪台设备上播放 / 控制」，怎么停止投放（比如再点一次弹出选项）由插件决定。
- 插件停用或删除时，它报的设备从面板上撤掉。
- 用 `nk.host.has('player.cast')` 判断本体支不支持；老本体上可以继续用设置页、曲目菜单这类入口。

---

## 逐账号迁移：`accounts.migrate`（#57）

和 `credentials.sync` 的区别：不用密码，改用**接收设备的公钥**加密，只有那一台设备能解开；按账号逐个导出、导入并验证，音源插件可以自己决定导出什么。

```js
// 接收设备（新手机）：把自己的公钥交给同步插件，由插件带到原设备（二维码、自己的服务器都行）
const me = await nk.accounts.recipient();
// { kind:'nekoplay-recipient', v:1, key:'base64 公钥', fp:'16 位指纹', name:'设备名', platform }

// 原设备：列出能迁移的账号（只有展示信息，不含凭据）
const list = await nk.accounts.list();
// [{ id:'plugin:ncm', name:'网易云音乐', kind:'plugin', migrate:'native' | 'storage', user:'昵称' }, { id:'webdav', kind:'webdav', migrate:'host', … }]

const out = await nk.accounts.exportEncrypted(['plugin:ncm'], me);   // 第一个参数是默认勾上的账号，null 表示全选
// 本体弹框：显示接收设备名和指纹，逐个勾选账号
// out = { ok:true, envelope, accounts:['网易云音乐'], failed:[] } 或 { ok:false, reason:'cancelled' / 'nothing' / 'export_failed' }

// 接收设备：
const res = await nk.accounts.importEncrypted(envelope);   // 对象或 JSON 字符串都行
// 本体弹框：显示来源设备，再勾一次
// res = { ok:true, results:[{ id, name, state, message? }] }
```

`state` 的取值：

| 值 | 含义 |
| --- | --- |
| `restored` | 导入了，并且验证通过 |
| `relogin_required` | 导入了，但插件说登录已失效，需要重新登录 |
| `unverified` | 导入了，暂时没法验证（插件没有 `verifyCredentials`，或网络不通） |
| `unsupported` | 本机没装这个音源插件，或插件版本不支持导入 |
| `skipped` | 用户没勾 |
| `failed` | 写入时出错 |

音源插件可选导出这三个函数（都没有时本体整份搬插件存储，即 `migrate:'storage'`）：

```js
nk.register({
  // 只导出真正需要的登录凭据，可以带自己的格式版本；返回值会被加密，插件以外谁都看不到
  exportCredentials() { return { format: 'ncm-v1', cookie: nk.store.get('cookie') }; },
  // 接收设备上调用，参数就是上面的返回值；返回 { ok:false, message } 表示这份凭据不能用
  importCredentials(p) { nk.store.set('cookie', p.cookie); return { ok: true }; },
  // 导入后调用，用来确认登录有效；网络问题请返回 { ok:false, reason:'network' }，本体会显示为 unverified
  async verifyCredentials() { return { ok: !!(await this.profile()) }; },
});
```

- 加密：X25519 临时密钥协商 + HMAC-SHA256 派生 + AES-256-CBC + HMAC-SHA256 校验，信封带接收设备指纹。被改过或发错设备都会直接报错，不弹框。
- 接收密钥只存在本机，不进备份、配置快照和 `credentials.sync`；重装应用后会换新密钥，旧信封解不开。
- 信封最大 2 MB。

---

## 配置快照：`backup.snapshot`（#57）

不含账号的配置快照，给「换机」「新设备先拿一份设置」用。生成和恢复都由本体弹窗让用户勾选，插件只拿到快照和结果。

```js
const r = await nk.backup.create({ scopes: ['settings', 'library'] });   // 弹本体框；插件要的范围默认勾上
// { ok:true, snapshot, omitted:['settings.ui.dlDir', 'library.liked.local', …] } 或 { ok:false, reason:'cancelled' / 'too_large' }

const info = await nk.backup.inspect(r.snapshot);
// { ok, v, at, from, app, scopes:[{ scope, label, count / liked / lists / image / items }] }，只看不写

const res = await nk.backup.restore(snapshot, { scopes: ['settings'] });   // 弹本体框（危险操作样式），显示来源和时间
// { ok:true, results:[{ scope:'settings', state:'ok', message:'部分设置重启后生效' }, { scope:'library', state:'skipped', message:'没选' },
//                     { scope:'plugins:xxx', state:'failed', message }] }
```

| 范围 | 内容 | 恢复方式 |
| --- | --- | --- |
| `settings` | 界面、效果器、歌词偏移设置 | 合并写入；本机目录、渲染方式等设备专属设置不进快照也不覆盖 |
| `skins` | 背景的模糊、透明度、位置；用户在弹窗勾「打包背景图片」才带图片（最大 4 MB） | 覆盖 |
| `plugins` | 插件脚本（最多 30 个） | 弹窗里逐个列出插件和它会得到的权限，勾选的走正常安装；同版本跳过，调用者自己不覆盖 |
| `library` | 本机喜欢和本地歌单（去掉本地文件歌） | 喜欢按快照替换，但保留本机自己的本地文件歌；歌单整体替换，不跨设备合并 |
| `recents` | 最近播放（去掉本地文件歌） | 替换 |
| `stats` | 听歌统计 | 替换 |

- 快照永远不含：账号登录状态（`ncm`、`qq`、各插件的 `storage`）、插件授权记录、配对过的服务器、WebDAV 备份地址、本机文件路径。账号迁移用 `credentials.sync`。
- 格式：`{ kind:'nekoplay-snapshot', v:1, at, from, app, scopes, data }`，明文 JSON，最大 8 MB；要加密由插件自己做。`v` 比本机支持的大会报错，提示先更新。
- 现有的 WebDAV 备份、本地导出照常可用，和快照互不影响。

## 插件之间互发消息：`bus`

让插件之间直接协作（比如同步插件问音源插件「这个曲目 id 在你那里叫什么」「账号还有效吗」），不用每次都给本体加接口。

```js
// 接收方：导出 onPluginMessage 才算接收；返回值原样交回发送方，抛错则发送方收到同样的错误
nk.registerFeature({
  onPluginMessage({ from, fromName, topic, data }) {
    if (from !== 'nk_sync') return null;          // from 由本体填写，可以信
    if (topic === 'ping') return { ok: true, version: '1.0' };
  },
});

// 发送方
nk.bus.peers();                                    // [{ id, name, version }]：已启用、愿意接收的插件
const r = await nk.bus.send('nk_music_ncm', 'ping', { want: 'status' });
```

- 只送达**已启用**、导出了 `onPluginMessage` 的插件；对方没运行时会先启动它。用 `nk.on('onPluginMessage', fn)` 订阅也能收到，但只有导出的函数的返回值会交回。
- 不需要额外权限：消息只带发送方愿意给的、接收方愿意回的东西，本体不转交任何插件的存储或登录状态。
- 限制：`topic` 1–64 字；`data` 序列化后最多 256 KB；每个发送方 10 秒内最多 50 条；对方 15 秒不回当作返回 `null`；不能发给自己。

