package com.mrfeng.kivotoschat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun StageReportPanel(report:String){
    var open by remember {mutableStateOf(false)}
    val clipboard=androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal=12.dp)){
        TextButton(onClick={open=!open}){Text(if(open)"收起备稿记录" else "查看备稿记录")}
        if(open){
            TextButton(onClick={clipboard.setText(androidx.compose.ui.text.AnnotatedString(report))}){Text("复制备稿记录")}
            Text(report,style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun StageReadingPanel(value:StageReading,update:(StageReading)->Unit,short:Boolean=false){
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp)){
        val preset=narrativePreset(value.narrative)
        StageSetting("叙事风格",narrativePresets.map{it.label},narrativePresets.indexOf(preset)){i->
            update(value.copy(narrative=narrativePresets[i].id))
        }
        Text(preset.guide.ifBlank { "新备稿跟随角色设定和本轮剧情建议。" },style=MaterialTheme.typography.bodySmall)
        if(!short){
            val presets=listOf("短 · 6～10 句","标准 · 30～40 句","长 · 45～55 句")
            val selected=stageLengths.indexOf(value.minLines..value.maxLines)
            StageSetting("新段长度",if(selected<0)presets+"自定义" else presets,if(selected<0)3 else selected){i->
                stageLengths.getOrNull(i)?.let{update(value.copy(length=i,minLines=it.first,maxLines=it.last))}
            }
            var low by rememberSaveable(value.minLines){mutableStateOf(value.minLines.toString())}
            var high by rememberSaveable(value.maxLines){mutableStateOf(value.maxLines.toString())}
            val min=low.toIntOrNull()?:0
            val max=high.toIntOrNull()?:0
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                val keys=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number)
                OutlinedTextField(low,{if(it.length<=2 && it.all(Char::isDigit))low=it},Modifier.weight(1f),singleLine=true,label={Text("最少句数")},keyboardOptions=keys)
                OutlinedTextField(high,{if(it.length<=2 && it.all(Char::isDigit))high=it},Modifier.weight(1f),singleLine=true,label={Text("最多句数")},keyboardOptions=keys)
                TextButton(enabled=min in 3..60 && max in min..60,onClick={update(value.copy(minLines=min,maxLines=max))}){Text("保存句数")}
            }
            Text("遇到输出超限或剧本 JSON 不完整，会缩短本批并最多自动重试一次。",style=MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("连续备稿",Modifier.weight(1f))
            Switch(checked=value.prefetch>0,onCheckedChange={update(value.copy(prefetch=if(it)10 else 0))})
        }
        StageSetting("自动阅读速度",listOf("慢","标准","快"),value.speed){update(value.copy(speed=it))}
        StageSetting("文字渐入速度",listOf("慢","标准","快","立即显示"),value.reveal){update(value.copy(reveal=it))}
        StageSetting("台词字号",listOf("小","标准","大"),value.size){update(value.copy(size=it))}
    }
}
@Composable
private fun StageSetting(label:String,options:List<String>,selected:Int,onPick:(Int)->Unit){
    var expanded by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
        Box{
            TextButton(onClick={expanded=true}){Text(options[selected])}
            DropdownMenu(expanded,{expanded=false}){options.forEachIndexed{i,s->
                DropdownMenuItem(text={Text(s)},onClick={expanded=false;onPick(i)})
            }}
        }
    }
}
private data class StageScriptLine(val id:String,val target:String,val name:String,val text:String,val filter:String,val favorite:Boolean){
    val label get()=name+"　"+text
}
@Composable
internal fun StageScriptPanel(room:Conversation,enabled:Boolean,recent:Boolean=false,jump:(String,String)->Unit){
    val context=LocalContext.current
    var search by rememberSaveable(room.id){mutableStateOf("")}
    var filter by rememberSaveable(room.id){mutableStateOf("全部")}
    var status by remember(search,filter){mutableStateOf("")}
    val lines=remember(room.messages){
        val history=room.messages.filter{it.mode=="story" && !it.mine && it.status!="withdrawn" && it.stage!=null}
        val replies=history.filter{it.replyToId.isNotBlank()}.associateBy{it.replyToId}
        buildList{
            for(m in room.messages){
                if(m.mode!="story" || m.status=="withdrawn")continue
                if(m.mine)replies[m.id]?.let{add(StageScriptLine(m.id,it.id,"我",m.text,"我的回答",it.favorite))}
                else m.stage?.let{frame->
                    if(frame.narration.isNotBlank())add(StageScriptLine(m.id+"/narration",m.id,"旁白",frame.narration,"旁白",m.favorite))
                    add(StageScriptLine(m.id,m.id,frame.speaker,frame.line,"角色台词",m.favorite))
                }
            }
        }
    }
    val results=remember(lines,search,filter){lines.filter{
        (filter=="全部" || filter==it.filter || filter=="仅收藏" && it.favorite) && it.label.contains(search.trim(),ignoreCase=true)
    }}
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            OutlinedTextField(search,{search=it},Modifier.weight(1f),singleLine=true,placeholder={Text("搜索角色或台词")})
            TextButton(enabled=results.isNotEmpty(),onClick={
                val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                status=try{
                    clipboard.setPrimaryClip(ClipData.newPlainText("演出台词",results.joinToString("\n"){it.name+"："+it.text}))
                    "已复制"
                }catch(_:RuntimeException){"复制失败，可缩小搜索范围"}
            }){Text(status.ifEmpty{"复制台词"})}
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf("全部","角色台词","旁白","我的回答","仅收藏").forEach{label->
                FilterChip(selected=filter==label,onClick={filter=label},label={Text(label)})
            }
        }
        if(results.isEmpty())Text(if(search.isBlank() && filter=="全部")"还没有已播放的台词。" else "没有匹配的台词",Modifier.padding(vertical=8.dp))
        else key(search,filter){LazyColumn(if(recent)Modifier.fillMaxWidth().weight(1f,fill=false) else Modifier.fillMaxWidth().heightIn(max=180.dp),
            state=androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex=if(recent && search.isBlank() && filter=="全部")results.lastIndex else 0)){
            items(results,key={it.id}){m->Text(m.label,Modifier.fillMaxWidth().clickable(enabled=enabled,onClickLabel="查看原幕"){jump(m.target,if(m.filter=="旁白")"narration" else "line")}.padding(vertical=8.dp),style=MaterialTheme.typography.bodyMedium)}
        }}
    }
}
