package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class ConversationDirectoryTest {
    private val a=Conversation(id="a",name="阿罗娜",persona="",createdAt=10,messages=listOf(ChatMessage(text="最近的话",mine=false,time=100)))
    private val b=Conversation(id="b",name="普拉娜",persona="",createdAt=20,messages=listOf(ChatMessage(text="旧话",mine=false,time=50)))
    @Test fun proactiveDialogueOnlyReordersTheDialogueList() {
        val first = a.copy(messages = listOf(ChatMessage(text = "旧剧情", mine = true, mode = "story", time = 10),
            ChatMessage(text = "主动联系", mine = false, mode = "dialogue", status = "proactive", time = 99)))
        val second = b.copy(messages = listOf(ChatMessage(text = "新剧情", mine = true, mode = "story", time = 30),
            ChatMessage(text = "旧对话", mine = true, mode = "dialogue", time = 20)))
        assertEquals(listOf(first, second), sortedConversations(listOf(first, second), "recent-new", "dialogue"))
        assertEquals(listOf(second, first), sortedConversations(listOf(first, second), "recent-new", "story"))
        assertEquals(listOf(first, second), sortedConversations(listOf(first, second), "recent-old", "story"))
    }

    @Test fun creationAndRecentOrdersAreIndependent(){assertEquals(listOf("b","a"),sortedConversations(listOf(a,b),"created-new").map{it.id});assertEquals(listOf("a","b"),sortedConversations(listOf(a,b),"recent-new").map{it.id})}
    @Test fun bothOldestFirstOptionsWork(){assertEquals(listOf("a","b"),sortedConversations(listOf(a,b),"created-old").map{it.id});assertEquals(listOf("b","a"),sortedConversations(listOf(a,b),"recent-old").map{it.id})}
    @Test fun originalOrderAndEqualTimeOrderingAreStable(){val rows=listOf(b,a);assertEquals(rows,sortedConversations(rows,"original"));assertEquals(rows.map{it.id},sortedConversations(rows.map{it.copy(createdAt=0,messages=emptyList())},"created-new").map{it.id})}
    @Test fun oldRecordsUseEarliestAvailableMessageRatherThanFabricatingCreation(){assertEquals(5L,conversationCreatedAt(a.copy(createdAt=0,messages=a.messages+ChatMessage(text="早",mine=true,time=5))));assertEquals(0L,conversationCreatedAt(a.copy(createdAt=0,messages=emptyList())))}
    @Test fun creationTimestampSurvivesBackup(){assertEquals(10L,conversationsFromJson(conversationsToJson(listOf(a))).single().createdAt)}
    @Test fun withdrawnAndPartialMessagesDoNotReorderDirectory(){val changed=b.copy(messages=b.messages+ChatMessage(text="草稿",mine=false,status="streaming",time=1000)+ChatMessage(text="撤回",mine=true,status="withdrawn",time=2000));assertEquals(50L,conversationRecentAt(changed))}
    @Test fun mentionsIdentifyOnlyRealIncomingCompletedMessages(){assertTrue(mentionsUser(ChatMessage(text="@老师 一起聊吗",mine=false),UserProfile()));assertFalse(mentionsUser(ChatMessage(text="@老师 帮我",mine=true),UserProfile()));assertFalse(mentionsUser(ChatMessage(text="@老师",mine=false,status="streaming"),UserProfile()))}
    @Test fun personalNameAndAllMembersMentionsAreRecognized(){assertTrue(mentionsUser(ChatMessage(text="@小风，想问你",mine=false),UserProfile(name="小风")));assertTrue(mentionsUser(ChatMessage(text="@全体成员 晚上好",mine=false),UserProfile()))}
    @Test fun mentioningAnotherCharacterIsNotAMentionOfUser(){assertFalse(mentionsUser(ChatMessage(text="@阿罗娜 你怎么看",mine=false),UserProfile()));assertFalse(mentionsUser(ChatMessage(text="abc@老师.com",mine=false),UserProfile()));assertFalse(mentionsUser(ChatMessage(text="@老师大人",mine=false),UserProfile()))}
    @Test fun metadataMentionsDoNotRequireTheModelToTypeAnAtSymbol(){assertTrue(mentionsUser(ChatMessage(text="老师有空吗",mine=false,mentionsUser=true),UserProfile()))}
    @Test fun mentionInboxPreservesExactOriginAndMessageIdentity(){val m=ChatMessage(id="original",text="@老师 来吗",mine=false,time=100);val rows=userMentions(listOf(a.copy(messages=listOf(m)),b.copy(messages=listOf(m.copy(id="other",time=200)))),UserProfile());assertEquals(listOf("b","a"),rows.map{it.owner});assertEquals("original",rows.last().message.id)}

    @Test fun directorySearchIgnoresWithdrawnAndOtherModeMessages() {
        val hit = ChatMessage(id = "hit", text = "找到一只猫", mine = false, mode = "dialogue")
        val c = a.copy(messages = listOf(hit, hit.copy(id = "story", mode = "story"), hit.copy(id = "gone", status = "withdrawn")))
        assertEquals(listOf("hit"), directorySearchMessages(c, "dialogue", "猫").map { it.id })
        assertTrue(directorySearchMessages(c, "dialogue", "").isEmpty())
    }
}
