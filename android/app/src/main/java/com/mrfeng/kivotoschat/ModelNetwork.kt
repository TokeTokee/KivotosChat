package com.mrfeng.kivotoschat

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL

class KivotosApplication : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        modelNetworkPreferences = getSharedPreferences("model-network", MODE_PRIVATE)
    }
}

@Volatile private var modelNetworkPreferences: android.content.SharedPreferences? = null

internal fun modelProxy(address: String): Proxy? {
    if (address.isBlank()) return null
    val uri = URI(address.trim().let { if ("://" in it) it else "http://$it" })
    require(uri.scheme.equals("http", true) && !uri.host.isNullOrBlank() && uri.port in 1..65535 &&
        uri.rawUserInfo == null && uri.rawPath.orEmpty() in listOf("", "/") &&
        uri.rawFragment == null && uri.rawQuery == null) { "请填写 HTTP 代理的主机和端口。" }
    return Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(uri.host, uri.port))
}

internal enum class ModelRoute { SYSTEM, DIRECT, MANUAL }

internal fun savedModelRoute(prefs: android.content.SharedPreferences?): ModelRoute {
    val stored = prefs?.getString("model-route", null)
    return ModelRoute.entries.firstOrNull { it.name == stored }
        ?: if (prefs?.getString("http-proxy", "").isNullOrBlank()) ModelRoute.SYSTEM else ModelRoute.MANUAL
}

internal fun saveModelRoute(prefs: android.content.SharedPreferences, route: ModelRoute, address: String = "") {
    val editor = prefs.edit()
    if (route == ModelRoute.MANUAL) {
        requireNotNull(modelProxy(address))
        editor.putString("http-proxy", address.trim())
    } else editor.remove("http-proxy")
    editor.putString("model-route", route.name).apply()
}

internal fun URL.openModelConnection(): HttpURLConnection {
    val prefs = modelNetworkPreferences
    return when (savedModelRoute(prefs)) {
        ModelRoute.SYSTEM -> openConnection() as HttpURLConnection
        ModelRoute.DIRECT -> openConnection(Proxy.NO_PROXY) as HttpURLConnection
        ModelRoute.MANUAL -> openModelConnection(prefs?.getString("http-proxy", "").orEmpty())
    }
}

internal fun URL.openModelConnection(address: String): HttpURLConnection {
    val proxy = requireNotNull(modelProxy(address)) { "请先填写代理地址或切换为跟随系统。" }
    return openConnection(proxy) as HttpURLConnection
}
