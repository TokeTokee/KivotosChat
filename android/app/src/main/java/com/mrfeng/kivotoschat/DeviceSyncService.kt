package com.mrfeng.kivotoschat
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.*
import kotlinx.coroutines.*

class DeviceSyncService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var loop:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action=="stop"){enabled(this,false);stopSelf();return START_NOT_STICKY}
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("device-sync","后台设备同步",NotificationManager.IMPORTANCE_LOW))
        val vm=ChatRuntime.get(this)
        fun notice()=Notification.Builder(this,"device-sync").setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("KivotosChat 后台同步中").setContentText((when(latestDeviceRoute(vm.deviceSyncHistory)){
                "wifi"->"Wi-Fi 直连";"server"->"服务器中继";else->if(vm.deviceSyncSettings.relayOnly)"服务器中继" else "设备连接"
            })+" · "+vm.deviceSyncStatus).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null,"停止后台同步",PendingIntent.getService(this,31049,Intent(this,DeviceSyncService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()).build()
        try{startForeground(31049,notice())}catch(e:RuntimeException){stopSelf();return START_NOT_STICKY}
        if(loop?.isActive!=true)loop=scope.launch{
            running=true
            val wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"KivotosChat:DeviceTransfer").apply{setReferenceCounted(false)}
            val wifi=applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"KivotosChat:DeviceTransfer")?.apply{setReferenceCounted(false)}
            fun releaseLocks(){runCatching{if(wifi?.isHeld==true)wifi.release()};runCatching{if(wake.isHeld)wake.release()}}
            try{
                // A sticky restart may arrive before the workspace and pairing settings finish loading.
                withTimeoutOrNull(60000){while(!vm.loaded&&enabled(this@DeviceSyncService))delay(250)}
                while(allowed(this@DeviceSyncService,vm)){
                if(!vm.foreground){
                    vm.syncDevices()
                    if(vm.deviceTransferLocked&&!wake.isHeld)runCatching{wake.acquire(15000)}
                    if(vm.deviceTransferLocked&&vm.deviceSyncSettings.desktop.isNotBlank()&&wifi?.isHeld==false)runCatching{wifi.acquire()}
                    if(!vm.deviceTransferLocked)releaseLocks()
                    manager.notify(31049,notice())
                }
                if(vm.foreground)releaseLocks()
                delay(if(vm.deviceTransferLocked)750 else 6000)
            }}finally{releaseLocks();running=false;stopSelf()}
        }
        return START_STICKY
    }
    override fun onDestroy(){scope.cancel();running=false;stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
    companion object{
        var running by mutableStateOf(false);private set
        var preferenceRevision by mutableIntStateOf(0);private set
        fun enabled(c:Context)=c.getSharedPreferences("device-background",0).getBoolean("enabled",true)
        fun enabled(c:Context,value:Boolean){c.getSharedPreferences("device-background",0).edit().putBoolean("enabled",value).apply();preferenceRevision++}
        internal fun allowed(c:Context,vm:ChatViewModel)=enabled(c)&&vm.deviceSyncSettings.let{it.tier>=2&&!it.paused&&it.code.isNotBlank()}
    }
}
