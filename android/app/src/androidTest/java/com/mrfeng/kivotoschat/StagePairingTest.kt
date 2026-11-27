package com.mrfeng.kivotoschat

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class StagePairingTest {
    @Test fun optInRoundTripAcrossPairedClients()=runBlocking {
        val args=InstrumentationRegistry.getArguments()
        val code=args.getString("code").orEmpty()
        assumeTrue("需要独立的电脑测试工作区",code.length==64)
        val base=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(base.cacheDir,"stage-peer-"+java.util.UUID.randomUUID()).apply{mkdirs()}
        val c=object:ContextWrapper(base){
            override fun getSharedPreferences(name:String,mode:Int)=base.getSharedPreferences(root.name+name,Context.MODE_PRIVATE)
            override fun getFilesDir()=root
            override fun getCacheDir()=root
            override fun getNoBackupFilesDir()=root
        }
        val input=File(root,"phone.zip")
        val manifest="""{"format":1,"revision":2,"id":"qa-phone","title":"手机测试场景","characters":[],"shared":[{"name":"测试背景","kind":"background","file":"bg/t.webp","tags":[]}]}"""
        val bytes=ByteArray(670000).also{java.util.Random(1234).nextBytes(it)}
        ZipOutputStream(input.outputStream()).use{z->
            for((name,data) in listOf("manifest.json" to manifest.toByteArray(),"bg/t.webp" to bytes)){
                z.putNextEntry(ZipEntry(name));z.write(data);z.closeEntry()
            }
        }
        StageLibrary.install(c,StageLibrary.inspect(c,Uri.fromFile(input)))
        val baseSettings=DeviceSyncSettings(tier=2,code=code,desktop="10.0.2.2:"+args.getString("port"))
        var store=DeviceSyncStore(c)
        var data=DeviceRows(emptyList(),emptyList())
        suspend fun step(s:DeviceSyncSettings){
            val report=store.run(s,true,{data},{events,worlds,deleted->mergeDeviceRows(data,events,worlds,deleted).also{data=it}},{true})
            assertEquals(report.problem,"wifi",report.route)
        }
        repeat(3){step(baseSettings)}
        assertFalse(store.files(baseSettings).any{it.optString("owner")=="android"&&it.has("stagePack")})
        assertFalse(store.files(baseSettings).any{it.optString("owner")=="desktop"&&it.has("stagePack")&&it.optBoolean("ready")})
        val on=baseSettings
        if(args.getString("origin")!="desktop")store.startPackSync(on,false)
        var restarted=false
        withTimeout(95000L){
            while(true){
                step(on)
                val files=store.files(on)
                val got=files.firstOrNull{it.optString("stagePack")=="qa-desktop"}
                if(!restarted&&got!=null&&got.optLong("offset") in 1 until got.getLong("size")){store=DeviceSyncStore(c);restarted=true}
                val sent=files.firstOrNull{it.optString("stagePack")=="qa-phone"}
                if(got?.optBoolean("stageInstalled")==true&&sent!=null&&sent.optLong("sentBytes")==sent.getLong("size"))break
                delay(120)
            }
        }
        val installed=StageLibrary.packs(c).single{it.id=="qa-desktop"}
        assertEquals(3,installed.edition)
        assertArrayEquals(ByteArray(820000),File(installed.folder,"bg/t.webp").readBytes())
        assertTrue(restarted)
        assertEquals(1,store.files(on).count{it.optString("owner")=="android"&&it.has("stagePack")})
        root.deleteRecursively()
        Unit
    }
}
