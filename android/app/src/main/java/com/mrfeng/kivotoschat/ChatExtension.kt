package com.mrfeng.kivotoschat

import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.json.*
import java.util.UUID

private fun store(c:Context)=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
private val grantSigCache=java.util.Collections.synchronizedMap(object:LinkedHashMap<Triple<String,String,String>,String>(64,0.75f,true){
    override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Triple<String,String,String>,String>?)=size>128
})
internal fun grantSignature(ext:JSONObject,s:JSONObject):String{
    val r=ext.optString("runtime");val id=s.optString("id");val content=s.optString("content")
    val key=Triple(r,id,content)
    grantSigCache[key]?.let{return it}
    val digest=java.security.MessageDigest.getInstance("SHA-256")
    for(v in listOf(r,id,content)){digest.update(v.toByteArray());digest.update(0)}
    return android.util.Base64.encodeToString(digest.digest(),android.util.Base64.NO_WRAP).also{grantSigCache[key]=it}
}
private fun right(c:Context,signature:String,kind:String)=store(c).getBoolean("grant:$signature:$kind",false)
private const val MAX_SCRIPT_JSON_BYTES = 1024 * 1024 * 1024
private const val LIBRARY_FILE_PREFIX = "__file__:"
private fun libraryFile(c: Context) = java.io.File(c.filesDir, "chat-extension-library.json")
private fun readLibraryRaw(c: Context): String {
    val marker = store(c).getString("library", null)
    if (marker != null && !marker.startsWith(LIBRARY_FILE_PREFIX)) return marker
    val file = libraryFile(c)
    if (file.isFile) return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("{}")
    return "{}"
}
private fun writeLibraryRaw(c: Context, raw: String, epoch: String, syncCommit: Boolean = false): Boolean {
    return if (raw.length > 512 * 1024) {
        val file = libraryFile(c)
        file.parentFile?.mkdirs()
        val atomic = android.util.AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(raw.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
        val editor = store(c).edit().putString("library", LIBRARY_FILE_PREFIX + epoch.ifBlank { UUID.randomUUID().toString() })
        if (syncCommit) editor.commit() else { editor.apply(); true }
    } else {
        runCatching { libraryFile(c).delete() }
        val editor = store(c).edit().putString("library", raw)
        if (syncCommit) editor.commit() else { editor.apply(); true }
    }
}
private object ExtensionLibraryCache{
    @Volatile private var marker:String?=null
    @Volatile private var parsed:JSONObject?=null
    fun read(c:Context):JSONObject{
        val currentMarker=store(c).getString("library","{}") ?: "{}"
        val cached=parsed
        if(currentMarker==marker && cached!=null)return cached
        val rawText=if(currentMarker.startsWith(LIBRARY_FILE_PREFIX)) readLibraryRaw(c) else currentMarker
        val fresh=JSONObject(rawText)
        marker=currentMarker;parsed=fresh
        return fresh
    }
    fun update(markerKey:String,parsedJson:JSONObject){marker=markerKey;parsed=parsedJson}
}
private fun library(c:Context)=JSONObject(readLibraryRaw(c))
private fun libraryReadOnly(c:Context)=ExtensionLibraryCache.read(c)
private const val TREE_SCHEMA="kivotos.script-tree.v1"
internal fun readScriptTree(tree:JSONObject):JSONObject {
    require(tree.optString("schema")==TREE_SCHEMA){"脚本树备份格式无效"}
    val ex=tree.getJSONObject("extension")
    require(ex.optString("schema")=="kivotos.chat-extension.v1"&&listOf("id","name","runtime").all{(ex.opt(it) as? String)?.isNotBlank()==true}){"扩展清单无效"}
    val scripts=tree.getJSONArray("scripts");val ids=mutableSetOf<String>()
    for(i in 0 until scripts.length()){
        val row=scripts.getJSONObject(i)
        require((row.opt("id") as? String)?.let{it.isNotEmpty()&&ids.add(it)}==true&&row.opt("name") is String&&row.opt("content") is String&&row.opt("enabled") is Boolean&&!row.has("messageId")&&!row.has("companions")){"脚本树条目无效"}
    }
    return JSONObject().put("extension",ex).put("scripts",scripts).put("registry",tree.getJSONObject("registry"))
}
@Composable private fun rememberPanelHeight():Int {
    val c=LocalContext.current
    val prefs=remember(c){store(c)}
    var height by remember(prefs){mutableIntStateOf(prefs.getInt("panel-max-height",260).coerceIn(260,720))}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="panel-max-height")height=prefs.getInt(k,260).coerceIn(260,720)}
        prefs.registerOnSharedPreferenceChangeListener(listener);onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return height
}
@Composable private fun rememberHookWait():Int {
    val c=LocalContext.current
    val prefs=remember(c){store(c)}
    var wait by remember(prefs){mutableIntStateOf(prefs.getInt("hook-wait-ms",4500).coerceIn(1000,15000))}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="hook-wait-ms")wait=prefs.getInt(k,4500).coerceIn(1000,15000)}
        prefs.registerOnSharedPreferenceChangeListener(listener);onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return wait
}
private fun rows(lib:JSONObject)=lib.optJSONArray("scripts")?.let{a->(0 until a.length()).map{a.getJSONObject(it)}}.orEmpty()
internal fun importDiagnostics(input:Any):List<String>{
    val notes=linkedSetOf<String>()
    fun scan(x:Any?){when(x){
        is JSONArray -> for(i in 0 until x.length())scan(x.opt(i))
        is JSONObject -> {
            if(x.has("custom_css")||x.has("customCSS")||x.optJSONObject("theme")?.has("custom_css")==true)notes.add("已忽略酒馆整站皮肤，仅保留角色卡内样式")
            val src=x.optString("content")
            if(Regex("""(?:[\w.-]+\.exe\b|node:child_process)""",RegexOption.IGNORE_CASE).containsMatchIn(src))notes.add("依赖桌面程序，当前原生脚本宿主无法启动该程序")
            if(Regex("""\bfetch\s*\(\s*["'`]https?:""",RegexOption.IGNORE_CASE).containsMatchIn(src))notes.add("脚本含外部网络请求，服务地址或密钥需按脚本说明配置")
            listOf("scripts","data","extensions","tavern_helper","TavernHelper_scripts").forEach{scan(x.opt(it))}
        }
    }}
    scan(input);return notes.toList()
}
internal fun installPanel(lib:JSONObject,input:Any):JSONObject {
    if(input is JSONObject && input.optString("schema")=="kivotos.chat-extension.v1"){
        require(input.getString("id").isNotBlank() && input.getString("name").isNotBlank() && input.getString("runtime").isNotBlank())
        val old=if((lib.optJSONObject("extension")?.optString("id")?:lib.optString("detachedOwner"))==input.getString("id"))rows(lib) else emptyList()
        return JSONObject().put("extension",input).put("registry",if((lib.optJSONObject("extension")?.optString("id")?:lib.optString("detachedOwner"))==input.getString("id"))lib.optJSONObject("registry") else null).put("scripts",JSONArray(old.map{it.put("enabled",false)}))
    }
    require(lib.has("extension")){"请先导入酒馆助手兼容层"}
    val meta=(input as? JSONObject)?.optJSONObject("data")
    val fields=meta?.optJSONObject("extensions")
    val card=fields?.optJSONObject("tavern_helper") ?: fields?.optJSONArray("TavernHelper_scripts")?.let{JSONObject().put("scripts",it)}
    val owner=if(card!=null)requireNotNull(meta).getString("name").also{require(it.isNotBlank())} else ""
    val identity=if(card!=null)JSONArray(listOf(owner,meta?.optString("creator").orEmpty(),meta?.optJSONObject("extensions")?.optString("card_id")?.takeIf{it.isNotEmpty()}?:meta?.optString("description").orEmpty())).toString().replace("\\/","/") else ""
    var hash=2166136261u;for(ch in identity)hash=(hash xor ch.code.toUInt())*16777619u
    val cardGroup=owner+":"+hash.toString(16)

    val list=rows(lib).associateByTo(linkedMapOf()){it.getString("id")}
    val imported=mutableListOf<JSONObject>()
    fun add(value:Any,folder:JSONObject?=null){when(value){
        is JSONArray -> for(i in 0 until value.length())add(value.get(i),folder)
        is JSONObject -> if(value.optString("type")=="folder"){
            val group=JSONObject().put("type","folder").put("id",value.optString("id").ifBlank{UUID.randomUUID().toString()})
                .put("name",value.optString("name","脚本文件夹")).put("enabled",value.optBoolean("enabled",true))
                .put("icon",value.optString("icon")).put("color",value.optString("color"))
            add(value.getJSONArray("scripts"),group)
        } else {
            require(value.opt("content") is String && value.getString("name").isNotBlank()){"需要酒馆助手导出的脚本 JSON"}
            val id=value.optString("id").ifBlank{UUID.randomUUID().toString()}
            listOf("cardOwner","cardGroup","companions","messageId","sourceId","presetOwner","treeFolder","folderOff","originPackage").forEach{value.remove(it)}
            if(folder!=null)value.put("treeFolder",folder).put("folderOff",!folder.getBoolean("enabled"))
            val scoped=if(owner.isEmpty())id else "card:"+JSONArray(listOf(cardGroup,id)).toString()
            if(owner.isNotEmpty())value.put("cardOwner",owner).put("cardGroup",cardGroup).put("sourceId",id)
            val prior=if(owner.isNotEmpty()){val legacy="card:"+JSONArray(listOf(owner,id)).toString();val old=list.remove(legacy);list[scoped]?:old}else null
            val oldConsole=prior?:list[scoped]
            if(!value.has("consoleMode")&&oldConsole?.has("consoleMode")==true)value.put("consoleMode",oldConsole.optBoolean("consoleMode"))
            list[scoped]=value.put("id",scoped).put("enabled",prior?.optBoolean("enabled")==true);imported.add(value)
        }
        else -> error("脚本格式无效")
    }}
    add(card?.getJSONArray("scripts") ?: input)
    return lib.put("scripts",JSONArray(list.values.toList()))
}

