package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
private fun FlowChoice(label:String, value:String, options:Map<String,String>, select:(String)->Unit){
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick={expanded=true}){Text(label+" · "+options[value])}
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
            options.forEach{(key,name)->DropdownMenuItem(text={Text(name)},onClick={select(key);expanded=false})}
        }
    }
}

@Composable
internal fun WifiFileWorkflow(vm:ChatViewModel,room:String,file:String){
    var open by remember(room){mutableStateOf(false)}
    var draft by rememberSaveable(room,file){mutableStateOf("[]")}
    var op by rememberSaveable{mutableStateOf("snapshot")}
    var office by rememberSaveable{mutableStateOf("replace")}
    var first by rememberSaveable{mutableStateOf("")}
    var value by rememberSaveable{mutableStateOf("")}
    var extra by rememberSaveable{mutableStateOf("")}
    var template by rememberSaveable(room){mutableStateOf("")}
    var templateTitle by rememberSaveable(room){mutableStateOf("")}
    var templates by rememberSaveable(room){mutableStateOf(false)}
    var showExtra by remember{mutableStateOf(false)}
    var format by rememberSaveable{mutableStateOf("docx")}
    var tasks by remember(room){mutableStateOf(JSONArray())}
    var issue by remember(room){mutableStateOf("")}
    var busy by remember(room){mutableStateOf(false)}
    var revision by remember{mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    val options=mapOf("snapshot" to "保存快照","edit" to "替换文本","office" to "编辑 Office 文档","documentTool" to "Office 文档工具","analysis" to "分析正文","transcribe" to "转写音视频","skill" to "应用文档技能（Markdown）","export" to "导出文件")
    var tool by rememberSaveable{mutableStateOf("outline")}
    var rows by rememberSaveable{mutableStateOf("3")}
    var cols by rememberSaveable{mutableStateOf("3")}
    val nativeTools=mapOf("pdf" to "导出正文 PDF","outline" to "文档大纲","annotated" to "带标注的正文","stats" to "文档统计","issues" to "排版问题","validate" to "校验格式","forms" to "查看表单","table" to "Word 插入表格","sheet" to "Excel 添加工作表","slide" to "PowerPoint 添加幻灯片")
    val edits=mapOf("replace" to "跨格式替换正文","align" to "段落对齐","append" to "追加段落","section" to "插入章节","cell" to "修改单元格","formula" to "写入 Excel 公式","recalc" to "重算公式","chartTitle" to "图表标题","chartColor" to "系列颜色","chartValue" to "图表数据点","chartLegend" to "图例位置","chartLabels" to "数值标签")
    fun submit(action:String,args:JSONObject){
        if(busy)return
        busy=true;issue=""
        scope.launch{try{vm.askWifiAssistant(args.put("action",action).put("room",room));revision++}
            catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}finally{busy=false}}
    }
    LaunchedEffect(room,open,revision){
        if(!open)return@LaunchedEffect
        try{do{
            tasks=vm.askWifiAssistant(JSONObject().put("action","folder-flow-list").put("room",room)).getJSONArray("tasks")
            if((0 until tasks.length()).none{tasks.getJSONObject(it).optString("state") in setOf("running","pausing")})break
            delay(1600)
        }while(true)}catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}
    }
    TextButton(onClick={open=!open}){Text(if(open)"收起文件流程" else "文件流程与任务进度")}
    if(!open)return
    val steps=remember(draft){runCatching{JSONArray(draft)}.getOrElse{JSONArray()}}
    TaskPage("文件流程与任务进度",{open=false}){
        TextButton(onClick={templates=!templates}){Text("工作区流程插件")}
        if(templates){
            OutlinedTextField(template,{template=it},modifier=Modifier.fillMaxWidth(),label={Text("流程插件路径")},placeholder={Text("资料核对.flow.json")})
            TextButton(enabled=!busy&&template.isNotBlank()&&file.isNotBlank(),onClick={busy=true;scope.launch{
                try{draft=vm.askWifiAssistant(JSONObject().put("room",room).put("action","folder-flow-load-template").put("template",template.trim())).getJSONArray("steps").toString();issue=""}
                catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}finally{busy=false}
            }}){Text("载入并预览步骤")}
            OutlinedTextField(templateTitle,{templateTitle=it.take(60)},modifier=Modifier.fillMaxWidth(),label={Text("保存当前步骤为插件")})
            TextButton(enabled=!busy&&templateTitle.isNotBlank()&&steps.length()>0,onClick={busy=true;scope.launch{
                try{template=vm.askWifiAssistant(JSONObject().put("room",room).put("action","folder-flow-save-template").put("title",templateTitle).put("steps",steps)).getString("path");issue=""}
                catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}finally{busy=false}
            }}){Text("保存流程插件")}
        }
        if(file.isBlank())Text("先选一份工作区文件，再为它安排处理步骤。") else{
            FlowChoice("添加步骤",op,options){op=it}
            if(op=="office")FlowChoice("编辑方式",office,edits){office=it}
            if(op=="documentTool"){
                FlowChoice("文档操作",tool,nativeTools){tool=it}
                if(tool=="sheet")OutlinedTextField(value,{value=it.take(31)},modifier=Modifier.fillMaxWidth(),label={Text("工作表名称")})
                if(tool=="table"){
                    OutlinedTextField(rows,{rows=it},modifier=Modifier.fillMaxWidth(),label={Text("行数（1 到 150）")})
                    OutlinedTextField(cols,{cols=it},modifier=Modifier.fillMaxWidth(),label={Text("列数（1 到 40）")})
                }
            }
            if(op=="skill"||op=="edit"||op=="office"&&office in setOf("section","align","replace","cell","formula"))
                OutlinedTextField(first,{first=it},modifier=Modifier.fillMaxWidth(),label={Text(if(op=="skill")"技能文件的工作区相对路径" else if(op=="office"&&office in setOf("cell","formula"))"单元格地址" else if(op=="office"&&office=="section")"章节标题" else "查找内容")})
            if(op !in setOf("snapshot","export","documentTool"))OutlinedTextField(value,{value=it},modifier=Modifier.fillMaxWidth(),label={Text(when(op){"analysis"->"整理要求";"transcribe"->"转写模型";else->"新内容或参数"})})
            if(op=="export")FlowChoice("格式",format,listOf("docx","xlsx","csv","txt","md").associateWith{it}){format=it}
            if(op=="office"){
                TextButton(onClick={showExtra=!showExtra}){Text("更多编辑参数")}
                if(showExtra)OutlinedTextField(extra,{extra=it},modifier=Modifier.fillMaxWidth(),label={Text("工作表、图表或排版参数（JSON）")},placeholder={Text("""{"part":"Sheet1","recalc":true}""")})
            }

            TextButton(enabled=steps.length()<24,onClick={
                try{
                    val s=JSONObject().put("op",op)
                    when(op){
                        "edit"->{require(first.isNotBlank()){"请填写查找内容"};s.put("find",first).put("replace",value)}
                        "office"->{val e=JSONObject().put("op",office).put("find",first).put("value",value).put("cell",first.ifBlank{"A1"}).put("align",value.ifBlank{"center"})
                            if(extra.isNotBlank()){val o=JSONObject(extra);o.keys().forEach{e.put(it,o.get(it))}};s.put("edit",e)}
                        "skill"->{require(first.isNotBlank()){"请输入技能文件路径"};s.put("skillPath",first.trim()).put("question",value.ifBlank{"按所选技能整理这份文件"})}
                        "analysis"->s.put("question",value.ifBlank{"整理重点并标明来源"})
                        "transcribe"->s.put("model",value.ifBlank{"whisper-1"})
                        "documentTool"->{s.put("tool",tool);if(tool=="sheet")s.put("value",value.trim());if(tool=="table")s.put("rows",requireNotNull(rows.toIntOrNull()?.takeIf{it in 1..200}){"行数须在 1–200 之间"}).put("cols",requireNotNull(cols.toIntOrNull()?.takeIf{it in 1..50}){"列数须在 1–50 之间"})}
                        "export"->s.put("format",format)
                    }
                    draft=steps.put(s).toString();first="";value="";extra="";issue=""
                }catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}
            }){Text("加入该步骤")}
            for(i in 0 until steps.length()){
                val s=steps.getJSONObject(i)
                Row{Text((i+1).toString()+". "+(nativeTools[s.optString("tool")]?:edits[s.optJSONObject("edit")?.optString("op")]?:options[s.optString("op")]),Modifier.weight(1f))
                    if(i>0)TextButton(onClick={val prev=steps.get(i-1);steps.put(i-1,s).put(i,prev);draft=steps.toString()}){Text("上移")}
                    TextButton(onClick={steps.remove(i);draft=steps.toString()}){Text("移除")}}
            }
            OutlinedButton(enabled=!busy&&steps.length()>0,onClick={submit("folder-flow",JSONObject().put("path",file).put("steps",steps))}){Text("开始流程")}
        }
        for(i in 0 until tasks.length()){
            val t=tasks.getJSONObject(i);val state=t.optString("state")
            Text(t.optString("name",t.optString("path"))+" · "+t.optInt("done")+" / "+t.optInt("total"))
            val title=when(state){"done"->"已完成";"paused"->"已暂停";"pausing"->"本步骤完成后暂停";"failed"->"待重试";"running"->"运行中";else->"待运行"}
            Text(title+" "+t.optString("detail"))
            if(file.isNotBlank())TextButton(enabled=!busy,onClick={if(busy)return@TextButton;busy=true;scope.launch{try{
                draft=vm.askWifiAssistant(JSONObject().put("action","folder-flow-plan").put("room",room).put("job",t.getString("job"))).getJSONArray("steps").toString()
            }catch(e:CancellationException){throw e}catch(e:Exception){issue=e.message?.takeIf{it.isNotBlank()}?:"处理文件流程失败"}finally{busy=false}}}){Text("套用这些步骤")}
            if(state=="running")TextButton(enabled=!busy,onClick={submit("folder-flow-pause",JSONObject().put("job",t.getString("job")))}){Text("暂停")}
            if(state in setOf("paused","failed","ready"))TextButton(enabled=!busy,onClick={submit("folder-flow-resume",JSONObject().put("job",t.getString("job")))}){Text("继续流程")}
        }
        TextButton(onClick={revision++}){Text("刷新流程记录")}
        if(issue.isNotBlank())Text(issue,color=MaterialTheme.colorScheme.error)
    }
}
