package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class ClientParityTest {
    @Test fun aFullStickerLibrarySurvivesTheAndroidBackupFormat() {
        val library=List(STICKER_LIBRARY_LIMIT) { Sticker(java.util.UUID.randomUUID().toString(), "表情 $it") }
        val output=java.io.ByteArrayOutputStream()
        writeChatBackup(output,JSONArray(),library,JSONArray(),JSONObject()) { null }
        assertEquals(library,readChatBackup(output.toByteArray().inputStream()).stickers)
    }
    @Test fun staleHandoffCanNeverReplaceCurrentOwnerAndOldDocumentsRemainUsable(){
        val room=Conversation(id="guide",name="向导",persona="",messages=listOf(ChatMessage(id="question",text="渡口在哪里",mine=true)))
        val state=DeviceRows(listOf(room),emptyList())
        fun grant(epoch:Int,owner:String)=SyncEvent("grant/guide/$epoch",1,"desktop",JSONObject().put("id",epoch.toString()).put("owner",owner))
        val giant=JSONObject().put("id","manual").put("name","地图").put("enabled",true).put("text","渡口".repeat(63000))
        val next=mergeDeviceRows(state,listOf(grant(4,"abcdef123456"),grant(5,"phone"),grant(3,"abcdef123456"),SyncEvent("reference/guide/manual",2,"desktop",giant)),JSONObject())
        assertEquals("phone",next.room.single().senderOwner);assertEquals(5L,next.room.single().senderEpoch)
        assertEquals(giant.getString("text"),syncRows(next).single{it.key=="reference/guide/manual"}.value!!.getString("text"))
        conversationsToJson(next.room)
    }
    @Test fun reviewNeedsOriginalEvidenceAndMatchingBaseline(){
        val room=Conversation(id="guide",name="向导",persona="",messages=listOf(ChatMessage(id="q",text="渡口在北岸",mine=true)))
        val v=JSONObject().put("id","x").put("kind","memory").put("source","q").put("quote","在北岸").put("value","渡口在北岸").put("topic","地图").put("subject","guide").put("target","local-user").put("baseline","")
        val state=DeviceRows(listOf(room),emptyList(),shared=mapOf("review/guide/x" to v.toString()))
        val next=decideSharedReview(state,"guide",v,true)
        assertEquals("渡口在北岸",next.room.single().memories.single().text);assertTrue(next.shared.isEmpty())
        assertThrows(Exception::class.java){decideSharedReview(state.copy(room=listOf(room.copy(messages=emptyList()))),"guide",v,true)}
        assertThrows(Exception::class.java){decideSharedReview(state.copy(room=next.room),"guide",v,true)}
    }
    @Test fun exchangeGeneratedByInstalledDesktopCode(){
        val folder=System.getenv("KIVOTOS_PARITY_EXCHANGE")?:return
        val input=JSONObject(File(folder,"desktop.json").readText()).getJSONArray("events")
        val events=List(input.length()){i->val o=input.getJSONObject(i);SyncEvent(o.getString("key"),o.getLong("at"),o.getString("side"),o.optJSONObject("value"))}
        val initial=mergeDeviceRows(DeviceRows(emptyList(),emptyList()),events,JSONObject())
        assertEquals(5,initial.shared.keys.count{it.startsWith("media/base/")})
        val guide=initial.room.first{it.id=="guide"};val journey=initial.room.first{it.id=="journey"}
        assertEquals("abcdef123456",guide.senderOwner);assertEquals("地图",guide.messages.first().sharedPassages.single().name)
        assertEquals("world",journey.interaction.kind);assertFalse(journey.interaction.actors.single().present)
        assertEquals("北岸",journey.interaction.actors.single().location)
        assertTrue(guide.moments.single().saved);assertNotNull(initial.shared["study/base/turn"])
        val accepted=decideSharedReview(initial,"guide",JSONObject(initial.shared.getValue("review/guide/proposal")),true)
        val result=accepted.copy(room=accepted.room.map{when(it.id){"guide"->it.copy(senderOwner="phone",senderEpoch=5)
            "journey"->it.copy(interaction=it.interaction.copy(actors=it.interaction.actors.map{a->a.copy(location="南岸")}));else->it}})
        val persisted=result.copy(room=conversationsFromJson(conversationsToJson(result.room)))
        val out=JSONArray(syncRows(persisted).map{SyncEvent(it.key,System.currentTimeMillis(),"android",it.value).json()})
        File(folder,"android.json").writeText(JSONObject().put("format","kivotos-device-data").put("version",1).put("events",out).toString())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class SharedPreviewInstallationTest {
    @Test fun desktopPreviewsReachTheirOriginalAndroidCards() {
        val empty=DeviceRows(emptyList(),emptyList())
        val dir=System.getenv("KIVOTOS_PARITY_EXCHANGE")
        val imported=if(dir!=null){
            val raw=JSONObject(File(dir,"desktop.json").readText()).getJSONArray("events")
            val events=List(raw.length()){i->val o=raw.getJSONObject(i);SyncEvent(o.getString("key"),o.getLong("at"),o.getString("side"),o.optJSONObject("value"))}
            mergeDeviceRows(empty,events,JSONObject())
        } else {
            val role=Conversation(id="guide",name="向导",persona="",messages=listOf(ChatMessage(id="question",mine=true,text="渡口在哪")),moments=listOf(RoleMoment(id="post",text="出发")))
            val bytes=java.io.ByteArrayOutputStream()
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(2,2,java.awt.image.BufferedImage.TYPE_INT_RGB),"jpg",bytes)
            val url="data:image/jpeg;base64,"+java.util.Base64.getEncoder().encodeToString(bytes.toByteArray())
            val rows=listOf("avatar/guide/guide","cover/guide/guide","message/guide/question","post/guide/post","sticker/local-user/dock").map{path->
                val (slot,owner,item)=path.split('/')
                val id=java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString(""){"%02x".format(it)}
                SyncEvent("media/base/$id",1,"desktop",JSONObject().put("id",id).put("slot",slot).put("owner",owner).put("item",item).put("label","渡口").put("url",url))
            }
            mergeDeviceRows(empty.copy(room=listOf(role)),rows,JSONObject())
        }
        val app=RuntimeEnvironment.getApplication()
        val (installed,stickers)=installDevicePreviews(app,empty,imported)
        val role=installed.room.single{it.id=="guide"}
        val id=stickers.single().id
        assertEquals(id,role.avatarId);assertEquals(id,role.contactCard.coverId)
        assertEquals(id,role.messages.single{it.id=="question"}.stickerId)
        assertEquals(id,role.moments.single{it.id=="post"}.imageId)
        assertTrue(stickerFile(app,id)!!.length()>0)
    }
}

