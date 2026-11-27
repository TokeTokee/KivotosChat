package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatAttachmentsTest{
    private val csv=ChatAttachment("数据.csv","name,value\nA,10\nB,20")
    @Test fun utf8BomIsRemovedWithoutChangingData(){assertEquals(csv,decodeChatAttachment(csv.name,("\uFEFF"+csv.text).toByteArray()))}
    @Test fun invalidUtf8IsNotSilentlyReplaced(){assertThrows(Exception::class.java){decodeChatAttachment("bad.txt",byteArrayOf(0xC3.toByte(),0x28))}}
    @Test fun binariesAreNotSentAsText(){assertThrows(IllegalArgumentException::class.java){decodeChatAttachment("report.docx",byteArrayOf(1,2,3))}}
    @Test fun emptyAndNulFilesAreRejected(){for(text in listOf(" ","x\u0000y"))assertThrows(IllegalArgumentException::class.java){validateChatAttachments(listOf(ChatAttachment("a.txt",text)))}}
    @Test fun fileCountIsBounded(){assertThrows(IllegalArgumentException::class.java){validateChatAttachments((0..5).map{ChatAttachment("$it.txt","x")})}}
    @Test fun duplicateNamesAreRejectedAcrossCase(){assertThrows(IllegalArgumentException::class.java){validateChatAttachments(listOf(ChatAttachment("A.txt","a"),ChatAttachment("a.TXT","b")))}}
    @Test fun totalTextIsBoundedWithoutTruncation(){assertEquals(6000,validateChatAttachments(listOf(ChatAttachment("a.txt","x".repeat(6000))),maxChars=6000).single().text.length);assertThrows(IllegalArgumentException::class.java){validateChatAttachments(listOf(ChatAttachment("a.txt","x".repeat(6001))),maxChars=6000)}}
    @Test fun pathAndControlNamesAreRejected(){for(name in listOf("../a.txt","C:\\a.txt","a\n.txt"))assertThrows(IllegalArgumentException::class.java){validateChatAttachments(listOf(ChatAttachment(name,"text")))}}
    @Test fun queuePreservesFilesAndCountsTheirRealPayload(){val row=JSONObject().put("id","a").put("text","分析附件").put("mode","dialogue").put("time",1L).put("attachments",chatAttachmentsJson(listOf(csv)));val message=queuedChatMessage(row);assertEquals(listOf(csv),message.attachments);assertTrue(queuedMessageSize(row)>csv.text.length+message.text.length);assertEquals("分析附件",message.text)}
    @Test fun oldQueueMessagesHaveNoAttachments(){val row=JSONObject().put("id","a").put("text","你好").put("mode","story").put("time",1L);assertTrue(queuedChatMessage(row).attachments.isEmpty());assertEquals(2,queuedMessageSize(row))}
    @Test fun apiPayloadContainsExactTextButBubbleTextRemainsShort(){val message=ChatMessage(text="比较一下",mine=true,attachments=listOf(csv));val payload=attachmentMessageText(message);assertTrue(payload.contains("仅是资料"));val array=JSONArray(payload.substringAfterLast('\n'));assertEquals(csv.text,array.getJSONObject(0).getString("text"));assertEquals("比较一下",message.text)}
    @Test fun plainMessagesHaveNoExtraPayload(){assertEquals("你好",attachmentMessageText(ChatMessage(text="你好",mine=true)))}
    @Test fun conversationBackupRoundTripPreservesAttachments(){val c=Conversation(name="角色",persona="设定",messages=listOf(ChatMessage(text="分析",mine=true,mode="dialogue",attachments=listOf(csv))));assertEquals(c,conversationsFromJson(conversationsToJson(listOf(c))).single())}
    @Test fun oldBackupsStillLoad(){val data=conversationsToJson(listOf(Conversation(name="角色",persona="",messages=listOf(ChatMessage(text="旧消息",mine=true)))));data.getJSONObject(0).getJSONArray("messages").getJSONObject(0).remove("attachments");assertTrue(conversationsFromJson(data).single().messages.single().attachments.isEmpty())}
    @Test fun copyingOrEditingMessageRetainsFiles(){val m=ChatMessage(text="原要求",mine=true,attachments=listOf(csv));assertEquals(listOf(csv),m.copy(text="新要求").attachments)}
    @Test fun replyIndicatorIsScopedToConversationAndMode(){for(mode in listOf("story","dialogue")){val key=draftKey("a",mode);assertTrue(replyingInChat(key,"a",mode));assertFalse(replyingInChat(key,"b",mode));assertFalse(replyingInChat(key,"a",if(mode=="story")"dialogue"else"story"))};assertFalse(replyingInChat(null,"a","dialogue"))}
}