internal fun sameRegistryValue(previous:JSONObject?,next:JSONObject,key:String):Boolean =
    (previous?.has(key)==true)==next.has(key) && JSONArray().put(previous?.opt(key)).toString()==JSONArray().put(next.opt(key)).toString()

internal fun scriptRegistry(c:Context,q:JSONObject,mayUpdate:Boolean):JSONObject{
    val lib=library(c)
    require(lib.has("extension")){"插件已卸载"}
    if(q.getString("kind")=="registry.write"){
        require(q.optString("revision","")==lib.optString("epoch","") || q.isNull("revision")&&!lib.has("epoch")){"脚本列表已变化，请重新读取"}
        val scripts=q.getJSONArray("scripts");val registry=q.getJSONObject("registry")
        require(scripts.length()<=500 && scripts.toString().length.toLong()+registry.toString().length.toLong()<=MAX_SCRIPT_JSON_BYTES.toLong())
        val ids=hashSetOf<String>()
        for(i in 0 until scripts.length()){val s=scripts.getJSONObject(i);require(s.getString("id").isNotBlank()&&ids.add(s.getString("id"))&&s.getString("name").isNotBlank()&&s.opt("enabled") is Boolean&&s.opt("content") is String&&!s.has("messageId"))}
        val previousRegistry=lib.optJSONObject("registry")
        val treeChanged=scripts.toString()!=(lib.optJSONArray("scripts")?:JSONArray()).toString() ||
            ((previousRegistry?.keys()?.asSequence()?.toSet()?:emptySet())+registry.keys().asSequence().toSet()).filter{it!="preset"}.any { key -> !sameRegistryValue(previousRegistry,registry,key) }
        if(treeChanged){
            require(mayUpdate){"请授权更新脚本树"}
            runCatching {
                val backupStr = JSONObject().put("extension",lib.getJSONObject("extension").getString("id")).put("scripts",lib.optJSONArray("scripts")?:JSONArray()).put("registry",previousRegistry?:JSONObject()).toString()
                if (backupStr.length <= 512 * 1024) store(c).edit().putString("registry-backup", backupStr).apply()
            }
        }
        val nextEpoch = UUID.randomUUID().toString()
        lib.put("scripts",scripts).put("registry",registry).put("epoch",nextEpoch)
        val serialized = lib.toString()
        check(writeLibraryRaw(c, serialized, nextEpoch, syncCommit = true)){"脚本列表保存失败"}
        val marker = if (serialized.length > 512 * 1024) LIBRARY_FILE_PREFIX + nextEpoch else serialized
        ExtensionLibraryCache.update(marker, lib)
    }
    return JSONObject().put("scripts",lib.optJSONArray("scripts")?:JSONArray()).put("registry",lib.optJSONObject("registry")?:JSONObject()).put("revision",lib.opt("epoch")?:JSONObject.NULL)
}

internal suspend fun cleanScriptData(c:Context,extension:String,scope:String,id:String="",keepSource:Boolean=false){
    val prefs=store(c);val editor=prefs.edit()
    for(key in prefs.all.keys){
        if(!key.startsWith("["))continue
        val a=runCatching{JSONArray(key)}.getOrNull()?:continue
        if(a.optString(0)==extension&&(scope=="extension"||scope=="script"&&a.optString(1)==id)||
           a.optString(0)=="chat-extension-shared"&&a.optString(1)==extension&&(scope=="extension"||scope=="role"&&a.optString(3) in listOf(id,"$id:dialogue","$id:story")))editor.remove(key)
    }
    editor.apply()
    transferInVault(c,JSONObject().put("cleanup",true).put("extension",extension).put("scope",scope).put("id",id).put("keepSource",keepSource).toString())
}
internal fun installedScriptExtension(c:Context)=library(c).optJSONObject("extension")?.optString("id")

