package com.mrfeng.kivotoschat

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModelRouteAcceptanceTest {
    @Test fun proxyThenDirect() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val cert=File(context.cacheDir,"tavern-model-test.p12")
        assumeTrue(cert.isFile)
        val prefs=context.getSharedPreferences("model-network",0)
        val oldRoute=prefs.getString("model-route",null)
        val oldAddress=prefs.getString("http-proxy",null)
        val sse="data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"OK\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
        try {
            ExtensionModelFixture(cert,List(3){"text/plain" to sse}).use { relay ->
                val host=URI(relay.config.baseUrl)
                val config=relay.config.copy(baseUrl=host.resolve("/").toString())
                fun chat()=runBlocking{generateReply(config,listOf(ApiMessage("user","hello")),ReplyControl()){}}
                ServerSocket(0,1,InetAddress.getByName("127.0.0.1")).use { listener ->
                    listener.soTimeout=12000
                    val tunnel=FutureTask {
                        listener.accept().use { phone ->
                            phone.soTimeout=12000
                            val headers=phone.getInputStream().bufferedReader()
                            assertEquals("CONNECT 127.0.0.1:${host.port} HTTP/1.1",headers.readLine())
                            while(!headers.readLine().isNullOrEmpty()) {}
                            Socket("127.0.0.1",host.port).use { upstream ->
                                upstream.soTimeout=12000
                                phone.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                                val forward=thread(isDaemon=true){runCatching{phone.getInputStream().copyTo(upstream.getOutputStream())}}
                                upstream.getInputStream().copyTo(phone.getOutputStream())
                                phone.shutdownOutput()
                                forward.join(1500)
                            }
                        }
                    }
                    thread(isDaemon=true){tunnel.run()}
                    saveModelRoute(prefs,ModelRoute.MANUAL,"127.0.0.1:${listener.localPort}")
                    assertEquals("OK",chat())
                    tunnel.get(15,TimeUnit.SECONDS)
                }
                for(route in listOf(ModelRoute.DIRECT,ModelRoute.SYSTEM)){
                    saveModelRoute(prefs,route)
                    assertFalse(prefs.contains("http-proxy"))
                    assertEquals(route,savedModelRoute(prefs))
                    assertEquals("OK",chat())
                }
            }
        } finally {prefs.edit().putString("model-route",oldRoute).putString("http-proxy",oldAddress).commit()}
    }
}
