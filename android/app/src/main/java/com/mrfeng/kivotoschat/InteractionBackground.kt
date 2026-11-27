package com.mrfeng.kivotoschat

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import kotlinx.coroutines.*

internal fun stopInteractionOnBackgroundLoss(foreground:Boolean,continuous:Boolean)=!foreground&&!continuous

internal object InteractionBackground {
    @Volatile var running=false
    @Volatile var restarting=false
    private fun prefs(c:Context)=c.getSharedPreferences("interaction-background-v1",0)
    fun lastError(c:Context)=prefs(c).getString("lastError","").orEmpty()
    fun failed(c:Context,error:Exception){prefs(c).edit().putString("lastError",error.javaClass.simpleName+": "+error.message.orEmpty().take(240)).apply()}
    fun owners(c:Context)=prefs(c).getStringSet("owners",emptySet()).orEmpty().toSet()
    fun join(c:Context,owner:String):Boolean {
        val old=owners(c);prefs(c).edit().putStringSet("owners",old+owner).commit()
        return try{c.startForegroundService(Intent(c,InteractionBackgroundService::class.java));true}
        catch(e:Exception){prefs(c).edit().putStringSet("owners",old).commit();failed(c,e);RequestDiagnostics.record(c,"互动后台启动失败："+e.javaClass.simpleName);false}
    }
    fun leave(c:Context,owner:String){
        val next=owners(c)-owner;prefs(c).edit().putStringSet("owners",next).commit()
        if(next.isEmpty())c.stopService(Intent(c,InteractionBackgroundService::class.java))
    }
    fun clear(c:Context){prefs(c).edit().putStringSet("owners",emptySet()).commit()}
}

/** Explicitly started autonomous conversation session, with a visible notification and Stop action. */
class InteractionBackgroundService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var monitor:Job?=null
    private var wake:PowerManager.WakeLock?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        try{
            val notification=notification()
            if(Build.VERSION.SDK_INT>=34)startForeground(31044,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(31044,notification)
            if(intent?.action=="stop"){
                val owners=InteractionBackground.owners(this);InteractionBackground.clear(this)
                owners.forEach{ChatRuntime.peek()?.pauseInteraction(it)};stopSelf();return START_NOT_STICKY
            }
            if(InteractionBackground.owners(this).isEmpty()){stopSelf();return START_NOT_STICKY}
            InteractionBackground.running=true
            getSharedPreferences("interaction-background-v1",0).edit().remove("lastError").apply()
            if(wake==null)wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"KivotosChat:interaction").apply{setReferenceCounted(false)}
            wake?.acquire(600000)
        }catch(e:Exception){InteractionBackground.failed(this,e);RequestDiagnostics.record(this,"互动后台未就绪："+e.javaClass.simpleName);stopSelf();return START_NOT_STICKY}
        if(monitor?.isActive!=true)monitor=scope.launch{
            val vm=ChatRuntime.get(this@InteractionBackgroundService)
            while(!vm.loaded)delay(100)
            InteractionBackground.owners(this@InteractionBackgroundService).forEach{vm.restoreBackgroundInteraction(it)}
            var checks=0
            while(isActive){
                delay(5000)
                vm.processGroupPrivateMessages()
                vm.processInteractionImages()
                InteractionBackground.owners(this@InteractionBackgroundService).forEach{owner->if(!vm.interactionActive(owner)&&vm.backgroundInteractionNeeded(owner))vm.restoreBackgroundInteraction(owner)}
                InteractionBackground.owners(this@InteractionBackgroundService).filterNot{vm.backgroundInteractionNeeded(it)}.forEach{InteractionBackground.leave(this@InteractionBackgroundService,it)}
                if(InteractionBackground.owners(this@InteractionBackgroundService).isEmpty()){stopSelf();break}
                if(++checks%48==0)wake?.acquire(600000)
                if(checks%6==0)getSystemService(NotificationManager::class.java).notify(31044,notification())
            }
        }
        return START_STICKY
    }
    override fun onTaskRemoved(rootIntent:Intent?){
        val owners=InteractionBackground.owners(this);InteractionBackground.clear(this)
        owners.forEach{ChatRuntime.peek()?.pauseInteraction(it)};stopSelf();super.onTaskRemoved(rootIntent)
    }
    private fun notification():Notification {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("free-interaction","角色后台互动",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,31044,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,31045,Intent(this,InteractionBackgroundService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val count=InteractionBackground.owners(this).size
        return Notification.Builder(this,"free-interaction").setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("角色自由互动运行中")
            .setContentText("$count 个会话 · 角色可以自行交流，持续模式会持续产生API费用")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null,"停止全部互动",stop).build()).build()
    }
    override fun onDestroy(){
        InteractionBackground.running=false;InteractionBackground.restarting=true
        try{ChatRuntime.peek()?.backgroundInteractionLost(InteractionBackground.owners(this))}finally{InteractionBackground.restarting=false}
        scope.cancel();if(wake?.isHeld==true)wake?.release();super.onDestroy()
    }
}
