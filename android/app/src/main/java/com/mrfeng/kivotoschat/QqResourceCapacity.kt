package com.mrfeng.kivotoschat

import org.json.JSONObject
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal val qqCapacityLabels=linkedMapOf(
    "historyStored" to "每绑定保留历史轮数","historyTurns" to "每次回复最多带入历史轮数","historyChars" to "历史正文字符预算",
    "messageChars" to "QQ单条消息字符上限","mergeChars" to "连续消息合并字符上限","memoryEntries" to "每绑定长期记忆条数",
    "stickerEntries" to "每绑定表情素材数量","stickerRouteMB" to "每绑定素材空间 MB","stickerGlobalMB" to "所有QQ素材总空间 MB")
internal fun qqCapacitySave(state:JSONObject,edited:Map<String,String>):JSONObject{
    require(state.optInt("qqCapacityVersion")==1&&edited.keys==qqCapacityLabels.keys){"请先读取QQ服务器容量设置。"}
    val values=JSONObject();val ranges=state.getJSONObject("ranges")
    edited.forEach{(key,text)->val value=text.toIntOrNull() ?: error("${qqCapacityLabels[key]}请填写整数");val range=ranges.getJSONObject(key);require(value in range.getInt("min")..range.getInt("max")){"${qqCapacityLabels[key]}超出服务器支持范围。"};values.put(key,value)}
    require(values.getInt("historyStored")>=values.getInt("historyTurns")){"历史保留轮数需不小于每次带入轮数。"}
    require(values.getInt("mergeChars")>=values.getInt("messageChars")){"合并上限需不小于单条消息上限。"}
    require(values.getInt("stickerGlobalMB")>=values.getInt("stickerRouteMB")){"总素材空间需不小于单绑定空间。"}
    return JSONObject().put("action","capacity-save").put("revision",state.getInt("revision")).put("values",values)
}

@Composable internal fun QqResourceCapacityPanel(vm:ChatViewModel){
    val scope=rememberCoroutineScope();val source=companionSourceKey(vm.cloudConfig)
    var state by remember{mutableStateOf<JSONObject?>(null)};val edits=remember{mutableStateMapOf<String,String>()}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")};var needsRead by remember{mutableStateOf(true)}
    var checkedAt by remember{mutableStateOf(0L)}
    fun fetch(save:Boolean){if(busy)return;val cfg=vm.cloudConfig;val captured=companionSourceKey(cfg)
        val body=try{if(save)qqCapacitySave(state ?: error("先读取服务器设置"),edits.toMap())else JSONObject().put("action","capacity-get")}catch(e:Exception){notice=e.message.orEmpty();return}
        busy=true;scope.launch{try{
            val version=cloudRequest(cfg,"/cloud/status",JSONObject());require(version.optInt("qqCapacityVersion")>=1){"请先安装本轮QQ容量服务器包，再读取或保存。"}
            require(companionSourceKey(vm.cloudConfig)==captured){"服务器已切换，请重新读取。"}
            val result=cloudRequest(cfg,"/cloud/messaging/manage",body);require(companionSourceKey(vm.cloudConfig)==captured){"服务器已切换，旧结果未应用。"}
            require(result.optInt("qqCapacityVersion")==1);state=result;edits.clear();qqCapacityLabels.keys.forEach{edits[it]=result.getJSONObject("values").getInt(it).toString()}
            checkedAt=System.currentTimeMillis();needsRead=false;notice=result.optString("notice","服务器已确认容量设置。")
        }catch(e:CancellationException){throw e}catch(e:Exception){needsRead=true;notice=(if(save)"保存结果未确认，请先重新读取实际值，不重复提交。\n"else"")+friendlyApiError(e)}finally{busy=false}}
    }
    LaunchedEffect(source){state=null;edits.clear();needsRead=true;checkedAt=0;notice=""}
    OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("QQ服务器 · 实际容量",style=MaterialTheme.typography.titleLarge)
        Text("影响当前服务器上的全部QQ绑定。读取和保存不发QQ消息、不调用模型，也不重新发布角色或改变权限。")
        TextButton(enabled=!busy,onClick={fetch(false)}){Text("读取／刷新QQ实际容量")}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        state?.let{current->
            if(checkedAt>0)Text("最近核对："+java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(checkedAt))+" · 修订${current.getInt("revision")}",style=MaterialTheme.typography.bodySmall)
            val usage=current.getJSONObject("usage");Text("全部绑定合计：${usage.getInt("memoryCount")}条记忆，${usage.getInt("stickerCount")}份素材，占${usage.getLong("stickerBytes")/MIB}MB")
            qqCapacityLabels.forEach{(key,label)->val range=current.getJSONObject("ranges").getJSONObject(key)
                OutlinedTextField(edits[key].orEmpty(),{edits[key]=it.filter(Char::isDigit).take(8)},Modifier.fillMaxWidth(),enabled=!busy,label={Text(label)},supportingText={Text("服务器支持 ${range.getInt("min")}—${range.getInt("max")}")})
            }
            Text("调低不会立即删除记忆或素材；历史保留轮数在后续写入清理时生效。资料召回仍按相关性选取，不把所有记忆一次塞入模型。大上下文受模型上限及Hermes接口当前60000字符边界约束。",style=MaterialTheme.typography.bodySmall)
            Button(enabled=!busy&&!needsRead,onClick={fetch(true)}){Text("保存到QQ服务器并核对")}
        }
        if(notice.isNotBlank())Text(notice)
    }}
}
