package cc.catsuki.nekoplay

import org.json.JSONArray
import org.json.JSONObject

/**
 * 插件的异步操作表：JS 里 A('操作名', 参数) 发过来的都在这里登记，一行写清要什么权限、交给谁处理。
 * 加接口只加一行（再在 [PluginBase.prelude] 里包一层 JS）。
 * [perms] 满足其中一个就行，空表示不需要权限；返回值是 JSON 文本，或者会被 toString() 成 JSON 的对象。
 */
internal object PluginOps {
    class Op(val perms: List<String>, val run: suspend (JsSource, JSONObject) -> Any?)

    private fun op(vararg perms: String, run: suspend (JsSource, JSONObject) -> Any?) = Op(perms.toList(), run)
    private fun quote(v: String?) = v?.let { JSONObject.quote(it) } ?: "null"
    private fun ok() = JSONObject().put("ok", true)
    private const val READ = "player.read"
    private const val CONTROL = "player.control"

    val ALL: Map<String, Op> = mapOf(
        // 播放与接力（#55、#57）
        "resolve" to op(READ, CONTROL) { _, o -> TrackRefs.resolve(o) },
        "match" to op(READ, CONTROL) { _, o -> TrackFinder.find(o) },
        "prepare" to op(CONTROL) { s, o -> Handoff.prepare(s, o) },
        "release" to op(CONTROL) { _, _ -> Handoff.release() },
        "start" to op(CONTROL) { _, o -> Handoff.start(o) },
        "execute" to op(CONTROL) { s, o -> PlayerCommands.execute(s, o) },
        "txPrepare" to op(CONTROL) { s, o -> HandoffTx.prepare(s, o) },
        "txFreeze" to op(CONTROL) { _, o -> HandoffTx.freeze(o) },
        "txCommit" to op(CONTROL) { s, o -> HandoffTx.commit(s, o) },
        "txAbort" to op(CONTROL) { _, o -> HandoffTx.abort(o) },
        "txTakeover" to op(CONTROL) { s, o -> HandoffTx.takeover(s, o) },
        "txStatus" to op(READ, CONTROL) { _, o ->
            HandoffTx.status(o.optString("txId"), o.optString("role").takeIf { it == "source" || it == "target" })
        },
        // 远端会话（#57）
        "rsReg" to op("player.remote") { s, o -> JSONObject().put("session", Remote.register(s, o)) },
        "rsUpd" to op("player.remote") { s, o -> Remote.update(s, o.optString("session"), o); ok() },
        "rsDel" to op("player.remote") { s, o -> Remote.unregister(s.id, o.optString("session"), o.optString("message").ifEmpty { null }); ok() },
        "rsTarget" to op("player.remote") { s, _ -> Remote.targetJson(s.id) },
        // 本体弹窗
        "confirm" to op { s, o -> HostAsk.confirm(s.id, o) },
        "prompt" to op { s, o -> quote(HostAsk.prompt(s.id, o)) },
        "choose" to op { s, o -> HostAsk.choose(s.id, o)?.let { if (it is String) quote(it) else it.toString() } ?: "null" },
        "qrShow" to op { s, o -> HostAsk.qrShow(s.id, o) },
        "qrRead" to op { s, o -> quote(HostAsk.qrRead(s.id, o)) },
        "dmCompose" to op { s, o -> HostAsk.compose(s.id, o) },
        // 配对、插件间消息
        "pair" to op { s, o -> PluginSessions.pair(s, o.optString("url")) },
        "busSend" to op { s, o -> PluginBus.send(s, o) },
        // 备份、快照、凭据
        "backupBind" to op("backup") { s, o -> PluginBackup.bind(s, o) },
        "backupUpload" to op("backup") { s, _ -> PluginBackup.upload(s) },
        "snapCreate" to op("backup.snapshot") { s, o -> ConfigSnapshot.create(s, o) },
        "snapRestore" to op("backup.snapshot") { s, o -> ConfigSnapshot.restore(s, o) },
        "snapInspect" to op { _, o -> ConfigSnapshot.inspect(o) },
        "credExport" to op("credentials.sync") { s, _ -> CredSync.export(s) },
        "credImport" to op("credentials.sync") { s, o -> CredSync.import(s, o) },
        "acctList" to op("accounts.migrate") { _, _ -> AccountMigrate.list() },
        "acctRecipient" to op("accounts.migrate") { _, _ -> AccountMigrate.recipient() },
        "acctExport" to op("accounts.migrate") { s, o -> AccountMigrate.export(s, o) },
        "acctImport" to op("accounts.migrate") { s, o -> AccountMigrate.import(s, o) },
        // 设备凭证（#57）
        "secGet" to op("storage") { s, o -> quote(SecureStore.get(s.id, o.optString("key"))) },
        "secSet" to op("storage") { s, o -> SecureStore.set(s.id, o.optString("key"), if (o.isNull("value")) null else o.optString("value")); "true" },
        "secDel" to op("storage") { s, o -> SecureStore.remove(s.id, o.optString("key")); "true" },
        "secKeys" to op("storage") { s, _ -> JSONArray(SecureStore.keys(s.id)) },
    )
}
