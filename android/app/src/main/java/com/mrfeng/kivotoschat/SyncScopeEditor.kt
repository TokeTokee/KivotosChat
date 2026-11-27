package com.mrfeng.kivotoschat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable internal fun SyncScopeEditor(initial:SyncScope,phone:List<Pair<String,String>>,desktop:List<Pair<String,String>>,close:()->Unit,apply:(SyncScope)->Unit) {
    var plan by remember{mutableStateOf(initial)}
    var side by remember{mutableStateOf(if(initial.source=="desktop")"desktop" else "phone")}
    var query by remember(side){mutableStateOf("")}
    val sel=plan.selection(side)
    fun update(value:SyncSelection){plan=if(side=="phone")plan.copy(phone=value) else plan.copy(desktop=value)}
    AlertDialog(onDismissRequest=close,title={Text("本次同步设置")},text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("数据方向",style=MaterialTheme.typography.titleSmall)
            listOf("merge" to "双向合并","phone" to "手机覆盖电脑的同 ID 记录","desktop" to "电脑覆盖手机的同 ID 记录").forEach{(id,name)->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected=plan.source==id,onClick={plan=plan.copy(source=id,mirror=if(plan.source=="merge" && id!="merge")true else plan.mirror);if(id!="merge")side=id})
                    TextButton(onClick={plan=plan.copy(source=id,mirror=if(plan.source=="merge" && id!="merge")true else plan.mirror);if(id!="merge")side=id}){Text(name)}
                }
            }
            if(plan.source=="merge")Text("两端各自新增的消息都会保留。同一条记录都被编辑时，采用同步版本较新的内容。",style=MaterialTheme.typography.bodySmall)
            if(plan.source!="merge"){
                ScopeCheck("清理目标端独有的所选记录",plan.mirror){plan=plan.copy(mirror=!plan.mirror)}
                Text(if(plan.mirror)"核对全部记录后，将删除目标端在所选范围内独有的消息、记忆、关系、动态和资料。角色、世界线和文件原件会保留。" else "目标端独有的记录会保留。",style=MaterialTheme.typography.bodySmall)
            }
            Row {listOf("phone" to "手机端","desktop" to "电脑端").forEach{(id,name)->FilterChip(selected=side==id,onClick={side=id},label={Text(name)},modifier=Modifier.padding(end=8.dp))}}
            if(plan.source=="merge"||plan.source==side){
                Text((if(side=="phone")"手机发往电脑" else "电脑发往手机")+" · ${sel.groups.size} / ${syncGroups.size} 类",style=MaterialTheme.typography.titleSmall)
                syncGroups.filterKeys{it!="addons"}.forEach{(id,name)->ScopeCheck(name,id in sel.groups){update(sel.copy(groups=if(id in sel.groups)sel.groups-id else sel.groups+id))}}
                Text("角色与会话",style=MaterialTheme.typography.titleSmall)
                ScopeCheck("全部角色（包括以后添加的角色）",sel.roles==null){update(sel.copy(roles=if(sel.roles==null)emptySet() else null))}
                sel.roles?.let{roles->
                    OutlinedTextField(query,{query=it},singleLine=true,label={Text("搜索角色或会话")},modifier=Modifier.fillMaxWidth())
                    val items=(if(side=="phone")phone else desktop).filter{it.second.contains(query.trim(),true)}
                    if(items.isEmpty())Text("暂无匹配角色，首次连接后会读取对端目录。")
                    items.forEach{(id,name)->ScopeCheck(name,id in roles){update(sel.copy(roles=if(id in roles)roles-id else roles+id))}}
                }
            }else Text("这台设备本次只接收数据。")
        }
    },confirmButton={TextButton(onClick={apply(if(plan==initial && plan.source=="merge")initial else plan.copy(rev=maxOf(System.currentTimeMillis(),(initial.rev.take(13).toLongOrNull()?:0L)+1).toString()+"-"+UUID.randomUUID()))}){Text(if(plan.mirror&&plan.source!="merge")"确认覆盖并清理" else "按此范围同步")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
@Composable private fun ScopeCheck(name:String,checked:Boolean,action:()->Unit){
    Surface(onClick=action,modifier=Modifier.fillMaxWidth()){Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Checkbox(checked,null,modifier=Modifier.padding(8.dp));Text(name)}}
}
