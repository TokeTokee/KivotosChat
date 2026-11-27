package com.mrfeng.kivotoschat

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.UUID

class ExtensionTransferDeviceTest {
    private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}

    @Test fun interruptedDesktopScriptArrivesDisabledAndPhonePublishesItsEdit()=runBlocking {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val priorLibrary=prefs.getString("library",null)
        DeviceContinuity.load(c)
        val prior=DeviceContinuity.shared
        val id="qa-"+UUID.randomUUID()
        val addr=JSONArray(listOf("script",id))
        val prefix="addon/"+digest(addr.toString())+"/"
        val payload=JSONObject().put("content","a".repeat(71000)).put("id",id).put("name","Desktop sample").toString()
        val revision=digest(payload)
        val parts=payload.chunked(32000)
        val rows=parts.mapIndexed{i,text->
            val slot=if(i==0)"0" else "$revision-$i"
            val row=JSONObject().put("id",slot).put("revision",revision).put("count",parts.size).put("body",text)
            if(i==0)row.put("address",addr)
            prefix+slot to row.toString()
        }.toMap()
        try{
            val lib=JSONObject().put("extension",JSONObject().put("id","tavern-helper")).put("scripts",JSONArray())
            check(prefs.edit().putString("library",lib.toString()).commit())
            DeviceContinuity.save(c,rows.filterKeys{!it.endsWith("-1")})
            ExtensionTransfer.reconcile(c,false){true}
            assertEquals(0,JSONObject(prefs.getString("library","{}")!!).getJSONArray("scripts").length())
            DeviceContinuity.save(c,DeviceContinuity.shared+rows)
            ExtensionTransfer.reconcile(c,false){true}
            val restored=JSONObject(prefs.getString("library","{}")!!)
            val script=restored.getJSONArray("scripts").getJSONObject(0)
            assertEquals(71000,script.getString("content").length)
            assertFalse(script.getBoolean("enabled"))
            script.put("content","phone edit")
            check(prefs.edit().putString("library",restored.toString()).commit())
            ExtensionTransfer.reconcile(c,true){true}
            val head=JSONObject(DeviceContinuity.shared.getValue(prefix+"0"))
            assertEquals("phone edit",JSONObject(head.getString("body")).getString("content"))
            assertEquals(digest(head.getString("body")),head.getString("revision"))
        }finally{
            prefs.edit().putString("library",priorLibrary).commit()
            DeviceContinuity.save(c,prior)
        }
    }
}

