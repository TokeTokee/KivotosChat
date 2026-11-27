package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class ChatSearchTest {
    @Test fun favoritesPersistFilterAcrossModesAndDoNotChangeContent() {
        val message=ChatMessage(text="重要约定",mine=false,mode="story")
        val c=Conversation(name="优香",persona="",messages=listOf(message))
        val updated=toggleFavorite(c,message.id)
        assertTrue(updated.messages.single().favorite)
        assertEquals(message,updated.messages.single().copy(favorite=false))
        assertEquals(c,toggleFavorite(updated,message.id))
        assertEquals(updated,conversationsFromJson(conversationsToJson(listOf(updated))).single())
        assertTrue(restoreCopies(listOf(updated),emptyMap()).single().messages.single().favorite)
        assertEquals(1,searchChat(updated.messages,"",null,favoritesOnly=true).total)
        assertEquals(0,searchChat(updated.messages,"","dialogue",favoritesOnly=true).total)
        assertEquals(0,searchChat(c.messages,"",null,favoritesOnly=true).total)
        assertEquals(1,searchChat(updated.messages,"约定",null,favoritesOnly=true).total)
        try { toggleFavorite(c.copy(messages=listOf(message.copy(status="streaming"))),message.id); fail("Cannot favorite partial stream") } catch (_: IllegalArgumentException) { }
    }
    @Test fun modeAndInternalMessagesAreFilteredAndLiteralSearchIsCaseInsensitive() {
        val messages = listOf(ChatMessage(text="API [约定]",mine=true,mode="dialogue",time=1), ChatMessage(text="api [约定]",mine=false,mode="story",time=2), ChatMessage(text="api",mine=false,status="context"), ChatMessage(text="api",mine=false,status="streaming"))
        assertEquals(1, searchChat(messages,"api","dialogue").total)
        assertEquals(listOf(2L,1L), searchChat(messages," [约定] ",null).messages.map { it.time })
        assertEquals(2,searchChat(messages,"API",null).total)
        assertEquals(0,searchChat(messages," ",null).total)
        assertEquals(0,searchChat(messages,"不存在",null).total)
    }
    @Test fun cappedResultsKeepCountAndGroupSpeakerAndFullText() {
        val messages=(1..205).map { ChatMessage(text="文件摘要"+it, mine=false, speaker="普拉娜",mode="dialogue",time=it.toLong()) }
        val result=searchChat(messages,"文件",null)
        assertEquals(205,result.total)
        assertEquals(200,result.messages.size)
        assertEquals("文件摘要205",result.messages.first().text)
        assertEquals("普拉娜",result.messages.first().speaker)
        assertEquals(messages.last(),result.messages.first())
    }
}
