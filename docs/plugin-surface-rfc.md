# 方案：插件画面接口（Surface API，Plugin API v3 增量）

> 状态：设计稿，等确认后实现。起因是 #12（类 QQ 桌面歌词）：它想加一种新的桌面歌词样式，现在只能改本体 1100 多行。
> 目标：**本体一次性补齐「画面」这块积木，之后新的歌词样式、布局、配色、设置项、工具栏组合都只写插件。**

## 1. 为什么现在做不到

插件接口给了数据（`nk.player`、`transformLyric`）、页面控件（`render` 的 18 种节点）和几个固定槽位（`coverflow`、`scrub`、`meter`）。但插件**画不了自定义画面**：

- 页面控件是表单类的，没有自由排版、渐变、描边、逐字扫色。
- 现有槽位（3D 封面墙、长按快进、仪表）都是「本体先写好原生实现，插件只调参数」，所以每来一种新样式都要先改本体。
- 插件不能开窗口、不能注册全局热键，这两件事本来就该本体做。

结论：缺的是一个**插件描述画面、本体负责画和动**的通用接口，加上本体托管的窗口与热键能力。

## 2. 设计原则

1. **画面是数据，不是代码。** 插件返回一份画面描述（节点树），本体用 Compose 原生画。插件拿不到画布、执行不了原生代码，现有安全模型不变。
2. **JS 只在「事件」时跑，逐帧动画在本体。** 换句、改设置、窗口尺寸变化时调一次插件的 `layout(ctx)`；逐字扫色、间奏倒计时、换句淡入这类每帧变化的东西，用「实时值绑定」交给本体算。换句几秒一次，QuickJS 开销可以忽略。
3. **窗口机制归本体，内容归插件。** 透明置顶、拖动、八向缩放、跨屏记位置、锁定穿透、自动开启、全局热键这些对所有样式都一样，本体做一次，所有样式共用。
4. **只增不减。** 每个画面挂载点、节点类型、实时值都是一个能力名，插件用 `nk.host.has()` 探测；以后加能力不影响老插件。

## 3. 接口

### 3.1 注册

```js
// @id qq_desk_lyric
// @type view
// @api 3
// @minHost 0.7.1
// @permissions player.read, storage
nk.registerView({
  surface: 'desklyric',              // 挂到哪个画面：见 3.2
  title: '类 QQ 音乐样式',             // 出现在「桌面歌词样式」选项里
  window: { width: 860, height: 170, minWidth: 460, minHeight: 132, resizable: true },
  settings: [ /* 3.5 */ ],
  toolbar:  [ /* 3.6 */ ],
  layout(ctx) { return { nodes: [ /* 3.3 */ ] }; },
  onAction(id, payload) { /* 工具栏上插件自己的按钮 */ },
});
```

同一个挂载点可以装多个样式插件，用户在设置里选用哪一个；本体自带的 NEKOPLAY 样式永远是第一个选项，不装插件一切照旧。

### 3.2 挂载点（`surface`）

| 能力名 | 挂载点 | 本体负责的部分 |
|---|---|---|
| `surface.desklyric` | 电脑版桌面歌词悬浮窗 | 透明置顶窗、拖动、八向缩放、跨屏记位置、锁定穿透、悬停底板、工具栏、托盘菜单 |
| 以后按需加 | 播放页歌词、通知栏歌词、迷你播放条、桌面小组件 | 各自的容器和交互 |

新增挂载点是**唯一**需要改本体的情况之一，加一次后同类插件都不用改。

### 3.3 `layout(ctx)` 和节点

`ctx`（换句 / 改设置 / 尺寸变化时重算）：

```js
{
  w, h,                        // 可用区域（dp，已扣掉缩放边和工具栏）
  platform, lang, theme: { accent, k, s, bg },
  line:  { index, text, tr, hasWords, t },   // 当前句；没有歌词时为 null
  prev, next,                  // 同结构，可能为 null
  count, hasTranslation, instrumental,
  settings: { ... },           // 3.5 里声明的设置项的当前值
  fallback,                    // 没有歌词时本体建议显示的文字（歌名 - 歌手）
}
```

返回 `{ nodes: [...] }`。节点类型（v1 只做歌词需要的，够用再加）：

