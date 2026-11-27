package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class ReadingRecoveryTest {
    private fun rows()=listOf(ChatMessage(id="old",text="之前的消息",mine=false),ChatMessage(id="new",text="新消息",mine=false),ChatMessage(id="mine",text="自己发的",mine=true),ChatMessage(id="queued",text="排队",mine=false,status="queued"))
    @Test fun scrollingBackDoesNotMoveTheReadBoundary() {
        val messages = rows()
        val saved = ChatReading("new", 11, "new")
        assertEquals(saved, advanceChatReading(saved, ChatReading("old", 17, "old"), messages))
        val moved = ChatReading("mine", 2, "mine")
        assertEquals(moved, advanceChatReading(saved, moved, messages))
        assertEquals(moved, advanceChatReading(ChatReading("deleted", 0, "deleted"), moved, messages))
    }

    @Test fun backupRestoresReadMarkAndQuoteOnlyToTheCopiedChatAndMode() {
        val context = RuntimeEnvironment.getApplication()
        val store = ChatReadingStore(context)
        val original = Conversation(id = "original", name = "测试", persona = "", messages = rows().map { it.copy(mode = "dialogue") } +
            ChatMessage(id = "scene", text = "剧情消息", mine = false, mode = "story"))
        val chats = listOf(original)
        val reading = ChatReading("old", 16, "new")
        store.save("original:dialogue", reading)
        store.saveQuote("original:dialogue", "old")
        store.saveQuote("original:story", "new")
        val output = java.io.ByteArrayOutputStream()
        writeChatBackup(output, conversationsToJson(chats), emptyList(), org.json.JSONArray(), org.json.JSONObject(),
            navigation = store.backup(chats)) { null }
        val backup = readChatBackup(output.toByteArray().inputStream())
        val copies = restoreCopies(backup.conversations, emptyMap())
        store.restore(backup.conversations, copies, backup.navigation)
        val destination = copies.single().id
        assertEquals(reading, store.read("$destination:dialogue"))
        assertEquals("old", store.quote("$destination:dialogue"))
        assertNull(store.quote("$destination:story"))
        assertEquals("new", store.quote("original:story"))
    }

    @Test fun rejectsExportWithAnImageTheImporterCannotRead() {
        val imageId = java.util.UUID.randomUUID().toString()
        val output = java.io.ByteArrayOutputStream()
        assertThrows(IllegalArgumentException::class.java) {
            writeChatBackup(output, org.json.JSONArray(), listOf(Sticker(imageId, "大图")), org.json.JSONArray(), org.json.JSONObject()) {
                ByteArray(5 * 1024 * 1024 + 1).inputStream()
            }
        }
    }

    @Test fun foregroundConversationDoesNotDependOnBackgroundService(){assertFalse(stopInteractionOnBackgroundLoss(true,false));assertFalse(stopInteractionOnBackgroundLoss(true,true))}
    @Test fun continuousConversationKeepsItsRecoveryLoopWhenServiceDies(){assertFalse(stopInteractionOnBackgroundLoss(false,true));assertTrue(stopInteractionOnBackgroundLoss(false,false))}
    @Test fun backgroundFailureIsAvailableWithoutAModelRequest(){val c=RuntimeEnvironment.getApplication();InteractionBackground.failed(c,SecurityException("fixture denied"));assertTrue(InteractionBackground.lastError(c).contains("SecurityException"));assertTrue(InteractionBackground.lastError(c).contains("fixture denied"))}
    @Test fun markerKeepsExactMessageAndPartialScrollOffset(){val r=ChatReading("anchor",123,"through");assertEquals(r,readingFromJson(readingJson(r).toString()))}
    @Test fun unreadCountExcludesOwnMessagesAndUnpublishedWork(){assertEquals(1,unreadSince(rows(),ChatReading("old",0,"old")))}
    @Test fun readAllDoesNotAdvertiseOldMessagesAsNew(){assertEquals(0,unreadSince(rows(),ChatReading("new",0,"new")))}
    @Test fun newImageOnlyMessagesCountToo(){val messages=rows()+ChatMessage(id="picture",text="",mine=false,stickerId="image");assertEquals(2,unreadSince(messages,ChatReading("old",0,"old")))}
    @Test fun deletedSourceAndMissingMarkerDoNotGuessUnreadPositions(){assertEquals(0,unreadSince(rows(),ChatReading("deleted",0,"deleted")));assertEquals(0,unreadSince(rows(),null));assertNull(readingFromJson("broken"))}
    @Test fun conversationAndModeMarkersAreIsolatedAndSurviveNewStore(){val c=RuntimeEnvironment.getApplication();val s=ChatReadingStore(c);s.save("a:dialogue",ChatReading("a1",12,"a2"));s.save("a:story",ChatReading("story1",21,"story2"));s.save("b:dialogue",ChatReading("b1",34,"b2"));val next=ChatReadingStore(c);assertEquals("a1",next.read("a:dialogue")!!.anchor);assertEquals("story1",next.read("a:story")!!.anchor);assertEquals("b1",next.read("b:dialogue")!!.anchor)}
}
