package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

internal fun qqStickerReviewStart(route:JSONObject,revision:Int,requestId:String):JSONObject {
    require(revision>0 && Regex("[a-zA-Z0-9-]{16,64}").matches(requestId))
    return JSONObject().put("action","sticker-review-start").put("routeId",route.getString("id"))
        .put("revision",revision).put("requestId",requestId).put("confirmPaid",true)
}
internal fun qqStickerReviewDecision(route:JSONObject,state:JSONObject,item:JSONObject,accept:Boolean,enableForUse:Boolean=false):JSONObject {
    require(state.getString("routeId")==route.getString("id") && state.getString("batchId").isNotBlank())
    require(item.getString("state")=="proposed" && Regex("[a-f0-9]{64}").matches(item.getString("id")))
    return JSONObject().put("action",if(accept)"sticker-review-accept" else "sticker-review-reject")
        .put("routeId",route.getString("id")).put("batchId",state.getString("batchId")).put("stickerId",item.getString("id")).put("enableForUse",accept && enableForUse)
}
internal fun qqStickerReviewLabel(state:String)=when(state) {
    "queued"->"排队待分析";"processing"->"AI正在分析";"proposed"->"等待你确认"
    "accepted"->"已确认并应用";"rejected"->"已否定，保留原用途";"stale"->"资料已变化，未应用"
    "cancelled"->"已停止分析";"failed"->"分析未完成，原素材未改";else->"尚未读取"
}

