package com.mrfeng.kivotoschat

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

internal fun ntfyEndpoint(base:String,topic:String,since:String="",poll:Boolean=false):String {
    val uri=URI(base.trim().trimEnd('/'))
    require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&uri.query==null&&uri.fragment==null){"请填写HTTPS服务器地址，不含账号、查询参数或主题。"}
    require(Regex("[A-Za-z0-9_-]{1,128}").matches(topic)){"主题仅使用字母、数字、横线或下划线。"}
    return uri.toString()+"/"+topic+"/json"+listOfNotNull(if(poll)"poll=1"else null,since.takeIf{it.isNotBlank()}?.let{"since="+java.net.URLEncoder.encode(it,"UTF-8")}).joinToString("&").let{if(it.isEmpty())""else"?$it"}
}
internal data class NtfyMessage(val id:String,val time:Long,val title:String,val text:String,val owner:String?,val mode:String?,val messageId:String?=null)
internal fun readNotificationLine(reader:java.io.BufferedReader):String?{
    val value=StringBuilder()
    while(true){
        val next=reader.read()
        if(next<0)return if(value.isEmpty())null else value.toString()
        if(next==10)return value.toString().removeSuffix("\r")
        require(value.length<65536){"通知行过长。"}
        value.append(next.toChar())
    }
}

internal fun parseNtfyMessage(line:String):NtfyMessage? {
    val j=JSONObject(line);if(j.optString("event")!="message")return null
    val click=j.optString("click")
    return NtfyMessage(j.getString("id"),j.optLong("time"),j.optString("title","KivotosChat"),j.optString("message"),conversationFromLink(click),modeFromLink(click),messageIdFromLink(click))
}
internal class NtfyStore(private val context:Context){
    val credentials=ApiConfigStore(context,"ntfy-config.enc","kivotos-ntfy-v1") { deviceTier(context) == 3 }
    val prefs=context.getSharedPreferences("ntfy-receiver-v1",0)
    fun enabled()=deviceTier(context) == 3 && prefs.getBoolean("realtime",false)
    fun setEnabled(value: Boolean) { prefs.edit().putBoolean("realtime", value).commit() }
    fun status(text:String){prefs.edit().putString("status",text).putLong("checkedAt",System.currentTimeMillis()).apply()}
    fun accept(scope:String,id:String):Boolean {
        val key="seen:$scope";val seen=prefs.getString(key,"").orEmpty().split('|').filter{it.isNotEmpty()}
        if(id in seen)return false
        check(prefs.edit().putString(key,(seen+id).takeLast(200).joinToString("|")).putString("cursor:$scope",id).putLong("receivedAt",System.currentTimeMillis()).commit())
        return true
    }
}
internal fun ntfyConnection(config:ApiConfig,since:String,poll:Boolean=false):HttpURLConnection {
    val connection=URI(ntfyEndpoint(config.baseUrl,config.model,since,poll)).toURL().openConnection() as HttpURLConnection
    connection.instanceFollowRedirects=false;connection.connectTimeout=12000;connection.readTimeout=if(poll)12000 else 65000
    if(config.apiKey.isNotEmpty())connection.setRequestProperty("Authorization",if(config.intentModel.isBlank())"Bearer "+config.apiKey else "Basic "+java.util.Base64.getEncoder().encodeToString((config.intentModel+":"+config.apiKey).toByteArray(Charsets.UTF_8)))
    connection.setRequestProperty("Accept","application/x-ndjson")
    return connection
}
internal fun startNtfy(context:Context){
    if (deviceTier(context) < 3) return
    try{context.startForegroundService(Intent(context,NtfyReceiverService::class.java))}
    catch(e:Exception){NtfyStore(context).status("后台接收未启动，请在App内重新连接："+e.javaClass.simpleName)}
}
class NtfyReceiverService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var job:Job?=null
    @Volatile private var connection:HttpURLConnection?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ntfy-receiver","ntfy后台接收",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,71,Intent(this,NtfyReceiverService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(this,"ntfy-receiver").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("KivotosChat 实时接收").setContentText("关闭后改为定时检查").setOngoing(true).addAction(Notification.Action.Builder(null,"停止接收",stop).build()).build()
        try {
            if(Build.VERSION.SDK_INT>=34)startForeground(107,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)else startForeground(107,notification)
        } catch(e:Exception){NtfyStore(this).status("后台通知启动失败："+e.javaClass.simpleName);stopSelf();return START_NOT_STICKY}
        if(intent?.action=="stop"){NtfyStore(this).setEnabled(false);stopSelf();return START_NOT_STICKY}
        if(!NtfyStore(this).enabled()){stopSelf();return START_NOT_STICKY}
        if(job?.isActive!=true)job=scope.launch{listen()}
        return START_STICKY
    }
    private suspend fun listen(){
        val store=NtfyStore(this)
        while(currentCoroutineContext().isActive&&store.enabled()){
            try{
                val config=store.credentials.load();val key=ntfyEndpoint(config.baseUrl,config.model)
                val since=store.prefs.getString("cursor:$key",null) ?: (System.currentTimeMillis()/1000).toString().also{store.prefs.edit().putString("cursor:$key",it).commit()}
                store.status("正在连接…")
                val conn=ntfyConnection(config,since);connection=conn
                try{
                    require(conn.responseCode==200){"ntfy HTTP ${conn.responseCode}"};store.status("已连接，等待通知")
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
                        while(currentCoroutineContext().isActive){val line=readNotificationLine(reader) ?: break
                            if(line.isBlank())continue
                            val message=parseNtfyMessage(line) ?: continue
                            if(store.accept(key,message.id)){
                                val shown = try { ChatNotifications.cloudMessage(this, message) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { false }
                                if (!shown) ChatNotifications.cloudFallback(this,message)
                                withContext(Dispatchers.Main){ChatRuntime.peek()?.receiveCloud()}
                                store.status("已连接，已接收通知")
                            }
                        }
                    }
                }finally{conn.disconnect();connection=null}
            }catch(e:CancellationException){throw e}catch(e:Exception){store.status("连接中断，5秒后重连："+(e.message ?: e.javaClass.simpleName).take(160))}
            delay(5000)
        }
    }
    override fun onDestroy(){val active=connection;scope.cancel();if(active!=null)kotlin.concurrent.thread(name="ntfy-disconnect",isDaemon=true){runCatching{active.disconnect()}};NtfyStore(this).status("接收已停止");super.onDestroy()}
}
class NtfyBootReceiver:BroadcastReceiver(){override fun onReceive(context:Context,intent:Intent){if(NtfyStore(context).enabled())startNtfy(context)}}
