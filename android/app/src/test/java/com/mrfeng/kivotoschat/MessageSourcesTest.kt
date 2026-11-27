package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class MessageSourcesTest {
    @Test fun identitySurvivesRenameAndSameNamesAndLegacyIsNotGuessed() {
        val members=listOf(GroupMember("a","同名",""),GroupMember("b","同名",""))
        val c=Conversation(id="g",name="群",persona="",members=members)
        val parsed=parseGroupReply("""{"messages":[{"speakerId":"b","text":"你好"}]}""",members).single()
        assertEquals("b",parsed.speakerId)
        assertEquals("b",messageActorId(c.copy(members=members.map { it.copy(name="新名字") }),parsed))
        val legacy=parsed.copy(speakerId="")
        assertEquals("",messageActorId(c,legacy))
        assertEquals("unknown_character",messageSource(c,legacy).getString("actorType"))
        assertEquals(parsed.id,messageSource(c,parsed).getString("messageId"))
        assertEquals("",messageActorId(c,parsed.copy(mine=true)))
        assertEquals("solo",messageActorId(Conversation(id="solo",name="角色",persona=""),legacy))
    }
    @Test fun restoreRemapsSpeakersTogetherWithMembersButPreservesMessageSourceId() {
        val a=Conversation(id="a",name="阿罗娜",persona="")
        val m=ChatMessage(text="你好",mine=false,speaker="阿罗娜",speakerId="a")
        val g=Conversation(id="g",name="群",persona="",members=listOf(GroupMember("a","阿罗娜","")),messages=listOf(m))
        val rows=conversationsToJson(listOf(a,g))
        assertEquals(m,conversationsFromJson(rows)[1].messages.single())
        val restored=restoreCopies(listOf(a,g),emptyMap())
        assertEquals(restored[0].id,restored[1].messages.single().speakerId)
        assertEquals(restored[1].members.single().id,restored[1].messages.single().speakerId)
        assertEquals(m.id,restored[1].messages.single().id)
    }
}
