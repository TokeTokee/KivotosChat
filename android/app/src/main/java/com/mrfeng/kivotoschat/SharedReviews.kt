package com.mrfeng.kivotoschat

import org.json.JSONObject

internal fun nativeReviews(r:Conversation):List<JSONObject> = r.pendingMemories.mapNotNull{c->
    if(!candidateEvidenceCurrent(r,c))return@mapNotNull null
    val e=c.evidence.firstOrNull()?:return@mapNotNull null
    JSONObject().put("id",c.memory.id).put("source",e.messageId).put("quote",e.quote).put("subject",r.id).put("target",RELATIONSHIP_USER)
        .put("kind","memory").put("topic",c.memory.topic).put("value",c.memory.text)
        .put("baseline",r.memories.find{it.topic==c.memory.topic}?.text.orEmpty())
        .put("proof",org.json.JSONArray(c.evidence.map{p->JSONObject().put("source",p.messageId).put("quote",p.quote)}))
}
internal fun decideSharedReview(state:DeviceRows,owner:String,o:JSONObject,accept:Boolean,revision:String=""):DeviceRows{
    val key="review/$owner/"+o.getString("id");val room=state.room.first{it.id==owner}
    require(state.shared[key]==o.toString()||nativeReviews(room).any{it.toString()==o.toString()}){"建议已变更。"}
    val rows=state.room.associateByTo(linkedMapOf()){it.id};var edges=state.edges
    if(accept){
        val source=room.messages.firstOrNull{it.id==o.getString("source")&&it.status in setOf("complete","proactive")&&o.getString("quote").isNotBlank()&&it.text.contains(o.getString("quote"))}?:error("来源消息已修改或撤回。")
        val allowed=if(relationshipRole(room))setOf(room.id) else (room.members.map{it.id}+room.interaction.actors.map{it.id}).toSet()
        val actor=rows[o.getString("subject")]?.takeIf{it.worldline.id==room.worldline.id&&it.id in allowed}?:error("角色已离开当前会话。")
        val baseline=o.getString("baseline");val v=o.getString("value");val quote=o.getString("quote")
        require(v.isNotBlank());fun unchanged(actual:String)=require(actual==baseline){"原资料已改变，请重新分析。"}
        when(o.getString("kind")){
            "relationship"->{
                val target=o.getString("target");require(target!=actor.id&&(target==RELATIONSHIP_USER||target in allowed))
                val existing=state.edges.find{setOf(it.first,it.second)==setOf(actor.id,target)}
                unchanged(existing?.label.orEmpty());require(v.length<=80)
                edges=updateRelationships(edges,(existing?:RoleRelationship(actor.id,target,"",chatEnabled=true)).copy(label=v,source=quote))
            }
            "memory"->{
                val topic=o.getString("topic");val old=actor.memories.find{it.topic==topic};unchanged(old?.text.orEmpty())
                val native=room.pendingMemories.find{it.memory.id==o.getString("id")}
                if(native!=null)require(candidateEvidenceCurrent(room,native)){"记忆的证据已改变。"}
                val memory=(old?:native?.memory?:MemoryEntry(id=o.getString("id"),topic=topic,text=v,sourceIds=listOf(source.id),origin=source.mode)).copy(text=v,updatedAt=System.currentTimeMillis())
                validateMemory(memory);rows[actor.id]=actor.copy(memories=actor.memories.filterNot{it.id==memory.id}+memory)
            }
            "affinity"->{require(actor.worldline.affinityEnabled);unchanged(actor.affinityScore?.toString().orEmpty());val score=v.toInt();require(score in 1..100);rows[actor.id]=actor.copy(affinityScore=score)}
            "mode"->{require(v in setOf("dialogue","story")&&room.mode==source.mode);rows[owner]=room.copy(mode=v)}
            "scene"->{
                require(!room.temporary&&room.worldline.strictEnabled&&source.mode=="story"&&room.sceneProposal==null){"请先核对当前场景草稿。"}
                require(state.room.filter{!it.temporary&&it.worldline.id==room.worldline.id}.none{it.sceneConfirmedAt>source.time}){"场景已更新，请重新分析。"}
                rows[owner]=room.copy(sceneProposal=SceneProposal(room.scene,room.scene.copy(event=v.take(300)),quote.take(300),revision))
            }
            else->error("无法处理这类建议。")
        }
    }
    val latest=rows.getValue(owner)
    rows[owner]=latest.copy(pendingMemories=latest.pendingMemories.filterNot{it.memory.id==o.getString("id")})
    return state.copy(room=rows.values.toList(),edges=edges,shared=state.shared-key)
}

