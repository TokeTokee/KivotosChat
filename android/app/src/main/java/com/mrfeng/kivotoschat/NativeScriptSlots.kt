package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import org.json.JSONArray
internal data class NativeSlot(val id:String,val label:String,val slot:String,val row:String,val disabled:Boolean)
internal data class NativeSlotGroup(val room:String,val items:List<NativeSlot>,val click:(String,String)->Unit)
internal val nativeSlots=mutableStateMapOf<String,NativeSlotGroup>()
internal fun publishSlots(owner:String,room:String,rows:JSONArray,click:(String,String)->Unit){
    require(rows.length()<=32)
    val items=(0 until rows.length()).map{val r=rows.getJSONObject(it)
        NativeSlot(r.getString("id"),r.getString("label"),r.getString("slot"),if(r.isNull("row")) "" else r.optString("row"),r.optBoolean("disabled")).also{i->
            require(i.id.length<=80&&i.label.isNotBlank()&&i.label.length<=80&&i.slot in setOf("header","composer","message","settings"))}}
    nativeSlots[owner]=NativeSlotGroup(room,items,click)
}
@Composable internal fun ScriptSlotItems(slot:String,room:String?=null,row:String=""){
    val items=nativeSlots.values.filter{room==null||it.room==room}.flatMap{g->g.items.filter{it.slot==slot&&(it.row.isEmpty()||it.row==row)}.map{g to it}}
    if(items.isEmpty())return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for((g,i) in items)AssistChip(enabled=!i.disabled,onClick={g.click(i.id,row)},label={Text(i.label,maxLines=1)})
    }
}