private val vaultCleanupScope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
@Composable private fun ExtensionCard(title:String,content:@Composable ColumnScope.()->Unit){
    ElevatedCard(Modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(title,style=MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
@Composable private fun ScriptToggle(label:String,value:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().toggleable(value=value,onValueChange=change).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f));Switch(checked=value,onCheckedChange=null)
    }
}
@Composable internal fun ChatExtensionSettings(){
    val c=LocalContext.current
    var lib by remember{mutableStateOf(libraryReadOnly(c))}
    var importing by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf("")}
    var failed by remember{mutableStateOf(false)}
    var confirmTitle by remember{mutableStateOf("")}
    var confirmed by remember{mutableStateOf<(() -> Unit)?>(null)}
    fun confirm(title:String,action:()->Unit){confirmTitle=title;confirmed=action}
    confirmed?.let{action->AlertDialog(onDismissRequest={confirmed=null},title={Text(confirmTitle)},
        confirmButton={TextButton(onClick={confirmed=null;action()}){Text("确认",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton(onClick={confirmed=null}){Text("取消")}})}
    var grantNotice by remember{mutableStateOf(store(c).getBoolean("grant-revoked",false))}
    fun acknowledgeGrant(token:String?=null){
        val pending=store(c).getStringSet("revoked-grants",emptySet()).orEmpty()
        val rest=if(token==null)emptySet() else pending-token
        grantNotice=rest.isNotEmpty()
        store(c).edit().putStringSet("revoked-grants",rest).putBoolean("grant-revoked",grantNotice).apply()
    }
    val scope=rememberCoroutineScope()
    fun save(next:JSONObject,cleanup:Boolean=true,preSerialized:String?=null,previousLib:JSONObject?=null){
        val currentLib=previousLib ?: library(c)
        val ex=currentLib.optJSONObject("extension")
        val owner=ex?.optString("id")?.takeIf{it.isNotBlank()}?:store(c).getString("detached-extension-owner","").orEmpty()
        val fullClear=!next.has("extension")&&rows(next).isEmpty()
        if(fullClear){next.remove("registry");next.remove("detachedOwner")}
        if(owner.isNotBlank()){
            val deleted=rows(currentLib).filter{r->rows(next).none{it.optString("id")==r.optString("id")}}
            val app=c.applicationContext
            val nextEx=next.optJSONObject("extension")
            val replaced=if(nextEx!=null) owner!=nextEx.optString("id") else fullClear
            if(cleanup)vaultCleanupScope.launch{try{if(replaced)cleanScriptData(app,owner,"extension")
                else for(r in deleted)cleanScriptData(app,owner,"script",r.getString("id"),rows(next).any{it.optString("sourceId",it.optString("id"))==r.optString("sourceId",r.optString("id"))})
            }catch(e:Exception){failed=true;issue="扩展数据清理失败 · "+e.message}}
            val editor=store(c).edit()
            if(nextEx!=null||fullClear)editor.remove("detached-extension-owner")
            if(ex!=null){
                val remaining=rows(next).associateBy{it.optString("id")}
                val pending=store(c).getStringSet("revoked-grants",emptySet()).orEmpty().filterTo(mutableSetOf()){
                    runCatching{JSONArray(it).getString(0) in remaining}.getOrDefault(false)
                }
                for(r in rows(currentLib))if(replaced||ex.optString("runtime")!=nextEx?.optString("runtime")||remaining[r.optString("id")]?.optString("content")!=r.optString("content")){
                    val sig=grantSignature(ex,r);for(k in listOf("request","switch","update")){
                        if(right(c,sig,k)&&remaining.containsKey(r.optString("id")))pending.add(JSONArray(listOf(r.getString("id"),k)).toString())
                        editor.remove("grant:$sig:$k")
                    }
                }
                if(replaced)editor.remove("registry-backup")
                val legacy=grantNotice&&!store(c).contains("revoked-grants")
                grantNotice=nextEx!=null&&(pending.isNotEmpty()||legacy)
                editor.putBoolean("grant-revoked",grantNotice)
                if(!legacy||pending.isNotEmpty())editor.putStringSet("revoked-grants",pending)
            }
            editor.apply()
        }
        val epoch = next.optString("epoch").ifBlank { UUID.randomUUID().toString().also { next.put("epoch", it) } }
        val raw=preSerialized ?: next.toString()
        val marker = if (raw.length > 512 * 1024) LIBRARY_FILE_PREFIX + epoch else raw
        ExtensionLibraryCache.update(marker,next);writeLibraryRaw(c,raw,epoch,syncCommit=false);lib=next}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null&&!importing)scope.launch{
        importing=true
        try{
            val imported=withContext(Dispatchers.Default){
                val raw=withContext(Dispatchers.IO){requireNotNull(c.contentResolver.openInputStream(uri)).buffered().use{input->
                    input.mark(8)
                    val png=listOf(137,80,78,71,13,10,26,10).all{input.read()==it}
                    input.reset()
                    if(png)cardJsonFromFile(readBounded(input,MAX_CARD_FILE_BYTES)) else readBounded(input,MAX_SCRIPT_JSON_BYTES).toString(Charsets.UTF_8)
                }}
                val obj=JSONTokener(raw.removePrefix("\uFEFF")).nextValue()
                val isSkin=obj is JSONObject && (obj.has("custom_css") || obj.has("customCSS") || obj.optJSONObject("theme")?.has("custom_css")==true) && !obj.has("data") && !obj.has("content") && !obj.has("runtime")
                val prev=library(c)
                val installed=if(!isSkin)installPanel(library(c),obj) else null
                var serialized:String?=null
                if(installed!=null){
                    prev.optJSONObject("extension")?.let{ex->for(r in rows(prev))grantSignature(ex,r)}
                    installed.optJSONObject("extension")?.let{ex->for(r in rows(installed))grantSignature(ex,r)}
                    serialized=installed.put("epoch",UUID.randomUUID().toString()).toString()
                }
                Triple(isSkin,Triple(installed,serialized,prev),importDiagnostics(obj))
            }
            val (skin,payload,diag)=imported
            val (nextLib,serialized,prevLib)=payload
            if(!skin&&nextLib!=null)save(nextLib,true,serialized,prevLib)
            failed=false;issue=(diag+if(skin)emptyList() else listOf("已导入，请启用要运行的脚本。")).joinToString(" · ")
        }catch(e:CancellationException){throw e}catch(e:Exception){failed=true;issue=e.message.orEmpty()}
        finally{importing=false}
    }}
    val hookWait=rememberHookWait()
    var waitInput by remember(hookWait){mutableStateOf(hookWait.toString())}
    val panelLimit=rememberPanelHeight()
    var heightInput by remember(panelLimit){mutableStateOf(panelLimit.toString())}
    var pendingTree by remember{mutableStateOf<JSONObject?>(null)}
    val treePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)scope.launch{
        try{pendingTree=withContext(Dispatchers.IO){c.contentResolver.openInputStream(uri)!!.use{readScriptTree(JSONObject(readBounded(it,MAX_SCRIPT_JSON_BYTES).toString(Charsets.UTF_8).removePrefix("\uFEFF")))}}}
        catch(e:Exception){failed=true;issue="恢复失败 · "+e.message}
    }}
    pendingTree?.let{tree->AlertDialog(onDismissRequest={pendingTree=null},title={Text("恢复脚本树")},text={Text("用备份替换本机的会话扩展和全部脚本？")},
        confirmButton={TextButton(onClick={save(tree);pendingTree=null;failed=false;issue="已恢复脚本树。"}){Text("恢复")}},
        dismissButton={TextButton(onClick={pendingTree=null}){Text("取消")}})}
    var exportKind by androidx.compose.runtime.saveable.rememberSaveable{mutableStateOf("")}
    val writer=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)scope.launch{
        try{
            val source=if(exportKind=="tree"){
                val latest=library(c)
                JSONObject().put("schema",TREE_SCHEMA).put("extension",latest.getJSONObject("extension")).put("scripts",latest.optJSONArray("scripts")?:JSONArray()).put("registry",latest.optJSONObject("registry")?:JSONObject())
            }else requestDiagnosticExport()
            withContext(Dispatchers.IO){val bytes=source.toString().toByteArray();require(bytes.size<=MAX_SCRIPT_JSON_BYTES){"文件超过 1 GiB"};requireNotNull(c.contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}}
            failed=false;issue="导出完成。"
        }catch(e:CancellationException){throw e}catch(e:Exception){failed=true;issue="导出失败 · "+e.message}
    }}
    var offered by remember {mutableStateOf(store(c).getString("wifi-layer-offer",null))}
    DisposableEffect(c){
        val p=store(c)
        val l=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->
            if(k=="wifi-layer-offer")offered=p.getString(k,null)
            if(k=="library")lib=libraryReadOnly(c)
        }
        p.registerOnSharedPreferenceChangeListener(l);onDispose{p.unregisterOnSharedPreferenceChangeListener(l)}
    }
    ExtensionCard("会话扩展"){
        offered?.let{raw->val item=remember(raw){JSONObject(raw)}
            Text("配对设备发来了扩展 "+item.optString("name")+" "+item.optString("version"))
            TextButton({confirm("安装来自配对设备的 "+item.optString("name")+"？"){
                try{val base=library(c);if(!base.has("extension")&&!base.has("detachedOwner"))base.put("detachedOwner",item.getString("id"))
                    save(installPanel(base,item));store(c).edit().remove("wifi-layer-offer").apply();failed=false;issue="已安装，请核对并启用所需脚本。"
                }catch(e:Exception){failed=true;issue=e.message.orEmpty()}
            }}){Text("查看并安装")}
        }
        val ex=lib.optJSONObject("extension")
        Text(if(ex==null)"先安装 tavern-helper.json，再导入脚本或角色卡。" else ex.optString("name")+" · "+ex.optString("version")+" · 已启用 "+rows(lib).count{it.optBoolean("enabled")&&!it.optBoolean("folderOff")}+" / "+rows(lib).size)
        FilledTonalButton(enabled=!importing,onClick={picker.launch(arrayOf("application/json","image/png","text/*","application/octet-stream"))}){Text(if(importing)"正在导入…" else "导入扩展或酒馆脚本")}
        var choosing by remember{mutableStateOf(false)}
        var removing by remember{mutableStateOf(false)}
        var ids by remember{mutableStateOf(setOf<String>())}
        var layer by remember{mutableStateOf(false)}
        var purge by remember{mutableStateOf(true)}
        val scripts=rows(lib)
        if(ex!=null||scripts.isNotEmpty())TextButton(enabled=!removing,onClick={ids=emptySet();layer=false;purge=true;choosing=true}){Text("选择卸载…")}
        if(choosing) AlertDialog(onDismissRequest={if(!removing)choosing=false},title={Text("选择卸载项目")},text={
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                item{FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){TextButton({ids=scripts.map{it.getString("id")}.toSet()}){Text("全选脚本")};TextButton({ids=scripts.map{it.getString("id")}.toSet()-ids}){Text("反选")}}}
                items(scripts.size){i->val r=scripts[i];val id=r.getString("id");Row{Checkbox(id in ids,{ids=if(it)ids+id else ids-id});Text(r.optString("name")+" · "+(r.optJSONObject("treeFolder")?.optString("name")?:r.optString("cardOwner").ifBlank{"全局"})+" · "+if(r.optBoolean("enabled"))"开启" else "关闭")}}
                if(ex!=null)item{ToolToggle("卸载兼容层，保留未选脚本",layer,{layer=it},checkbox=true)}
                item{ToolToggle("清理所选项目的本地数据",purge,{purge=it},checkbox=true)}
            }
        },dismissButton={TextButton(enabled=!removing,onClick={choosing=false}){Text("取消")}},confirmButton={TextButton(enabled=!removing&&(layer||ids.isNotEmpty()),onClick={
            choosing=false;removing=true
            val app=c.applicationContext
            val keep=scripts.filter{it.getString("id") !in ids}
            val next=JSONObject(lib.toString()).put("scripts",JSONArray(keep))
            val owner=ex?.optString("id")?.takeIf{it.isNotBlank()}?:store(c).getString("detached-extension-owner","").orEmpty()
            val fullClear=(layer||ex==null)&&keep.isEmpty()
            if(layer){next.remove("extension");if(keep.isNotEmpty()&&owner.isNotBlank()){next.put("detachedOwner",owner);store(c).edit().putString("detached-extension-owner",owner).apply()}}
            if(fullClear){next.remove("registry");next.remove("detachedOwner");store(c).edit().remove("detached-extension-owner").apply()}
            save(next,false)
            vaultCleanupScope.launch{try{if(owner.isNotBlank()&&purge){if(fullClear)cleanScriptData(app,owner,"extension") else for(r in scripts.filter{it.getString("id") in ids})cleanScriptData(app,owner,"script",r.getString("id"),keep.any{it.optString("sourceId",it.optString("id"))==r.optString("sourceId",r.optString("id"))})};issue="已完成卸载";failed=false}catch(e:Exception){issue="清理失败 · "+e.message;failed=true}finally{removing=false}}
        }){Text("确认卸载 "+ids.size+" 个脚本"+if(layer)"及兼容层" else "")}})

        if(grantNotice)Surface(color=MaterialTheme.colorScheme.secondaryContainer){Column(Modifier.padding(12.dp)){
            Text("脚本内容已更新，请核对并重新授予所需权限。");TextButton(onClick={acknowledgeGrant()}){Text("知道了")}
        }}
        if(issue.isNotBlank())Surface(color=if(failed)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer){Text(issue,Modifier.padding(10.dp))}
        ScriptSlotItems("settings")
    }
    ExtensionCard("已安装脚本"){
        val groups=rows(lib).groupBy{listOf(it.optString("cardOwner"),it.optString("presetOwner"),it.optJSONObject("treeFolder")?.optString("id"))}
        if(groups.isEmpty())Text("导入脚本后，可在这里启用脚本和设置权限。")
        groups.forEach{(group,scripts)->key(group){
            var folded by remember{mutableStateOf(false)}
            scripts.first().optJSONObject("treeFolder")?.let{folder->
                TextButton(onClick={folded=!folded}){Text((if(folded)"▸ " else "▾ ")+folder.optString("name"))}
                ScriptToggle("启用分组",folder.optBoolean("enabled",true)){on->
                    scripts.forEach{it.getJSONObject("treeFolder").put("enabled",on);it.put("folderOff",!on)};save(lib)
                }
            }
            if(!folded)scripts.forEach{script->key(script.getString("id")){
                HorizontalDivider()
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(script.optString("name"),style=MaterialTheme.typography.titleSmall)
                        Text(script.optString("cardOwner").ifBlank{script.optString("presetOwner").ifBlank{"全局"}},color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked=script.optBoolean("enabled"),onCheckedChange={script.put("enabled",it);save(lib)})
                    TextButton(onClick={confirm("移除「"+script.optString("name")+"」及其存储？"){save(lib.put("scripts",JSONArray(rows(lib).filter{it!==script})))}}){Text("移除",color=MaterialTheme.colorScheme.error)}
                }
                val status=if(script.optBoolean("folderOff"))"分组已暂停" else if(script.optBoolean("enabled"))"已启用" else "待启用"
                Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.small){Text(status,Modifier.padding(horizontal=8.dp,vertical=3.dp))}
                Surface(color=MaterialTheme.colorScheme.surfaceContainer,shape=MaterialTheme.shapes.medium){Column(Modifier.padding(horizontal=12.dp)){
                    ScriptToggle("控制台模式",script.optBoolean("consoleMode")){script.put("consoleMode",it);save(lib)}
                    lib.optJSONObject("extension")?.let{ex->val sig=remember(ex,script){grantSignature(ex,script)}
                        for((k,label) in listOf("request" to "允许参与模型请求","switch" to "允许切换渠道","update" to "允许更新脚本树")){
                            ScriptToggle(label,right(c,sig,k)){v->store(c).edit().putBoolean("grant:$sig:$k",v).apply()
                                if(v)acknowledgeGrant(JSONArray(listOf(script.getString("id"),k)).toString());save(lib)}
                        }
                    }
                }}
            }}
        }}
    }
    ExtensionCard("运行参数与备份"){
        var retries by remember{mutableIntStateOf(store(c).getInt("continuations",1))}
        Text("截断时自动续写");Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){for(n in 0..3)FilterChip(selected=retries==n,onClick={retries=n;store(c).edit().putInt("continuations",n).apply()},label={Text("$n 次")})}
        val wait=waitInput.toIntOrNull()
        OutlinedTextField(waitInput,{waitInput=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("请求钩子等待时间")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=wait==null||wait !in 1000..15000,supportingText={Text("1000–15000 ms")})
        TextButton(enabled=wait!=null&&wait in 1000..15000&&wait!=hookWait,onClick={wait?.let{store(c).edit().putInt("hook-wait-ms",it).apply();failed=false;issue="等待时间已保存。"}}){Text("保存等待时间")}
        val height=heightInput.toIntOrNull()
        OutlinedTextField(heightInput,{heightInput=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("内联面板高度上限")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=height==null||height !in 260..720,supportingText={Text("260–720 px")})
        TextButton(enabled=height!=null&&height in 260..720&&height!=panelLimit,onClick={height?.let{store(c).edit().putInt("panel-max-height",it).apply();failed=false;issue="面板高度已保存。"}}){Text("保存高度")}
        if(lib.has("extension"))OutlinedButton(onClick={exportKind="tree";writer.launch("会话脚本树.json")}){Text("导出脚本树")}
        OutlinedButton(onClick={treePicker.launch(arrayOf("application/json","text/*","application/octet-stream"))}){Text("从文件恢复脚本树")}
        if(store(c).contains("registry-backup"))TextButton(onClick={confirm("用上次备份替换当前脚本树？"){store(c).getString("registry-backup",null)?.let{backup->
            val prior=JSONObject(backup)
            if(prior.optString("extension")!=installedScriptExtension(c)){failed=true;issue="备份不属于当前扩展"}else{
                save(lib.put("scripts",prior.getJSONArray("scripts")).put("registry",prior.getJSONObject("registry")));store(c).edit().remove("registry-backup").apply();failed=false;issue="已恢复脚本树。"
            }
        }}}){Text("恢复上次脚本树")}
    }
    ExtensionCard("高级设置"){
        val prefs=remember(c){store(c)}
        var last by remember{mutableStateOf(prefs.getString("last-script-diagnostic","").orEmpty())}
        DisposableEffect(prefs){val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="last-script-diagnostic")last=prefs.getString(k,"").orEmpty()}
            prefs.registerOnSharedPreferenceChangeListener(listener);onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}}
        var diagnostics by remember{mutableStateOf(false)}
        TextButton(onClick={diagnostics=!diagnostics}){Text("请求钩子诊断")}
        if(diagnostics){
            val lines=(listOf(last)+requestTrace.asReversed()).filter{it.isNotBlank()}.joinToString("\n").ifEmpty{"暂无请求记录"}
            Surface(color=MaterialTheme.colorScheme.surfaceContainer){SelectionContainer{Text(lines,Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState()).padding(8.dp),fontFamily=FontFamily.Monospace)}}
            TextButton(onClick={exportKind="diagnostics";writer.launch("请求诊断.json")}){Text("导出请求诊断")}
            TextButton(onClick={prefs.edit().remove("last-script-diagnostic").apply();requestTrace.clear()}){Text("清空显示")}
        }
    val components=lib.optJSONObject("extension")?.optJSONArray("components")
    var showComponents by remember{mutableStateOf(false)}
    if(components!=null){
        TextButton(onClick={showComponents=!showComponents}){Text("原生接口组件")}
        if(showComponents)for(i in 0 until components.length()){
            val item=components.getJSONObject(i);val id=item.getString("id")
            val registry=lib.optJSONObject("registry")?:JSONObject()
            val disabled=registry.optJSONArray("disabledComponents")?.let{a->(0 until a.length()).map(a::getString)}.orEmpty()
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(id !in disabled,{use->registry.put("disabledComponents",JSONArray(if(use)disabled-id else disabled+id));save(lib.put("registry",registry))});Text(item.getString("name"))}
        }
    }
    val packages=lib.optJSONObject("registry")?.optJSONArray("packages")
    var showSources by remember{mutableStateOf(false)}
    if(packages!=null && packages.length()>0){
        TextButton(onClick={showSources=!showSources}){Text("已安装扩展的来源与许可")}
        if(showSources)SelectionContainer{Column{for(i in 0 until packages.length()){
            val pkg=packages.getJSONObject(i);Text(listOf(pkg.optString("id"),pkg.optString("version").ifBlank{pkg.optString("hash").take(10)},pkg.optString("license").ifBlank{"上游未声明"}).joinToString(" · "))
            Text(pkg.optString("url"),color=MaterialTheme.colorScheme.onSurfaceVariant);pkg.optJSONArray("warnings")?.let{warnings->for(j in 0 until warnings.length())Text(warnings.getString(j),color=MaterialTheme.colorScheme.error)}
        }}}
    }
    }
}