| 节点 | 主要字段 |
|---|---|
| `box` | `x` `y` `w` `h`（dp 或 `'50%'`）、`align`、`children`；`dir: 'col'/'row'`、`gap`、`weight` 做简单弹性排版 |
| `text` | `text`、`font: { family: 'app'/'sans'/'serif'/'mono', size, weight }`、`align: 'left'/'center'/'right'`、`fill`、`stroke`、`shadow`、`alpha`、`maxLines`、`overflow: 'ellipsis'`、`fit`、`sweep`、`key`、`enter`/`exit` |
| `rect` | `fill`、`radius`、`alpha` |

样式值：

- `fill`：`'#RRGGBB'`、`'$accent'` 这类主题变量（与仪表插件相同），或 `{ gradient: 'vertical', colors: [...] }`。
- `stroke`：`{ color, width }`；`shadow`：`{ color, dx, dy, blur }`。
- 字形外伸和描边的绘制余量由本体统一留（#10 的修复对所有样式自动生效）。

**`fit`（自适应字号）**：`{ group: 'main', min: 0.8 }`。同一 `group` 的文字一起缩到最长那行放得下，最多缩到 `min` 倍。量字宽在本体做，插件不需要测量接口。

**`key` + `enter` / `exit`（换句动画）**：节点 `key` 变了就播 `enter`（`'fade'`、`'slideUp'`、`'none'`，可带 `ms`）。

### 3.4 实时值绑定（逐帧，本体计算）

插件把会逐帧变化的地方写成绑定，本体每帧算，不回调 JS：

| 绑定 | 含义 |
|---|---|
| `sweep: { line: 'current', fill, mode: 'words'/'line' }` | 逐字扫色：本体按逐字时间轴算进度，用 `fill` 盖在已唱部分；没有逐字时间时 `line` 模式整句点亮 |
| `{ live: 'interlude', format: 'dots', max: 3 }` | 放在 `text` 字段里：间奏倒计时（下一句前 3 秒内显示 ●●●），不在间奏时节点自动隐藏 |
| `{ live: 'position', format: 'mm:ss' }` | 当前进度 |

这几个值本体本来就在算（`DeskLyricQqLayout.progress`、`interludeDots`），只是改成对所有样式开放。

### 3.5 设置项（`settings`）

插件声明，本体在「桌面歌词设置」里样式选项下面画原生设置行，值存在插件自己的 `nk.store`，改了立即重算 `layout`：

```js
settings: [
  { key: 'single', type: 'switch', label: '单行居中', default: false },
  { key: 'translate', type: 'switch', label: '显示翻译', default: true },
  { key: 'palette', type: 'select', label: '歌词配色', options: ['经典绿', '冰蓝', '樱粉', '琥珀', '自定义'], default: 0 },
  { key: 'colors', type: 'colors', label: '自定义渐变与描边', count: 5, when: { palette: 4 } },
  { key: 'font', type: 'select', label: '字体', options: [{ value: 'app', label: '跟随应用' }, { value: 'sans', label: '无衬线' }, { value: 'serif', label: '衬线' }, { value: 'mono', label: '等宽' }] },
  { key: 'scale', type: 'slider', label: '字号', min: 0.8, max: 1.2, step: 0.05, default: 1 },
]
```

类型：`switch` `select` `slider` `color` `colors` `text`；`when` 控制显隐。颜色格式由本体校验，插件拿到的永远是合法值。

### 3.6 工具栏（`toolbar`）

```js
toolbar: ['host:prev', 'host:toggle', 'host:next', '|', 'host:offset-500', 'host:offset+500', '|',
          'host:player', 'host:settings', 'host:lock', 'host:close',
          { id: 'mine', icon: 'heart', title: '喜欢' }]          // 插件自己的按钮 → onAction('mine')
```

`host:*` 是本体内置动作，按钮样式跟随皮肤。不写 `toolbar` 用本体默认工具栏。

### 3.7 本体托管的通用能力（所有样式共用，不属于插件）

这些来自 #12，但做成两种样式都能用的本体功能：

| 功能 | 说明 |
|---|---|
| 八向缩放、跨屏记位置 | 每种样式各记一份尺寸和位置；插件只给 `window` 里的默认值和最小值 |
| 播放时自动开启 | 桌面歌词设置里的开关 |
| 全局快捷键 | 开关桌面歌词、锁定 / 解锁；只在桌面歌词开着时注册锁定键，默认不占用组合键 |
| 锁定后穿透 | 两种样式一致：悬停 3 秒出解锁按钮，也可用快捷键或托盘解锁 |

