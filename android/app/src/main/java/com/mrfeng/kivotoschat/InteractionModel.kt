package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class InteractionActor(val id:String,val name:String,val persona:String,val avatarId:String="",val present:Boolean=true,val location:String="")
internal data class InteractionMemory(val messageId:String,val hash:String,val observers:List<String>,val text:String)
internal data class InteractionSettings(val kind:String="",val enabled:Boolean=false,val rounds:Int=3,val beats:Int=20,val gapMs:Int=1200,
    val allowLibrary:Boolean=true,val allowNpcs:Boolean=true,val version:Long=0,val actors:List<InteractionActor> = emptyList(),val memories:List<InteractionMemory> = emptyList(),val continuous:Boolean=false,val background:Boolean=true,val idleMinSeconds:Int=30,val idleMaxSeconds:Int=120,val linkPrivate:Boolean=true,val privateGapMinutes:Int=5,
    val slowMessages:Int=3,val livingLinks:Boolean=true,val topics:List<InteractionTopic> = emptyList(),val presence:List<InteractionPresence> = emptyList(),val messageLimit:Int=0,val allowImages:Boolean=true,val blendMemories:Boolean=false,val syncToRoles:Boolean=false,val syncSince:Long=0,val memorySceneDraft:String="")
internal fun interactionEnabled(c:Conversation)=c.interaction.enabled&&(c.interaction.kind=="world"||c.members.isNotEmpty())
internal fun actorJson(a:InteractionActor)=JSONObject().put("id",a.id).put("name",a.name).put("persona",a.persona).put("avatarId",a.avatarId).put("present",a.present).put("location",a.location)
internal fun actorFromJson(j:JSONObject)=InteractionActor(j.getString("id"),j.getString("name"),j.getString("persona"),j.optString("avatarId"),j.optBoolean("present",false),j.optString("location")).also{
    require(it.id.length in 1..120&&it.name.length in 1..100&&it.persona.length<=6000&&it.location.length<=100)
}
internal fun interactionJson(s:InteractionSettings)=JSONObject().put("kind",s.kind).put("enabled",s.enabled).put("rounds",s.rounds).put("beats",s.beats).put("gapMs",s.gapMs)
    .put("blendMemories",s.blendMemories).put("syncToRoles",s.syncToRoles).put("syncSince",s.syncSince).put("memorySceneDraft",s.memorySceneDraft).put("messageLimit",s.messageLimit).put("allowImages",s.allowImages).put("slowMessages",s.slowMessages).put("livingLinks",s.livingLinks).put("topics",JSONArray(s.topics.map(::topicJson))).put("presence",JSONArray(s.presence.map(::presenceJson)))
    .put("allowLibrary",s.allowLibrary).put("allowNpcs",s.allowNpcs).put("version",s.version).put("actors",JSONArray(s.actors.map(::actorJson)))
    .put("linkPrivate",s.linkPrivate).put("privateGapMinutes",s.privateGapMinutes).put("continuous",s.continuous).put("background",s.background).put("idleMinSeconds",s.idleMinSeconds).put("idleMaxSeconds",s.idleMaxSeconds).put("memories",JSONArray(s.memories.map{JSONObject().put("messageId",it.messageId).put("hash",it.hash).put("observers",JSONArray(it.observers)).put("text",it.text)}))
