package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject

internal data class CharacterCard(
    val name: String,
    val persona: String,
    val greeting: String,
    val sourceJson: String,
    val version: String,
    val notes: String,
    val limitations: List<String>,
    val alternateGreetings: List<String> = emptyList()
)

internal fun parseCharacterCard(json: String): CharacterCard {
    require(json.toByteArray(Charsets.UTF_8).size <= MAX_CARD_JSON_BYTES) { "角色卡 JSON 不能超过 1 MB。" }
    checkJsonDepth(json)
    val root = JSONObject(json.trim().removePrefix("\uFEFF"))
    val spec = root.optString("spec", "")
    require(spec in setOf("", "chara_card_v2", "chara_card_v3")) { "暂不支持这种角色卡格式。" }
    val data = if (spec.isEmpty()) root else root.getJSONObject("data")
    fun field(key: String): String {
        val value = data.opt(key)
        if (value == null || value == JSONObject.NULL) return ""
        require(value is String) { "角色卡字段 $key 必须是文本。" }
        return value.trim()
    }
    val name = field("name")
    require(name.isNotBlank() && name.length <= 100) { "角色名称必须为 1–100 个字符。" }
    val description = field("description")
    val personality = field("personality")
    val scenario = field("scenario")
    val example = field("mes_example")
    val parts = listOf("角色描述" to description, "性格" to personality, "场景" to scenario, "对话示例" to example).filter { it.second.isNotBlank() }
    val persona = if (parts.size == 1 && parts.first().first == "角色描述") description
        else parts.joinToString("\n\n") { "【${it.first}】\n${it.second}" }
    require(persona.length <= 30000) { "角色设定过长，请精简到 30000 字符以内。" }
    val greeting = field("first_mes")
    require(greeting.length <= 8000) { "开场白过长，请精简到 8000 字符以内。" }
    require(listOf("description", "personality", "scenario", "mes_example", "first_mes").any { data.has(it) }) { "文件没有角色卡字段，无法作为角色卡导入。" }
    val limitations = mutableListOf<String>()
    if (data.has("character_book")) limitations.add("包含世界书：可在世界书管理中读取、审阅并启用基础兼容条目。高级触发特性不执行，原字段保留。")
    if (field("system_prompt").isNotBlank() || field("post_history_instructions").isNotBlank()) limitations.add("包含自定义系统提示：本版保留原字段，聊天仍使用应用的提示规则。")
    val alternate = data.optJSONArray("alternate_greetings")
    val alternateGreetings = (0 until (alternate?.length() ?: 0)).asSequence()
        .mapNotNull { alternate?.opt(it) as? String }
        .map { it.trim() }
        .filter { it.isNotBlank() && it.length <= 8000 && it != greeting }
        .distinct()
        .take(32)
        .toList()
    if (spec == "chara_card_v3") limitations.add("V3 按核心文本字段导入，资源包、多语言和扩展功能暂不执行。")
    return CharacterCard(name, persona, greeting, root.toString(), if (spec.isEmpty()) "V1" else if (spec.endsWith("v3")) "V3（核心文本）" else "V2",
        field("creator_notes").take(6000), limitations, alternateGreetings)
}

internal fun renderCardText(text: String, characterName: String, userName: String = "老师"): String =
    Regex("\\{\\{(char|user)\\}\\}", RegexOption.IGNORE_CASE).replace(text) {
        if (it.groupValues[1].equals("char", true)) characterName else userName
    }

/** Export only character configuration. Never serialize a conversation or API settings. */
internal fun exportCharacterCard(name: String, persona: String, greeting: String, sourceJson: String, signature:String?=null): String {
    require(name.isNotBlank() && name.length <= 100 && persona.length <= 30000 && greeting.length <= 8000) { "角色字段超过导出限制，请先精简。" }
    val source = if (sourceJson.isBlank()) null else parseCharacterCard(sourceJson)
    val root = if (source == null) JSONObject().put("spec", "chara_card_v2").put("spec_version", "2.0").put("data", JSONObject())
        else JSONObject(source.sourceJson)
    val data = if (root.has("spec")) root.getJSONObject("data") else root
    listOf("description", "personality", "scenario", "mes_example", "first_mes").forEach { if (!data.has(it)) data.put(it, "") }
    if(signature!=null)data.put("extensions",(data.optJSONObject("extensions")?:JSONObject()).put("signature",signature))
    data.put("name", name).put("first_mes", greeting)
    // Keep structured fields when untouched. Edited combined persona replaces only core text.
    if (source == null || source.persona != persona) {
        data.put("description", persona).put("personality", "").put("scenario", "").put("mes_example", "")
    }
    if (root.optString("spec") == "chara_card_v2") {
        listOf("creator_notes", "system_prompt", "post_history_instructions", "creator", "character_version").forEach { if (!data.has(it)) data.put(it, "") }
        listOf("alternate_greetings", "tags").forEach { if (!data.has(it)) data.put(it, JSONArray()) }
        if (!data.has("extensions")) data.put("extensions", JSONObject())
    }
    val output = root.toString(2)
    require(output.toByteArray(Charsets.UTF_8).size <= MAX_CARD_JSON_BYTES) { "导出内容超过 1 MB。" }
    return output
}
