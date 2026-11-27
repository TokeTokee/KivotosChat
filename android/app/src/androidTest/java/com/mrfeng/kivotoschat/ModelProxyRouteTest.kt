package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ModelProxyRouteTest {
    @Test fun modelTransportUsesDefaultProxyForCompatibleHttpsOrigin() {
        val previous = ProxySelector.getDefault()
        val pool = Executors.newSingleThreadExecutor()
        val host = "kivotos-test.invalid"
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 12000
            val proxy = Proxy(Proxy.Type.HTTP, listener.localSocketAddress)
            val received = pool.submit<String> {
                listener.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader()
                    val line = input.readLine()
                    while (!input.readLine().isNullOrEmpty()) { }
                    socket.getOutputStream().write("HTTP/1.1 502 Test fixture\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    line
                }
            }
            try {
                ProxySelector.setDefault(object : ProxySelector() {
                    override fun select(uri: URI): List<Proxy> =
                        if (uri.host == host) listOf(proxy) else previous?.select(uri) ?: listOf(Proxy.NO_PROXY)
                    override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) {}
                })
                val config = ApiConfig("https://$host/v1", "fixture", "another-model", streaming=false)
                val failed = runCatching {
                    runBlocking { generateReply(config, listOf(ApiMessage("user", "test")), ReplyControl()) {} }
                }.isFailure
                assertTrue(failed)
                assertTrue(received.get(15, TimeUnit.SECONDS).startsWith("CONNECT $host:443 "))
            } finally {
                ProxySelector.setDefault(previous)
                pool.shutdownNow()
            }
        }
    }
}
