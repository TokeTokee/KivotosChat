package com.mrfeng.kivotoschat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ApiConfig(val baseUrl: String = "", val apiKey: String = "", val model: String = "", val streaming: Boolean = true,val intentModel: String = "",val jsonOutput:Boolean=false,val readTimeoutMs:Int=90000,val disableThinking:Boolean=false,val responseTokens:Int=4096,val compatibilityMode:Boolean=false,val stageOutput:Boolean=false,val shortStageOutput:Boolean=false,val chatPlugins:Boolean=false) {
    fun validate() {
        completionEndpoint(baseUrl)
        require(intentModel.length<=200 && intentModel.none {it.isISOControl()}) {"任务识别模型名称无效。"}
        require(model.isNotBlank() && model.length <= 200 && model.none(Char::isISOControl)) { "请填写有效的模型名称。" }
        require(!apiKey.contains('\n') && !apiKey.contains('\r')) { "API Key 不能包含换行。" }
    }
}

internal data class ApiProfile(val id: String, val name: String, val config: ApiConfig)
internal data class ApiProfiles(val activeId: String, val profiles: List<ApiProfile>) {
    val active get() = profiles.firstOrNull { it.id == activeId }?.config ?: ApiConfig()
}

private fun apiConfigJson(config: ApiConfig) = JSONObject().put("baseUrl", config.baseUrl)
    .put("apiKey", config.apiKey).put("model", config.model).put("streaming", config.streaming)
    .put("intentModel", config.intentModel).put("compatibilityMode", config.compatibilityMode)

private fun apiConfigFromJson(json: JSONObject) = ApiConfig(
    json.getString("baseUrl"), json.getString("apiKey"), json.getString("model"),
    json.optBoolean("streaming", true), json.optString("intentModel"),
    compatibilityMode = json.optBoolean("compatibilityMode")
)

internal fun decodeApiProfiles(json: JSONObject): ApiProfiles {
    if (!json.has("profiles")) return ApiProfiles("existing", listOf(ApiProfile("existing", "现有配置", apiConfigFromJson(json))))
    val rows = json.getJSONArray("profiles")
    val profiles = List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        ApiProfile(row.getString("id"), row.getString("name"), apiConfigFromJson(row.getJSONObject("config")))
    }
    return ApiProfiles(json.getString("activeId"), profiles)
}

internal fun encodeApiProfiles(profiles: ApiProfiles): JSONObject = apiConfigJson(profiles.active)
    .put("activeId", profiles.activeId)
    .put("profiles", JSONArray(profiles.profiles.map {
        JSONObject().put("id", it.id).put("name", it.name).put("config", apiConfigJson(it.config))
    }))

/** Encrypted configuration is excluded from Android backup and device transfer. */
class ApiConfigStore(context: Context, filename: String = "api-config.enc", private val keyAlias: String = "kivotos-api-config-v1", private val available: () -> Boolean = { true }) {
    private companion object { val configIo = Any() }
    private val file = AtomicFile(File(context.noBackupFilesDir, filename))
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    internal fun readJson(): JSONObject? = synchronized(configIo) {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        require(bytes.size > 28) { "加密配置损坏。" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
    }

    suspend fun load(): ApiConfig = withContext(Dispatchers.IO) {
        if (!available()) return@withContext ApiConfig()
        val json = readJson() ?: return@withContext ApiConfig()
        if (json.has("profiles")) decodeApiProfiles(json).active else apiConfigFromJson(json)
    }

    internal suspend fun loadProfiles(): ApiProfiles = withContext(Dispatchers.IO) {
        if (!available()) return@withContext ApiProfiles("", emptyList())
        readJson()?.let(::decodeApiProfiles) ?: ApiProfiles("", emptyList())
    }

    internal suspend fun saveProfiles(profiles: ApiProfiles) = withContext(Dispatchers.IO) {
        require(profiles.profiles.size in 1..20 && profiles.profiles.map { it.id }.toSet().size == profiles.profiles.size)
        require(profiles.profiles.any { it.id == profiles.activeId })
        profiles.profiles.forEach { require(it.name.isNotBlank() && it.name.length <= 40); it.config.validate() }
        writeJson(encodeApiProfiles(profiles))
    }

    suspend fun save(config: ApiConfig) = withContext(Dispatchers.IO) {
        config.validate()
        writeJson(apiConfigJson(config))
    }

    internal fun writeJson(json: JSONObject) = synchronized(configIo) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) }
        catch (e: Exception) { file.failWrite(stream); throw e }
    }
}

internal fun apiConnectionDiagnostic(error: Exception): String {
    val status = (error as? RequestHttpError)?.status
        ?: Regex("^HTTP ([0-9]{3})(?![0-9])").find(error.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
    val hint = when (status) {
        400, 422 -> "检查模型 ID、接口路径及高级请求选项。"
        401 -> "检查此服务商的 API Key 是否填写正确且仍有效。"
        402 -> "检查服务商账户余额或计费状态。"
        403 -> "检查密钥对该模型的访问权限。"
        404 -> "检查 HTTPS 接口路径和模型 ID。"
        429 -> "服务商限制了请求频率。稍后手动试连，或查看账号额度。"
        in 500..599 -> "服务商或网关暂时异常，请稍后手动试连。"
        else -> null
    }
    return if (hint == null) friendlyApiError(error) else "HTTP $status · $hint"
}

internal fun friendlyApiError(e: Exception): String = when (e) {
    is ResponseEnvelopeError -> e.message.orEmpty()
    is StrictStoryViolation -> e.message.orEmpty()
    is CompletedTextError -> e.message.orEmpty()
    is ProviderRefusal -> e.message.orEmpty()
    is java.net.SocketTimeoutException -> "请求超时。可重试，但服务商可能已处理上一次请求。"
    is java.net.ConnectException -> "无法连接到服务端或代理监听端口。请核对手机代理端口，或在模型网络中切换为跟随系统。"
    is java.net.UnknownHostException -> "无法解析服务器地址，请检查地址和网络。"
    is javax.net.ssl.SSLException -> "HTTPS 证书验证失败，请检查接口地址和手机时间。"
    is ReplyFormatException -> e.message!!
    is org.json.JSONException -> "服务器返回的内容不是兼容的 JSON 回复。"
    is IllegalArgumentException -> e.message ?: "配置或消息无效。"
    is java.io.IOException -> if (e.message?.startsWith("HTTP ") == true || e.message?.startsWith("接口未") == true) e.message!! else "网络请求失败，请检查连接后重试。"
    else -> "请求失败，请检查配置后重试。"
}