@Composable internal fun rememberExtensionLibrary():JSONObject {
    val c=LocalContext.current
    var lib by remember{mutableStateOf(libraryReadOnly(c))}
    DisposableEffect(c){
        val prefs=store(c)
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="library")lib=libraryReadOnly(c)}
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return lib
}

private data class FloorOverlay(val frame:String,val before:String,val text:String,val frames:List<CardFloor>)
private val displayedFloors=mutableStateMapOf<Pair<String,String>,FloorOverlay>()
internal fun scriptFrames(room:String,m:ChatMessage,side:String)=displayedFloors[room to m.id]?.takeIf{it.before==m.text}?.frames.orEmpty().filter{it.side==side}
internal fun scriptDisplayText(room:String,m:ChatMessage)=displayedFloors[room to m.id]?.takeIf{it.before==m.text}?.text
private val extensionPeers=mutableMapOf<WebView,String>()
internal val chatHtmlPattern=Regex("""(?:^\s*<!doctype\s+html|^\s*<html\b|^\s*```(?:html|htm)\s*$)""",setOf(RegexOption.IGNORE_CASE,RegexOption.MULTILINE))

private data class ConsoleEntry(val room:String,val title:String,val open:()->Unit)
private val consoles=mutableStateMapOf<String,ConsoleEntry>()
@Composable internal fun ScriptConsoleButton(room:String){
    val entries=consoles.values.filter{it.room==room}
    if(entries.isEmpty())return
    var menu by remember(room){mutableStateOf(false)}
    Box{
        TextButton(onClick={if(entries.size==1)entries.first().open() else menu=true}){Text(entries.singleOrNull()?.title?:"脚本控制台",maxLines=1)}
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
            entries.forEach{entry->DropdownMenuItem(text={Text(entry.title)},onClick={menu=false;entry.open()})}
        }
    }
}
private fun consoleTitle(script:JSONObject):String{
    val button=script.optJSONObject("button")
    val items=button?.optJSONArray("buttons")?:script.optJSONArray("buttons")
    if(button?.optBoolean("enabled",true)!=false&&items!=null)for(i in 0 until items.length()){
        val row=items.optJSONObject(i)?:continue
        if(row.optBoolean("visible",true)&&row.optString("name").isNotBlank())return row.getString("name")
    }
    return script.optString("name")
}
@SuppressLint("SetJavaScriptEnabled")
@Composable internal fun ChatExtensionPanels(room:Conversation,user:String,config:ApiConfig,onDraft:(String)->Unit,onSend:(String)->Unit,nativeDraft:()->String,onSubmitDraft:(String)->Unit,onRecords:(suspend (JSONObject)->JSONObject)?=null,messageViewId:String?=null){
    val c=LocalContext.current
    val lib=rememberExtensionLibrary()
    val ext=lib.optJSONObject("extension")?:return
    val scripts=remember(lib,messageViewId,room.name){
        if(messageViewId==null)rows(lib).filter{it.optBoolean("enabled") && !it.optBoolean("folderOff") && it.optString("presetOwner").let{p->p.isEmpty()||p==(lib.optJSONObject("registry")?.optString("preset","KivotosChat")?:"KivotosChat")} && it.optString("cardOwner").let{name->name.isEmpty() || name==room.name}}
        else listOf(JSONObject().put("id","message-view-"+messageViewId).put("messageId",messageViewId)
            .put("name","楼层界面").put("content","await TavernHelper.openMessageView()"))
    }
    val signatures=remember(lib,scripts){scripts.associate{it.getString("id") to grantSignature(ext,it)}}
    fun privileged(s:JSONObject):Boolean{val sig=signatures[s.getString("id")]?:return false;return right(c,sig,"request")||right(c,sig,"update")}
    val panels=remember(lib,scripts){
        if(!ext.getString("runtime").contains("kivotos.card-scripts.v1"))scripts else {
            val used=mutableSetOf<String>()
            scripts.mapNotNull{s->
                val group=s.optString("cardGroup")
                if(s.optBoolean("consoleMode")||privileged(s)||group.isBlank()||s.optString("cardOwner").isBlank())s else if(!used.add(group))null else {
                    val peers=scripts.filter{it.optString("cardGroup")==group&&!it.optBoolean("consoleMode")&&!privileged(it)}
                    if(peers.size==1)s else JSONObject(s.toString()).put("companions",JSONArray(peers)).put("content","await globalThis[Symbol.for('kivotos.card-scripts.v1')]()")
                }
            }
        }
    }
    if(panels.isEmpty())return
    val latestDraft by rememberUpdatedState(onDraft)
    val readDraft by rememberUpdatedState(nativeDraft)
    val submitDraft by rememberUpdatedState(onSubmitDraft)
    val latestSend by rememberUpdatedState(onSend)
    val latestRecords by rememberUpdatedState(onRecords)
    val roomKey=room.id+":"+room.mode
    fun sharedKey(scope:String)=JSONArray(listOf("chat-extension-shared",ext.getString("id"),scope,when(scope){"global"->"";"character"->room.id;else->roomKey})).toString()
    var shared by remember(roomKey,ext){mutableStateOf("{}")}
    DisposableEffect(roomKey,ext){
        val prefs=store(c)
        fun refresh(){shared=JSONObject().also{data->for(s in listOf("chat","global","character","message"))data.put(s,JSONObject(prefs.getString(sharedKey(s),"{}") ?: "{}"))}.toString()}
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->if(listOf("chat","global","character","message").any{key==sharedKey(it)})refresh()}
        prefs.registerOnSharedPreferenceChangeListener(listener);refresh()
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val profiles by produceState<List<ApiProfile>>(emptyList(),config){value=ApiConfigStore(c).loadProfiles().profiles}
    val provider=safeProvider(profiles.firstOrNull{it.config.baseUrl==config.baseUrl&&it.config.model==config.model}?.id.orEmpty(),config)
    val models=remember(profiles){JSONArray(profiles.map{safeProvider(it.id,it.config).put("displayName",it.name)})}
    val context=remember(room.messages,roomKey,room.name,user,room.persona,config,profiles){JSONObject().put("room",roomKey).put("persona",room.persona).put("name",room.name).put("user",user)
        .put("rows",chatScriptRows(room,user)).put("provider",provider).put("models",models).toString()}
    val bootstrap=remember{c.assets.open("chat-panel.html").bufferedReader().use{it.readText()}}
    val vaultSource=remember{c.assets.open("chat-extension-vault.js").bufferedReader().use{it.readText()}}
    val maxPanelHeight=if(messageViewId!=null)420 else rememberPanelHeight()
    val hookWait=rememberHookWait()
    Column(Modifier.fillMaxWidth().heightIn(max=maxPanelHeight.dp).verticalScroll(rememberScrollState())){
    for(script in panels)key(roomKey,listOf("request","switch","update").map{right(c,signatures[script.optString("id")].orEmpty(),it)},lib.optJSONObject("registry")?.optJSONArray("disabledComponents")?.toString(),ext.getString("runtime"),script.getString("id"),script.getString("content"),remember(script){script.optJSONArray("companions")?.toString()}){
        var reloadTick by remember{mutableIntStateOf(0)}
        key(reloadTick){
        val frameId=remember{UUID.randomUUID().toString()}
        val varKey=JSONArray(listOf(ext.getString("id"),script.getString("id"))).toString()
        var browser by remember{mutableStateOf<WebView?>(null)}
        var panelHeight by remember{mutableIntStateOf(32)}
        var loaded by remember{mutableStateOf(false)}
        val modelScope=rememberCoroutineScope()
        val latestConfig by rememberUpdatedState(config)
        var request by remember{mutableStateOf<ReplyControl?>(null)}
        var generationId by remember{mutableStateOf("")}
        val sig=signatures[script.optString("id")].orEmpty()
        fun allowed(k:String)=messageViewId==null&&!script.has("companions")&&right(c,sig,k)
        var owner by remember{mutableStateOf<InlinePanelAnchor?>(null)}
        var expanded by remember{mutableStateOf(false)}
        val console=messageViewId==null&&script.optBoolean("consoleMode")
        val latestConsole by rememberUpdatedState(console)
        var runtimeButton by remember{mutableStateOf<String?>(null)}
        val title=runtimeButton?:consoleTitle(script)
        var closeEpoch by remember{mutableIntStateOf(0)}
        var ready by remember{mutableStateOf(false)}
        var requested by remember{mutableStateOf(false)}
        var waitingRender by remember{mutableStateOf(false)}
        fun close(){
            if(!expanded)return
            requested=false;waitingRender=false;closeEpoch++
            browser?.evaluateJavascript("update({kind:'consoleClose',epoch:$closeEpoch})",null)
            expanded=false;owner?.setLoading(false);owner?.showPanel(false,"")
            browser?.evaluateJavascript("update({kind:'event',name:'kivotos:panel-closed',args:[]})",null)
        }
        LaunchedEffect(console){if(!console)close()}
        LaunchedEffect(expanded,ready,waitingRender,owner){
            owner?.setLoading(expanded && (!ready || waitingRender))
            if(expanded && ready && waitingRender){
                delay(1800)
                waitingRender=false
            }
        }
        DisposableEffect(console,owner,title,roomKey){
            val anchor=owner
            if(console&&anchor!=null)consoles[frameId]=ConsoleEntry(roomKey,title){
                if(!expanded){closeEpoch++;expanded=true;waitingRender=true;anchor.setLoading(true);anchor.showPanel(true,title);requested=true}
            }
            onDispose{consoles.remove(frameId)}
        }
        LaunchedEffect(ready,requested,closeEpoch){
            if(ready&&requested&&expanded&&console){
                val epoch=closeEpoch
                withFrameNanos{}
                if(epoch==closeEpoch&&expanded){
                    val click=JSONObject().put("kind","consoleOpen").put("epoch",epoch)
                        .put("id",script.getString("id")).put("label",title).put("fallback",script.getString("name"))
                    browser?.evaluateJavascript("update($click)",null);requested=false
                }
            }
        }
        androidx.activity.compose.BackHandler(expanded){close()}
        var peer by remember{mutableStateOf<RequestPeer?>(null)}
        val answers=remember{mutableMapOf<String,CompletableDeferred<JSONObject>>()}
        val pendingHooks=remember{mutableMapOf<String,CompletableDeferred<JSONArray>>()}
        var unsubscribe by remember{mutableStateOf<(() -> Unit)?>(null)}
        fun clearHooks(){peer?.let{it.attached=false;ChatRequestPeers.peers.remove(it)};peer=null;answers.values.toList().forEach{it.complete(JSONObject().put("error","脚本窗口已关闭"))};answers.clear();unsubscribe?.invoke();unsubscribe=null;pendingHooks.values.toList().forEach{it.complete(JSONArray())};pendingHooks.clear()}
        val colors=MaterialTheme.colorScheme
        AndroidView(modifier=Modifier.fillMaxWidth().height((if(console)1 else panelHeight.coerceIn(1,maxPanelHeight)).dp).onGloballyPositioned{val r=it.boundsInWindow();owner?.viewport(r.left.toInt(),r.top.toInt(),r.width.toInt(),r.height.toInt())},factory={app->
            WebView(app).apply{
                settings.domStorageEnabled=true;settings.javaScriptEnabled=true;settings.allowFileAccess=false;settings.allowContentAccess=false
                webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                    override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{clearHooks();reloadTick++;return true}
                    override fun onPageFinished(view:WebView,url:String){loaded=true}
                }
                val child=android.util.Base64.encodeToString(bootstrap.toByteArray(),android.util.Base64.NO_WRAP)
                val shell="""<meta name="viewport" content="width=device-width,initial-scale=1"><style>*{margin:0;border:0}iframe{width:100%;height:100vh}</style><iframe sandbox="allow-scripts" id="panel"></iframe><script>
                $vaultSource
                let db;
                const f=document.getElementById('panel');const queue=[];let port;
                let waiting,lastDraft,ready=false;f.onload=()=>{ready=true;if(waiting){const init=waiting;waiting=null;start(init)}};
                const bytes=Uint8Array.from(atob('$child'),c=>c.charCodeAt(0));
                f.srcdoc=new TextDecoder().decode(bytes);
                function start(data){db??=createExtensionVault(data.extensionId);if(!ready){waiting=data;return}const p=new MessageChannel();port=p.port1;if(lastDraft!==undefined)data.context.draft=lastDraft;port.onmessage=e=>{const {type,id,value}=e.data;if(type==='storage'){
                  db.execute(value).then(result=>{if(value.action!=='read'&&!queue.some(x=>x.type==='vaultChanged'))queue.push({type:'vaultChanged'});p.port1.postMessage({kind:'result',id,value:result})},err=>p.port1.postMessage({kind:'result',id,error:String(err)}));return
                }if(queue.length<128)queue.push(e.data);else if(Number.isSafeInteger(id))p.port1.postMessage({kind:'result',id,error:'脚本请求过多'})};f.contentWindow.postMessage(data,'*',[p.port2]);for(const event of early.splice(0))port.postMessage(event)}
                const early=[];function update(data){if(data.kind==='draft'){lastDraft=data.value;if(!port)return}if(!port){if(data.kind==='consoleOpen'||data.kind==='consoleClose'){for(let i=early.length-1;i>=0;i--)if(early[i].kind==='consoleOpen'||early[i].kind==='consoleClose')early.splice(i,1)}early.push(data);return}port.postMessage(data)}function drain(){return JSON.stringify(queue.splice(0))}
                </script>"""
                browser=this;extensionPeers[this]=roomKey;loadDataWithBaseURL("https://panel.invalid/",shell,"text/html","UTF-8",null)
            }.let{web->InlinePanelAnchor(app,web).also{anchor->owner=anchor;anchor.onClose={close()}}}
        },update={it.foldedConsole=console
            it.setPanelColors(colors.surface.toArgb(),colors.onSurface.toArgb(),colors.outlineVariant.toArgb(),colors.primary.toArgb())
        })
        LaunchedEffect(maxPanelHeight,browser,loaded){if(loaded)browser?.evaluateJavascript("update({kind:'panelLimit',value:$maxPanelHeight})",null)}
        LaunchedEffect(hookWait,browser,loaded){if(loaded)browser?.evaluateJavascript("update({kind:'hookWait',value:$hookWait})",null)}
        val latestShared by rememberUpdatedState(shared)
        val latestContext by rememberUpdatedState(context)
        LaunchedEffect(loaded,browser){val view=browser?:return@LaunchedEffect;if(!loaded)return@LaunchedEffect
            val initPayload=withContext(Dispatchers.Default){
                val first=JSONObject(latestContext).put("shared",JSONObject(latestShared)).put("draft",readDraft())
                store(c).getString(varKey,null)?.let{first.put("vars",JSONObject(it))}
                JSONObject().put("panelMaxHeight",maxPanelHeight).put("fetchBridgeTimeout",hookWait).put("rights",JSONObject().put("request",allowed("request")).put("switch",allowed("switch")).put("update",allowed("update"))).put("extensionId",ext.getString("id")).put("runtime",ext.getString("runtime")).put("script",JSONObject(script.toString()).put("disabledComponents",lib.optJSONObject("registry")?.optJSONArray("disabledComponents")?:JSONArray())).put("context",first).toString()
            }
            if(browser!==view)return@LaunchedEffect
            view.evaluateJavascript("start("+initPayload+")",null)
            launch {
                snapshotFlow { readDraft() }.collect { value ->
                    val update=JSONObject().put("kind","draft").put("value",value)
                    view.evaluateJavascript("update($update)",null)
                }
            }
            var previous=latestContext
            var previousShared=latestShared
            while(isActive){
                delay(if(expanded||!ready)80 else 250)
                if(latestShared!=previousShared){previousShared=latestShared
                    val event=JSONObject().put("kind","shared").put("value",JSONObject(previousShared))
                    view.evaluateJavascript("update("+event.toString()+")",null)
                }
                if(latestContext!=previous){val changed=JSONObject(latestContext).optJSONObject("provider");val oldProvider=JSONObject(previous).optJSONObject("provider");previous=latestContext;view.evaluateJavascript("update("+previous+")",null);if(oldProvider.toString()!=changed.toString()){
                    val msg=JSONObject().put("kind","event").put("name","model_changed").put("args",JSONArray().put(changed));view.evaluateJavascript("update("+msg+")",null)
                }}
                view.evaluateJavascript("drain()"){raw->
                    if(browser!==view)return@evaluateJavascript
                    runCatching{val actions=JSONArray(JSONTokener(raw).nextValue() as String)
                        for(i in 0 until actions.length())try{val a=actions.getJSONObject(i)
                            when(a.optString("type")){
                                "uiSlots"->if(messageViewId==null)publishSlots(frameId,roomKey,a.getJSONArray("value")){id,row->if(browser===view){
                                    val msg=JSONObject().put("kind","event").put("name","kivotos:slot").put("args",JSONArray().put(id).put(row));view.evaluateJavascript("update("+msg+")",null)}}
                                "vaultChanged"->store(c).edit().putString("vault-clock",UUID.randomUUID().toString()).apply()
                                "reload"->{reloadTick++;break}
                                "promptHooks"->if(!a.optBoolean("value")){unsubscribe?.invoke();unsubscribe=null} else if(unsubscribe==null){
                                    unsubscribe=ChatExtensionPrompts.listen(roomKey){history->
                                        val id=UUID.randomUUID().toString()
                                        val reply=CompletableDeferred<JSONArray>()
                                        pendingHooks[id]=reply
                                        try{
                                            val event=JSONObject().put("kind","prepare").put("id",id).put("history",JSONArray(history))
                                            view.evaluateJavascript("update("+event.toString()+")",null)
                                            withTimeoutOrNull(2200){reply.await()} ?: JSONArray()
                                        }finally{pendingHooks.remove(id)}
                                    }
                                }
                                "scriptError"->store(c).edit().putString("last-script-diagnostic",script.optString("id")+" · "+a.optString("value").take(400)).apply()
                                "requestHooks"->{
                                    val v=a.optJSONObject("value")
                                    if(allowed("request")&&v!=null&&((v.optJSONArray("slots")?.length()?:0)>0||v.optBoolean("observe"))){
                                        val slots=v.optJSONArray("slots")?:JSONArray()
                                        val updated=(0 until minOf(slots.length(),64)).mapNotNull{n->slots.optJSONObject(n)?.let{RequestSlot(it.optInt("index"),it.optString("phase"))}?.takeIf{it.phase in setOf("before","after")}}
                                        val existing=peer
                                        if(existing!=null){existing.slots=updated;existing.observe=v.optBoolean("observe");ChatRequestPeers.peers.addIfAbsent(existing)}else peer=RequestPeer(roomKey,script.getString("id"),scripts.indexOfFirst{it.optString("id")==script.optString("id")},updated,
                                            v.optBoolean("observe"),{allowed("request")},{allowed("switch")},{slot,data->
                                                val id=UUID.randomUUID().toString();val wait=CompletableDeferred<JSONObject>();answers[id]=wait
                                                try{val msg=JSONObject().put("kind",if(slot.phase=="before")"request" else "response").put("id",id).put("index",slot.index).put("value",data)
                                                    view.evaluateJavascript("update("+msg+")",null);val result=wait.await()
                                                    require(!result.has("error")){result.optString("error")}
                                                    if(result.isNull("value"))null else result.getJSONObject("value")
                                                }finally{answers.remove(id)}
                                            },{name,value->
                                                val msg=if(name=="diagnostic")JSONObject().put("kind",name).put("value",value) else JSONObject().put("kind","event").put("name",name).put("args",JSONArray().put(value))
                                                view.evaluateJavascript("update("+msg+")",null)
                                            }).also{ChatRequestPeers.peers.add(it)}
                                    }else{peer?.let{it.slots=emptyList();it.observe=false;ChatRequestPeers.peers.remove(it)}}
                                }
                                "cancelTurn"->if(allowed("request"))ChatRequestPeers.stop(roomKey,a.optString("value"))
                                "requestResult"->answers[a.optString("id")]?.complete(a)
                                "scriptReady"->ready=true
                                "consoleDelivered"->{waitingRender=false;owner?.setLoading(false)}
                                "consoleButtons"->a.optJSONArray("value")?.let{names->runtimeButton=(0 until names.length()).mapNotNull{names.opt(it) as? String}.firstOrNull{it.isNotEmpty()}?:script.getString("name")}
                                "panel"->if(!latestConsole||closeEpoch==0||expanded&&a.optInt("epoch")==closeEpoch){
                                    val v=a.optJSONObject("value")
                                    if(v?.optBoolean("open")==true){waitingRender=false;expanded=true;owner?.setLoading(false);owner?.showPanel(true,v.optString("title"))}else close()
                                }
                                "prepared"->pendingHooks[a.optString("id")]?.complete(a.optJSONArray("value") ?: JSONArray())
                                "height"->if(!latestConsole||expanded){panelHeight=a.optInt("value",32).coerceIn(1,720);if(expanded&&panelHeight>48){waitingRender=false;owner?.setLoading(false)}}
                                "cancel"->if(a.optString("value")==generationId)request?.stop()
                                "records"->{
                                    val id=a.getInt("id")
                                    modelScope.launch {
                                        val reply=JSONObject().put("kind","result").put("id",id)
                                        try {
                                            val q=a.getJSONObject("value")
                                            val result=if(q.optString("kind")=="generation.stop"){require(allowed("request"));ChatRequestPeers.stop(roomKey,q.optString("job"));JSONObject()}else if(q.optString("kind")=="display.range"){
                                                val ids=if(q.isNull("ids"))null else {
                                                    val all=JSONObject(latestContext).getJSONArray("rows")
                                                    val known=(0 until all.length()).mapTo(hashSetOf()){all.getJSONObject(it).getString("id")}
                                                    val raw=q.getJSONArray("ids");require(raw.length()<=known.size)
                                                    (0 until raw.length()).mapTo(linkedSetOf()){raw.getString(it).also{id->require(id in known){"楼层已变化"}}}
                                                }
                                                setScriptRange(frameId,roomKey,ids);JSONObject()
                                            }else if(q.optString("kind")=="display.actions"){
                                                val row=q.getString("row");val before=q.getString("before")
                                                val items=JSONObject(latestContext).getJSONArray("rows")
                                                val buttons=q.getJSONArray("buttons")
                                                if((0 until items.length()).any{items.getJSONObject(it).let{r->r.getString("id")==row&&r.getString("text")==before}}){
                                                    setScriptActions(frameId,roomKey,row,before,buttons){button->
                                                        val event=JSONObject().put("kind","event").put("name","kivotos:tavern-helper:bubble-action").put("args",JSONArray(listOf(row,button)))
                                                        if(browser===view)view.evaluateJavascript("update($event)",null)
                                                    }
                                                }else {
                                                    require(buttons.length()==0){"楼层已经变化"}
                                                    setScriptActions(frameId,roomKey,row,before,buttons){}
                                                }
                                                JSONObject()
                                            }else if(q.optString("kind")=="display"){
                                                val id=q.getString("row");val before=q.getString("before")
                                                val items=JSONObject(latestContext).getJSONArray("rows")
                                                require((0 until items.length()).any{items.getJSONObject(it).let{r->r.getString("id")==id&&r.getString("text")==before}}){"楼层已经变化"}
                                                if(q.isNull("text"))displayedFloors.remove(roomKey to id) else {
                                                    val text=q.getString("text");require(text.length<=40000)
                                                    displayedFloors[roomKey to id]=FloorOverlay(frameId,before,text,if(messageViewId==null)cardFrames(q.optJSONArray("frames")) else emptyList())
                                                }
                                                JSONObject()
                                            }else if(q.optString("kind") in setOf("registry.read","registry.write"))run{require(messageViewId==null||q.optString("kind")!="registry.write"){"楼层不可修改脚本树"};scriptRegistry(c,q,allowed("update"))} else {
                                                val run=latestRecords?:error("会话记录接口不可用");run(q)
                                            }
                                            reply.put("value",result)
                                        } catch(e:CancellationException){throw e}
                                        catch(e:Exception){reply.put("error",e.message ?: "记录修改失败")}
                                        if(browser===view)view.evaluateJavascript("update("+reply.toString()+")",null)
                                    }
                                }
                                "generate"->{
                                    val id=a.getInt("id")
                                    fun finish(value:Any?,error:String?){
                                        if(browser!==view)return
                                        val reply=JSONObject().put("kind","result").put("id",id).put("value",value).put("error",error)
                                        view.evaluateJavascript("update("+reply.toString()+")",null)
                                    }
                                    if(request!=null){finish(null,"已有模型请求进行中");continue}
                                    val control=ReplyControl();request=control
                                    generationId=a.optJSONObject("value")?.optString("generationId").orEmpty()
                                    modelScope.launch{
                                        try{
                                            val envelope=a.optJSONObject("value")
                                            val array=envelope?.getJSONArray("messages") ?: a.getJSONArray("value")
                                            val stream=envelope?.optBoolean("stream")==true
                                            val options=envelope?.optJSONObject("options")
                                            if(options!=null){
                                                require(array.length() in 1..100 && array.toString().toByteArray().size<=2_000_000){"脚本上下文过长"}
                                                val original=java.util.IdentityHashMap<ApiMessage,JSONObject>()
                                                val projected=(0 until array.length()).map{index->
                                                    val m=array.getJSONObject(index);val role=m.getString("role")
                                                    require(role in setOf("system","user","assistant"))
                                                    val parts=m.optJSONArray("content")
                                                    val text=if(parts==null)m.getString("content") else (0 until parts.length()).map{j->
                                                        val part=parts.getJSONObject(j)
                                                        when(part.getString("type")){
                                                            "text"->part.getString("text")
                                                            "image_url"->{val url=part.getJSONObject("image_url").getString("url");require(url.startsWith("https://")||url.startsWith("data:image/"));""}
                                                            else->error("未知多模态消息类型")
                                                        }
                                                    }.joinToString("\n")
                                                    ApiMessage(role,text).also{original[it]=m}
                                                }
                                                val assembled=ChatExtensionPrompts.assemble(roomKey,projected,envelope?.optJSONObject("layout")){before,after,expand->
                                                    val source=original[before]
                                                    val parts=source?.optJSONArray("content")
                                                    if(parts!=null){
                                                        val copy=JSONObject(source.toString())
                                                        val arrayParts=copy.getJSONArray("content")
                                                        for(i in 0 until arrayParts.length()){
                                                            val part=arrayParts.getJSONObject(i)
                                                            if(part.optString("type")=="text")part.put("text",expand(part.getString("text")))
                                                        }
                                                        original[after]=copy
                                                    }
                                                }
                                                val body=JSONArray(assembled.map{m->original[m] ?: JSONObject().put("role",m.role).put("content",m.content)})
                                                finish(generateExtensionCompletion(latestConfig,body,options,control),null)
                                                return@launch
                                            }
                                            require(array.length() in 1..100 && (0 until array.length()).sumOf{array.getJSONObject(it).getString("content").toByteArray().size}<=240000){"模型上下文过长或为空"}
                                            val messages=(0 until array.length()).map{index->array.getJSONObject(index).let{m->
                                                val role=m.getString("role");require(role in setOf("system","user","assistant"));ApiMessage(role,m.getString("content"))
                                            }}
                                            var previous=""
                                            val value=generateReply(latestConfig.copy(streaming=stream,chatPlugins=true),ChatExtensionPrompts.assemble(roomKey,messages,envelope?.optJSONObject("layout")),control){text->
                                                if(stream && text.startsWith(previous) && text.length>previous.length){
                                                    val delta=text.substring(previous.length);previous=text
                                                    withContext(Dispatchers.Main.immediate){
                                                        val progress=JSONObject().put("kind","progress").put("value",JSONObject().put("id",generationId).put("delta",delta))
                                                        if(browser===view)view.evaluateJavascript("update("+progress.toString()+")",null)
                                                    }
                                                }
                                            }
                                            finish(value,null)
                                        }catch(e:CancellationException){finish(null,"已停止生成");throw e}catch(e:Exception){finish(null,e.message ?: "模型请求失败")}
                                        finally{if(request===control)request=null}
                                    }
                                }
                                "event"->a.optJSONObject("value")?.let{evt->
                                    if(evt.opt("name") is String && evt.opt("args") is JSONArray && evt.toString().length<=64000){
                                        val event=JSONObject().put("kind","event").put("name",evt.getString("name")).put("args",evt.getJSONArray("args"))
                                        for((peer,peerRoom) in extensionPeers)if(peer!==view && peerRoom==roomKey)peer.evaluateJavascript("update("+event.toString()+")",null)
                                    }
                                }
                                "shared"->a.optJSONObject("value")?.let{v->val scope=v.optString("scope")
                                    if(scope in setOf("global","chat","character","message"))v.optJSONObject("data")?.let{value->
                                        val data=if(scope=="message"){
                                            val row=v.optString("row")
                                            if(JSONObject(latestContext).getJSONArray("rows").let{list->(0 until list.length()).none{list.getJSONObject(it).getString("id")==row}})return@let
                                            JSONObject(store(c).getString(sharedKey(scope),"{}") ?: "{}").put(row,value)
                                        }else value
                                        if(data.toString().length<=150000)store(c).edit().putString(sharedKey(scope),data.toString()).apply()
                                    }
                                }
                                "vars"->a.optJSONObject("value")?.toString()?.takeIf{it.length<=150000}?.let{store(c).edit().putString(varKey,it).apply()}
                                "draftEdit"->{
                                    val edit=a.getJSONObject("value")
                                    val before=edit.opt("before");val text=edit.opt("text")
                                    if(text is String && text.length<=8000 && before==readDraft())latestDraft(text)
                                    else view.evaluateJavascript("update("+JSONObject().put("kind","draft").put("value",readDraft())+")",null)
                                }
                                "draftSubmit"->(a.opt("value") as? String)?.takeIf{it==readDraft()}?.let(submitDraft)
                                "draft","send"->(a.opt("value") as? String)?.takeIf{it.length<=8000}?.let{if(a.getString("type")=="draft")latestDraft(it) else if(it.isNotBlank())latestSend(it)}
                            }
                        }catch(e:Exception){store(c).edit().putString("last-script-diagnostic","扩展动作失败 · "+e.message.orEmpty().take(300)).apply()}}
                }
            }
        }
        DisposableEffect(Unit){onDispose{nativeSlots.remove(frameId);clearScriptActions(frameId);displayedFloors.keys.filter{displayedFloors[it]?.frame==frameId}.forEach{displayedFloors.remove(it)};clearHooks();request?.stop();val view=browser;extensionPeers.remove(view);browser=null;owner?.release();owner=null}}
    }}}
}
