package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class CardSnapshot(val name:String,val persona:String,val greeting:String,val sourceJson:String,
    val preferences:RolePreferences,val savedAt:Long=System.currentTimeMillis())
internal fun cardSnapshot(c:Conversation)=CardSnapshot(c.name,c.persona,c.greeting,c.sourceCardJson,c.rolePreferences)
internal fun sameCardConfiguration(c:Conversation,s:CardSnapshot)=c.name==s.name && c.persona==s.persona && c.greeting==s.greeting && c.sourceCardJson==s.sourceJson && c.rolePreferences==s.preferences
internal fun validateCardSnapshot(s:CardSnapshot) {
    require(s.name.isNotBlank() && s.name.length<=100 && s.persona.length<=30000 && s.greeting.length<=8000)
    require(s.savedAt in 0..253402300799999L)
    validateRolePreferences(s.preferences)
    if(s.sourceJson.isNotBlank())parseCharacterCard(s.sourceJson)
}
internal fun cardSnapshotJson(s:CardSnapshot):JSONObject {
    validateCardSnapshot(s)
    return JSONObject().put("name",s.name).put("persona",s.persona).put("greeting",s.greeting).put("sourceJson",s.sourceJson)
        .put("rolePreferences",rolePreferencesJson(s.preferences)).put("savedAt",s.savedAt)
}
internal fun previousCardFromJson(root:JSONObject):CardSnapshot? {
    if(!root.has("previousCard") || root.isNull("previousCard"))return null
    val o=root.getJSONObject("previousCard")
    for(key in listOf("name","persona","greeting","sourceJson"))require(o.get(key) is String)
    return CardSnapshot(o.getString("name"),o.getString("persona"),o.getString("greeting"),o.getString("sourceJson"),rolePreferencesFromConversation(o),o.getLong("savedAt")).also(::validateCardSnapshot)
}
internal fun replaceCharacterCard(c:Conversation,card:CharacterCard,name:String,persona:String,greeting:String,clearExamples:Boolean):Conversation {
    require(c.members.isEmpty()) { "请在单人角色中更换角色卡。" }
    val saved=cardSnapshot(c).also(::validateCardSnapshot)
    require(name.isNotBlank() && name.length<=100 && persona.length<=30000 && greeting.length<=8000) { "角色字段超过长度限制。" }
    parseCharacterCard(card.sourceJson)
    return c.copy(name=name.trim(),persona=persona.trim(),greeting=greeting.trim(),sourceCardJson=card.sourceJson,previousCard=saved,
        rolePreferences=if(clearExamples)c.rolePreferences.copy(examples="") else c.rolePreferences)
}
internal fun restorePreviousCard(c:Conversation,restorePreferences:Boolean):Conversation {
    require(c.members.isEmpty()) { "请在单人角色中恢复角色卡。" }
    val old=c.previousCard ?: error("没有可恢复的上一版角色卡。")
    validateCardSnapshot(old)
    return c.copy(name=old.name,persona=old.persona,greeting=old.greeting,sourceCardJson=old.sourceJson,
        rolePreferences=if(restorePreferences)old.preferences else c.rolePreferences,previousCard=cardSnapshot(c))
}
internal data class CardReplacement(val owner:String,val expected:CardSnapshot,val card:CharacterCard)

@Composable
private fun CardText(text:String) {
    var full by remember(text){mutableStateOf(false)}
    Text(if(text.isBlank())"（空）" else if(full)text else text.take(500))
    if(text.length>500)TextButton(onClick={full=!full}){Text(if(full)"收起" else "展开全文（${text.length}字）")}
}

@Composable
internal fun CardUpgradeDialog(vm:ChatViewModel,pending:CardReplacement) {
    val card=pending.card
    var name by remember(pending){mutableStateOf(card.name)}
    var persona by remember(pending){mutableStateOf(card.persona)}
    var greeting by remember(pending){mutableStateOf(card.greeting)}
    var clearExamples by remember(pending){mutableStateOf(false)}
    var notice by remember(pending){mutableStateOf("")}
    AlertDialog(onDismissRequest=vm::dismissReplacementCard,title={Text("更换${pending.expected.name}的角色卡")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("更新同一个角色，保留聊天、记忆、摘要、剧情、任务、头像和连接设置。新开场白只作为配置保存，不重发；自动保留一份上一版卡，可恢复。")
        Text("原角色设定：",style=MaterialTheme.typography.labelMedium);CardText(pending.expected.persona)
        OutlinedTextField(name,{name=it.take(100)},label={Text("新角色名称")},singleLine=true,enabled=!vm.busy,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(persona,{persona=it.take(30000)},label={Text("新角色设定")},minLines=4,maxLines=8,enabled=!vm.busy,modifier=Modifier.fillMaxWidth())
        CardGreetingPicker(card,name,!vm.busy){greeting=it}
        OutlinedTextField(greeting,{greeting=it.take(8000)},label={Text("新开场白配置")},minLines=2,maxLines=5,enabled=!vm.busy,modifier=Modifier.fillMaxWidth())
        Text("${card.version} · PNG仅导入卡片文本；头像保持当前设置。")
        card.limitations.forEach {Text(it,style=MaterialTheme.typography.bodySmall)}
        Text("当前已应用的语气示例：");CardText(pending.expected.preferences.examples)
        ToolToggle("同时清空本会话旧语气示例",clearExamples,{clearExamples=it},!vm.busy,checkbox=true)
        Text("其他相处偏好仍保留。角色卡和旧示例若表达矛盾，可先清空示例，再从库里重新挑选。库中的示例记录不删除。")
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy && name.isNotBlank(),onClick={vm.confirmCardReplacement(pending,name,persona,greeting,clearExamples){_,msg->notice=msg}}){Text("确认更换并同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick=vm::dismissReplacementCard){Text("取消")}})
}

@Composable
internal fun RestoreCardDialog(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner};val old=c?.previousCard
    var prefs by remember(owner){mutableStateOf(false)};var notice by remember(owner){mutableStateOf("")}
    val expected=remember(owner){c?.let(::cardSnapshot)}
    AlertDialog(onDismissRequest={if(!vm.busy)close()},title={Text("恢复上一版角色卡")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(old==null)Text("当前没有上一版卡片记录。") else {
            Text("上一版名称：${old.name}");CardText(old.persona);Text("开场白配置：");CardText(old.greeting)
            ToolToggle("同时恢复当时的相处偏好",prefs,{prefs=it},!vm.busy,checkbox=true)
            if(prefs){Text("当时称呼：${old.preferences.address}");CardText(old.preferences.style+"\n"+old.preferences.relationship+"\n"+old.preferences.examples);Text("回复长度：${old.preferences.replyLength}；记忆来源：${roleMemoryScopeLabel(old.preferences.memoryScope)}")}
            Text("只恢复配置，不删除历史，不重发开场白。当前卡会成为新的上一版记录。")
        }
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!vm.busy && old!=null && expected!=null,onClick={vm.restoreCard(owner,expected!!,prefs){ok,msg->notice=msg;if(ok)close()}}){Text("确认恢复并同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick=close){Text("取消")}})
}
