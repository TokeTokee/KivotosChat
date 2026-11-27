package com.mrfeng.kivotoschat

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal object RequestPlugins {
    @Volatile var last="" 
    private val patchIds=mutableMapOf<String,String>()
    private fun prefs(c:Context)=c.getSharedPreferences("request-plugins-v1",Context.MODE_PRIVATE)
    fun rows(c:Context):List<JSONObject>{
        val a=JSONArray(prefs(c).getString("items","[]"))
        return List(a.length()){a.getJSONObject(it)}.filterNot {
            it.optJSONObject("manifest")?.optString("id")=="kivotos.4a-request"
        }.onEach {
            require(it.opt("enabled") is Boolean){"插件启用状态无效"}
            validate(it.getJSONObject("manifest"))
        }
    }
    fun importManifest(bytes:ByteArray):JSONObject{
        require(bytes.size<=16384){"插件清单上限为 16 KiB"}
        return JSONObject(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")).also(::validate)
    }
    private fun validate(m:JSONObject){
        val v2=m.optString("schema")=="kivotos.plugin.v2"
        require((v2 || m.optString("schema")=="kivotos.plugin.v1") && m.keys().asSequence().all{
            it in setOf("schema","id","name","version","effects") || (it=="hooks" && v2)
        }){"需要 kivotos.plugin.v1 或 v2 插件清单"}
        if(v2){
            val hooks=m.getJSONObject("hooks")
            require(hooks.length()>0 && hooks.keys().asSequence().all{k->
                val code=hooks.opt(k) as? String
                k in setOf("beforeRequest","afterResponse") && !code.isNullOrBlank() && code.toByteArray().size<=12000
            }){"脚本名称或内容无效"}
            if(!m.has("effects"))m.put("effects",JSONObject())
        }
        val id=m.opt("id") as? String
        val name=m.opt("name") as? String
        val version=m.opt("version") as? String
        require(id!=null && id!="kivotos.4a-request" && id.matches(Regex("[a-z0-9._-]{1,64}")) &&
            !name.isNullOrBlank() && name.codePointCount(0,name.length)<=80 &&
            version!=null && version.toByteArray().size in 1..32){"插件标识、名称或版本无效"}
        val fx=m.getJSONObject("effects")
        require(fx.keys().asSequence().all{it in setOf("nativeThinkingMode","maxTokens","traceFinish") || (v2 && it in setOf("toolPatch","headerPatch") && fx.opt(it) is Boolean)}){"不支持此插件能力"}
        require(fx.isNull("nativeThinkingMode")||fx.getString("nativeThinkingMode") in setOf("allow","preset","forbid")){"思考模式无效"}
        require(fx.isNull("maxTokens")||fx.get("maxTokens") is Int&&fx.getInt("maxTokens") in 1..32768){"输出上限无效"}
        require(!fx.has("traceFinish")||fx.get("traceFinish") is Boolean){"诊断参数无效"}
    }
    @Synchronized fun update(c:Context,id:String,manifest:JSONObject?=null,enabled:Boolean?=null){
        val list=rows(c).toMutableList()
        val i=list.indexOfFirst{it.getJSONObject("manifest").getString("id")==id}
        if(manifest!=null){
            validate(manifest)
            require(manifest.getString("id")==id)
            if(i>=0)list[i].put("manifest",manifest) else{
                require(list.size<32){"最多安装 32 个插件"}
                list.add(JSONObject().put("manifest",manifest).put("enabled",false))
            }
        }else if(i>=0){if(enabled==null){list.removeAt(i);patchIds.remove(id)} else list[i].put("enabled",enabled)}
        check(prefs(c).edit().putString("items",JSONArray(list).toString()).commit()){"插件保存失败"}
    }
    fun active(c:Context?,config:ApiConfig):List<JSONObject>{
        if(c==null || !config.chatPlugins || config.stageOutput || config.shortStageOutput || config.model=="openclaw/main")return emptyList()
        return try{rows(c).filter{it.optBoolean("enabled")}}catch(_:Exception){emptyList()}
    }
    @Synchronized fun before(c:Context?,config:ApiConfig,body:JSONObject,installed:List<JSONObject> = active(c,config), exchange:PluginExchange=PluginExchange(if(installed.isEmpty()) "" else completionEndpoint(config.baseUrl))):Boolean{
        if(installed.isEmpty())return false
        val deepseek=!config.compatibilityMode && !config.disableThinking && URI(completionEndpoint(config.baseUrl)).host.equals("api.deepseek.com",true)
        val originalThinking=body.opt("thinking")
        var trace=false
        for(row in installed){
            val fx=row.getJSONObject("manifest").getJSONObject("effects")
            if(deepseek)when(fx.optString("nativeThinkingMode")){
                "preset"->if(originalThinking==null) body.remove("thinking") else body.put("thinking",originalThinking)
                "allow"->body.put("thinking",JSONObject().put("type","enabled"))
                "forbid"->body.put("thinking",JSONObject().put("type","disabled"))
            }
            if(!fx.isNull("maxTokens"))body.put("max_tokens",fx.getInt("maxTokens"))
            trace=trace||fx.optBoolean("traceFinish")
            val id=row.getJSONObject("manifest").getString("id")
            val visibleHeaders=JSONObject(exchange.headers.toString()).put("content-type","application/json; charset=utf-8")
                .put("accept",if(config.streaming)"text/event-stream, application/json" else "application/json")
            PluginHooks.run(c,row.getJSONObject("manifest"),"beforeRequest",JSONObject()
                .put("seq",exchange.seq).put("url",exchange.url).put("headers",visibleHeaders).put("lastPatchId",patchIds[id] ?: JSONObject.NULL)
                .put("phase","beforeRequest").put("method","POST").put("resource","chat/completions").put("body",body)){
                exchange.patch(body,it,fx)?.let{marker->patchIds[id]=marker}
            }
        }
        return trace
    }
    fun finished(reason:String,requested:String,reported:String?,usage:JSONObject?){
        fun label(s:String)=s.filterNot(Char::isISOControl).take(100)
        val result=when(reason){
            "stop"->"正常结束"
            "length"->"达到输出长度上限"
            "content_filter"->"服务商中止输出"
            else->"其他结束状态"
        }
        last=buildString{
            append(result).append(" · 请求 ").append(label(requested))
            if(!reported.isNullOrBlank())append(" · 接口返回 ").append(label(reported))
            usage?.optLong("total_tokens",-1)?.takeIf{it>=0}?.let{append(" · ").append(it).append(" tokens")}
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun RequestPluginPage(room:String?=null,close:()->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var requestTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val initial=remember{runCatching{RequestPlugins.rows(c)}}
    var rows by remember{mutableStateOf(initial.getOrDefault(emptyList()))}
    var note by remember{mutableStateOf(initial.exceptionOrNull()?.message.orEmpty())}
    var last by remember{mutableStateOf(RequestPlugins.last)}
    var problem by remember{mutableStateOf(PluginHooks.lastProblem)}
    var busy by remember{mutableStateOf(false)}
    var exported by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf("")}
    fun operate(op:()->Unit){if(busy)return;busy=true;scope.launch{
        try{rows=withContext(Dispatchers.IO){op();RequestPlugins.rows(c)};note=""}
        catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(e:Exception){note=e.message?:"插件操作失败"}finally{busy=false}
    }}
    var removing by remember{mutableStateOf<String?>(null)}
    removing?.let{id->AlertDialog(onDismissRequest={removing=null},title={Text("卸载请求插件？")},text={Text(rows.firstOrNull{it.getJSONObject("manifest").optString("id")==id}?.getJSONObject("manifest")?.optString("name")?:id)},
        confirmButton={TextButton(onClick={removing=null;operate{RequestPlugins.update(c,id)}}){Text("卸载",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(onClick={removing=null}){Text("取消")}})}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)operate{
            val bytes=c.contentResolver.openInputStream(uri)!!.use{input->
                val output=java.io.ByteArrayOutputStream()
                val block=ByteArray(8192)
                while(true){
                    val count=input.read(block)
                    if(count<0)break
                    require(output.size()+count<=16384){"插件清单上限为 16 KiB"}
                    output.write(block,0,count)
                }
                output.toByteArray()
            }
            val m=RequestPlugins.importManifest(bytes);RequestPlugins.update(c,m.getString("id"),m)
        }
    }
    val writer=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)operate{c.contentResolver.openOutputStream(uri)!!.use{it.write(exported.toByteArray())}}
    }
    var guideOpen by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf(false)}
    if(guideOpen){
        val guide=remember{c.assets.open("plugin-guide.txt").bufferedReader().use{it.readText()}}
        var copied by remember { mutableStateOf(false) }
        BackHandler{guideOpen=false}
        Scaffold(topBar={TopAppBar(title={Text("插件接入说明")},actions={
            TextButton(onClick={
                val clipboard=c.getSystemService(android.content.ClipboardManager::class.java)
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("KivotosChat 插件接入说明",guide))
                copied=true
            }){Text(if(copied)"已复制" else "复制全文")}
        },navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick={guideOpen=false})})}){insets->
            androidx.compose.foundation.text.selection.SelectionContainer{Text(guide,Modifier.padding(insets).verticalScroll(rememberScrollState()).padding(16.dp))}
        }
        return
    }
    BackHandler(onBack=close)
    Scaffold(topBar={TopAppBar(title={Text("插件助手")},actions={TextButton(onClick={guideOpen=true}){Text("插件接入说明")}},navigationIcon={AppIconButton(UiGlyph.Back,"返回",onClick=close)})}){insets->
        Column(Modifier.padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(selected=!requestTab,onClick={requestTab=false},label={Text("酒馆助手与脚本")})
                FilterChip(selected=requestTab,onClick={requestTab=true},label={Text("请求插件")})
            }
            if(!requestTab){ ChatExtensionSettings(); LocalReplyReview(room,true); return@Column }
            Text("导入请求插件清单后，打开名称旁的开关。下一次角色聊天请求会按安装顺序应用已启用的插件。")
            OutlinedButton(enabled=!busy,onClick={picker.launch(arrayOf("application/json","text/*","application/octet-stream"))}){Text("导入插件")}
            if(rows.isEmpty())Text("尚未安装请求插件。导入清单后可在这里启用。",color=MaterialTheme.colorScheme.onSurfaceVariant)
            rows.forEach{r->
                val m=r.getJSONObject("manifest");val id=m.getString("id");val fx=m.getJSONObject("effects")
                ElevatedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Switch(r.getBoolean("enabled"),{v->operate{RequestPlugins.update(c,id,enabled=v)}},enabled=!busy)
                    Text(m.getString("name")+" · "+m.getString("version")+" · "+if(r.getBoolean("enabled")) "已启用" else "待启用",Modifier.padding(start=8.dp))
                }
                if(fx.optBoolean("toolPatch"))Text("可修改模型工具定义")
                if(fx.optBoolean("headerPatch"))Text("可写入插件请求头")
                if(!fx.isNull("nativeThinkingMode")){
                    Text("DeepSeek 原生思考")
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("preset" to "跟随预设","allow" to "开启","forbid" to "关闭").forEach{(mode,title)->
                        FilterChip(selected=fx.optString("nativeThinkingMode")==mode,enabled=!busy,onClick={operate{
                            val next=JSONObject(m.toString());next.getJSONObject("effects").put("nativeThinkingMode",mode);RequestPlugins.update(c,id,next)
                        }},label={Text(title)})
                    }}
                }
                Row{TextButton(enabled=!busy,onClick={exported=m.toString(2);writer.launch(id+".json")}){Text("导出清单")}
                    TextButton(enabled=!busy,onClick={removing=id}){Text("卸载",color=MaterialTheme.colorScheme.error)}}
                }}
            }
            if(rows.any{it.optBoolean("enabled")&&it.getJSONObject("manifest").getJSONObject("effects").optBoolean("traceFinish")}){
                Text("最近请求 · "+last.ifBlank{"尚无记录"});TextButton(onClick={last=RequestPlugins.last}){Text("刷新")}
            }
            if(rows.any{it.getJSONObject("manifest").has("hooks")}){
                Text("脚本诊断 · "+problem.ifBlank{"尚无错误"})
                TextButton(onClick={problem=PluginHooks.lastProblem}){Text("刷新脚本诊断")}
            }
            if(note.isNotBlank()){
                val success=note.startsWith("已导出")
                Surface(color=if(success)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer){Text(note,Modifier.padding(12.dp))}
            }
        }
    }
}
