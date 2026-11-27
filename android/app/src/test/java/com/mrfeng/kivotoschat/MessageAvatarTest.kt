package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*

class MessageAvatarTest {
    private val c=Conversation(name="群",persona="",avatarId="group",members=listOf(GroupMember("a","阿罗娜","","role")))
    @Test fun toolReceiptsUseTheAssignedMemberAvatar() {
        val receipt=ChatMessage(text="临时工具",mine=false,detail="mobile-tool:{}")
        assertEquals("role",chatMessageAvatar(c,receipt))
        assertEquals("role",chatMessageAvatar(c.copy(avatarId="new-group"),receipt))
    }
    @Test fun membersKeepOwnAvatarAndSystemUsesGroup() {
        assertEquals("snapshot",chatMessageAvatar(c,ChatMessage(text="你好",mine=false,speaker="阿罗娜",avatarId="snapshot")))
        assertEquals("role",chatMessageAvatar(c,ChatMessage(text="你好",mine=false,speaker="阿罗娜")))
        assertEquals("group",chatMessageAvatar(c,ChatMessage(text="任务记录",mine=false)))
    }
    @Test fun ambiguousNamesNeverBorrowAnotherMemberAvatar() {
        val group=c.copy(members=c.members+GroupMember("b","阿罗娜","","other"))
        assertEquals("",chatMessageAvatar(group,ChatMessage(text="你好",mine=false,speaker="阿罗娜")))
    }
}