internal fun interactionFromJson(j:JSONObject?):InteractionSettings {
    if(j==null)return InteractionSettings()
    val actors=j.optJSONArray("actors") ?: JSONArray();val memories=j.optJSONArray("memories") ?: JSONArray()
    return InteractionSettings(j.optString("kind"),j.optBoolean("enabled"),j.optInt("rounds",3),j.optInt("beats",20),j.optInt("gapMs",1200),j.optBoolean("allowLibrary",true),j.optBoolean("allowNpcs",true),j.optLong("version"),
        List(actors.length()){actorFromJson(actors.getJSONObject(it))},List(memories.length()){i->val m=memories.getJSONObject(i);val o=m.getJSONArray("observers");InteractionMemory(m.getString("messageId"),m.getString("hash"),List(o.length()){o.getString(it)},m.getString("text"))},j.optBoolean("continuous",false),j.optBoolean("background",true),j.optInt("idleMinSeconds",30),j.optInt("idleMaxSeconds",120),j.optBoolean("linkPrivate",true),j.optInt("privateGapMinutes",5),j.optInt("slowMessages",3).coerceIn(1,6),j.optBoolean("livingLinks",true),readInteractionTopics(j.optJSONArray("topics")),readInteractionPresence(j.optJSONArray("presence")),j.optInt("messageLimit",0).coerceIn(0,500),j.optBoolean("allowImages",true),j.optBoolean("blendMemories",false),j.optBoolean("syncToRoles",false),j.optLong("syncSince"),j.optString("memorySceneDraft")).also{
        require(it.kind in setOf("","group","world")&&it.rounds in 1..10&&it.beats in 1..60&&it.gapMs in 0..10000&&it.version>=0)
        require(it.privateGapMinutes in 0..60)
        require(it.idleMinSeconds in 10..3600&&it.idleMaxSeconds in it.idleMinSeconds..7200)
        require(it.actors.size<=60&&it.actors.map{a->a.id}.distinct().size==it.actors.size&&it.memories.size<=160)
        require(it.memories.all{m->m.text.length<=400&&m.observers.size<=60&&m.hash.matches(Regex("[a-f0-9]{64}"))})
    }
}
internal fun interactionRoster(c:Conversation,all:List<Conversation>):List<InteractionActor>{
    if(c.interaction.kind!="world")return c.members.map{m->c.interaction.actors.firstOrNull{it.id==m.id}?.copy(name=m.name,persona=m.persona.take(6000),avatarId=m.avatarId,present=true) ?: InteractionActor(m.id,m.name,m.persona.take(6000),m.avatarId)}
    val fixed=c.interaction.actors
    val candidates=if(c.interaction.allowLibrary)inWorldline(all,c).filter{it.id!=c.id&&it.members.isEmpty()&&it.interaction.kind!="world"&&!it.temporary}.map{InteractionActor(it.id,it.name,(rolePersona(it)+rolePreferenceReference(it.rolePreferences)).take(6000),it.avatarId,false,c.scene.location)} else emptyList()
    val extra=candidates.filter{a->fixed.none{it.id==a.id}}.take((60-fixed.size-if(c.interaction.allowNpcs)3 else 0).coerceAtLeast(0))
    return (fixed+extra).distinctBy{it.id}.take(60)
}
internal data class InteractionBeat(val actor:String,val kind:String,val text:String,val targets:List<String> = emptyList(),val delayMs:Int=0,val location:String="",val reason:String="",val mentionsUser:Boolean=false,val followUpId:String="",val imageQuery:String="",val replyEvent:Int=-1,val replyMessageId:String="")
internal data class InteractionPrivate(val actor:String,val text:String,val reason:String,val sources:List<Int>,val delaySeconds:Int)
internal data class InteractionPlan(val actors:List<InteractionActor>,val beats:List<InteractionBeat>,val continues:Boolean,val pauseMs:Int,val reason:String,val privateMessages:List<InteractionPrivate> = emptyList(),val pace:String="",val followUps:List<PlannedTopic> = emptyList(),val presence:List<PlannedPresence> = emptyList())
internal fun JSONObject.interactionSpeakerId(resolveName:(String)->String?):String {
    if(has("speakerId"))return replyString(this,"speakerId")
    val name=(opt("speaker") as? String)?.trim().orEmpty()
    return name.takeIf{it.isNotEmpty()}?.let(resolveName)
        ?: throw ReplyFormatException("缺少角色编号，或说话者姓名无法唯一匹配")
}
internal fun parseInteractionPlan(raw:String,c:Conversation,roster:List<InteractionActor>):InteractionPlan {
    val root=replyObject(raw);val world=c.interaction.kind=="world"
    val created=root.optJSONArray("newCharacters") ?: JSONArray()
    require(created.length()<=3&&(created.length()==0||world&&c.interaction.allowNpcs)){"本轮不允许新增这些临时人物。"}
    val additions=List(created.length()){i->val j=created.getJSONObject(i);val id=j.getString("id");val name=j.getString("name").trim()
        require(Regex("npc:[a-zA-Z0-9_-]{1,48}").matches(id)&&roster.none{it.id==id||it.name==name}&&name !in setOf("我","用户","老师","玩家")){"临时人物编号或身份不符。"}
        actorFromJson(JSONObject().put("id",id).put("name",name).put("persona",j.getString("persona")).put("present",false).put("location",c.scene.location))}
    require((roster+additions).map{it.id}.distinct().size==roster.size+additions.size&&roster.size+additions.size<=60)
    val actors=roster+additions;val byId=actors.associateBy{it.id};val present=actors.filter{it.present}.map{it.id}.toMutableSet()
    val rows=root.optJSONArray("events") ?: root.optJSONArray("messages") ?: throw ReplyFormatException("互动缺少events数组")
    require(rows.length()<=c.interaction.beats){"本轮互动超出所选消息数。"}
    val quoteable = interactionQuoteHistory(c).map { it.id }.toSet()
    val beats=List(rows.length()){i->val e=rows.getJSONObject(i);val kind=e.optString("kind","say");val id=e.interactionSpeakerId{name->actors.singleOrNull{it.name==name}?.id}
        require(kind in if(world)setOf("say","act","enter","exit","scene","whisper")else setOf("say")){"消息类型不适合当前互动模式。"}
        val a=byId[id];require(a!=null||world&&id=="narrator"&&kind=="scene"){"互动出现未知角色或冒用了用户。"}
        require(kind=="scene"||kind=="enter"||id in present){"角色尚未入场，不能提前发言或行动。"}
        if(kind=="enter"){require(id !in present){"角色已经在场。"};present+=id}
        val targets=e.optJSONArray("targets")?.let{t->List(t.length()){t.getString(it)}} ?: emptyList()
        require(targets.distinct().size==targets.size&&targets.all{it=="user"||it in byId&&it in present}){"互动目标不在当前现场。"}
        if(kind=="whisper")require(targets.isNotEmpty()){"低声交谈需要明确对象。"}
        val text=replyString(e,"text").trim();require(text.length in 1..3000)
        if(!world)parseDialogueReply(JSONObject().put("message",text).toString())
        val location=e.optString("location").take(100);val reason=e.optString("reason").take(240)
        val delay=e.optInt("afterMs",c.interaction.gapMs).coerceIn(0,10000)
        if(kind=="exit")present-=id
        InteractionBeat(id,kind,text,targets,delay,location,reason,e.optBoolean("mentionUser",false)||"user" in targets,e.optString("followUpId").takeIf{key->supportedInteractionTopics(c).any{it.id==key&&it.actor==id}}.orEmpty(),if(c.interaction.allowImages&&kind=="say")e.optString("imageQuery").trim().take(80)else "",
            e.opt("replyEvent").let { (if(it is String)it.toIntOrNull() else it as? Int)?.takeIf { ref -> !world && ref in 0 until i } ?: -1 },
            e.optString("replyMessageId").takeIf { !world && it in quoteable }.orEmpty())
    }
    val continues=root.optBoolean("continue",false)&&beats.isNotEmpty()
    val dmRows=root.optJSONArray("privateMessages") ?: JSONArray()
    require(dmRows.length()<=4&&(dmRows.length()==0||!world&&c.interaction.linkPrivate)){"本群未开启私聊联动。"}
    val dms=List(dmRows.length()){i->val d=dmRows.getJSONObject(i);val id=d.getString("speakerId");require(id in byId)
        val src=d.getJSONArray("sourceEvents");val sources=List(src.length()){src.getInt(it)}.distinct()
        require(sources.isNotEmpty()&&sources.size<=6&&sources.all{it in beats.indices}){"私聊需要对应的群内发言依据。"}
        val text=parseDialogueReply(JSONObject().put("message",d.getString("text")).toString());require(text.length<=2000)
        InteractionPrivate(id,text,d.optString("reason").take(240),sources,d.optInt("afterSeconds",10).coerceIn(0,3600))}
    val plan=InteractionPlan(actors,beats,continues,(root.optInt("waitSeconds",3)*1000).coerceIn(1000,30000),root.optString("reason").take(300),dms,root.optString("pace").takeIf{it in setOf("slow","lively")}.orEmpty(),if(c.interaction.livingLinks)parsePlannedTopics(root,byId.keys,beats.size)else emptyList(),if(c.interaction.livingLinks&&!world)parsePlannedPresence(root,byId.keys,beats.size)else emptyList())
    if(!c.interaction.continuous||!interactionSlow(plan))return plan
    // Keep a direct answer intact; the sparse cap is for autonomous turns after the reply.
    if(c.messages.lastOrNull{it.mode==c.mode&&it.status in setOf("complete","context") }?.mine==true)return plan
    val count=minOf(beats.size,c.interaction.slowMessages)
    return plan.copy(beats=beats.take(count),privateMessages=dms.filter{it.sources.all{i->i<count}},followUps=plan.followUps.filter{it.source<count},presence=plan.presence.filter{it.source<count})
}
internal fun planJson(p:InteractionPlan)=JSONObject().put("pace",p.pace).put("followUps",plannedTopicsJson(p.followUps)).put("presence",plannedPresenceJson(p.presence)).put("privateMessages",JSONArray(p.privateMessages.map{d->JSONObject().put("actor",d.actor).put("text",d.text).put("reason",d.reason).put("sources",JSONArray(d.sources)).put("delaySeconds",d.delaySeconds)})).put("actors",JSONArray(p.actors.map(::actorJson))).put("continue",p.continues).put("pauseMs",p.pauseMs).put("reason",p.reason).put("beats",JSONArray(p.beats.map{b->JSONObject().put("actor",b.actor).put("kind",b.kind).put("text",b.text).put("targets",JSONArray(b.targets)).put("delayMs",b.delayMs).put("location",b.location).put("reason",b.reason).put("mentionUser",b.mentionsUser).put("followUpId",b.followUpId).put("imageQuery",b.imageQuery).put("replyEvent",b.replyEvent).put("replyMessageId",b.replyMessageId)}))
internal fun planFromJson(j:JSONObject):InteractionPlan {
    val a=j.getJSONArray("actors");val b=j.getJSONArray("beats")
    return InteractionPlan(List(a.length()){actorFromJson(a.getJSONObject(it))},List(b.length()){i->val r=b.getJSONObject(i);val t=r.getJSONArray("targets");InteractionBeat(r.getString("actor"),r.getString("kind"),r.getString("text"),List(t.length()){t.getString(it)},r.getInt("delayMs"),r.getString("location"),r.getString("reason"),r.optBoolean("mentionUser",false),r.optString("followUpId"),r.optString("imageQuery"),r.optInt("replyEvent",-1),r.optString("replyMessageId"))},j.getBoolean("continue"),j.getInt("pauseMs"),j.getString("reason"),j.optJSONArray("privateMessages")?.let{rows->List(rows.length()){i->val d=rows.getJSONObject(i);val src=d.getJSONArray("sources");InteractionPrivate(d.getString("actor"),d.getString("text"),d.getString("reason"),List(src.length()){src.getInt(it)},d.getInt("delaySeconds"))}} ?: emptyList(),j.optString("pace"),parsePlannedTopics(j,a.let{rows->(0 until rows.length()).map{rows.getJSONObject(it).getString("id")}.toSet()},b.length()),parsePlannedPresence(j,a.let{rows->(0 until rows.length()).map{rows.getJSONObject(it).getString("id")}.toSet()},b.length()))
}
internal fun interactionVersionMatches(c:Conversation,record:JSONObject)=interactionEnabled(c)&&c.interaction.version==record.getLong("version")&&c.mode==record.getString("mode")
internal fun applyInteractionBeat(c:Conversation,record:JSONObject,plan:InteractionPlan,index:Int):Conversation {
    require(interactionVersionMatches(c,record)){"用户输入或互动设置已更新，旧回合不再续发。"}
    val id=record.getString("id")+"-beat-"+index
    if(c.messages.any{it.id==id})return c
    val b=plan.beats[index];val world=c.interaction.kind=="world"
    var actors=if(world)(c.interaction.actors+plan.actors).distinctBy{it.id}else interactionRoster(c,emptyList())
    val actor=actors.firstOrNull{it.id==b.actor}
    require(actor!=null||world&&b.actor=="narrator"&&b.kind=="scene"){"本轮角色已移出，剩余互动暂停。"}
    val place=b.location.ifBlank{actor?.location?.ifBlank{c.scene.location} ?: c.scene.location}
    if(world&&actor!=null)actors=actors.map{if(it.id!=actor.id)it else it.copy(present=if(b.kind=="enter")true else if(b.kind=="exit")false else it.present,location=place)}
    val observers=if(b.kind=="whisper")(listOf(b.actor)+b.targets.filter{it!="user"}).distinct()else actors.filter{it.present&&(!world||it.location.isBlank()||place.isBlank()||it.location==place)}.map{it.id}.let{if(b.kind=="exit")it+b.actor else it}.distinct()
    val text=when(b.kind){"enter"->"${actor?.name}入场：${b.text}";"exit"->"${actor?.name}离场：${b.text}";"whisper"->"（低声对${b.targets.mapNotNull{t->if(t=="user")"老师"else actors.firstOrNull{it.id==t}?.name}.joinToString("、")}）${b.text}";else->b.text}
    val display=if(b.mentionsUser&&!Regex("@(?:老师|用户|我)(?=$|[\\s，。！？:：、])").containsMatchIn(text))"@老师 $text"else text
    val quoteId = if (b.replyEvent in 0 until index) record.getString("id")+"-beat-"+b.replyEvent else b.replyMessageId
    val replyTo = roomSceneHistory(c.messages, c.mode).firstOrNull {
        !world && it.id == quoteId && it.mode == c.mode && !it.mine && it.status == "complete" &&
            !it.taskPending && !it.detail.startsWith("interaction:whisper")
    }?.id ?: record.optString("anchor")
    val message=ChatMessage(id=id,text=display,mine=false,mode=record.getString("mode"),speaker=actor?.name ?: "场景",avatarId=actor?.avatarId.orEmpty(),speakerId=actor?.id ?: "narrator",replyToId=replyTo,detail="interaction:"+b.kind,mentionsUser=b.mentionsUser)
    val memory=InteractionMemory(id,researchHash(display.toByteArray()),observers,"${actor?.name ?: "场景"}："+text.take(280))
    val updated=c.copy(messages=c.messages+message,interaction=c.interaction.copy(actors=actors,memories=(c.interaction.memories+memory).takeLast(160)),
        scene=if(world&&b.kind=="scene"&&b.location.isNotBlank())c.scene.copy(location=b.location)else c.scene)
    return applyInteractionLife(updated,record,plan,index)
}
internal fun supportedInteractionMemories(c:Conversation):List<InteractionMemory>{val messages=c.messages.associateBy{it.id};return c.interaction.memories.filter{m->messages[m.messageId]?.let{it.status == "complete" && !it.taskPending && researchHash(it.text.toByteArray())==m.hash}==true}}
internal fun newInteractionRecord(c:Conversation,backend:String,scope:String,round:Int)=JSONObject().put("id",UUID.randomUUID().toString()).put("remoteId",UUID.randomUUID().toString())
    .put("owner",c.id).put("mode",c.mode).put("version",c.interaction.version).put("anchor",c.messages.lastOrNull{it.mine&&it.mode==c.mode}?.id.orEmpty())
    .put("backend",backend).put("scope",scope).put("round",round).put("created",System.currentTimeMillis()).put("state","planning").put("cursor",0).put("attempted",false)
