package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONArray
class AvatarTest {
    @Test fun restoredGroupsAndSceneProposalsLinkOnlyToRestoredRoles() {
        val a=Conversation(id="a",name="阿罗娜",persona="")
        val b=Conversation(id="b",name="普拉娜",persona="")
        val member=GroupMember(b.id,b.name,b.persona)
        val missing=GroupMember("deleted","已删除角色","旧设定")
        val story=a.copy(sceneCast=listOf(member),castProposal=CastProposal(listOf(member),listOf(member,missing),"相遇"))
        val group=Conversation(id="g",name="群",persona="",members=listOf(GroupMember(a.id,a.name,a.persona),member,missing))
        val restored=restoreCopies(listOf(group,story,b),emptyMap())
        val rg=restored[0]; val ra=restored[1]; val rb=restored[2]
        assertEquals(listOf(ra.id,rb.id),rg.members.take(2).map { it.id })
        assertEquals(rb.id,ra.sceneCast.single().id)
        assertEquals(ra.sceneCast,ra.castProposal!!.base)
        assertEquals(rg.members.last().id,ra.castProposal!!.next.last().id)
        assertFalse(rg.members.last().id == "deleted")
        assertTrue(restored.none { it.id in setOf("a","b","g") })
        val again=restoreCopies(listOf(group,story,b),emptyMap())
        assertTrue(restored.map { it.id }.intersect(again.map { it.id }.toSet()).isEmpty())
        try { restoreCopies(listOf(a,a),emptyMap()); fail("Duplicate role IDs") } catch (_: IllegalArgumentException) { }
    }
    private val image="11111111-1111-1111-1111-111111111111"
    private val replacement="22222222-2222-2222-2222-222222222222"
    @Test fun avatarRoundTripBackupAndRestoreIncludesMembersAndMessages() {
        val c=Conversation(name="阿罗娜",persona="",avatarId=image,members=listOf(GroupMember("a","阿罗娜","",image)),messages=listOf(ChatMessage(text="你好",mine=false,avatarId=image)))
        val rows=conversationsToJson(listOf(c))
        assertEquals(c,conversationsFromJson(rows).single())
        assertTrue(backupStickerIds(rows,emptyList(),JSONArray()).contains(image))
        val restored=restoreCopies(listOf(c),mapOf(image to replacement)).single()
        assertEquals(replacement,restored.avatarId)
        assertEquals(replacement,restored.members.single().avatarId)
        assertEquals(replacement,restored.messages.single().avatarId)
        assertEquals("",restoreCopies(listOf(c),emptyMap()).single().avatarId)
        rows.getJSONObject(0).remove("avatarId")
        assertEquals("",conversationsFromJson(rows).single().avatarId)
    }
    @Test fun identicalNamesUseValidatedMemberIdsForAvatarSnapshots() {
        val members=listOf(GroupMember("a","同名","",image),GroupMember("b","同名","",replacement))
        val raw="""{"messages":[{"speakerId":"b","text":"你好"},{"speakerId":"a","text":"收到"}]}"""
        assertEquals(listOf(replacement,image),parseGroupReply(raw,members).map { it.avatarId })
        assertEquals(listOf(replacement,image),parseFileGroupSummary(raw,members).map { it.avatarId })
        assertFalse(validStickerId("../avatar"))
    }
}
