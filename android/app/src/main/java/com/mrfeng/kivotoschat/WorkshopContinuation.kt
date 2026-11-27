package com.mrfeng.kivotoschat

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal fun continuationInputs(data:JSONObject,includeOriginal:Boolean,selected:Set<Int>):List<Pair<String,String>> {
    val rows=mutableListOf<Pair<String,String>>()
    if(includeOriginal)data.optJSONArray("inputs")?.let{a->for(i in 0 until a.length()){val f=a.getJSONObject(i);rows+=f.getString("name") to f.getString("text")}}
    val artifacts=data.optJSONArray("artifacts")
    for(i in selected.sorted()){require(artifacts!=null && i in 0 until artifacts.length());val f=artifacts.getJSONObject(i);rows+=f.getString("name") to f.getString("text")}
    mobileInputRows(rows)
    require(rows.map{it.first}.toSet().size==rows.size){"原输入与产物有同名文件；请取消一组后再选。"}
    return rows
}

@Composable internal fun WorkshopContinuationDialog(data:JSONObject,ownerName:String,close:()->Unit,prepared:(String,List<Pair<String,String>>)->Unit){
    var goal by remember(data){mutableStateOf(data.optString("prompt"))}
    var original by remember(data){mutableStateOf(true)}
    var selected by remember(data){mutableStateOf(emptySet<Int>())}
    var error by remember(data){mutableStateOf("")}
    AlertDialog(onDismissRequest=close,title={Text("核对继续制作的输入")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState())){
        Text("新结果将进入会话：$ownerName。这里只准备新任务草稿，原任务与文件保留。图片不会作为Python输入，当前可选择文本产物。")
        OutlinedTextField(goal,{goal=it;error=""},label={Text("完整要求：可修改为本次要做的事")},minLines=3)
        Row{Checkbox(original,{original=it;error=""});Text("带入原输入（${data.optJSONArray("inputs")?.length() ?: 0}份）")}
        data.optJSONArray("inputs")?.let{a->for(i in 0 until a.length())Text(a.getJSONObject(i).getString("name"))}
        Text("可选的已生成文本产物：")
        data.optJSONArray("artifacts")?.let{a->for(i in 0 until a.length()){val f=a.getJSONObject(i)
            Row{Checkbox(i in selected,{checked->selected=if(checked)selected+i else selected-i;error=""});Text(f.getString("name"))}
            Text(f.getString("text").take(240),style=MaterialTheme.typography.bodySmall)
        }}
        Text("最多5份、合计6000字；下一页还可编辑和移除，确认创建后才会发送给所选模型。")
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }},confirmButton={TextButton(onClick={try{require(goal.trim().length in 1..1600){"要求需为1至1600字。"};prepared(goal.trim(),continuationInputs(data,original,selected))}catch(e:Exception){error=e.message.orEmpty()}}){Text("准备草稿，再确认执行")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
