package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceSyncTest {
    @Test fun temporaryStoryRoundTripsWithoutMovingTheSharedScene() {
        val line=Worldline("12345678-1234-4234-8123-123456789abc","支线","base",strict=true)
        val main=Conversation(id="guide",name="向导",persona="",mode="story",worldline=line)
        val branch=temporaryConversation(main,"story").copy(worldline=line,messages=listOf(ChatMessage(id="temp-line",text="到了车站",mine=true,mode="story")))
        val rows=syncRows(DeviceRows(listOf(main,branch),emptyList()))
        val merged=mergeDeviceRows(DeviceRows(emptyList(),emptyList()),rows.map{SyncEvent(it.key,1L,"desktop",it.value)},JSONObject())
        val imported=merged.room.single{it.id==branch.id}
        assertTrue(imported.temporary)
        assertEquals("story",imported.mode)
        assertEquals("到了车站",imported.messages.single().text)
        assertFalse(imported.strictSceneEnabled())
        assertEquals("",worldlineStoryReference(imported,merged.room))
        assertTrue(merged.room.single{it.id==main.id}.copy(mode="story").strictSceneEnabled())
        assertTrue(syncRows(merged).any{it.key=="room/"+branch.id && it.value?.optBoolean("temporary")==true})
    }

    @Test fun deletedParentConsumesLateReactionsButUnknownParentAndMalformedReactionFail() {
        val room = Conversation(id="guide",name="向导",persona="")
        val empty = DeviceRows(listOf(room),emptyList())
        val parent = "post/base/local-user/p"
        fun event(key:String, body:JSONObject?) = SyncEvent(key,5L,"desktop",body)
        val post = event(parent,JSONObject().put("id","p").put("text","动态").put("time",1))
        val like = event("like/base/local-user/p/local-user",JSONObject().put("id","local-user").put("name","我"))
        val c = event("comment/base/local-user/p/c",JSONObject().put("id","c").put("text","回复").put("name","我").put("author","local-user").put("time",3))
        val removed = mergeDeviceRows(mergeDeviceRows(empty,listOf(post),JSONObject()),listOf(c,event(parent,null),like),JSONObject())
        assertTrue(removed.userPosts["base"].orEmpty().isEmpty())
        val deleted = setOf(parent)
        assertEquals(removed,mergeDeviceRows(removed,listOf(like,c),JSONObject(),deleted))
        assertThrows(IllegalArgumentException::class.java) { mergeDeviceRows(removed,listOf(c),JSONObject()) }
        assertThrows(IllegalArgumentException::class.java) { mergeDeviceRows(removed,listOf(like.copy(key=like.key.replace("/p/","/unknown/"))),JSONObject(),deleted) }
        assertThrows(IllegalArgumentException::class.java) { mergeDeviceRows(removed,listOf(c.copy(value=JSONObject(c.value.toString()).put("text",""))),JSONObject(),deleted) }
        val restored = mergeDeviceRows(removed,listOf(post,c,like),JSONObject(),deleted)
        assertEquals(listOf("回复"),restored.userPosts.getValue("base").single().comments)
        assertTrue(restored.userPosts.getValue("base").single().liked)
    }
    @Test fun suspendedSyncSaveRejectsChapterAndUserPostEditsAndRestoresCurrentRooms() = kotlinx.coroutines.runBlocking {
        val room = Conversation(id="guide",name="向导",persona="")
        val old = DeviceRows(listOf(room),emptyList())
        val next = old.copy(room=listOf(room.copy(name="远端更新")))
        val edited = listOf(old.copy(chapters=mapOf("base/c" to "new")), old.copy(userPosts=mapOf("base" to listOf(RoleMoment(text="新动态")))),
            old.copy(room=listOf(room.copy(name="本机编辑"))))
        for (live in edited) {
            var current = old
            val saves = mutableListOf<List<Conversation>>()
            val failure = runCatching {
                saveDeviceRooms(old,next,{ current }) { rooms ->
                    saves.add(rooms)
                    kotlinx.coroutines.yield()
                    current = live
                }
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(listOf(next.room,live.room),saves)
            assertEquals(live,current)
        }
        val saved = mutableListOf<List<Conversation>>()
        saveDeviceRooms(old,next,{old}) { saved.add(it) }
        assertEquals(listOf(next.room),saved)
    }
    @Test fun pairingCheckAgreesWithDesktopAndRequiresValidCode(){
        assertEquals("4E5E-30DE",pairingCheck("a".repeat(64)))
        assertNull(pairingCheck("123"))
    }
    @Test fun unreachableDesktopAndRejectedPairingGiveDifferentRecoverySteps() {
        val missing = deviceLanProblem(java.io.IOException("无法连接电脑 test", java.net.ConnectException()))
        val rejected = deviceLanProblem(java.io.IOException("已到达电脑", java.io.EOFException()))
        assertTrue(missing.contains("WLAN"))
        assertTrue(rejected.contains("配对"))
        val report = DeviceSyncReport(route = "error", pending = 5609, problem = missing).text()
        assertTrue(report.contains("5609") && report.contains(missing))
        assertFalse(report.contains("等待电脑连接"))
    }
    @Test fun scopedExportAndImportPreviewOnlyExposeTheChosenWorld() {
        val id = "12345678-1234-4234-8123-123456789abc"
        val message = ChatMessage(id = "note", text = "碰头", mine = true, mode = "dialogue")
        val home = Conversation(id = "home", name = "主线角色", persona = "", worldline = Worldline(affinityEnabled = true))
        val branch = home.copy(id = "branch", name = "分支角色", worldline = Worldline(id, "分支", "base"), messages = listOf(message))
        val source = DeviceRows(listOf(home, branch), emptyList())
        val selected = deviceExportRows(source, id)
        assertEquals(setOf("world/$id", "room/branch", "message/branch/note"), selected.map { it.key }.toSet())
        val empty = DeviceRows(emptyList(), emptyList())
        fun events(rows: List<SyncRow>) = rows.map { SyncEvent(it.key, 1L, "desktop", it.value) }
        val preview = previewDeviceImport(empty, events(selected))
        assertEquals(listOf("分支"), preview.worlds)
        assertEquals(1, preview.dialogue)
        assertEquals(0, preview.story)
        val split = events(deviceExportRows(source, "base")).partition { it.key == "world/base" }
        val ledger = JSONObject()
        val partial = mergeDeviceRows(empty, newDeviceImportEvents(empty, split.first), ledger)
        val restored = mergeDeviceRows(partial, split.second, ledger)
        assertTrue(restored.room.single().worldline.affinityEnabled)
        assertTrue(newDeviceImportEvents(restored, split.first).isEmpty())
    }
    @Test fun profileExchangeKeepsLocalMediaAndSchedulingAcrossClientVersions() {
        val room = Conversation(id = "guide", name = "向导", persona = "", affinityScore = 74,
            contactCard = ContactCard(signature = "旧签名", introduction = "简介", coverId = "local-cover", autoMoments = true))
        val state = DeviceRows(listOf(room), emptyList())
        val exported = requireNotNull(syncRows(state).single { it.key == "room/guide" }.value)
        assertEquals(74, exported.getInt("affinityScore"))
        assertFalse(exported.has("coverImageId"))
        assertFalse(exported.has("autoMoments"))
        fun merge(payload: JSONObject) = mergeDeviceRows(state, listOf(
            SyncEvent("room/guide", 1L, "desktop", payload)), JSONObject()).room.single()
        val incoming = JSONObject(exported.toString()).put("signature", "周末见").put("palette", "violet").put("affinityScore", 81)
        val updated = merge(incoming)
        assertEquals("周末见", updated.contactCard.signature)
        assertEquals("violet", updated.contactCard.palette)
        assertEquals("local-cover", updated.contactCard.coverId)
        assertTrue(updated.contactCard.autoMoments)
        assertEquals(81, updated.affinityScore)
        assertNull(merge(incoming.put("affinityScore", JSONObject.NULL)).affinityScore)
        assertEquals(74, merge(incoming.put("affinityScore", 101)).affinityScore)
        for (key in listOf("affinityScore", "signature", "palette")) incoming.remove(key)
        assertEquals(room.contactCard, merge(incoming).contactCard)
        assertEquals(74, merge(incoming).affinityScore)
    }

    @Test fun legacyDesktopFavoriteEditPreservesProactiveOriginAndRevocationStillWins() {
        val message = ChatMessage(id = "hello", text = "早安", mine = false, status = "proactive", mode = "dialogue")
        val state = DeviceRows(listOf(Conversation(id = "guide", name = "向导", persona = "", messages = listOf(message))), emptyList())
        val row = syncRows(state).single { it.key.startsWith("message/") }
        val value = requireNotNull(row.value).put("status", "complete").put("favorite", true)
        fun merge() = mergeDeviceRows(state, listOf(SyncEvent(row.key, 1L, "desktop", value)), JSONObject()).room.single().messages.single()
        assertEquals("proactive", merge().status)
        assertTrue(merge().favorite)
        value.put("status", "revoked")
        assertEquals("withdrawn", merge().status)
    }
    @Test fun clearingThisDeviceRequiresTheExactConfirmation() {
        assertTrue(confirmsLocalDeviceReset("1568"))
        for (value in listOf("", "156", "1567", " 1568", "１５６８")) assertFalse(confirmsLocalDeviceReset(value))
    }
    @Test fun stableIdsAndTwoWorldlinesSurviveMergeAndReplay() {
        val line = "12345678-1234-4234-8123-123456789abc"
        val a = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val b = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        fun event(key: String, value: JSONObject?) = SyncEvent(key, 1763352000000L, "desktop", value)
        fun role(id: String, world: String) = JSONObject().put("id", id).put("world", world)
            .put("name", "同名角色").put("persona", "测试").put("createdAt", 1)
        val records = listOf(
            event("message/$b/m1", JSONObject().put("id", "m1").put("mine", true).put("text", "分支剧情").put("mode", "story").put("time", 20)),
            event("room/$a", role(a, "base")),
            event("room/$b", role(b, line)),
            event("world/$line", JSONObject().put("id", line).put("name", "分支").put("strict", true).put("parent", "base"))
        )
        val empty = DeviceRows(emptyList(), emptyList())
        val worlds = JSONObject()
        val merged = mergeDeviceRows(empty, records, worlds)
        val replay = mergeDeviceRows(merged, records, worlds)
        assertEquals(2, replay.room.size)
        assertTrue(replay.room.first { it.id == b }.worldline.strictEnabled)
        assertEquals("分支剧情", replay.room.first { it.id == b }.messages.single().text)
        assertTrue(replay.room.first { it.id == a }.messages.isEmpty())
        val deleted = mergeDeviceRows(replay, listOf(event("message/$b/m1", null)), worlds)
        assertTrue(deleted.room.all { it.messages.isEmpty() })
    }

    @Test fun endpointValidationSeparatesLanAndCloud() {
        assertEquals(18766, deviceLanAddress("192.168.1.8").port)
        assertThrows(IllegalArgumentException::class.java) { deviceLanAddress("8.8.8.8:80") }
        assertThrows(IllegalArgumentException::class.java) { deviceSyncUrl("http://example.test") }
        assertEquals("/cloud/workshop/device-sync", deviceSyncUrl("https://example.test").path)
    }
}
