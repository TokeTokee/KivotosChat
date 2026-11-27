package com.mrfeng.kivotoschat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import org.json.JSONArray

private data class ScriptAction(val id:String,val label:String,val enabled:Boolean)
private data class FloorActions(val owner:String,val before:String,val buttons:List<ScriptAction>,val run:(String)->Unit)
private val actions=mutableStateMapOf<Pair<String,String>,List<FloorActions>>()

internal fun setScriptActions(owner:String,room:String,id:String,before:String,rows:JSONArray,run:(String)->Unit){
    require(rows.length()<=32)
    val buttons=(0 until rows.length()).map{ i ->
        val item=rows.getJSONObject(i)
        val token=item.getString("id");val label=item.getString("label")
        require(token.length<=40 && label.length<=120)
        ScriptAction(token,label,!(item.get("disabled") as Boolean))
    }
    val at=room to id
    val keep=actions[at].orEmpty().filterNot{it.owner==owner && (buttons.isNotEmpty() || it.before==before)}
    val next=if(buttons.isEmpty())keep else keep+FloorActions(owner,before,buttons,run)
    if(next.isEmpty())actions.remove(at) else actions[at]=next
}

internal fun clearScriptActions(owner:String){
    ranges.remove(owner)
    for(at in actions.keys.toList()){
        val groups=actions[at].orEmpty()
        if(groups.none{it.owner==owner})continue
        val keep=groups.filterNot{it.owner==owner}
        if(keep.isEmpty())actions.remove(at) else actions[at]=keep
    }
}

@Composable internal fun ChatScriptActions(room:String,message:ChatMessage){
    val groups=actions[room to message.id]?.filter{it.before==message.text} ?: return
    if(groups.none{it.buttons.isNotEmpty()})return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for(group in groups)for(button in group.buttons)key(group.owner,button.id){
            OutlinedButton(enabled=button.enabled,onClick={group.run(button.id)}){Text(button.label)}
        }
    }
}

private data class DisplayRange(val room:String,val ids:Set<String>)
private val ranges=mutableStateMapOf<String,DisplayRange>()
internal fun setScriptRange(owner:String,room:String,ids:Set<String>?){
    if(ids==null)ranges.remove(owner) else ranges[owner]=DisplayRange(room,ids)
}
internal fun scriptRanges(room:String):List<Set<String>> = ranges.values.filter{it.room==room}.map{it.ids}
