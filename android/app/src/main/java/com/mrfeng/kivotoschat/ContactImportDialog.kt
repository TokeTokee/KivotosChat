package com.mrfeng.kivotoschat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun ContactImportDialog(vm:ChatViewModel,close:()->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var stage by remember{mutableStateOf<StagePack?>(null)}
    var roles by remember{mutableStateOf<ImportRolePack?>(null)}
    var working by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf(emptySet<String>())}
    var query by remember{mutableStateOf("")}
    val world=vm.activeWorldline
    val worldName=worldlines(vm.conversations).firstOrNull{it.id==world}?.name.orEmpty()
    val temp=roles?.dir?:stage?.folder
    DisposableEffect(temp){onDispose{temp?.deleteRecursively()}}
    fun pick(uri:Uri?,isRole:Boolean){
        if(uri==null)return
        scope.launch{
            working=true;status="正在读取压缩包…"
            try{
                if(isRole){
                    val pack=withContext(Dispatchers.IO){readRolePack(c,uri)}
                    selected=pack.entries.mapTo(mutableSetOf()){it.id};roles=pack
                }else stage=withContext(Dispatchers.IO){StageLibrary.inspect(c,uri)}
                status=""
            }catch(e:Exception){status=e.message?:"无法读取压缩包"}finally{working=false}
        }
    }
    val materialPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){pick(it,false)}
    val rolePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){pick(it,true)}
    val types=arrayOf("application/zip","application/x-zip-compressed","application/octet-stream")
    val rp=roles;val sp=stage
    AlertDialog(onDismissRequest={if(!working)close()},title={Text(rp?.title?:sp?.title?:"导入素材与角色")},text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        when {
            rp!=null->{
                Text("加入「"+worldName+"」 · 已有同名角色会跳过")
                OutlinedTextField(query,{query=it},singleLine=true,label={Text("搜索角色")})
                Row{TextButton(onClick={selected=rp.entries.mapTo(mutableSetOf()){it.id}}){Text("全选")};TextButton(onClick={selected=emptySet()}){Text("清空")}}
                val matches=remember(rp,query){rp.entries.filter{it.card.name.contains(query.trim(),true)}}
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=240.dp)){items(matches.size,key={matches[it].id}){index->
                    val role=matches[index]
                    Row(Modifier.fillMaxWidth().toggleable(role.id in selected,enabled=!working){yes->selected=if(yes)selected+role.id else selected-role.id}.padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                        Checkbox(role.id in selected,null);Spacer(Modifier.width(8.dp));Text(role.card.name)
                    }
                }}
            }
            sp!=null->{Text(sp.people.size.toString()+" 个角色预设 · "+sp.shared.size+" 项通用素材");Text("同编号的素材包会更新，已绑定的角色沿用原编号。")}
            else->{OutlinedButton(enabled=!working,onClick={materialPicker.launch(types)},modifier=Modifier.fillMaxWidth()){Text("导入演出素材包")}
                OutlinedButton(enabled=!working,onClick={rolePicker.launch(types)},modifier=Modifier.fillMaxWidth()){Text("批量导入角色")}}
        }
        if(working)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(status.isNotBlank())Text(status)
    }},confirmButton={
        if(rp!=null||sp!=null)TextButton(enabled=!working&&(rp==null||selected.isNotEmpty()),onClick={
            scope.launch{working=true;status="正在保存…"
                try{
                    if(rp!=null){val count=vm.addPackedRoles(rp,selected,world);status="已加入 "+count+" 位角色，跳过 "+(selected.size-count)+" 位已有角色";roles=null}
                    else if(sp!=null){withContext(Dispatchers.IO){StageLibrary.install(c,sp)};status="已导入「"+sp.title+"」";stage=null}
                }catch(e:Exception){status=e.message?:"保存失败"}finally{working=false}
            }
        }){Text(if(rp!=null)"导入 "+selected.size+" 位" else "确认导入")}
    },dismissButton={TextButton(enabled=!working,onClick=close){Text(if(rp==null&&sp==null)"关闭" else "取消")}})
}
