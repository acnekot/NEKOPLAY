package cc.catsuki.nekoplay

/**
 * 开发者选项页的数据：构建、设备、播放、插件四块（界面在 ui/settings/DevPage.kt），也能拼成一段诊断文字给人贴到 issue 里。
 * 只放排查要用的信息：不读账号、Cookie、token，路径里的用户目录换成 ~，插件错误沿用 Debug.log 已经打过码的内容
 */
object DevInfo {
    class Row(val key: String, val value: String)
    class PluginRow(
        val id: String, val name: String, val version: String, val api: Int, val kind: String,
        val on: Boolean, val running: Boolean, val perms: Set<String>, val errors: Int, val lastError: String?,
    )

    fun build(): List<Row> = listOf(
        Row("版本", APP_VERSION),
        Row("构建版本号", BuildNumber.text),
        Row("提交", BuildMeta.COMMIT.ifEmpty { "-" }),
        Row("提交时间", commitTime(BuildMeta.COMMIT_TIME)),
        Row("Actions 运行号", BuildMeta.RUN.ifEmpty { "-" }),
        Row("发行渠道", Edition.channel),
        Row("更新通道", Updater.channel.label),
    )

    fun device(): List<Row> {
        val rt = Runtime.getRuntime()
        return listOf(
            Row("平台", Plat.impl.name),
            Row("系统", Plat.impl.deviceInfo()),
            Row("处理器核心", "${rt.availableProcessors()}"),
            Row("最大内存", "${rt.maxMemory() / 1048576L} MB"),
            Row("系统语言", Plat.impl.systemLang()),
            Row("界面语言", I18n.currentLabel),
            Row("按流量计费", tr(if (Plat.impl.metered()) "是" else "否")),
            Row("数据目录", homeless(Plat.impl.filesDir.path)),
            Row("缓存目录", homeless(Plat.impl.cacheDir.path)),
        )
    }

    fun player(): List<Row> {
        val s = Engine.state.value
        val cur = s.current
        val info = Engine.info.value
        val state = when { cur == null -> "空闲"; s.loading -> "加载中"; s.playing -> "播放中"; else -> "已暂停" }
        return listOfNotNull(
            Row("状态", tr(state)),
            cur?.let { Row("当前歌曲", "${it.title} - ${it.artist}") },
            cur?.let { Row("歌曲 ID", it.id) },
            cur?.let { Row("来源", PluginBridge.sourceOf(it).ifEmpty { "-" }) },
            Row("音质档位", AudioQuality.name(Engine.q) + if (s.level.isNotEmpty()) " · ${s.level}" else ""),
            cur?.let { Row("格式", fmt(s)) },
            info?.let { Row("解码", decoder(it)) },
            cur?.let { Row("进度", "${clock(Engine.position.value)} / ${clock(it.durationMs)} · ${tr("已缓冲")} ${clock(Engine.buffered.value)}") },
            Row("队列", if (s.queue.isEmpty()) "0" else "${s.index + 1} / ${s.queue.size} · ${s.mode.name}" + if (s.fm) " · FM" else ""),
            Engine.error.value?.let { Row("最近错误", Debug.redact(it)) },
        )
    }

    fun plugins(reqs: List<Debug.Req> = Debug.reqs.value): List<PluginRow> = Plugins.list.value.map { s ->
        val (n, last) = pluginErrors(reqs, s.id)
        // 插件自己记着的出错（加载、启动失败）不用开调试模式也有；没有就用请求记录里最近一条
        val own = s.error?.takeIf { it.isNotBlank() }?.let { Debug.redact(it).take(200) }
        PluginRow(s.id, s.name, s.version, s.apiVersion, s.kind.id, Plugins.on(s.id), s.isRunning, s.granted, n, own ?: last)
    }

    /** 某个插件在请求记录里的出错次数和最近一条（调试模式开着时才有记录） */
    fun pluginErrors(reqs: List<Debug.Req>, id: String): Pair<Int, String?> {
        val bad = reqs.filter { it.path.startsWith("js:$id.") && it.type == "error" }
        return bad.size to bad.firstOrNull()?.let { "${it.path.removePrefix("js:$id.")}: ${it.body.take(200)}" }
    }

    /** 整页内容拼成纯文字（复制诊断信息用） */
    fun report(): String = buildString {
        fun sec(tag: String, rows: List<Row>) {
            append("[").append(tag).append("]\n")
            rows.forEach { append(tr(it.key)).append(": ").append(it.value).append('\n') }
            append('\n')
        }
        append("NEKOPLAY ").append(Updater.current).append('\n').append('\n')
        sec("BUILD", build()); sec("DEVICE", device()); sec("PLAYER", player())
        append("[PLUGINS]\n")
        val ps = plugins()
        if (ps.isEmpty()) append("-\n")
        ps.forEach { p ->
            append(pluginLine(p))
            if (p.lastError != null) append("\n  ! ").append(p.lastError.replace('\n', ' '))
            append('\n')
        }
        append("\n[DEBUG]\n").append(tr("调试模式")).append(": ").append(if (Debug.on) "on" else "off")
            .append(" · ").append(Debug.reqs.value.size).append(" req\n")
        // 崩溃记录（已经打过码）：最近几条带完整堆栈，再早的只列标题
        val crashes = CrashLog.list()
        append("\n[CRASHES]\n")
        if (crashes.isEmpty()) append("-\n")
        crashes.drop(REPORT_CRASHES).forEach { append(CrashLog.stamp(it.at)).append("  ").append(it.head).append('\n') }
        if (crashes.isNotEmpty()) append('\n').append(CrashLog.report(crashes.take(REPORT_CRASHES)))
    }

    /** 诊断信息里带完整堆栈的崩溃记录条数 */
    const val REPORT_CRASHES = 3

    fun pluginLine(p: PluginRow): String = "${p.id} ${p.version} · api ${p.api} · ${p.kind} · " +
        (if (p.on) "on" else "off") + (if (p.running) " · running" else "") + (if (p.errors > 0) " · ${p.errors} err" else "")

    fun fmt(s: PlayState): String = listOf(s.format.ifEmpty { "-" }, if (s.kbps > 0) "${s.kbps}kbps" else "", tr(if (s.cached) "来自缓存" else "在线"))
        .filter { it.isNotEmpty() }.joinToString(" · ")

    fun decoder(i: AudioInfo): String = listOf(
        i.codec.ifEmpty { "-" },
        if (i.rate > 0) "${i.rate}Hz" else "",
        if (i.bits > 0) "${i.bits}bit" else "",
        if (i.ch > 0) "${i.ch}ch" else "",
        if (i.kbps > 0) "${i.kbps}kbps" else "",
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0L) / 1000L)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** 提交时间（秒）→ 本地时间；没有就显示 - */
    fun commitTime(sec: Long): String =
        if (sec <= 0L) "-" else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(java.util.Date(sec * 1000L))

    /** 路径里的用户目录换成 ~：桌面版的路径带着系统用户名，复制出去贴 issue 时不该带上 */
    fun homeless(path: String, home: String? = System.getProperty("user.home")): String =
        if (!home.isNullOrEmpty() && home.length > 1 && path.startsWith(home)) "~" + path.removePrefix(home) else path
}