@Composable
internal fun QqStickerReviewPanel(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id")
    var confirm by remember {mutableStateOf(false)}
    var selected by remember {mutableStateOf<String?>(null)}
    var showReviewed by remember {mutableStateOf(false)}
    var requestId by remember {mutableStateOf(java.util.UUID.randomUUID().toString())}
    fun refresh()=vm.messagingAction(JSONObject().put("action","sticker-review-list").put("routeId",id))
    LaunchedEffect(id) {
        refresh()
        while(true) {delay(5000);if(!vm.busy && (vm.currentStickerReview(id)?.optInt("pending") ?: 0)>0)refresh()}
    }
    val state=vm.currentStickerReview(id);val array=state?.optJSONArray("items")
    val items=if(array==null)emptyList() else (0 until array.length()).map {array.getJSONObject(it)}
    val pending=items.count {it.optString("state") in setOf("queued","processing")}
    val proposed=items.count {it.optString("state")=="proposed"}
    val visible=if(showReviewed)items else items.filter {it.optString("state")=="proposed"}
    val item=visible.firstOrNull {it.optString("id")==selected} ?: visible.firstOrNull();val index=visible.indexOf(item)
    TaskPage("表情包AI建议 · 逐张审核",close) {
        Text("${if(route.optString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}")
        Text("只有点“确认应用”才改这张的情绪、用途、关键词与图中文字；名称与原图不变。未确认或否定的保留原值。未启用素材可在确认时选择同时启用。")
        Text(vm.messagingNotice)
        OutlinedButton(enabled=!vm.busy && pending==0 && (proposed==0 || state?.optBoolean("cancelled")==true),onClick={confirm=true}){Text("为所有素材生成一批AI建议")}
        Row {
            TextButton(enabled=!vm.busy,onClick={refresh()}){Text("刷新进度")}
            if((pending>0 || proposed>0) && state?.optBoolean("cancelled")!=true)TextButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","sticker-review-cancel").put("routeId",id).put("batchId",state!!.getString("batchId")))}){Text("结束本批分析")}
        }
        Text("共${items.size}张 · 分析中$pending · 待确认$proposed · 已应用${items.count {it.optString("state")=="accepted"}} · 否定${items.count {it.optString("state")=="rejected"}} · 失败${items.count {it.optString("state")=="failed"}}")
        if(pending>0)Text("每5秒读取进度，可边分析边审核。离开页面后服务器仍继续；停止不能撤回已经开始的API请求与费用。")
        Row {FilterChip(selected=!showReviewed,onClick={showReviewed=false;selected=null},label={Text("待审核")});Spacer(Modifier.width(8.dp));FilterChip(selected=showReviewed,onClick={showReviewed=true;selected=null},label={Text("全部与失败项")})}
        if(item==null)Text(if(pending>0)"等待分析结果…" else if(items.isEmpty())"尚无分析批次。" else "没有待审核项，可查看全部结果或发起新一批。")
        else {
            val original=item.getJSONObject("original");val proposal=item.optJSONObject("proposal") ?: JSONObject()
            var enableForUse by remember(item.optString("id")){mutableStateOf(original.optInt("enabled")==0 && original.optString("mood")=="unclassified")}
            Text("第${index+1}/${visible.size}张 · ${qqStickerReviewLabel(item.optString("state"))}",style=MaterialTheme.typography.titleMedium)
            QqLibraryThumbnail(vm.cloudConfig,id,item.getString("id"),original.optString("label"))
            Text(original.optString("label"))
            fun mood(code:String)=qqMoodLabels.firstOrNull {it.first==code}?.second ?: code
            Text("原情绪：${mood(original.optString("mood"))}");Text("原用途：${original.optString("caption").ifBlank {"未填写"}}")
            if(proposal.length()>0) {
                HorizontalDivider();Text("AI建议情绪：${mood(proposal.optString("mood"))}")
                SelectionContainer {Text("AI建议用途：${proposal.optString("caption")}")}
                Text("关键词：${proposal.optJSONArray("tags") ?: "[]"}")
                if(proposal.optString("visible_text").isNotBlank())Text("图中文字：${proposal.optString("visible_text")}")
            }
            if(item.optString("error").isNotBlank())Text(item.getString("error"))
            if(item.optString("state")=="proposed" && original.optInt("enabled")==0)ToolToggle("确认时同时启用，供她自动选图",enableForUse,{enableForUse=it},!vm.busy,checkbox=true)
            if(item.optString("state")=="proposed" && state!=null)Row {
                Button(enabled=!vm.busy,onClick={vm.messagingAction(qqStickerReviewDecision(route,state,item,true,enableForUse)){if(it)selected=null}}){Text(if(enableForUse)"确认应用并启用" else "确认应用")}
                Spacer(Modifier.width(8.dp))
                OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(qqStickerReviewDecision(route,state,item,false)){if(it)selected=null}}){Text("否定，保留原样")}
            }
            Row {TextButton(enabled=index>0,onClick={selected=visible[index-1].getString("id")}){Text("上一张")};TextButton(enabled=index+1<visible.size,onClick={selected=visible[index+1].getString("id")}){Text("下一张")}}
        }
    }
    if(confirm)AlertDialog(onDismissRequest={if(!vm.busy)confirm=false},title={Text("付费分析本绑定全部表情包？")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("会把当前QQ绑定素材库的图片发送到现有DeepSeek官方API（api.deepseek.com），由Flash识图模型逐张分析。每张最多一次付费尝试，一批最多32张，计入此绑定每日模型尝试上限；不发送QQ聊天消息。")
        Text("图片可能包含私人内容。每张建议单独确认才应用，不修改原图；启用也以你在单张审核时的勾选为准。已有未确认建议会先继续审核；主动停止过的批次会由新批次替代。")
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={
        val rows=vm.trustedMessagingState()?.optJSONArray("routes")
        val latest=rows?.let {(0 until it.length()).map {i->it.getJSONObject(i)}.firstOrNull {it.optString("id")==id}} ?: route
        vm.messagingAction(qqStickerReviewStart(route,latest.getInt("revision"),requestId)){if(it){confirm=false;requestId=java.util.UUID.randomUUID().toString();selected=null}}
    }){Text("同意图片外发与费用，生成建议")}},dismissButton={TextButton(enabled=!vm.busy,onClick={confirm=false}){Text("取消")}})
}
