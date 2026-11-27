package com.mrfeng.kivotoschat

import android.net.Uri
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ComputerPairingTest {
    // Run against a separate desktop test profile. The emulator's host alias and test port
    // replace the physical WLAN address only after decoding the desktop's actual QR image.
    @Test fun pairAndExchangeSeveralPages() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val png = args.getString("fixtureQr").orEmpty()
        assumeTrue("requires a desktop sync fixture",png.isNotEmpty())
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val testRoot = File(target.cacheDir,"pairing-fixture-"+java.util.UUID.randomUUID()).apply { mkdirs() }
        val context = object : android.content.ContextWrapper(target) {
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences(testRoot.name+"-"+name,mode)
            override fun getFilesDir() = testRoot
            override fun getCacheDir() = testRoot
            override fun getNoBackupFilesDir() = testRoot
        }
        localDeliveryStore(context).create("phone-test",ChatMessage(id="prior-result",text="旧交付文件",mine=false),"历史交付",
            listOf(ResearchArtifact("历史交付.txt","text/plain","升级前已保存的结果".toByteArray())))
        val file = File.createTempFile("pair-", ".png",context.cacheDir)
        val invite = try {
            file.writeBytes(Base64.decode(png, Base64.DEFAULT))
            readComputerQr(context.contentResolver, Uri.fromFile(file))
        } finally { file.delete() }
        val port = args.getString("fixturePort")!!.toInt()
        require(port in 1024..65535)
        val peer = invite.copy(address="10.0.2.2:"+port)
        assertFalse(verifyComputerInvite(context,peer).isEmpty())
        val measure = args.getString("measure") == "true"
        val padding = if (measure) "双方离线记录。".repeat(400) else ""
        val messages=(1..410).map { ChatMessage(id="phone-"+it,text="手机实测 "+it+padding,mine=true,mode="dialogue") }
        val sticker=if(measure)null else StickerStore(context).addBitmap(android.graphics.Bitmap.createBitmap(48,48,android.graphics.Bitmap.Config.ARGB_8888).apply{eraseColor(android.graphics.Color.CYAN)},"自己的蓝色表情")
        val phone=Conversation(id="phone-test",fileAssistantEnabled=true,name="安卓验收",persona="",messages=messages,avatarId=sticker?.id.orEmpty(),contactCard=ContactCard(introduction="手机填写的简介"))
        val chat=ChatStore(context)
        val shared=Conversation(id="shared-offline",name="同一联系人",persona="",contactCard=ContactCard(introduction="保留手机简介"),
            messages=listOf(ChatMessage(id="offline-phone",text="手机离线发送",mine=true,mode="dialogue",attachments=listOf(ChatAttachment("手机附件节选.txt","手机选择的附件正文")))))
        chat.save(if(measure)listOf(phone) else listOf(phone,shared))
        var rows=DeviceRows(chat.load(),emptyList(),userAvatar=sticker?.id.orEmpty(),fileRouting=mapOf("default" to "hermes","room:shared-offline" to "openclaw"))
        val settings=DeviceSyncSettings(tier=2,code=peer.code,desktop=peer.address)
        var engine=DeviceSyncStore(context)
        var reopened=false
        var transientFailures=0
        suspend fun retryIfInterrupted(result:DeviceSyncReport):Boolean {
            if(result.route!="error")return false
            if(!result.problem.contains("中断") && !result.problem.contains("超时"))return false
            assertTrue(result.problem,++transientFailures<=4)
            delay(650)
            return true
        }
        var turns=0
        val started=android.os.SystemClock.elapsedRealtime()
        withTimeout(if(measure) 420000L else 100000L) {
            do {
                val result=engine.run(settings,true,{rows},{events,worlds,deleted->
                    rows=installDevicePreviews(context,rows,mergeDeviceRows(rows,events,worlds,deleted)).first
                    chat.save(rows.room)
                    rows
                },{_,_,_,_,_->},{plan->if(!measure)rows=rows.copy(shared=refreshSelectedPreviews(context,rows,plan))},{true})
                if(retryIfInterrupted(result))continue
                assertEquals(result.problem,"wifi",result.route)
                if(!reopened && result.pending in 1 until 410){
                    val interrupted=engine.run(settings,false,{rows},{_,_,_->error("未联网时不应提交资料")},{true})
                    assertEquals(result.pending,interrupted.pending)
                    rows=rows.copy(room=ChatStore(context).load())
                    engine=DeviceSyncStore(context)
                    reopened=true
                }
                turns++
                if(result.pending==0 && rows.room.any{it.id=="desktop-test" && it.messages.any{m->m.text=="电脑发给手机的验收消息"}})break
                delay(450)
            }while(true)
        }
        assertTrue(reopened)
        assertEquals("wifi",rows.fileRouting["room:desktop-test"])
        if (measure) {
            val millis = android.os.SystemClock.elapsedRealtime()-started
            val bytes = messages.sumOf { it.text.toByteArray().size.toLong() }
            InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply { putString("measurement","bytes=$bytes millis=$millis") })
            return@runBlocking
        }
        withTimeout(35000L){
            while(engine.files(settings).none{it.optString("id")=="e0344ef5-26e8-4c85-af9a-f735f1914ad9" && it.optString("room")=="desktop-test"}){
                engine.run(settings,true,{rows},{events,w,d->rows=mergeDeviceRows(rows,events,w,d);rows},{true})
                delay(300)
            }
        }
        if(args.getString("fixtureAnswer")=="true"){
            val card=engine.files(settings).first{it.optString("id")=="e0344ef5-26e8-4c85-af9a-f735f1914ad9"}
            assertTrue(card.getBoolean("hasCaption"))
            assertFalse(card.has("instruction"))
            val cardId="device-file-"+card.getString("id")
            val shown=deviceCardTimeline(rows.room.first{it.id=="desktop-test"}.messages,mapOf(cardId to card),"dialogue")
            assertEquals(1,shown.count{it.text=="看看这些线索"})
            assertTrue(shown.indexOfFirst{it.id==cardId} in 0 until shown.indexOfFirst{it.text=="看看这些线索"})
            val job=org.json.JSONObject().put("room","desktop-test").put("job",java.util.UUID.randomUUID().toString())
            var reply=engine.askWifiAssistant(settings,org.json.JSONObject(job.toString()).put("action","answer").put("material","合成文件验收：西门集合"))
            withTimeout(20000L){while(reply.optString("state")=="running"){delay(200);reply=engine.askWifiAssistant(settings,job.put("action","answer-status"))}}
            assertEquals("done",reply.optString("state"));assertEquals("在西门集合",parseFileSummary(reply.getString("answer")))
            val denied=runCatching{engine.askWifiAssistant(settings,org.json.JSONObject().put("action","answer").put("job",java.util.UUID.randomUUID().toString()).put("room","shared-offline").put("material","未开启的会话"))}
            assertTrue(denied.isFailure)
        }
        val joined=rows.room.single{it.id=="shared-offline"}
        assertEquals(setOf("offline-phone","offline-desktop"),joined.messages.map{it.id}.toSet())
        assertEquals("保留手机简介",joined.contactCard.introduction)
        assertTrue(turns>=2)
        assertEquals("电脑填写的简介",rows.room.single{it.id=="desktop-test"}.contactCard.introduction)
        assertTrue(chat.load().any{it.id=="desktop-test" && it.messages.any{m->m.text=="电脑发给手机的验收消息" && m.syncedHistory}})
        val query=org.json.JSONObject().put("action","find").put("id","e0344ef5-26e8-4c85-af9a-f735f1914ad9").put("query","线索 57")
        assertEquals(57,engine.askWifiAssistant(settings,query).getJSONArray("lines").getJSONObject(0).getInt("line"))
        assertEquals(65,engine.askWifiAssistant(settings,org.json.JSONObject().put("action","stats").put("id",query.getString("id"))).getInt("lines"))
        val compare=org.json.JSONObject().put("action","compare").put("id",query.getString("id")).put("other","1489ddac-8189-4175-b034-e5f3badd32cf")
        val diff=engine.askWifiAssistant(settings,compare)
        assertEquals(65,diff.getInt("count"))
        assertEquals(21,engine.askWifiAssistant(settings,compare.put("start",diff.getInt("next"))).getJSONArray("differences").getJSONObject(0).getInt("line"))
        val copy=engine.askWifiAssistant(settings,org.json.JSONObject().put("action","export").put("id",query.getString("id"))
            .put("format","txt").put("first",56).put("last",57).put("find","线索").put("replace","材料"))
        assertEquals("材料 56\n材料 57",Base64.decode(copy.getString("encoded"),Base64.DEFAULT).toString(Charsets.UTF_8))
        val options=org.json.JSONObject().put("action","preview").put("id",query.getString("id")).put("first",50).put("last",60).put("contains","57")
        val preview=engine.askWifiAssistant(settings,options)
        assertEquals(1,preview.getInt("lines"))
        assertEquals(57,preview.getJSONArray("sample").getJSONObject(0).getInt("line"))
        val doc=engine.askWifiAssistant(settings,options.put("action","export").put("format","docx"))
        val document=java.util.zip.ZipInputStream(Base64.decode(doc.getString("encoded"),Base64.DEFAULT).inputStream()).use{zip->
            generateSequence{zip.nextEntry}.first{it.name=="word/document.xml"};zip.readBytes().toString(Charsets.UTF_8)
        }
        assertTrue(document.contains("线索 57"))
        if(args.getString("fixtureAnswer")=="true"){
            val q=org.json.JSONObject().put("room","desktop-test").put("job",java.util.UUID.randomUUID().toString())
                .put("action","deliver").put("name","成员.txt").put("format","docx").put("text","阿罗娜和普拉娜").put("actorName","电脑验收")
            val out=engine.askWifiAssistant(settings,q)
            assertTrue(out.getBoolean("artifact"))
            assertEquals(out.getString("id"),engine.askWifiAssistant(settings,q).getString("id"))
            val folder=engine.askWifiAssistant(settings,org.json.JSONObject().put("room","desktop-test").put("action","folder-list"))
            val entries=folder.getJSONArray("items")
            val savedWord=(0 until entries.length()).map{entries.getJSONObject(it).getString("name")}.first{it.endsWith("成员.docx")}
            fun query(action:String)=org.json.JSONObject().put("room","desktop-test").put("action",action)
            val location=engine.askWifiAssistant(settings,query("folder-location"))
            assertTrue(location.toString(),location.getString("directory").endsWith("KivotosAssistantFiles"))
            val report=engine.askWifiAssistant(settings,query("folder-document-tool").put("path",savedWord).put("tool","annotated"))
            assertTrue(engine.askWifiAssistant(settings,query("folder-read").put("path",report.getString("path"))).getString("text").contains("阿罗娜和普拉娜"))
            val chain=org.json.JSONArray().put(org.json.JSONObject().put("op","snapshot")).put(org.json.JSONObject().put("op","office").put("edit",org.json.JSONObject().put("op","replace").put("find","阿罗娜").put("value","已核对"))).put(org.json.JSONObject().put("op","export").put("format","txt"))
            val flow=engine.askWifiAssistant(settings,query("folder-flow").put("path",savedWord).put("steps",chain))
            withTimeout(35000L){while(true){
                val s=engine.askWifiAssistant(settings,query("folder-flow-status").put("job",flow.getString("job")))
                assertFalse(s.toString(),s.optString("state")=="failed")
                if(s.optString("state")=="done"){
                    assertEquals(3,s.getInt("done"))
                    assertTrue(engine.askWifiAssistant(settings,query("folder-read").put("path",s.getString("path"))).getString("text").contains("已核对和普拉娜"));break
                }
                delay(250)
            }}
            for((kind,source) in listOf("analysis" to savedWord,"transcribe" to "fixture.wav")){
                val request=org.json.JSONObject().put("room","desktop-test").put("action","folder-process").put("paths",org.json.JSONArray().put(source))
                    .put("type",kind).put("model","whisper-1").put("question","西门集合")
                val job=engine.askWifiAssistant(settings,request).getString("job")
                withTimeout(35000L){while(true){
                    val state=engine.askWifiAssistant(settings,org.json.JSONObject().put("room","desktop-test").put("action","folder-progress").put("job",job))
                    assertFalse(state.toString(),state.optString("state")=="failed")
                    if(state.optString("state")=="done"){assertTrue(state.getString("name").endsWith(".md"));break}
                    delay(200)
                }}
                assertEquals("done",engine.askWifiAssistant(settings,request).getString("state"))
            }
            withTimeout(40000L){
                while(engine.files(settings).none{it.optString("id")==out.getString("id") && it.optBoolean("ready")}){
                    engine.run(settings,true,{rows},{events,w,d->rows=mergeDeviceRows(rows,events,w,d);rows},{true})
                    delay(200)
                }
            }
            assertTrue(engine.readChatFile(settings,out.getString("id"),"desktop-test").text.contains("普拉娜"))
        }
        for((index,body) in listOf("你好","第一句","第二句").withIndex()){
            rows=rows.copy(room=rows.room.map{if(it.id!="desktop-test")it else it.copy(messages=it.messages+ChatMessage(id="live-"+index,text=body,mine=index==0,mode="dialogue"))})
            chat.save(rows.room)
            withTimeout(30000L){
                while(true){
                    val report=engine.run(settings,true,{rows},{_,_,_->error("生成中不应合并传入批次")},{_,_,_,_,_->},{},{false},{true})
                    if(retryIfInterrupted(report))continue
                    assertEquals(report.problem,"wifi",report.route)
                    if(report.pending==0)break
                    delay(250)
                }
            }
        }
        // Opening a new merge scope republishes rows originally written by both devices.
        val mixed=settings.copy(scope=SyncScope(rev=System.currentTimeMillis().toString()+"-"+java.util.UUID.randomUUID()))
        var confirmed=0
        withTimeout(65000L){while(confirmed<3){
            val report=engine.run(mixed,true,{rows},{events,w,d->
                rows=mergeDeviceRows(rows,events,w,d);chat.save(rows.room);rows
            },{true})
            if(retryIfInterrupted(report))continue
            assertEquals(report.problem,"wifi",report.route)
            confirmed=if(report.pending==0)confirmed+1 else 0
            delay(400)
        }}
        assertEquals(410,rows.room.single{it.id==phone.id}.messages.size)
        assertEquals(1,rows.room.single{it.id=="desktop-test"}.messages.count{it.id=="desktop-message"})
        val revision=System.currentTimeMillis().toString()+"-"+java.util.UUID.randomUUID()
        val selection=SyncSelection(setOf("dialogue"),setOf("phone-test"))
        val scoped=settings.copy(scope=SyncScope(rev=revision,source="phone",phone=selection,mirror=true))
        val me=rows.room.first{it.id==phone.id}
        val changed=me.copy(messages=me.messages.filterNot{it.id=="phone-1"}+listOf(
            ChatMessage(id="scoped-new",text="范围内",mine=false,mode="dialogue"),
            ChatMessage(id="private-story",text="范围外",mine=false,mode="story")))
        rows=rows.copy(room=rows.room.filterNot{it.id==me.id}+changed+Conversation(id="excluded-role",name="未选",persona=""))
        chat.save(rows.room)
        var emptyRounds=0
        withTimeout(80000L){while(emptyRounds<6){
            val result=engine.run(scoped,true,{rows},{events,w,d->
                rows=mergeDeviceRows(rows,events,w,d);chat.save(rows.room);rows
            },{true})
            if(retryIfInterrupted(result))continue
            assertEquals(result.problem,"wifi",result.route)
            emptyRounds=if(result.pending==0)emptyRounds+1 else 0
            delay(550)
        }}
        assertTrue(chat.load().any{it.id=="excluded-role"})
        assertTrue(engine.askWifiAssistant(scoped,org.json.JSONObject().put("action","list")).getJSONArray("files").length()==0)
        val chosen=SyncSelection(setOf("dialogue"),setOf("desktop-test"))
        val reverse=settings.copy(scope=SyncScope(rev=System.currentTimeMillis().toString()+"-"+java.util.UUID.randomUUID(),source="desktop",desktop=chosen,mirror=true))
        suspend fun receiveDesktop():DeviceSyncReport=engine.run(reverse,true,{rows},{changes,w,d->
            rows=mergeDeviceRows(rows,changes,w,d);rows
        },{true})
        // Establish this saved direction, then change the target while disconnected.
        withTimeout(50000L) {
            var confirmedRounds = 0
            while (confirmedRounds < 6) {
                val result = receiveDesktop()
                if (retryIfInterrupted(result)) continue
                assertEquals(result.problem, "wifi", result.route)
                confirmedRounds++
                delay(500)
            }
        }
        val recipient=rows.room.single{it.id=="desktop-test"}
        rows=rows.copy(room=rows.room.filterNot{it.id==recipient.id}+recipient.copy(messages=
            recipient.messages.map{if(it.id=="desktop-message")it.copy(text="目标端本地修改")else it}+
            listOf(ChatMessage(id="local-only",text="目标端新增",mine=true,mode="dialogue"),ChatMessage(id="kept-story",text="范围外",mine=true,mode="story"))))
        engine=DeviceSyncStore(context)
        withTimeout(60000L){while(true){
            val r=receiveDesktop();if(retryIfInterrupted(r))continue
            assertEquals(r.problem,"wifi",r.route)
            val msgs=rows.room.single{it.id==recipient.id}.messages
            if(msgs.none{it.id=="local-only"}&&msgs.any{it.id=="desktop-message"&&it.text=="电脑发给手机的验收消息"}){
                assertTrue(msgs.any{it.id=="kept-story"});break
            }
            delay(400)
        }}

    }
}
