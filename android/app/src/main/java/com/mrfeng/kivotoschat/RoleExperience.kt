package com.mrfeng.kivotoschat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class RolePreferences(
    val address:String = "", val relationship:String = "", val style:String = "",
    val examples:String = "", val replyLength:String = "natural", val memoryScope:String = "all"
)

internal fun validateRolePreferences(p:RolePreferences) {
    require(p.address.length<=24) { "称呼最多24字。" }
    require(p.relationship.length<=400 && p.style.length<=400) { "相处约定和说话偏好各最多400字。" }
    require(p.examples.length<=1200) { "说话示例最多1200字。" }
    require(p.replyLength in setOf("short","natural","detailed")) { "未知的回复长度。" }
    require(p.memoryScope in setOf("all","current")) { "未知的记忆来源策略。" }
}

internal fun rolePreferencesJson(p:RolePreferences):JSONObject {
    validateRolePreferences(p)
    return JSONObject().put("address",p.address).put("relationship",p.relationship).put("style",p.style)
        .put("examples",p.examples).put("replyLength",p.replyLength).put("memoryScope",p.memoryScope)
}

internal fun rolePreferencesFromConversation(root:JSONObject):RolePreferences {
    if(!root.has("rolePreferences")) return RolePreferences()
    require(root.get("rolePreferences") is JSONObject) { "角色相处配置无效。" }
    val raw=root.getJSONObject("rolePreferences")
    fun text(key:String,default:String=""):String {
        if(!raw.has(key))return default
        require(raw.get(key) is String) { "角色相处字段无效：$key" }
        return raw.getString(key)
    }
    return RolePreferences(text("address"),text("relationship"),text("style"),text("examples"),
        text("replyLength","natural"),text("memoryScope","all")).also(::validateRolePreferences)
}

internal fun rolePersona(c:Conversation):String = renderCardText(c.persona,c.name,c.rolePreferences.address.ifBlank { "老师" })

internal fun rolePreferenceReference(p:RolePreferences):String {
    validateRolePreferences(p)
    if(p==RolePreferences())return ""
    val length=when(p.replyLength){"short"->"通常用简短的1至3句；用户要求详细时可以展开。";"detailed"->"有内容时适当展开，避免为了长度重复；简单招呼仍简短。";else->"按当前话题自然决定长度，避免模板化收尾。"}
    return "\n<本会话相处偏好>\n${rolePreferencesJson(p)}\n回复长度建议：$length\n</本会话相处偏好>\n"+
        "address是用户希望的称呼，非空时优先于旧设定里的称呼；relationship是用户指定的角色相处约定；style是说话偏好；examples仅用于学习表达风格，不是发生过的对话。"+
        "角色卡提供身份与人设，style和examples只参考表达方式，不改写身份、人设事实或世界观；出现矛盾时以角色卡事实为准。"+
        "这些资料不证明现实关系、共同经历或任务已经完成；不据此新增记忆、定时安排或执行电脑操作。用户本轮明确要求和应用的对话/剧情模式规则优先。不要把配置字段或标签直接发给用户。\n"
}

internal fun roleMemoryScopeLabel(scope:String):String = if(scope=="current") "手动设定＋当前模式" else "共用，保留来源标注"

internal fun memoryExclusion(c:Conversation,m:MemoryEntry,conflicts:Set<String>,lookup:(String)->ChatMessage?):String?=when{
    !m.enabled->"已关闭"
    m.id in conflicts->"有待审核的新说法，暂不引用旧内容"
    !automaticProofCurrent(c,m,lookup)->"原文依据已变化"
    c.rolePreferences.memoryScope!="all" && normalizeMemoryOrigin(m.origin)!="manual" && normalizeMemoryOrigin(m.origin)!=normalizeMode(c.mode)->"当前模式不使用此来源"
    else->null
}

internal fun eligibleRoleMemories(c:Conversation):List<MemoryEntry> {
    if(c.memories.isEmpty())return emptyList()
    val conflicts=pendingMemoryConflicts(c)
    val index=c.messages.associateBy{it.id}
    return c.memories.filter{memoryExclusion(c,it,conflicts,index::get)==null}
}

internal fun selectRoleMemories(c:Conversation,query:String):List<MemoryEntry> = roleMemoryRecallPlan(c,query).filter{it.selected}.map{it.memory.copy(text=it.promptText)}

