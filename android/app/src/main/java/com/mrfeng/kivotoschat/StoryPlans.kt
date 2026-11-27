package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal val planLabels=linkedMapOf("proposed" to "提议","agreed" to "已约定","changed" to "已改期或改约","cancelled" to "已取消","done" to "已履约")
private val planId=Regex("[A-Za-z0-9_-]{1,100}")
internal data class PlanMark(val thread:String,val title:String,val state:String,val quote:String,val version:String,val told:List<String> = emptyList(),val derived:Boolean=false){
    fun valid()=planId.matches(thread) && title.isNotBlank() && title.length<=60 && state in planLabels && quote.isNotBlank() &&
        quote.length<=200 && version.matches(Regex("[a-z0-9]+-[0-9a-f]{1,8}")) && told.size<=100 && told.all(planId::matches)
    fun json()=JSONObject().put("thread",thread).put("title",title).put("state",state).put("quote",quote).put("version",version).put("told",JSONArray(told)).put("derived",true.takeIf{derived})
}
internal fun readPlanMark(v:JSONObject?):PlanMark?=v?.let{runCatching{
    val told=it.getJSONArray("told")
    require(told.length()<=100)
    PlanMark(it.getString("thread"),it.getString("title"),it.getString("state"),it.getString("quote"),it.getString("version"),List(told.length()){i->told.getString(i)},it.optBoolean("derived",false)).takeIf(PlanMark::valid)
}.getOrNull()}
internal data class PlanStep(val mark:PlanMark,val room:Conversation,val message:ChatMessage,val audience:Set<String>,val automatic:Boolean)
internal data class PlanTrack(val id:String,val steps:List<PlanStep>){val last get()=steps.last()}
internal fun canMarkPlan(room:Conversation,m:ChatMessage)=relationshipRole(room) && !room.temporary && m.status in setOf("complete","proactive","scene-phone") &&
    !m.taskPending && m.stickerId.isBlank() && m.text.isNotBlank() && m.text.trim() !in listOf("[图片]","[表情]") && !isFileAssistantReceipt(m) && roleConversationHistory(listOf(m)).isNotEmpty()
private fun planRecord(m:ChatMessage):StoryRecord?{
    val frame=m.stage?:return null
    return m.storyRecord?.takeIf{it.state=="confirmed" && it.evidence.isNotBlank() && it.evidence in m.text &&
        (it.evidence in frame.line || it.evidence in frame.narration)}
}
internal fun automaticPlanMark(m:ChatMessage):PlanMark?{
    val e=m.stage?.event?.takeIf{it.kind=="promise"}?:return null
    val r=planRecord(m)?:return null
    if(r.evidence!=e.quote || r.fact.isBlank() || e.quote.length>200)return null
    return PlanMark("e-"+m.id,e.quote.take(60),"agreed",e.quote,memorySourceVersion(m.text))
}
internal fun planStep(room:Conversation,m:ChatMessage):PlanStep?{
    if(m.planMark==null && m.stage?.event==null || !canMarkPlan(room,m))return null
    val saved=m.planMark
    val mark=(if(saved?.derived==true)automaticPlanMark(m)?.copy(thread=saved.thread) else saved ?: automaticPlanMark(m)) ?: return null
    if(mark.version!=memorySourceVersion(m.text) || mark.quote !in m.text)return null
    val record=planRecord(m)
    val audience=if(m.stage==null)setOf(room.id) else record?.witnesses.orEmpty()+record?.informed.orEmpty()+listOfNotNull(m.speakerId.takeIf{it.isNotEmpty()})
    return PlanStep(mark,room,m,audience+mark.told,saved==null || saved.derived)
}
private val planDate = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm XXX",java.util.Locale.ROOT)
private val uncertainPlan=Regex("[？?「」“”吗嗎¿]|[呢么麼][。！! ]*$|如果|也许|假如|要不要|要是|能不能|怎么样|好吗|行吗|能否|不一定|还没|并未|没有取消|没取消|别取消|不取消|不用改|不改|可能|考虑|取消不了|没改")
private val progressPatterns=linkedMapOf(
    "cancelled" to Regex("(?:取消(?:这次|了|约定|见面|行程)|^(?:那就)?取消[。！!，, ]*$|(?:今天|这次|这回|那我|我)(?:就)?不去(?:了|啦)|不用再?等我)"),
    "changed" to Regex("(?:改到|改在|改为|改成|推迟到|提前到|换到|延期到).+"),
    "done" to Regex("说好的.{0,28}(?:已经|都).{0,12}(?:完成|办好|还好|交好)|(?:按约|如约)(?:完成|交付|归还)|(?:这件事|这次约定|约好的事)(?:已经|都)?(?:完成|办好)了"),
    "agreed" to Regex("^(?:好[的呀啊哇哦]?|可以[呀啊]?|没问题|一言为定|说定了|就这么定了|那就说定了)(?:$|[，,。！!～~\\s])"))
