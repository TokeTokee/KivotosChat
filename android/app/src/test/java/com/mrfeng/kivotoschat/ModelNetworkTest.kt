package com.mrfeng.kivotoschat

import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test

class ModelNetworkTest {
    @Test fun relayResponsesAreRecognizedWithoutConsumingFirstEvent() {
        for ((text,mime,stream) in listOf(Triple("data: hello", "text/plain", true),
            Triple("event: message", null, true), Triple("{\"choices\":[]}", "text/event-stream", false))) {
            val reader = text.reader().buffered()
            assertEquals(stream, modelResponseIsStream(reader,mime))
            assertEquals(text,reader.readText())
        }
        assertTrue(runCatching { modelResponseIsStream("<html>".reader().buffered(), "text/html") }.exceptionOrNull() is ResponseEnvelopeError)
    }
    @Test fun proxyCarriesHttpsConnect() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 4000
            val request = FutureTask {
                server.accept().use { socket ->
                    socket.soTimeout = 4000
                    val input = socket.getInputStream().bufferedReader()
                    val first = input.readLine()
                    while (!input.readLine().isNullOrEmpty()) {}
                    socket.getOutputStream().write("HTTP/1.1 502 Test\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    first
                }
            }
            Thread(request).start()
            val conn = URL("https://provider.invalid/v1/models").openModelConnection("127.0.0.1:${server.localPort}")
            try {
                conn.connectTimeout = 4000; conn.readTimeout = 4000
                runCatching { conn.responseCode }
                assertTrue(request.get().startsWith("CONNECT provider.invalid:443 "))
            } finally { conn.disconnect() }
        }
    }
    @Test fun blankUsesSystemAndInvalidInputsAreRejected() {
        assertNull(modelProxy(""))
        for (value in listOf("http://proxy", "proxy:0", "socks5://proxy:1080", "http://user@proxy:80", "proxy:80/path"))
            assertTrue(value, runCatching { modelProxy(value) }.isFailure)
    }
}
