package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class DraftsTest {
    @Test fun backupRestoresDraftsOnlyIntoCorrespondingCopiesAndSupportsOldBackup() {
        val source=listOf(Conversation(id="a",name="A",persona=""),Conversation(id="b",name="B",persona=""))
        val drafts=mapOf(draftKey("a","dialogue") to "手机草稿",draftKey("a","story") to "剧情草稿",draftKey("b","dialogue") to "另一人")
        val bytes=java.io.ByteArrayOutputStream()
        writeChatBackup(bytes,conversationsToJson(source),emptyList(),org.json.JSONArray(),org.json.JSONObject(),backupDrafts(source,drafts)) { null }
        val preview=readChatBackup(bytes.toByteArray().inputStream())
        assertEquals(drafts,preview.drafts)
        val copies=restoreCopies(source,emptyMap())
        val restored=restoreDrafts(source,copies,preview.drafts)
        assertEquals("剧情草稿",draftFor(restored,copies[0].id,"story"))
        assertEquals("另一人",draftFor(restored,copies[1].id,"dialogue"))
        assertTrue(restored.keys.intersect(drafts.keys).isEmpty())
        assertTrue(readBackupDrafts(org.json.JSONArray(),source).isEmpty())
        val invalid=org.json.JSONArray().put(org.json.JSONObject().put("role","unknown").put("mode","dialogue").put("text","不能覆盖"))
        try { readBackupDrafts(invalid,source); fail("Unknown role") } catch (_: IllegalArgumentException) { }
    }
    @Test fun restorePreviewCountsMissingRestorableImagesAndReadsCreationTime() {
        val missing = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val present = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
        val queued = "cccccccc-cccc-cccc-cccc-cccccccccccc"
        val chats = listOf(Conversation(name = "角色", persona = "", avatarId = missing,
            messages = listOf(ChatMessage(text = "表情", mine = false, stickerId = present))))
        val queue = org.json.JSONArray().put(org.json.JSONObject().put("stickerId", queued))
        val output = java.io.ByteArrayOutputStream()
        val before = System.currentTimeMillis()
        assertEquals(2, writeChatBackup(output, conversationsToJson(chats), emptyList(), queue, org.json.JSONObject()) {
            if (it == present) byteArrayOf(1).inputStream() else null
        })
        val preview = readChatBackup(output.toByteArray().inputStream())
        assertEquals(setOf(present), preview.images.keys)
        assertEquals(1, preview.missingImageCount)
        assertEquals(1, preview.skippedQueue)
        assertTrue(preview.createdAt in before..System.currentTimeMillis())
    }

    @Test fun draftsAreIsolatedByRoleAndModeAndBothPauseLocalOutreach() {
        val drafts=mapOf(draftKey("a","dialogue") to "吃饭吗",draftKey("a","story") to "推开门",draftKey("b","dialogue") to "另一角色")
        assertEquals("吃饭吗",draftFor(drafts,"a","dialogue"))
        assertEquals("推开门",draftFor(drafts,"a","story"))
        assertEquals("",draftFor(drafts,"b","story"))
        assertTrue(hasConversationDraft(drafts,"a"))
        assertTrue(hasConversationDraft(drafts - draftKey("a","dialogue"),"a"))
        assertEquals(mapOf(draftKey("b","dialogue") to "另一角色"),clearConversationDrafts(drafts,setOf("a")))
        assertFalse(hasConversationDraft(clearConversationDrafts(drafts,setOf("a")),"a"))
        assertNotEquals(draftKey("a:story","dialogue"),draftKey("a","story"))
    }
}