private fun replyState(text:String):String?{
    val value=text.trim()
    if(value.length !in 1..200 || uncertainPlan.containsMatchIn(value))return null
    return progressPatterns.entries.firstOrNull{it.value.containsMatchIn(value)}?.key
}
private fun roomPlanSteps(room:Conversation):Collection<PlanStep>{
    val known=linkedMapOf<String,PlanStep>()
    for(m in room.messages)if(m.planMark!=null || m.stage?.event!=null)planStep(room,m)?.let{known[m.id]=it}
    if(known.isEmpty())return emptyList()
    val children=room.messages.filter{it.mode=="dialogue" && it.replyToId.isNotBlank() && it.planMark==null && canMarkPlan(room,it)}
        .mapNotNull{m->replyState(m.text)?.let{m to it}}.groupBy{it.first.replyToId}
    val automaticReplies=mutableSetOf<String>()
    val queue=ArrayDeque(known.values)
    while(queue.isNotEmpty()){
        val parent=queue.removeFirst()
        if(parent.message.mode!="dialogue" || room.id !in parent.audience || parent.mark.state in setOf("done","cancelled"))continue
        for((m,state) in children[parent.message.id].orEmpty()){
            if(m.id in known || m.time<parent.message.time || state=="agreed" && (m.mine==parent.message.mine || parent.mark.state!="proposed"))continue
            val mark=parent.mark.copy(state=state,quote=m.text.trim(),version=memorySourceVersion(m.text),told=emptyList())
            val step=PlanStep(mark,room,m,setOf(room.id),true)
            known[m.id]=step;queue.addLast(step);automaticReplies+=m.id
        }
    }
    val latest=mutableMapOf<String,PlanStep>()
    val shown=mutableSetOf<String>()
    return known.values.sortedBy{it.message.time}.filter{step->
        val last=latest[step.mark.thread]
        val skip=step.message.id in automaticReplies && (step.message.replyToId !in shown || last!=null &&
            (last.mark.state in setOf("done","cancelled") || step.mark.state=="agreed" && last.message.id!=step.message.replyToId))
        if(!skip){shown+=step.message.id;latest[step.mark.thread]=step}
        !skip
    }
}
internal fun planTracks(rooms:List<Conversation>,world:String,audience:Set<String>?,phone:Boolean=true):List<PlanTrack>{
    val groups=mutableMapOf<String,MutableList<PlanStep>>()
    for(room in rooms){
        if(room.worldline.id!=world || room.temporary || !relationshipRole(room))continue
        for(step in roomPlanSteps(room)){
            if(!phone && step.message.mode=="dialogue")continue
            if(audience!=null && (audience.isEmpty() || !step.audience.containsAll(audience)))continue
            groups.getOrPut(step.mark.thread){mutableListOf()}.add(step)
        }
    }
    return groups.map{(id,steps)->PlanTrack(id,steps.sortedWith(compareBy<PlanStep>{it.message.time}.thenBy{it.message.id}))}
        .sortedWith(compareByDescending<PlanTrack>{it.last.message.time}.thenBy{it.id})
}
internal fun planReference(rooms:List<Conversation>,room:Conversation,phone:Boolean,audience:Set<String> = storyWitnesses(room),query:String=""):String{
    if(room.temporary)return ""
    val tracks=planTracks(rooms,room.worldline.id,audience,phone)
    if(tracks.isEmpty())return ""
    val names=rooms.filter{it.worldline.id==room.worldline.id && it.id in audience}.joinToString("、"){it.name}
    val ranked=tracks.sortedByDescending{(if(it.last.mark.title in query)4 else 0)+(if(it.last.mark.state in setOf("done","cancelled"))0 else 1)}
    return ranked.take(6).joinToString("\n",prefix="\n约定进展（"+names+"已知，其他角色按各自见闻行动）。时间是原消息的当地发送时间。提议仍待答复，改约以最新记录为准，已取消或履约的事不要再次赴约。\n",postfix="\n"){track->
        val step=track.last
        val prior=track.steps.getOrNull(track.steps.size-2)?.let{"先前「"+it.mark.quote.take(80)+"」 → "}.orEmpty()
        planDate.format(java.time.Instant.ofEpochMilli(step.message.time).atZone(java.time.ZoneId.systemDefault()))+" · "+step.mark.title+" · "+prior+planLabels[step.mark.state]+" · "+step.mark.quote.take(140)
    }
}
internal fun savePlanMark(room:Conversation,id:String,mark:PlanMark?,version:String,previous:PlanMark?):Conversation{
    val m=room.messages.firstOrNull{it.id==id}?:error("原消息已移除。")
    require(canMarkPlan(room,m) && version==memorySourceVersion(m.text) && m.planMark==previous){"原消息或约定已改变，请重新打开。"}
    require(mark==null || mark.valid() && mark.version==version && mark.quote in m.text){"请填写约定名称，并保留消息中连续的一段原话。"}
    return room.copy(messages=room.messages.map{if(it.id==id)it.copy(planMark=mark)else it})
}

internal fun stagePlanAudience(rooms:List<Conversation>,room:Conversation,names:List<String>?):Set<String>{
    val ids=mutableSetOf(room.id)
    for(name in names.orEmpty()){
        val actor=rooms.singleOrNull{it.worldline.id==room.worldline.id && relationshipRole(it) && it.name==name}?:return emptySet()
        ids+=actor.id
    }
    return ids
}
internal fun storyHandoff(room:Conversation,enabled:Boolean,rooms:List<Conversation>):PhoneHandoff{
    val phone=phoneHandoff(room,enabled)
    val tracks=planTracks(rooms,room.worldline.id,setOf(room.id),enabled)
    if(tracks.isEmpty())return phone
    val inputs=JSONArray(tracks.map{track->JSONArray(track.steps.map{step->JSONArray(listOf(step.mark.thread,step.mark.title,step.mark.state,step.mark.quote,step.message.time,JSONArray(step.audience.sorted())))})})
    return phone.copy(hasPlans=true,stamp="p"+(phone.stamp+inputs.toString()).hashCode().toUInt().toString(16))
}
