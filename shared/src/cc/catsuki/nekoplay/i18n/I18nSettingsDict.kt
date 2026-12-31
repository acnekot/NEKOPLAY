package cc.catsuki.nekoplay

/** 设置页、动效、桌面歌词、动态取色、VST、备份及选项条的英日词条；合进 I18nDict */
internal object I18nSettingsDict {
    val en: Map<String, String> = mapOf(
        "底栏" to "Tab bar", "%d 个" to "%d", "恢复默认" to "Restore defaults", "已恢复默认底栏" to "Tab bar restored",
        "底栏最多放 5 个" to "The tab bar holds up to 5", "底栏至少留 2 个" to "Keep at least 2 in the tab bar", "主页要一直留着" to "Home always stays",
        // DeskLyric.kt
        "悬浮歌词主句大小（18–60）" to "Main font size for floating lyrics (18–60)",
        "单行极简、双行优先显示翻译，或双行显示下一句预告" to "Single line, two lines with translation first, or two lines with next line preview",
        "悬浮窗内文字的对齐方向" to "Text alignment inside the floating window",
        "已演唱部分的强调色" to "Highlight color for the sung portion",
        "调低后更融入桌面壁纸" to "Lower opacity blends better into your desktop wallpaper",
        "随播放进度平滑染色；关闭后整句以高亮色显示" to "Smoothly highlights as it plays; when off, the whole line uses the highlight color",
        "开启使用 800 粗体，关闭使用 500 常规字重" to "Uses 800 bold when on, or 500 regular weight when off",
        "在浅色或复杂壁纸上保持歌词清晰可读" to "Keeps lyrics readable over light or busy wallpapers",
        // LyricCard.kt & SkinStudioScreen.kt
        "主色" to "Accent",
        "圆角" to "Rounded",
        "45°切角" to "45° Chamfer",
        // 动态取色与选项
        "动态取色" to "Dynamic Color",
        "用一个颜色生成背景、栏位和主色：系统壁纸、自定义背景图、正在播放的封面，或者自己选" to
            "Generate background, bar, and accent colors from system wallpaper, custom background, current cover, or a custom color",
        "壁纸" to "Wallpaper",
        "背景图" to "Background",
        "封面" to "Cover",
        "取色算法" to "Color Algorithm",
        "莫奈" to "Monet",
        "均衡" to "Balanced",
        "莫奈：挑封面里最鲜艳的颜色，配色饱和、对比强" to "Monet: picks the most vivid color in the cover; saturated, high-contrast palette",
        "均衡：挑最能代表整张封面的颜色，不同颜色亮度一致，灰调封面保持中性；封面沉浸、YT Music 播放页和评论区封面主色也跟着换" to
            "Balanced: picks the color that best represents the whole cover, with even brightness across hues; gray covers stay neutral. " +
                "Cover-immersive, YT Music player and cover-color comments follow it too",
        "大字流动" to "Large Flow",
        "平滑跟进" to "Smooth Follow",
        "居中经典" to "Centered Classic",
        "逐字浮光" to "Word Shimmer",
        "顶部" to "Top",
        "保留上一句" to "Keep Previous",
        "偏上" to "Upper",
        // Tuning.kt
        "启用界面动效" to "Enable UI Animations",
        "关闭后页面切换、弹窗与交互立即响应，零动画耗时" to "When off, page transitions, sheets, and interactions respond instantly with zero animation time",
        "基础动效风格" to "Base Motion Style",
        "全局速度倍率" to "Global Speed Scale",
        "整体加快或放慢所有页面切换、播放页与弹窗动画" to "Speed up or slow down all page, player, and sheet animations globally",
        "动效预览" to "Motion Preview",
        "点击试播感受当前节奏（含外置动效插件）" to "Tap to preview the current pacing (including external motion plugins)",
        "内置动效引擎" to "Built-in Motion Engine",
        "完整模式：弹簧 / 缓动 / 线性 / 关闭 / 自定义贝塞尔曲线" to "Full modes: Spring / Easing / Linear / Off / Custom cubic-bezier",
        "可视化曲线编辑器" to "Visual Curve Editor",
        "拖动蓝色 P1 与粉色 P2 控制点实时调整 cubic-bezier 曲线（纵轴支持拉出 0~1 产生过冲回弹）" to
            "Drag the blue P1 and pink P2 handles to adjust the cubic-bezier curve live (Y can exceed 0–1 for overshoot)",
        "空间微交互" to "Spatial Micro-interactions",
        "悬停位移、底色高亮、按压缩放与切页微缩放（瀑布入场已剥离至外置动效插件）" to
            "Hover shift, tint highlight, press scale, and page zoom (cascade entry moved to motion plugins)",
        "悬停底色高亮" to "Hover Tint Highlight",
        "鼠标滑过侧边栏导航或歌单项时显示柔和底色" to "Show a subtle highlight when hovering over sidebar items or playlists",
        "播放页 / 切页微缩放" to "Player & Page Zoom",
        "展开或收起播放页时叠加空间缩放过渡" to "Add a subtle spatial zoom when opening or closing the player",
        "弹簧物理参数" to "Spring Physics",
        "用于「弹簧」模式与播放页展开等物理动效" to "Used by Spring mode and physics-based transitions like player expand",
        "各场景动画时长（ms）" to "Per-Scene Durations (ms)",
        "精细控制微交互、弹窗、切页与封面渐变的基准时长" to "Fine-tune base durations for micro-interactions, sheets, pages, and cover fades",
        "导入 / 导出动效配置" to "Import / Export Motion Config",
        "复制或粘贴完整的曲线与时长 JSON，方便跨设备同步或分享" to "Copy or paste full curve and duration JSON to sync or share across devices",
        "简单配置" to "Simple",
        "高级自定义" to "Advanced",
        // BrowseScreen.kt
        "最近一周" to "Past Week",
        "所有时间" to "All Time",
        "推荐" to "Recommended",
        // SettingsLayout.kt
        "歌词旁的按钮平时隐藏，鼠标靠近才显示" to "Hide buttons beside lyrics until the pointer moves nearby",
        "宽屏播放页左边封面占可用空间的比例" to "Share of available width used by the left cover in wide player view",
        "进度条上用深一点的颜色标出已经下载好的部分" to "Highlight already buffered audio on the progress bar in a darker shade",
        "正在唱的那一句停在哪：顶部、第二行（上面保留上一句）、偏上或居中。单独生效，换滚动样式不会改它" to
            "Where the active lyric line rests: top, second line (keeping previous line), upper, or center. Set on its own; changing the scroll style leaves it as is",
        "左对齐或居中排版" to "Left-aligned or centered layout",
        "在当前演唱句左侧显示主题色竖条（Hydrogen 风格默认开启）" to "Show an accent bar beside the active lyric line (on by default in Hydrogen style)",
        "决定首页与默认搜索使用的音源插件；「混合」将自动聚合各已启用音源的推荐与排行榜" to
            "Choose the source plugin for Home and default search; Mixed aggregates recommendations and charts across enabled sources",
        // SettingsScreen.kt
        "用手机流量时换成这个档位" to "Switch to this quality when on mobile data",
        "10 段均衡器、低音增强、环绕、响度" to "10-band EQ, bass boost, surround, loudness",
        "VST 插件 (Beta)" to "VST Plugins (Beta)",
        "实验性：加载 VST3 / VST2 音效与可视化仪（如 MiniMeters），支持置顶浮窗" to
            "Experimental: load VST3 / VST2 effects and meters with always-on-top floating windows",
        "暂停、继续和切歌时音量渐变" to "Fade volume smoothly on pause, resume, and track changes",
        "快播完时提前把下一首接上，歌和歌之间不会断一下（现场专辑、连续曲目）" to
            "Pre-queue the next track before the current one ends for seamless transitions (live albums, continuous mixes)",
        "新下载的歌放在哪个文件夹；已经下载的不会移动" to "Folder for newly downloaded songs; existing downloads are not moved",
        "按当前音质下载，附带歌词" to "Download at current audio quality with lyrics",
        "听过的歌存在本地，再听不用重新下载（上限 1GB）" to "Keep played tracks locally so replays skip re-downloading (up to 1 GB)",
        "使用 macOS 原生不透明圆角窗口与系统阴影（关掉后为直角无边框窗口，重启后生效）" to
            "Use native macOS rounded window with system shadow (off for sharp borderless window; restart required)",
        "关闭窗口时缩到系统托盘继续播放；托盘图标可以播放 / 暂停、切歌、退出" to
            "Minimize to system tray on window close to keep playing; control playback or quit from tray",
        "窗口变成手机宽度贴在屏幕边上，鼠标离开就收起；也可以右键左上角 NEKOPLAY 进入" to
            "Dock a phone-width window to the screen edge that auto-hides on mouse leave; also via right-clicking NEKOPLAY",
        "侧拉模式下窗口的宽度" to "Window width in docked side mode",
        "在 Discord 上显示正在听的歌（需要打开 Discord 客户端）" to "Show currently playing track on Discord (requires Discord desktop app)",
        "在 discord.com/developers 新建一个应用（名字会显示成「正在听 xxx」），把 Application ID 填这里" to
            "Create an app at discord.com/developers (its name appears as Listening to xxx) and enter its Application ID here",
        "播放、切歌、音量等键盘操作" to "Keyboard shortcuts for playback, skipping, and volume",
        "导出配置文件、从文件或剪贴板导入" to "Export config or import from file or clipboard",
        // SettingsSections.kt
        "按窗口宽度自动微调界面比例（以 1280 宽为基准），拖大窗口更饱满、缩窄更紧凑" to
            "Auto-scale UI with window width (based on 1280px) for a balanced layout at any size",
        "有自定义背景时，侧边栏、顶栏、播放条的不透明度" to "Opacity of sidebar, top bar, and player bar over a custom background",
        "选择内置滚动风格（含 580ms 平滑跟进与逐字浮光效果），或通过 JSON 导入 / 导出自定义样式" to
            "Pick a built-in scroll style (including 580ms smooth follow & shimmer) or import/export custom JSON",
        "歌词页、播放页右栏" to "Lyrics page and wide player right panel",
        "有逐字歌词的歌，当前句一个字一个字亮起来" to "Highlight lyrics word by word when word timestamps are available",
        "离当前句较远的行轻微模糊（更有层次，略耗性能）" to "Slightly blur distant lyric lines for depth (uses a bit more GPU)",
        "播放通知里显示当前这句歌词；也会发送状态栏歌词（魅族协议，配合状态栏歌词模块）" to
            "Show current lyric line in playback notification and broadcast status-bar lyrics",
        "样式、窗口外观、锁定与位置，以及插件样式的选项" to "Style, appearance, lock, position, and plugin overlay options",
        "用 CPU 画界面，少占约 170MB 内存，但帧率会掉到 30 帧以下（开背景模糊时更低）。重启生效" to
            "Render UI on CPU to save ~170 MB RAM, at the cost of <30 FPS (lower with blur). Restart required",
        "出错时显示接口的真实返回（状态码、内容开头），并记录最近的请求" to "Show raw API errors (status and response snippet) and log recent requests",
        "最近的接口请求和返回内容" to "Recent API requests and responses",
        // BackupPage.kt
        "包含账号登录" to "Include Account Logins",
        "恢复后免重新登录；若未设置加密口令，凭证将以明文存放在网盘" to
            "Skip re-login after restore; without a passphrase, credentials are stored in plain text on WebDAV",
        "已安装音源插件与网盘的登录凭证将写入备份，建议下方设置加密口令并妥善保管" to
            "Plugin and WebDAV login credentials will be included; set an encryption passphrase below",
        // VstPage.kt
        "启用 VST 实时处理" to "Enable Real-time VST Processing",
        "插件窗口置顶悬浮" to "Keep Plugin Windows on Top",
        "打开 MiniMeters 等频谱/示波器插件界面时保持置顶，方便贴边实时观察" to
            "Keep spectrum or meter plugin windows always on top for easy monitoring",
        // PlaylistManage.kt / Sheets.kt
        "置顶" to "Pin to Top",
        "已置顶" to "Pinned to top",
        "已选择" to "Selected",
        "全选" to "Select All",
        "取消全选" to "Deselect All",
        "添加到歌单" to "Add to Playlist",
        "排序与多选" to "Sort & Select",
        // 自适应页内搜索
        "搜索歌手的歌曲、专辑或 MV" to "Search artist's songs, albums, or MVs",
        "搜索专辑内歌曲" to "Search songs in this album",
        "全站" to "Global",
        // StoragePage.kt
        "存储空间管理" to "Storage Management",
        "查看缓存与下载占用的空间，一键清理" to "Inspect cache and download usage and clear cache",
        "音乐已用空间" to "App Music Storage",
        "设备已用空间" to "Device Used",
        "设备可用空间" to "Device Available",
        "应用内占用" to "App Storage",
        "暂无占用" to "Nothing stored yet",
        "歌曲缓存" to "Song Cache",
        "其他缓存" to "Other Cache",
        "下载的歌曲" to "Downloaded Songs",
        "歌单与播放记录" to "Playlists & History",
        "混音数据" to "Mix Data",
        "皮肤与字体" to "Skins & Fonts",
        "设置与其他数据" to "Settings & Other Data",
        "崩溃日志" to "Crash Logs",
        "占用设备" to "Uses",
        "存储空间" to "of device storage",
        "数据缓存" to "Data Cache",
        "音乐下载" to "Music Downloads",
        "清理" to "Clear",
        "管理" to "Manage",
        "缓存是使用音乐中产生的临时数据，清理缓存不影响音乐的正常使用" to
            "Temporary cache generated during playback; clearing it does not affect normal use",
        "音乐下载是指在音乐下载目录中的单曲、声音等文件，清理请谨慎" to
            "Downloaded tracks and audio files in your download directory; manage with care",
        "已清理数据缓存" to "Data cache cleared",
        "已用空间说明：" to "Storage note:",
        "受系统限制，仅统计应用的音乐缓存、音乐下载等数据的占用空间" to
            "Due to OS limits, only music cache and download storage are counted here",
        // ListenSavePage.kt
        "边听边存" to "Listen & Save",
        "播放时自动保存已缓存的歌曲到本地" to "Auto-save cached tracks locally during playback",
        "免费歌曲" to "Free Tracks",
        "VIP 专属曲库歌曲" to "VIP Catalog Tracks",
        "会占用当月付费下载额度" to "Uses your monthly paid download quota",
        "仅存常听歌曲" to "Frequent Tracks Only",
        "省空间 · 根据听歌行为自动保存常听歌曲（播放 3 次及以上）" to
            "Space saver · Auto-save tracks played 3+ times",
        "开启后播放过程中缓存完的歌曲自动保存为本地文件，不会额外消耗流量。" to
            "When enabled, tracks cached during playback are saved locally without extra data usage.",
        "部分受限歌曲不支持保存。" to "Some restricted tracks cannot be saved.",
        "开启仅存常听歌曲后，将根据听歌行为下载常听歌曲，节约存储空间。" to
            "When Frequent Tracks Only is enabled, only frequently played tracks are saved to conserve space.",
        // VolumeNormPage.kt
        "音量均衡" to "Volume Normalization",
        "播放不同歌曲与播客时自动平衡响度" to "Automatically balance loudness across tracks and podcasts",
        "歌曲" to "Songs",
        "播客" to "Podcasts",
        "按 EBU R128 测量每首歌的响度，统一调到相近的音量，切歌时不会忽大忽小；提升时按峰值留余量，不会爆音" to
            "Measures each track's loudness with EBU R128 and plays everything at a similar level, so volume stays steady between tracks. Boosts leave peak headroom, so nothing clips",
        "上一首直接切歌" to "Previous Always Skips Track",
        // HeadsetControl.kt
        "耳机线控切歌" to "Headset Button Track Skip",
        "单击播放 / 暂停，双击下一首，三击上一首（支持有线与蓝牙耳机）" to
            "Single-click play/pause, double-click next, triple-click previous (wired & Bluetooth)",
        // CrossResumePage.kt
        "跨端续播" to "Cross-Device Resume",
        "在不同设备间同步播放进度并一键续播" to "Sync playback progress across devices and resume with one tap",
        "跨端续播复用 WebDAV 同步通道，请先在「备份 / 导入」中配置 WebDAV 地址。" to
            "Cross-device resume uses your WebDAV sync channel. Configure WebDAV in Backup / Import first.",
        "前往配置 WebDAV" to "Configure WebDAV",
        "立即同步" to "Sync Now",
        "同步中…" to "Syncing…",
        "已同步跨端设备状态" to "Cross-device state synced",
        "移动端" to "Mobile",
        "桌面端" to "Desktop",
        "暂无其他设备记录，在另一台设备配置同一 WebDAV 后会自动出现" to
            "No other devices yet. Sign in to the same WebDAV on another device to appear here.",
        "开启后可在不同设备间同步当前曲目与播放进度，随时一键续播" to
            "Sync current track and position across devices so you can resume anytime",
        "播放、暂停、切歌和拖动进度时自动同步，在另一台设备打开时提示续播" to
            "Syncs automatically when you play, pause, skip or seek, and offers to resume when you open another device",
        "重试同步" to "Retry Sync",
        "同步失败" to "Sync failed",
        "上次同步" to "Last synced",
        "续播" to "Resume",
        // TaskbarLyricPage.kt
        "菜单栏歌词" to "Menu Bar Lyrics",
        "任务栏歌词" to "Taskbar Lyrics",
        "在系统顶部菜单栏 / 任务栏显示实时歌词，鼠标移上去自动切换为播控按钮" to
            "Show live lyrics in the menu bar / taskbar and reveal playback controls on hover",
        "任务栏歌词设置" to "Taskbar Lyrics Settings",
        "最大宽度、悬停播控、超长句滚动与译文显示" to "Max width, hover controls, marquee scrolling, and translations",
        "悬停显示播控按钮" to "Show Controls on Hover",
        "鼠标移入歌词区域时就地切换为上一首 / 播放暂停 / 下一首 / 喜欢" to
            "Replace lyrics inline with Previous / Play-Pause / Next / Like buttons on hover",
        "无歌词时显示歌名" to "Show Title When No Lyrics",
        "前奏或暂无歌词时显示「歌名 - 歌手」" to "Display \"Title - Artist\" during intros or when lyrics are unavailable",
        "优先显示译文" to "Prefer Translation",
        "有翻译歌词时优先在单行中显示译文" to "Show translated lyrics on the single line when available",
        "超长句横向滚动" to "Marquee Long Lines",
        "歌词超出最大宽度时随播放进度平滑滚动" to "Scroll lyrics smoothly when they exceed the max width",
        "最大宽度" to "Max Width",
        "鼠标在歌词上停一下，就在同一块位置换成上一首 / 播放暂停 / 下一首 / 喜欢，移开恢复歌词，宽度不变" to
            "Rest the pointer on the lyrics to swap them for Previous / Play-Pause / Next / Like in the same space; move away to bring the lyrics back. The width stays the same",
        "歌词宽度" to "Lyrics Width",
        "菜单栏歌词固定占用的宽度（160–480），不随歌词长短变化；超长歌词按上面的开关滚动或截断" to
            "Fixed width of the menu bar lyrics (160–480); it doesn't change with line length. Long lines scroll or are cut off per the switch above",
        "菜单栏 / 任务栏歌词占用的最大水平宽度（160–480）" to "Maximum horizontal width for menu bar / taskbar lyrics (160–480)",
        "已唱颜色" to "Sung Color",
        "当前句已经唱到的字；没有逐字时间轴的歌整句用这个颜色。默认跟随菜单栏深浅色" to
            "Words already sung in the current line; lines without word timing use this color throughout. Default follows the menu bar's light or dark look",
        "未唱颜色" to "Unsung Color",
        "当前句还没唱到的字。默认跟随菜单栏深浅色" to "Words not yet sung in the current line. Default follows the menu bar's light or dark look",
        "恢复默认颜色" to "Reset Colors",
        // Chrome.kt / SettingsScreen.kt (macOS traffic lights)
        "红绿灯窗口按钮" to "Traffic Light Window Controls",
        "将右上角的最小化 / 最大化 / 关闭替换为 macOS 风格的左上角红黄绿三键（即时生效）" to
            "Replace top-right minimize/maximize/close buttons with macOS-style top-left traffic lights (takes effect immediately)",
        // CommentBg.kt（评论区背景）
        "评论区背景" to "Comments Background",
        "评论区用默认底色、自定义背景图，或者跟着当前歌曲封面的主色变" to
            "Use the default color, your custom background image, or the current song's cover color behind comments",
        "封面主色" to "Cover Color",
        "还没有设置自定义背景图，评论区先用默认样式" to "No custom background image yet, so comments use the default style for now",
        "评论区动效" to "Comments Animation",
        "评论布局" to "Comment Layout",
        "评论回复" to "Comment Replies", "弹出面板" to "Pop-up Panel", "就地展开" to "Expand in Place",
        "打开评论区、切换热门 / 最新、加载更多时，评论一条接一条浮现出来" to
            "Comments fade in one after another when you open them, switch between Hot and Latest, or load more",
        "评论" to "Comment", "评论区" to "Comments",
        // SettingsLayout.kt（上滑打开评论区）
        "上滑打开评论区" to "Swipe Up for Comments",
        "手机竖屏播放页在封面页往上划打开评论区；歌词页不响应，留给歌词滚动" to
            "On the phone player's cover page, swipe up to open comments. The lyrics page ignores it so lyrics can still scroll",
        // SettingsLayout.kt / LibraryDetailScreen.kt（显示顶栏）
        "显示顶栏" to "Show Top Bar",
        "顶栏头像" to "Top Bar Avatar", "播放页顶栏头像" to "Top Bar Avatar in Player",
        "曲库显示个人资料" to "Show Profile in Library",
        "横幅边缘" to "Banner Edge", "渐变" to "Gradient", "像素" to "Pixel",
        "小封面" to "Small Cover", "像素大图" to "Large Pixel Cover",
        "个人封面" to "Profile Cover", "渐变区域" to "Fade Area", "横幅高度" to "Banner Height", "图片缩放" to "Image Zoom",
        "水平位置" to "Horizontal Position", "垂直位置" to "Vertical Position", "模糊" to "Blur", "主页图" to "Profile Page Image", "清除" to "Clear",
        "手机竖屏最上面的 NEKOPLAY 顶栏（搜索和设置）；关掉后到曲库最下面进设置和搜索" to
            "The NEKOPLAY bar at the top of the phone screen (search and settings). When it's off, Settings and Search are at the bottom of the Library",
        "顶栏关着时从这里搜歌" to "Search for music here while the top bar is off",
        "顶栏可以在 设置 → 首页与曲库 里打开" to "Turn the top bar back on in Settings → Home & Library",
        // 设置各页里的分组小标题
        "主题与颜色" to "Theme & Colors", "背景" to "Background", "字体与大小" to "Fonts & Sizing",
        "样式" to "Style", "按钮与进度条" to "Buttons & Progress Bar",
        "歌词页" to "Lyrics Page", "其他地方的歌词" to "Lyrics Elsewhere",
        "音效" to "Sound", "切歌" to "Track Changes", "控制" to "Controls",
        "歌曲文件" to "Song Files", "占用空间" to "Space Used", "窗口" to "Window", "其他" to "Other",
        // SettingsLayout.kt（歌曲列表：VIP 标识位置、歌单序号）
        "歌曲列表" to "Song Lists", "VIP 标识位置" to "VIP Tag Position",
        "歌名后" to "After Title", "歌手前" to "Before Artist", "行尾" to "Row End", "不显示" to "Hidden",
        "歌单显示序号" to "Show Track Numbers",
        // BgColor.kt（全局背景色）
        "背景色" to "Background Color",
        "深色和浅色模式各用一个底色，所有页面和播放页都跟着变；开着动态取色时以莫奈为准" to
            "Pick a base color for dark mode and one for light mode; every page and player style follows it. Dynamic Color takes priority when on",
        "现在是浅色模式，切到深色后能看到效果" to "You're in light mode now; switch to dark mode to see this",
        "现在是深色模式，切到浅色后能看到效果" to "You're in dark mode now; switch to light mode to see this",
        "这个颜色偏亮，深色模式的浅色文字可能看不清" to "This color is quite bright; light text in dark mode may be hard to read",
        "这个颜色偏暗，浅色模式的深色文字可能看不清" to "This color is quite dark; dark text in light mode may be hard to read",
        "色相" to "Hue", "饱和度" to "Saturation", "亮度" to "Lightness",
        "恢复默认背景色" to "Reset Background Colors",
        // 关于页
        "Alpha 版，功能和界面还会变，也可能出问题" to
            "Alpha version. Features and design will still change, and you may run into problems",
    )

