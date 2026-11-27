package com.mrfeng.kivotoschat

import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import org.json.JSONObject

/** Instrumentation-only, single request, bound to loopback. Trust only this run's certificate. */
internal class ExtensionModelFixture(file: File,private val sequence:List<Pair<String,String>> = emptyList(),private val waitForClose:Boolean=false) : AutoCloseable {
    private val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
    private val context = SSLContext.getInstance("TLS")
    init {
        val password="local-fixture".toCharArray()
        val keys=KeyStore.getInstance("PKCS12").apply{file.inputStream().use{load(it,password)}}
        val keyManagers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply{init(keys,password)}
        val trusted=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null);setCertificateEntry("fixture",keys.getCertificate("local"))}
        val managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(trusted)}
        context.init(keyManagers.keyManagers,managers.trustManagers,null)
    }
    private val listener=context.serverSocketFactory.createServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
    val config=ApiConfig(baseUrl="https://127.0.0.1:"+listener.localPort+"/v1",model="instrumented")
    @Volatile var body:JSONObject?=null
    @Volatile var error:Exception?=null
    @Volatile var disconnected=false
    val wireBodies=java.util.concurrent.CopyOnWriteArrayList<ByteArray>()
    val sent=java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    val requestIds=java.util.concurrent.CopyOnWriteArrayList<String>()
    private val worker=thread(name="tavern-model-fixture",isDaemon=true){
        try{repeat(maxOf(sequence.size,1)){index->listener.accept().use{socket->
            socket.soTimeout=10000
            val input=socket.getInputStream().buffered()
            fun line():String{val value=StringBuilder()
                while(value.length<8192){val b=input.read();check(b>=0);if(b==10)break;if(b!=13)value.append(b.toChar())};return value.toString()}
            check(line().startsWith("POST /v1/chat/completions "))
            var size=0
            while(true){val header=line();if(header.isEmpty())break
                if(header.startsWith("X-Request-Id:",true))requestIds.add(header.substringAfter(':').trim())
                if(header.startsWith("Content-Length:",true))size=header.substringAfter(':').trim().toInt()}
            check(size in 1..200000)
            val bytes=ByteArray(size);java.io.DataInputStream(input).readFully(bytes);body=JSONObject(String(bytes,Charsets.UTF_8))
            wireBodies.add(bytes)
            sent.add(body!!)
            if(waitForClose){disconnected=try{input.read()==-1}catch(_:java.net.SocketException){true};return@use}
            val response=sequence.getOrNull(index)?.second?.toByteArray() ?: """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"id":"test","type":"function","function":{"name":"phone_lookup","arguments":"{}"}}]}}]}""".toByteArray()
            socket.getOutputStream().apply{write(("HTTP/1.1 200 OK\r\nContent-Type: ${sequence.getOrNull(index)?.first?:"application/json"}\r\nContent-Length: "+response.size+"\r\nConnection: close\r\n\r\n").toByteArray());write(response);flush()}
        }}}catch(e:Exception){error=e}
    }
    init { HttpsURLConnection.setDefaultSSLSocketFactory(context.socketFactory) }
    override fun close(){try{listener.close();worker.join(1500)}finally{HttpsURLConnection.setDefaultSSLSocketFactory(previous)}}
}
