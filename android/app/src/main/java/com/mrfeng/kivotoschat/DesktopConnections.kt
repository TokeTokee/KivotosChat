package com.mrfeng.kivotoschat

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

internal const val PRIVATE_VM_ID="08d87a79-a5a6-4234-9312-0c12d008d194"
internal data class PrivateDesktopIdentity(val vmId:String,val installId:String,val nodeId:String) {
    fun json()=JSONObject().put("vmId",vmId).put("installId",installId).put("nodeId",nodeId)
}
internal fun parsePrivateDesktopIdentity(raw:JSONObject):PrivateDesktopIdentity {
    require(raw.getString("schema")=="kivotos-private-environment-v1" && raw.getString("environment")=="private-vm" &&
        raw.getString("source")=="bridge-verified" && raw.getBoolean("hardwareVerified")) {"尚未取得桥接核验的虚拟机身份。"}
    val identity=PrivateDesktopIdentity(raw.getString("vmId"),raw.getString("installId"),raw.getString("nodeId"))
    validatePrivateDesktopIdentity(identity)
    return identity
}
internal fun validatePrivateDesktopIdentity(identity:PrivateDesktopIdentity) {
    require(identity.vmId==PRIVATE_VM_ID &&
        Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(identity.installId) &&
        Regex("[0-9a-f]{64}").matches(identity.nodeId)) {"返回的虚拟机、安装或节点身份不符合预期。"}
}
internal fun desktopTokenDigest(config:ApiConfig)=MessageDigest.getInstance("SHA-256").digest(config.apiKey.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
internal data class PrivateDesktopBinding(val endpoint:String,val tokenDigest:String,val identity:PrivateDesktopIdentity) {
    fun matches(config:ApiConfig)=endpoint==privateDesktopEndpoint(config) && tokenDigest==desktopTokenDigest(config)
    fun json()=JSONObject().put("endpoint",endpoint).put("tokenDigest",tokenDigest).put("identity",identity.json())
}
internal fun privateDesktopBinding(config:ApiConfig,identity:PrivateDesktopIdentity):PrivateDesktopBinding {
    validatePrivateDesktopIdentity(identity)
    return PrivateDesktopBinding(privateDesktopEndpoint(config),desktopTokenDigest(config),identity)
}
internal suspend fun requestPrivateDesktopIdentity(config:ApiConfig):PrivateDesktopIdentity=withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config)
    val connection=URI(remoteTaskEndpoint(config)+"/environment").toURL().openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects=false;connection.useCaches=false;connection.connectTimeout=10000;connection.readTimeout=25000
        connection.setRequestProperty("Authorization","Bearer "+config.apiKey);connection.setRequestProperty("Cache-Control","no-cache")
        val status=connection.responseCode
        require(status==200) {"独立桌面身份检查 HTTP $status；没有切换或提交任务。"}
        parsePrivateDesktopIdentity(JSONObject(connection.inputStream.use{readBounded(it,8192)}.toString(Charsets.UTF_8)))
    } finally {connection.disconnect()}
}
internal fun validateHostDesktopConfig(config:ApiConfig) {
    validateOpenClawTaskConfig(config)
    require(!URI(remoteTaskEndpoint(config)).path.trimEnd('/').endsWith("/assistant-vm/v1")) {"独立桌面入口需在“切换电脑环境”核验，不能保存为主电脑。"}
}
internal class DesktopConnectionStore(private val context:Context) {
    private val host=ApiConfigStore(context,"openclaw.enc","kivotos-openclaw-v1") { deviceTier(context) == 3 }
    private val guest=ApiConfigStore(context,"openclaw-private-desktop.enc","kivotos-private-desktop-v1") { deviceTier(context) == 3 }
    private val draft=ApiConfigStore(context,"openclaw-private-desktop-draft.enc","kivotos-private-desktop-draft-v1") { deviceTier(context) == 3 }
    private val selection=context.getSharedPreferences("desktop-connections-v1",Context.MODE_PRIVATE)
    val activeKind:String get() {
        val kind=selection.getString("active","host") ?: "host"
        require(kind in setOf("host","private")) {"电脑连接记录损坏，请手动重新选择，未回退到主电脑。"}
        return kind
    }
    suspend fun loadHost()=host.load()
    suspend fun loadGuest()=guest.load()
    suspend fun loadDraft()=draft.load()
    suspend fun saveDraft(config:ApiConfig)=draft.save(privateDesktopDraft(config,host.load()))
    suspend fun load():ApiConfig {
        if (deviceTier(context) < 3) return ApiConfig()
        if(activeKind=="host")return host.load().also{validateHostDesktopConfig(it)}
        val config=guest.load()
        val raw=selection.getString("binding",null) ?: throw IllegalArgumentException("独立桌面身份记录缺失，未回退到主电脑。")
        val binding=JSONObject(raw)
        val id=binding.getJSONObject("identity").let{PrivateDesktopIdentity(it.getString("vmId"),it.getString("installId"),it.getString("nodeId"))}
        validatePrivateDesktopIdentity(id)
        require(PrivateDesktopBinding(binding.getString("endpoint"),binding.getString("tokenDigest"),id).matches(config)) {"独立连接或令牌已变化，请重新核验；未回退到主电脑。"}
        return config
    }
    internal fun requireSelectedIdentity(config:ApiConfig,observed:PrivateDesktopIdentity) {
        require(activeKind=="private") {"当前不是独立桌面连接。"}
        requireSavedGuestIdentity(config,observed)
    }
    internal fun requireSavedGuestIdentity(config:ApiConfig,observed:PrivateDesktopIdentity) {
        val raw=JSONObject(selection.getString("binding",null) ?: error("独立桌面身份记录缺失。"))
        val record=raw.getJSONObject("identity")
        val expected=PrivateDesktopIdentity(record.getString("vmId"),record.getString("installId"),record.getString("nodeId"))
        requireAssistantIdentity(PrivateDesktopBinding(raw.getString("endpoint"),raw.getString("tokenDigest"),expected),config,observed)
    }
    suspend fun save(config:ApiConfig) {
        validateHostDesktopConfig(config)
        val privateConfig=guest.load()
        if(privateConfig.baseUrl.isNotBlank())require(privateDesktopEndpoint(config)!=privateDesktopEndpoint(privateConfig) && config.apiKey!=privateConfig.apiKey) {"主电脑配置不能复用独立桌面的地址或令牌。"}
        host.save(config)
    }
    suspend fun selectHost() {
        validateHostDesktopConfig(host.load())
        check(selection.edit().putString("active","host").commit()) {"切换保存失败。"}
    }
    suspend fun selectGuest(config:ApiConfig,identity:PrivateDesktopIdentity) {
        val checked=privateDesktopDraft(config,host.load())
        val binding=privateDesktopBinding(checked,identity)
        val previous=selection.getString("binding",null)?.let{JSONObject(it)}
        if(previous!=null && previous.optString("endpoint")==binding.endpoint) {
            val old=previous.getJSONObject("identity")
            require(old.getString("vmId")==identity.vmId && old.getString("installId")==identity.installId && old.getString("nodeId")==identity.nodeId) {"同一地址返回了不同安装或节点，拒绝替换已核验电脑。"}
        }
        guest.save(checked)
        check(selection.edit().putString("binding",binding.json().toString()).putString("active","private").commit()) {"切换保存失败，未自动回退。"}
    }
}
internal fun privateDesktopDefaultUrl(host:ApiConfig):String {
    if(host.baseUrl.isBlank())return ""
    val u=URI(remoteTaskEndpoint(host))
    if(!u.rawPath.endsWith("/assistant/v1"))return ""
    return u.scheme+"://"+u.rawAuthority+u.rawPath.removeSuffix("/assistant/v1")+"/assistant-vm"
}
internal fun desktopEnvironmentLabel(kind:String)=when(kind){"host"->"主电脑";"private"->"副电脑（独立虚拟机）";else->"连接待核对"}
internal fun requireTaskComputer(task:AssistantTask,config:ApiConfig,environment:String) {
    if(task.executor!="openclaw")return
    if(task.computerEndpoint.isNotBlank())require(task.computerEndpoint==remoteTaskEndpoint(config)) {"这条任务属于另一台电脑，请先切换回来源电脑；没有迁移或提交任务。"}
    else if(task.remoteEndpoint.isBlank())require(environment=="host") {"旧电脑任务没有来源地址，请切回主电脑处理，或明确复制为一条新的独立桌面任务。"}
}
internal fun pinTaskComputer(task:AssistantTask,config:ApiConfig):AssistantTask {
    validateOpenClawTaskConfig(config)
    require(task.executor=="openclaw" && task.remoteTaskId.isBlank())
    require(task.computerEndpoint.isBlank() || task.computerEndpoint==remoteTaskEndpoint(config))
    return task.copy(computerEndpoint=remoteTaskEndpoint(config))
}
internal fun taskComputerLabel(task:AssistantTask):String {
    if(task.workflowPython())return if(task.executor=="workshop-hermes") "Hermes 编写 · 隔离执行器" else "云端编写 · 隔离执行器"
    val endpoint=task.computerEndpoint.ifBlank{task.remoteEndpoint}
    return when {endpoint.isBlank()->"主电脑（旧记录）";URI(endpoint).path.trimEnd('/').endsWith("/assistant-vm/v1")->"助手独立桌面";else->"来源电脑"}
}
