package com.mrfeng.kivotoschat

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.URL
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TransferServiceDeviceTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val c get()=instrumentation.targetContext
    private fun waitFor(label:String, vm:ChatViewModel, predicate:()->Boolean){
        val end=android.os.SystemClock.elapsedRealtime()+75000
        while(android.os.SystemClock.elapsedRealtime()<end){
            var ok=false
            instrumentation.runOnMainSync {ok=predicate()}
            if(ok)return
            Thread.sleep(200)
        }
        fail("$label · "+vm.deviceSyncStatus+" · "+vm.deviceSyncHistory.firstOrNull()?.problem)
    }
    @Test fun manualPlugins(){
        ActivityScenario.launch(MainActivity::class.java).use{screen->
            lateinit var vm:ChatViewModel;screen.onActivity{vm=ChatRuntime.get(it)}
            waitFor("应用读取",vm){vm.loaded}
            val prefs=c.getSharedPreferences("chat-extensions-v1",0)
            val saved=vm.deviceSyncSettings
            try{
                screen.onActivity{vm.saveDeviceSync(DeviceSyncSettings(tier=2,code="a".repeat(64),desktop="10.0.2.2:18947"))}
                waitFor("Wi-Fi 可用",vm){vm.wifiSyncUntil>android.os.SystemClock.elapsedRealtime()}
                assertNull(prefs.getString("wifi-layer-offer",null))
                screen.onActivity{vm.startWifiAddons()}
                waitFor("手动交换完成",vm){vm.deviceSyncStatus.contains("双端均已确认")}
                val library=JSONObject(prefs.getString("library","{}")!!)
                assertFalse(library.has("extension"))
                val offered=JSONObject(prefs.getString("wifi-layer-offer",null)!!)
                assertEquals("同步验收",offered.getString("name"))
                val script=library.getJSONArray("scripts").getJSONObject(0)
                assertEquals("wifi-sample",script.getString("id"));assertFalse(script.optBoolean("enabled"))
            }finally{screen.onActivity{vm.saveDeviceSync(saved)}}
        }
    }
    @Test fun backgroundWifi()=exchange("wifi")
    @Test fun backgroundRelay()=exchange("relay")
    private fun exchange(route:String){
        val base="https://127.0.0.1:18946"
        ExtensionModelFixture(File(c.cacheDir,"tavern-model-test.p12")).use{trust->
            ActivityScenario.launch(MainActivity::class.java).use{screen->
                lateinit var vm:ChatViewModel
                screen.onActivity{vm=ChatRuntime.get(it)}
                waitFor("应用读取",vm){vm.loaded}
                val saved=vm.deviceSyncSettings
                val originalRaw=RawReplies.read(c,true)
                val outbound=File(c.cacheDir,"phone-$route.txt").apply{writeText("phone-file-$route")}
                try{
                    screen.onActivity{
                        DeviceSyncService.enabled(it,true)
                        vm.saveDeviceSync(if(route=="wifi")DeviceSyncSettings(tier=2,code="a".repeat(64),desktop="10.0.2.2:18947")
                            else DeviceSyncSettings(tier=3,code="a".repeat(64),server=base,token="integration-token",relayOnly=true))
                    }
                    waitFor("启动同步服务",vm){DeviceSyncService.running}
                    screen.moveToState(Lifecycle.State.CREATED)
                    waitFor("切后台",vm){!vm.foreground}
                    val textId="from-phone-$route"
                    URL("$base/enable/$route").readText()
                    instrumentation.runOnMainSync{
                        DeviceContinuity.save(c,DeviceContinuity.shared+("transfer/base/$textId" to JSONObject().put("id",textId).put("text","来自手机").put("at",System.currentTimeMillis()).toString()))
                        vm.shareDeviceFile(Uri.fromFile(outbound),true,TRANSFER_ID,"dialogue")
                    }
                    waitFor("后台接收文字与原件",vm){DeviceContinuity.shared.containsKey("transfer/base/from-desktop-$route") && vm.deviceFiles.any{it.optString("name")=="desktop-$route.txt"&&it.optBoolean("ready")}}
                    val until=System.currentTimeMillis()+60000
                    var status=JSONObject()
                    while(System.currentTimeMillis()<until){status=JSONObject(URL("$base/status/$route").readText());if(status.optBoolean("text")&&status.optBoolean("file"))break;Thread.sleep(500)}
                    assertTrue(status.toString(),status.optBoolean("text")&&status.optBoolean("file"))
                    assertEquals(originalRaw,RawReplies.read(c,true));assertTrue(trust.sent.isEmpty())
                    c.startService(Intent(c,DeviceSyncService::class.java).setAction("stop"))
                    waitFor("停止服务",vm){!DeviceSyncService.running}
                }finally{
                    screen.moveToState(Lifecycle.State.RESUMED)
                    screen.onActivity{vm.saveDeviceSync(saved);c.stopService(Intent(c,DeviceSyncService::class.java))}
                    outbound.delete()
                }
            }
        }
    }
}
