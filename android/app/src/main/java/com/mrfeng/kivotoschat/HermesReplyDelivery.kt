package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Legacy RAW has no owner metadata. Only an explicit preview may import it into a chosen chat. */
internal fun hermesRawMessages(c:Conversation,fileId:String,body:String):List<ChatMessage>{
    val lines=body.split('\n',limit=3)
    require(lines.size==3&&lines[0]=="Hermes模型正文 · reply"){"只可恢复Hermes角色正文，摘要和其他阶段不能导入。"}
    val time=Instant.parse(lines[1].trim()).toEpochMilli()
    val raw=lines[2]
    val messages=if(c.mode=="dialogue"&&c.members.isNotEmpty())parseGroupReply(raw,c.members,1,c.members.size)
        else if(c.mode=="dialogue")listOf(ChatMessage(text=parseDialogueReply(raw),mine=false,mode="dialogue"))
        else listOf(ChatMessage(text=storyReplyData(raw).getString("story"),mine=false,mode="story"))
    return messages.mapIndexed{i,m->m.copy(id="raw-recovered-"+UUID.nameUUIDFromBytes((fileId+":"+c.id+":"+c.mode+":"+i).toByteArray()),time=time,detail="经确认从本机RAW恢复；未重新生成")}
}
internal fun mergeHermesRaw(c:Conversation,messages:List<ChatMessage>):Conversation{
    require(messages.isNotEmpty()&&messages.all{!it.mine&&it.id.startsWith("raw-recovered-")&&it.mode==c.mode})
    return c.copy(messages=(c.messages+messages.filter{m->c.messages.none{it.id==m.id||(!it.mine&&it.mode==m.mode&&it.speakerId==m.speakerId&&it.text==m.text&&kotlin.math.abs(it.time-m.time)<=600000L)}}).sortedBy{it.time})
}