    val ja: Map<String, String> = mapOf(
        "底栏" to "下のバー", "%d 个" to "%d 個", "恢复默认" to "既定に戻す", "已恢复默认底栏" to "下のバーを既定に戻しました",
        "底栏最多放 5 个" to "下のバーは 5 個までです", "底栏至少留 2 个" to "下のバーには 2 個以上必要です", "主页要一直留着" to "ホームは外せません",
        // DeskLyric.kt
        "悬浮歌词主句大小（18–60）" to "フローティング歌詞のメイン文字サイズ（18–60）",
        "单行极简、双行优先显示翻译，或双行显示下一句预告" to "1 行表示、翻訳優先の 2 行表示、または次の行プレビューの 2 行表示",
        "悬浮窗内文字的对齐方向" to "フローティングウィンドウ内の文字揃え",
        "已演唱部分的强调色" to "歌唱済み部分のハイライト色",
        "调低后更融入桌面壁纸" to "下げるとデスクトップの壁紙に自然になじみます",
        "随播放进度平滑染色；关闭后整句以高亮色显示" to "再生に合わせて滑らかに色付けします。オフ時は行全体をハイライト表示します",
        "开启使用 800 粗体，关闭使用 500 常规字重" to "オンで 800 太字、オフで 500 標準の太さを使用します",
        "在浅色或复杂壁纸上保持歌词清晰可读" to "明るい壁紙や複雑な背景でも歌詞を見やすく保ちます",
        // LyricCard.kt & SkinStudioScreen.kt
        "主色" to "アクセント",
        "圆角" to "角丸",
        "45°切角" to "45°面取り",
        // 动态取色与选项
        "动态取色" to "ダイナミックカラー",
        "用一个颜色生成背景、栏位和主色：系统壁纸、自定义背景图、正在播放的封面，或者自己选" to
            "システム壁紙、カスタム背景、再生中のジャケット、または任意の色から配色を生成します",
        "壁纸" to "壁紙",
        "背景图" to "背景画像",
        "封面" to "ジャケット",
        "取色算法" to "配色アルゴリズム",
        "莫奈" to "モネ",
        "均衡" to "バランス",
        "莫奈：挑封面里最鲜艳的颜色，配色饱和、对比强" to "モネ：ジャケットで最も鮮やかな色を選び、彩度とコントラストの高い配色にします",
        "均衡：挑最能代表整张封面的颜色，不同颜色亮度一致，灰调封面保持中性；封面沉浸、YT Music 播放页和评论区封面主色也跟着换" to
            "バランス：ジャケット全体を最もよく表す色を選び、色相によらず明るさをそろえます。グレー系のジャケットは中間色のまま。ジャケット没入・YT Music 再生画面とコメント欄のジャケット色にも反映されます",
        "大字流动" to "ビッグフロー",
        "平滑跟进" to "スムーズ追従",
        "居中经典" to "中央クラシック",
        "逐字浮光" to "単語シマー",
        "顶部" to "上部",
        "保留上一句" to "前の行を残す",
        "偏上" to "やや上",
        // Tuning.kt
        "启用界面动效" to "UI アニメーションを有効化",
        "关闭后页面切换、弹窗与交互立即响应，零动画耗时" to "オフにすると画面遷移やシートが待機時間なしで即座に反応します",
        "基础动效风格" to "基本モーションスタイル",
        "全局速度倍率" to "全体の速度倍率",
        "整体加快或放慢所有页面切换、播放页与弹窗动画" to "画面遷移、再生画面、シートのアニメーション速度を一括調整します",
        "动效预览" to "モーションプレビュー",
        "点击试播感受当前节奏（含外置动效插件）" to "タップして現在のリズムを確認（外部モーションプラグイン含む）",
        "内置动效引擎" to "内蔵モーションエンジン",
        "完整模式：弹簧 / 缓动 / 线性 / 关闭 / 自定义贝塞尔曲线" to "全モード：スプリング / イージング / リニア / オフ / カスタムベジェ",
        "可视化曲线编辑器" to "ビジュアルカーブエディター",
        "拖动蓝色 P1 与粉色 P2 控制点实时调整 cubic-bezier 曲线（纵轴支持拉出 0~1 产生过冲回弹）" to
            "青い P1 とピンクの P2 をドラッグして cubic-bezier を調整（Y 軸は 0〜1 外へオーバーシュート可能）",
        "空间微交互" to "空間マイクロインタラクション",
        "悬停位移、底色高亮、按压缩放与切页微缩放（瀑布入场已剥离至外置动效插件）" to
            "ホバー移動、背景ハイライト、押下スケール、遷移ズーム（カスケード入場はプラグイン側へ分離）",
        "悬停底色高亮" to "ホバー背景ハイライト",
        "鼠标滑过侧边栏导航或歌单项时显示柔和底色" to "サイドバーやプレイリストにカーソルを合わせた時に淡い背景を表示",
        "播放页 / 切页微缩放" to "再生画面・遷移ズーム",
        "展开或收起播放页时叠加空间缩放过渡" to "再生画面の開閉時にわずかな空間ズームを重ねます",
        "弹簧物理参数" to "スプリング物理パラメータ",
        "用于「弹簧」模式与播放页展开等物理动效" to "スプリングモードや再生画面の展開などの物理アニメに使用",
        "各场景动画时长（ms）" to "シーン別の時間（ms）",
        "精细控制微交互、弹窗、切页与封面渐变的基准时长" to "マイクロ操作、シート、画面遷移、ジャケットフェードの基準時間を調整",
        "导入 / 导出动效配置" to "モーション設定のインポート / エクスポート",
        "复制或粘贴完整的曲线与时长 JSON，方便跨设备同步或分享" to "カーブと時間の JSON をコピー・貼り付けして端末間で共有できます",
        "简单配置" to "かんたん設定",
        "高级自定义" to "詳細カスタム",
        // BrowseScreen.kt
        "最近一周" to "直近 1 週間",
        "所有时间" to "全期間",
        "推荐" to "おすすめ",
        // SettingsLayout.kt
        "歌词旁的按钮平时隐藏，鼠标靠近才显示" to "歌詞横のボタンを普段は隠し、カーソルが近づいた時だけ表示します",
        "宽屏播放页左边封面占可用空间的比例" to "ワイド再生画面で左側のジャケットが占める幅の比率",
        "进度条上用深一点的颜色标出已经下载好的部分" to "シークバー上でバッファ済みの範囲を濃い色で表示します",
        "正在唱的那一句停在哪：顶部、第二行（上面保留上一句）、偏上或居中。单独生效，换滚动样式不会改它" to
            "現在の歌詞行の停止位置：上部、2 行目（前の行を残す）、やや上、または中央。単独で設定され、スクロールスタイルを変えても変わりません",
        "左对齐或居中排版" to "左揃えまたは中央揃え",
        "在当前演唱句左侧显示主题色竖条（Hydrogen 风格默认开启）" to "現在の歌詞行の左側にアクセント色の縦線を表示します",
        "决定首页与默认搜索使用的音源插件；「混合」将自动聚合各已启用音源的推荐与排行榜" to
            "ホームと既定検索の音源を選択。「ミックス」は有効な各音源のおすすめとランキングを統合します",
        // SettingsScreen.kt
        "用手机流量时换成这个档位" to "モバイルデータ通信時にこの音質へ切り替えます",
        "10 段均衡器、低音增强、环绕、响度" to "10 バンド EQ、低音強化、サラウンド、ラウドネス",
        "VST 插件 (Beta)" to "VST プラグイン (Beta)",
        "实验性：加载 VST3 / VST2 音效与可视化仪（如 MiniMeters），支持置顶浮窗" to
            "実験的機能：VST3 / VST2 エフェクトやメーターを読み込み、最前面表示に対応します",
        "暂停、继续和切歌时音量渐变" to "一時停止・再開・曲切り替え時に音量を滑らかに変化させます",
        "快播完时提前把下一首接上，歌和歌之间不会断一下（现场专辑、连续曲目）" to
            "曲の終わり際に次の曲を先行接続し、ライブ盤などを途切れず再生します",
        "新下载的歌放在哪个文件夹；已经下载的不会移动" to "新規ダウンロードの保存先フォルダ（ダウンロード済みの曲は移動しません）",
        "按当前音质下载，附带歌词" to "現在の音質で歌詞付きダウンロード",
        "听过的歌存在本地，再听不用重新下载（上限 1GB）" to "再生した曲を端末に保存し、再再生時の通信を省きます（上限 1GB）",
        "使用 macOS 原生不透明圆角窗口与系统阴影（关掉后为直角无边框窗口，重启后生效）" to
            "macOS ネイティブの角丸ウィンドウとシステム影を使用（オフで直角ボーダーレス、再起動で反映）",
        "关闭窗口时缩到系统托盘继续播放；托盘图标可以播放 / 暂停、切歌、退出" to
            "ウィンドウを閉じてもトレイに常駐して再生を継続し、トレイから操作・終了できます",
        "窗口变成手机宽度贴在屏幕边上，鼠标离开就收起；也可以右键左上角 NEKOPLAY 进入" to
            "画面端にスマホ幅で吸着し、カーソルが離れると収納されます（左上 NEKOPLAY 右クリックでも起動）",
        "侧拉模式下窗口的宽度" to "サイドドックモード時のウィンドウ幅",
        "在 Discord 上显示正在听的歌（需要打开 Discord 客户端）" to "再生中の曲を Discord に表示（Discord デスクトップアプリが必要）",
        "在 discord.com/developers 新建一个应用（名字会显示成「正在听 xxx」），把 Application ID 填这里" to
            "discord.com/developers でアプリを作成し、Application ID をここに入力します",
        "播放、切歌、音量等键盘操作" to "再生・曲送り・音量などのキーボード操作",
        "导出配置文件、从文件或剪贴板导入" to "設定を書き出す、またはファイル／クリップボードから読み込む",
        // SettingsSections.kt
        "按窗口宽度自动微调界面比例（以 1280 宽为基准），拖大窗口更饱满、缩窄更紧凑" to
            "ウィンドウ幅（基準 1280px）に応じて UI 倍率を自動調整します",
        "有自定义背景时，侧边栏、顶栏、播放条的不透明度" to "カスタム背景使用時のサイドバー・トップバー・再生バーの不透明度",
        "选择内置滚动风格（含 580ms 平滑跟进与逐字浮光效果），或通过 JSON 导入 / 导出自定义样式" to
            "内蔵スクロールスタイルを選択、または JSON でカスタムスタイルを入出力します",
        "歌词页、播放页右栏" to "歌詞ページ・再生画面の右パネル",
        "有逐字歌词的歌，当前句一个字一个字亮起来" to "単語タイムスタンプ付きの歌詞を一文字ずつハイライトします",
        "离当前句较远的行轻微模糊（更有层次，略耗性能）" to "現在の行から離れた歌詞を軽くぼかします（やや負荷が増えます）",
        "播放通知里显示当前这句歌词；也会发送状态栏歌词（魅族协议，配合状态栏歌词模块）" to
            "再生通知に現在の歌詞を表示し、ステータスバー歌詞も送信します",
        "样式、窗口外观、锁定与位置，以及插件样式的选项" to "スタイル、外観、ロック、位置、プラグインオーバーレイの設定",
        "用 CPU 画界面，少占约 170MB 内存，但帧率会掉到 30 帧以下（开背景模糊时更低）。重启生效" to
            "CPU 描画でメモリを約 170MB 節約しますが、フレームレートが 30fps 未満になります（要再起動）",
        "出错时显示接口的真实返回（状态码、内容开头），并记录最近的请求" to "エラー時に API の生レスポンスを表示し、直近のリクエストを記録します",
        "最近的接口请求和返回内容" to "直近の API リクエストとレスポンス",
        // BackupPage.kt
        "包含账号登录" to "アカウントログインを含める",
        "恢复后免重新登录；若未设置加密口令，凭证将以明文存放在网盘" to
            "復元後の再ログインを省略します。暗号化パスフレーズ未設定時は WebDAV に平文保存されます",
        "已安装音源插件与网盘的登录凭证将写入备份，建议下方设置加密口令并妥善保管" to
            "プラグインと WebDAV の認証情報がバックアップに含まれます。下で暗号化パスフレーズを設定してください",
        // VstPage.kt
        "启用 VST 实时处理" to "VST リアルタイム処理を有効化",
        "插件窗口置顶悬浮" to "プラグインウィンドウを最前面表示",
        "打开 MiniMeters 等频谱/示波器插件界面时保持置顶，方便贴边实时观察" to
            "スペクトラムやメーターのウィンドウを常に手前に固定します",
        // PlaylistManage.kt / Sheets.kt
        "置顶" to "先頭に固定",
        "已置顶" to "先頭に固定しました",
        "已选择" to "選択中",
        "全选" to "すべて選択",
        "取消全选" to "選択解除",
        "添加到歌单" to "プレイリストに追加",
        "排序与多选" to "並べ替え・複数選択",
        // 自适应页内搜索
        "搜索歌手的歌曲、专辑或 MV" to "アーティストの曲・アルバム・MV を検索",
        "搜索专辑内歌曲" to "アルバム内の曲を検索",
        "全站" to "全体検索",
        // StoragePage.kt
        "存储空间管理" to "ストレージ管理",
        "查看缓存与下载占用的空间，一键清理" to "キャッシュとダウンロードの容量を確認・整理します",
        "音乐已用空间" to "音楽の使用容量",
        "设备已用空间" to "端末の使用容量",
        "设备可用空间" to "端末の空き容量",
        "应用内占用" to "アプリ内の使用容量",
        "暂无占用" to "まだ何もありません",
        "歌曲缓存" to "曲のキャッシュ",
        "其他缓存" to "その他のキャッシュ",
        "下载的歌曲" to "ダウンロードした曲",
        "歌单与播放记录" to "プレイリストと再生履歴",
        "混音数据" to "ミックスデータ",
        "皮肤与字体" to "スキンとフォント",
        "设置与其他数据" to "設定とその他のデータ",
        "崩溃日志" to "クラッシュログ",
        "占用设备" to "端末容量の",
        "存储空间" to "を使用",
        "数据缓存" to "データキャッシュ",
        "音乐下载" to "ダウンロード音楽",
        "清理" to "クリア",
        "管理" to "管理",
        "缓存是使用音乐中产生的临时数据，清理缓存不影响音乐的正常使用" to
            "再生時に生成される一時データです。削除しても通常利用には影響しません",
        "音乐下载是指在音乐下载目录中的单曲、声音等文件，清理请谨慎" to
            "ダウンロードフォルダ内の楽曲ファイルです。削除時はご注意ください",
        "已清理数据缓存" to "データキャッシュをクリアしました",
        "已用空间说明：" to "使用容量について：",
        "受系统限制，仅统计应用的音乐缓存、音乐下载等数据的占用空间" to
            "システム制限により、音楽キャッシュとダウンロード分のみを集計しています",
        // ListenSavePage.kt
        "边听边存" to "聴きながら保存",
        "播放时自动保存已缓存的歌曲到本地" to "再生中にキャッシュした曲を自動でローカル保存します",
        "免费歌曲" to "無料楽曲",
        "VIP 专属曲库歌曲" to "VIP 専用カタログ楽曲",
        "会占用当月付费下载额度" to "当月の有料ダウンロード枠を消費します",
        "仅存常听歌曲" to "よく聴く曲のみ保存",
        "省空间 · 根据听歌行为自动保存常听歌曲（播放 3 次及以上）" to
            "省容量 · 3 回以上再生したよく聴く曲のみ自動保存",
        "开启后播放过程中缓存完的歌曲自动保存为本地文件，不会额外消耗流量。" to
            "有効にすると、再生中にキャッシュされた楽曲を自動でローカルファイルとして保存します。",
        "部分受限歌曲不支持保存。" to "一部の制限付き楽曲は保存できません。",
        "开启仅存常听歌曲后，将根据听歌行为下载常听歌曲，节约存储空间。" to
            "「よく聴く曲のみ保存」を有効にすると、よく再生する曲だけを保存して容量を節約します。",
        // VolumeNormPage.kt
        "音量均衡" to "音量ノーマライズ",
        "播放不同歌曲与播客时自动平衡响度" to "楽曲やポッドキャスト間の音量を自動で均一化します",
        "歌曲" to "楽曲",
        "播客" to "ポッドキャスト",
        "按 EBU R128 测量每首歌的响度，统一调到相近的音量，切歌时不会忽大忽小；提升时按峰值留余量，不会爆音" to
            "EBU R128 で各曲のラウドネスを測定し、近い音量にそろえて曲ごとの音量差をなくします。持ち上げるときはピークに余裕を残すので音割れしません",
        "上一首直接切歌" to "前へで常に前の曲に戻る",
        // HeadsetControl.kt
        "耳机线控切歌" to "イヤホンリモコン曲送り",
        "单击播放 / 暂停，双击下一首，三击上一首（支持有线与蓝牙耳机）" to
            "1 回押しで再生/一時停止、2 回押しで次の曲、3 回押しで前の曲（有線・Bluetooth 対応）",
        // CrossResumePage.kt
        "跨端续播" to "クロスデバイス続行再生",
        "在不同设备间同步播放进度并一键续播" to "複数端末間で再生位置を同期して続きから再生します",
        "跨端续播复用 WebDAV 同步通道，请先在「备份 / 导入」中配置 WebDAV 地址。" to
            "WebDAV 同期チャンネルを使用します。先に「バックアップ / インポート」で WebDAV を設定してください。",
        "前往配置 WebDAV" to "WebDAV を設定",
        "立即同步" to "今すぐ同期",
        "同步中…" to "同期中…",
        "已同步跨端设备状态" to "端末状態を同期しました",
        "移动端" to "モバイル",
        "桌面端" to "デスクトップ",
        "暂无其他设备记录，在另一台设备配置同一 WebDAV 后会自动出现" to
            "他の端末はまだありません。別端末で同じ WebDAV を設定すると表示されます。",
        "开启后可在不同设备间同步当前曲目与播放进度，随时一键续播" to
            "端末間で再生中の曲と位置を同期し、いつでもワンタップで続きから再生できます",
        "播放、暂停、切歌和拖动进度时自动同步，在另一台设备打开时提示续播" to
            "再生・一時停止・曲送り・シーク時に自動で同期し、別の端末を開くと続きから再生を提案します",
        "重试同步" to "再同期",
        "同步失败" to "同期に失敗",
        "上次同步" to "前回の同期",
        "续播" to "続きから再生",
        // TaskbarLyricPage.kt
        "菜单栏歌词" to "メニューバー歌詞",
        "任务栏歌词" to "タスクバー歌詞",
        "在系统顶部菜单栏 / 任务栏显示实时歌词，鼠标移上去自动切换为播控按钮" to
            "メニューバーやタスクバーに歌詞を表示し、ホバー時に再生コントロールへ切り替えます",
        "任务栏歌词设置" to "タスクバー歌詞の設定",
        "最大宽度、悬停播控、超长句滚动与译文显示" to "最大幅、ホバー操作、スクロール、翻訳表示の設定",
        "悬停显示播控按钮" to "ホバー時に再生ボタンを表示",
        "鼠标移入歌词区域时就地切换为上一首 / 播放暂停 / 下一首 / 喜欢" to
            "カーソルを重ねると前へ / 再生・一時停止 / 次へ / お気に入りボタンに切り替わります",
        "无歌词时显示歌名" to "歌詞がない時に曲名を表示",
        "前奏或暂无歌词时显示「歌名 - 歌手」" to "イントロや歌詞がない時に「曲名 - アーティスト」を表示します",
        "优先显示译文" to "翻訳を優先表示",
        "有翻译歌词时优先在单行中显示译文" to "翻訳歌詞がある場合は 1 行表示で翻訳を優先します",
        "超长句横向滚动" to "長い行を横スクロール",
        "歌词超出最大宽度时随播放进度平滑滚动" to "最大幅を超える歌詞を再生に合わせて滑らかにスクロールします",
        "最大宽度" to "最大幅",
        "鼠标在歌词上停一下，就在同一块位置换成上一首 / 播放暂停 / 下一首 / 喜欢，移开恢复歌词，宽度不变" to
            "歌詞の上にカーソルを少し置くと、同じ場所で前へ / 再生・一時停止 / 次へ / お気に入りに切り替わり、離すと歌詞に戻ります。幅は変わりません",
        "歌词宽度" to "歌詞の幅",
        "菜单栏歌词固定占用的宽度（160–480），不随歌词长短变化；超长歌词按上面的开关滚动或截断" to
            "メニューバー歌詞の固定幅（160–480）。歌詞の長さで変わりません。長い行は上のスイッチに従ってスクロールまたは省略します",
        "菜单栏 / 任务栏歌词占用的最大水平宽度（160–480）" to "メニューバー / タスクバー歌詞の最大横幅（160–480）",
        "已唱颜色" to "歌唱済みの色",
        "当前句已经唱到的字；没有逐字时间轴的歌整句用这个颜色。默认跟随菜单栏深浅色" to
            "現在の行で歌い終えた文字。単語ごとのタイミングがない曲は行全体がこの色になります。標準ではメニューバーのライト/ダークに合わせます",
        "未唱颜色" to "未歌唱の色",
        "当前句还没唱到的字。默认跟随菜单栏深浅色" to "現在の行でまだ歌っていない文字。標準ではメニューバーのライト/ダークに合わせます",
        "恢复默认颜色" to "色を標準に戻す",
        // Chrome.kt / SettingsScreen.kt (macOS traffic lights)
        "红绿灯窗口按钮" to "信号機ウィンドウボタン",
        "将右上角的最小化 / 最大化 / 关闭替换为 macOS 风格的左上角红黄绿三键（即时生效）" to
            "右上の最小化・最大化・閉じるボタンを macOS 風の左上の信号機ボタンに切り替えます（即時反映）",
        // CommentBg.kt（评论区背景）
        "评论区背景" to "コメント欄の背景",
        "评论区用默认底色、自定义背景图，或者跟着当前歌曲封面的主色变" to
            "コメント欄を標準の色、カスタム背景画像、または再生中の曲のジャケットの色にします",
        "封面主色" to "ジャケットの色",
        "还没有设置自定义背景图，评论区先用默认样式" to "カスタム背景画像が未設定のため、コメント欄は標準のスタイルで表示します",
        "评论区动效" to "コメント欄のアニメーション",
        "评论布局" to "コメントのレイアウト",
        "评论回复" to "コメントの返信", "弹出面板" to "ポップアップ", "就地展开" to "その場で展開",
        "打开评论区、切换热门 / 最新、加载更多时，评论一条接一条浮现出来" to
            "コメント欄を開いたとき、人気 / 新着を切り替えたとき、続きを読み込んだときに、コメントが一件ずつ浮かび上がります",
        "评论" to "コメント", "评论区" to "コメント欄",
        // SettingsLayout.kt（上滑打开评论区）
        "上滑打开评论区" to "上スワイプでコメントを開く",
        "手机竖屏播放页在封面页往上划打开评论区；歌词页不响应，留给歌词滚动" to
            "スマホの再生画面でジャケット表示中に上へスワイプするとコメント欄が開きます。歌詞表示中は歌詞のスクロールを優先して反応しません",
        // SettingsLayout.kt / LibraryDetailScreen.kt（显示顶栏）
        "显示顶栏" to "トップバーを表示",
        "顶栏头像" to "トップバーのアイコン", "播放页顶栏头像" to "再生画面のトップバーのアイコン",
        "曲库显示个人资料" to "ライブラリにプロフィールを表示",
        "横幅边缘" to "バナーの縁", "渐变" to "グラデーション", "像素" to "ピクセル",
        "小封面" to "小さいカバー", "像素大图" to "大きいピクセルカバー",
        "个人封面" to "プロフィールカバー", "渐变区域" to "グラデーション範囲", "横幅高度" to "バナーの高さ", "图片缩放" to "画像の拡大",
        "水平位置" to "横位置", "垂直位置" to "縦位置", "模糊" to "ぼかし", "主页图" to "プロフィール画像", "清除" to "クリア",
        "手机竖屏最上面的 NEKOPLAY 顶栏（搜索和设置）；关掉后到曲库最下面进设置和搜索" to
            "スマホ画面の一番上にある NEKOPLAY のバー（検索と設定）。オフにすると、設定と検索はライブラリの一番下から開けます",
        "顶栏关着时从这里搜歌" to "トップバーがオフの間はここから検索します",
        "顶栏可以在 设置 → 首页与曲库 里打开" to "トップバーは 設定 → ホームとライブラリ で元に戻せます",
        // 设置各页里的分组小标题
        "主题与颜色" to "テーマと色", "背景" to "背景", "字体与大小" to "フォントとサイズ",
        "样式" to "スタイル", "按钮与进度条" to "ボタンとシークバー",
        "歌词页" to "歌詞画面", "其他地方的歌词" to "歌詞画面以外の歌詞",
        "音效" to "サウンド", "切歌" to "曲の切り替え", "控制" to "操作",
        "歌曲文件" to "曲ファイル", "占用空间" to "使用容量", "窗口" to "ウィンドウ", "其他" to "その他",
        // SettingsLayout.kt（歌曲列表：VIP 标识位置、歌单序号）
        "歌曲列表" to "曲リスト", "VIP 标识位置" to "VIP マークの位置",
        "歌名后" to "曲名の後", "歌手前" to "アーティストの前", "行尾" to "行末", "不显示" to "表示しない",
        "歌单显示序号" to "トラック番号を表示",
        // BgColor.kt（全局背景色）
        "背景色" to "背景色",
        "深色和浅色模式各用一个底色，所有页面和播放页都跟着变；开着动态取色时以莫奈为准" to
            "ダークモードとライトモードにそれぞれ背景色を設定でき、すべての画面と再生画面のスタイルに反映されます。モネ配色がオンのときはそちらが優先されます",
        "现在是浅色模式，切到深色后能看到效果" to "現在はライトモードです。ダークモードに切り替えると反映されます",
        "现在是深色模式，切到浅色后能看到效果" to "現在はダークモードです。ライトモードに切り替えると反映されます",
        "这个颜色偏亮，深色模式的浅色文字可能看不清" to "明るめの色のため、ダークモードの白い文字が読みにくくなる場合があります",
        "这个颜色偏暗，浅色模式的深色文字可能看不清" to "暗めの色のため、ライトモードの黒い文字が読みにくくなる場合があります",
        "色相" to "色相", "饱和度" to "彩度", "亮度" to "明るさ",
        "恢复默认背景色" to "背景色を標準に戻す",
        "Alpha 版，功能和界面还会变，也可能出问题" to
            "アルファ版です。機能や画面は今後も変わり、不具合が起きることもあります",
    )
}