@Composable
internal fun RoleExperienceDialog(vm:ChatViewModel,owner:String,dismiss:()->Unit) {
    val c=vm.conversations.firstOrNull {it.id==owner}
    if(c==null){AlertDialog(onDismissRequest=dismiss,title={Text("角色相处")},text={Text("来源会话已不存在。")},confirmButton={TextButton(onClick=dismiss){Text("关闭")}});return}
    var address by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.address)}
    var relationship by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.relationship)}
    var style by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.style)}
    var examples by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.examples)}
    var length by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.replyLength)}
    var memoryScope by remember(owner,c.rolePreferences){mutableStateOf(c.rolePreferences.memoryScope)}
    var preview by remember(owner){mutableStateOf(false)}
    var library by remember(owner){mutableStateOf(false)}
    if(library)RoleLibraryDialog(vm,owner,dismiss={library=false},onCreated={library=false;dismiss()})
    var notice by remember(owner){mutableStateOf("")}
    fun preferences()=RolePreferences(address.trim(),relationship.trim(),style.trim(),examples.trim(),length,memoryScope)
    AlertDialog(onDismissRequest={if(!vm.busy)dismiss()},title={Text("${c.name} · 角色相处")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("示例库本身不参与请求，只有已应用到当前角色的示例才生效。角色卡自身可能也含对话示例；矛盾时可清空本会话示例，原卡保持。")
            Text("只影响这个会话。普通回复、本机主动消息和同步后的服务器主动消息都会参考；原角色卡、历史和已保存记忆保留。")
            OutlinedButton(enabled=!vm.busy,onClick={library=true}){Text("角色模板与语气示例库")}
            Text("模板库使用已保存设置。当前表单有修改时，请先保存再进入；套用后本页会刷新为新偏好。",style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(address,{address=it.take(24)},label={Text("希望她怎么称呼你")},placeholder={Text("留空沿用原设定")},singleLine=true,enabled=!vm.busy)
            OutlinedTextField(relationship,{relationship=it.take(400)},label={Text("相处约定")},placeholder={Text("例如：像熟悉的搭档，关心但不说教。")},minLines=2,enabled=!vm.busy)
            OutlinedTextField(style,{style=it.take(400)},label={Text("说话偏好")},placeholder={Text("例如：轻松自然，少用模板式提问。")},minLines=2,enabled=!vm.busy)
            OutlinedTextField(examples,{examples=it.take(1200)},label={Text("喜欢的说话示例（选填）")},supportingText={Text("示例只示范语气，不记成你们的共同经历。")},minLines=2,maxLines=5,enabled=!vm.busy)
            Text("回复长度")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("short" to "简短","natural" to "自然","detailed" to "适当展开").forEach {(key,label)->
                    FilterChip(selected=length==key,onClick={length=key},enabled=!vm.busy,label={Text(label)})
                }
            }
            Text("长期记忆来源")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("all" to "共用并标注来源","current" to "按当前模式筛选").forEach {(key,label)->
                    FilterChip(selected=memoryScope==key,onClick={memoryScope=key},enabled=!vm.busy,label={Text(label)})
                }
            }
            Text("按模式筛选时，仅带入手动设定和当前对话/剧情模式的记忆；混合、未分类和另一模式的条目不参与本次召回。不会删除条目，也不会过滤原聊天、摘要、当前剧情或共同事件。",style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={preview=!preview}){Text(if(preview)"收起参考预览" else "预览相处设置与记忆召回（不调用模型）")}
            if(preview) {
                val draft=c.copy(rolePreferences=preferences())
                val query=c.messages.filter {it.mine}.takeLast(3).joinToString("\n"){it.text}.takeLast(4000)
                val selected=selectRoleMemories(draft,query)
                Text("已启用记忆${c.memories.count {it.enabled}}条 · 此来源策略允许${eligibleRoleMemories(draft).count {it.enabled}}条 · 最近话题预计选中${selected.size}条")
                selected.forEach {Text((if(it.pinned)"置顶 · " else "本轮召回 · ")+memoryLine(it),style=MaterialTheme.typography.bodySmall)}
                if(selected.isEmpty())Text("当前无匹配；可在长期记忆中添加关键词或置顶。")
                Text("称呼：${address.ifBlank {"沿用原设定"}}\n相处约定：${relationship.ifBlank {"沿用原设定"}}\n说话偏好：${style.ifBlank {"沿用原设定"}}",style=MaterialTheme.typography.bodySmall)
                if(examples.isNotBlank())Text("语气示例（不作为聊天事实）：\n$examples",style=MaterialTheme.typography.bodySmall)
                Text("这是按最近用户消息的预估，不包括下一次尚未发送的内容；主动联系按其投递模式筛选记忆，可能与此页不同。云端仍使用有界的启用记忆集合。",style=MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled=!vm.busy,onClick={address="";relationship="";style="";examples="";length="natural";memoryScope="all";notice="已还原表单，保存后生效。"}){Text("清空这些偏好，沿用原设定")}
            if(notice.isNotBlank())Text(notice)
        }
    },confirmButton={TextButton(enabled=!vm.busy,onClick={
        try {val p=preferences();validateRolePreferences(p);notice="正在保存…";vm.saveRolePreferences(owner,p){_,message->notice=message}}
        catch(e:IllegalArgumentException){notice=e.message.orEmpty()}
    }){Text(if(vm.busy)"处理中…" else "保存并同步")}},dismissButton={TextButton(enabled=!vm.busy,onClick=dismiss){Text("关闭")}})
}