快捷键先只给本体动作用。以后真要开放给插件，再加 `hotkey` 权限（中风险，安装时确认）。

## 4. 拿类 QQ 样式验证

| #12 里的功能 | 新接口里怎么写 |
|---|---|
| 单行居中 / 双语居中 / 双行奇偶固定槽位 | `layout` 里按 `ctx.line.index % 2` 决定上下槽，纯 JS 逻辑 |
| 按窗口宽高算字号 | `ctx.w`、`ctx.h` + 设置里的 `scale` |
| 两行同字号、长句缩小到 80% 再省略 | `fit: { group: 'main', min: 0.8 }` + `overflow: 'ellipsis'` |
| 未唱 / 已唱上下渐变、描边、阴影 | `fill` 渐变、`sweep.fill`、`stroke`、`shadow` |
| 逐字扫色，普通 LRC 整句点亮 | `sweep: { line: 'current', mode: 'words' }`（无逐字时自动整句） |
| 间奏倒计时 ●●● | `{ live: 'interlude', format: 'dots' }` |
| 纯音乐识别 | `ctx.instrumental` |
| 配色、字体、翻译、单行等设置 | `settings` |
| 工具栏：播放控制、时间微调、打开播放页 / 设置 | `toolbar` 的 `host:*` |
| 拖动、缩放、跨屏、自动开启、快捷键 | 本体通用能力（3.7） |

全部能表达，`DeskLyricQq.kt` 的 283 行变成一个约 150 行的插件，放进 NEKOPLAY_PLUGINS。

## 5. 改动范围

**本体（这次更新，一次性）**

1. `shared`：`SurfaceView`（节点树解析 + Compose 渲染 + 实时值绑定 + `fit` 分组测量）、设置项渲染与存储、`registerView` 注册与 `layout` 调用节流（同一帧多次触发只算一次，JS 超时沿用现有上限，出错回退本体样式并提示）。
2. `desktop`：从 #12 拿窗口缩放、跨屏几何、自动开启、Windows 快捷键，改成两种样式通用；桌面歌词窗口按所选样式渲染本体样式或插件画面。
3. 设置页：「桌面歌词样式」选项 = 本体样式 + 已启用的 `surface.desklyric` 插件；其余设置项保持在原位置，不挪子页。
4. `docs/plugin-api.md` 增加「画面插件（`@type view`）」一节，能力名：`surface.desklyric`、`view.text`、`view.box`、`view.rect`、`view.sweep`、`view.live`、`view.fit`、`view.settings`、`view.toolbar`。
5. 测试：节点解析、`fit` 分组、扫色进度、设置校验、坏数据回退；沿用 #12 的布局和缩放测试。

**插件仓库**

- 新增 `qq_desk_lyric.js`（类 QQ 样式）和一个最小示例插件，进 `index.json`，`smoke-test.mjs` 覆盖 `layout` 输出。

## 6. 以后什么时候还要改本体

能做到的是：**新样式、新布局、新配色、新设置、新工具栏组合都不改本体。**以下三种情况仍要改，但都是加一次、之后同类插件通用：

1. 新的挂载点（比如想让插件画播放页歌词）。
2. 新的节点类型或实时值（比如图片、频谱条、粒子）。
3. 新的系统能力（新的系统接口、音频处理）。

为了让第 2 条尽量少发生，v1 的节点和样式值按「歌词以外也能用」来定：`box`、`text`、`rect` 加渐变、描边、阴影、透明度、实时值，已经能拼出大多数卡片、歌词、状态条类画面。

## 7. 不做的事

- 不开放画布 / 绘图指令或网页渲染：性能和安全都没法保证，也会让五端表现不一致。
- 不给插件原生代码或文件访问。
- 不改 `@api 3` 已有接口的含义。

## 8. 与 #12 的关系

#12 的窗口、缩放、跨屏、快捷键、测试代码拿进本体（保留作者署名），渲染部分改写成插件。建议在 #12 里说明这个方向，征得作者同意后由本体分支实现，作者也可以接着维护插件。
