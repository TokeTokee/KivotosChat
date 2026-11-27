package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class WorldBookTest {
    private fun e(id:String="a",content:String="咖啡馆是虚构地点")=WorldEntry(id,title="咖啡馆",content=content,keys=listOf("咖啡"))
    private fun c(entries:List<WorldEntry>,enabled:Boolean=true,mode:String="dialogue")=Conversation(name="角色",persona="设定",mode=mode,worldBook=WorldBook(enabled=enabled,entries=entries))
    private fun rejects(f:()->Unit){try{f();fail("invalid input accepted")}catch(_:Exception){}}
    private fun raw(vararg entries:JSONObject)=JSONObject().put("entries",JSONArray(entries.toList())).toString()

    @Test fun oldConversationsDefaultToNoWorldbookAndRoundTripPreservesIt() {
        val old=Conversation(name="旧角色",persona="设定")
        assertTrue(old.worldBook.enabled);assertEquals("",worldBookReference(old))
        val chat=c(listOf(e()))
        assertEquals(chat,conversationsFromJson(conversationsToJson(listOf(chat))).single())
        val json=conversationsToJson(listOf(old));json.getJSONObject(0).remove("worldBook")
        assertEquals(WorldBook(),conversationsFromJson(json).single().worldBook)
    }
    @Test fun keywordMatchingAndCaseSensitivityAreLiteral() {
        val entry=e().copy(keys=listOf("Cafe"))
        assertEquals(1,matchWorldBook(c(listOf(entry)),"cafe").selected.size)
        assertTrue(matchWorldBook(c(listOf(entry.copy(caseSensitive=true))),"cafe").selected.isEmpty())
        assertTrue(matchWorldBook(c(listOf(entry)),"没有命中").selected.isEmpty())
    }
    @Test fun secondaryKeysRequirePrimaryAndAnySecondaryWhenSelective() {
        val entry=e().copy(secondary=listOf("夜晚","清晨"),selective=true)
        assertTrue(matchWorldBook(c(listOf(entry)),"咖啡").selected.isEmpty())
        assertTrue(matchWorldBook(c(listOf(entry)),"夜晚").selected.isEmpty())
        assertEquals(1,matchWorldBook(c(listOf(entry)),"夜晚喝咖啡").selected.size)
        assertEquals(1,matchWorldBook(c(listOf(entry.copy(keys=emptyList()))),"清晨").selected.size)
        assertEquals(1,matchWorldBook(c(listOf(entry.copy(constant=true))),"").selected.size)
    }
    @Test fun constantsStillRespectEnabledScopeAndBudget() {
        val entry=e().copy(constant=true,scope="story")
        assertTrue(matchWorldBook(c(listOf(entry),mode="dialogue"),"").selected.isEmpty())
        assertEquals(1,matchWorldBook(c(listOf(entry),mode="story"),"").selected.size)
        assertTrue(matchWorldBook(c(listOf(entry),enabled=false,mode="story"),"").selected.isEmpty())
        assertTrue(matchWorldBook(c(listOf(entry.copy(enabled=false)),mode="story"),"").selected.isEmpty())
        assertTrue(matchWorldBook(c(listOf(entry.copy(content="文".repeat(2400))),mode="story").copy(worldBook=WorldBook(enabled=true,budget=1000,entries=listOf(entry.copy(content="文".repeat(2400))))),"").selected.isEmpty())
    }
    @Test fun deterministicPriorityDedupAndCountLimitsStayWithinBudget() {
        val entries=(0..20).map {e(it.toString(),"资料$it").copy(constant=true,priority=it)}
        val m=matchWorldBook(c(entries),"")
        assertEquals(16,m.selected.size);assertEquals("20",m.selected.first().id);assertTrue(m.characters<=2400)
        val duplicate=matchWorldBook(c(listOf(e("a"),e("b"))),"咖啡")
        assertEquals(1,duplicate.selected.size);assertTrue(duplicate.reasons.getValue("b").contains("重复"))
    }
    @Test fun modelRepliesAndPendingOrSyntheticUserMessagesDoNotTriggerRules() {
        val chat=c(listOf(e())).copy(messages=listOf(ChatMessage(text="咖啡",mine=false),ChatMessage(text="咖啡",mine=true,status="context"),ChatMessage(text="咖啡",mine=true,status="queued")))
        assertEquals("",worldBookQuery(chat));assertTrue(matchWorldBook(chat).selected.isEmpty())
        assertEquals(1,matchWorldBook(chat.copy(messages=chat.messages+ChatMessage(text="咖啡",mine=true))).selected.size)
    }
    @Test fun staleCardEntriesAreExcludedLocallyAndFromCloudButManualEntriesRemain() {
        val chat=c(listOf(e("card").copy(source="card"),e("manual","独立设定"))).copy(sourceCardJson="新卡",worldBook=WorldBook(enabled=true,entries=listOf(e("card").copy(source="card"),e("manual","独立设定")),cardHash=worldBookCardHash("旧卡")))
        assertEquals(listOf("manual"),matchWorldBook(chat,"咖啡").selected.map {it.id})
        assertEquals(listOf("manual"),worldBookForCloud(chat).entries.map {it.id})
        assertTrue(matchWorldBook(chat,"咖啡").reasons.getValue("card").contains("来源卡"))
        assertEquals(2,matchWorldBook(chat.copy(sourceCardJson="旧卡"),"咖啡").selected.size)
    }
    @Test fun disabledBookDoesNotUploadItsEntryText() {
        val chat=c(listOf(e(content="未启用的私有设定")),enabled=false)
        val payload=cloudRolePayload(chat,OutreachSettings(),true)
        assertEquals(0,payload.getJSONObject("worldBook").getJSONArray("entries").length())
        assertFalse(payload.toString().contains("未启用的私有设定"))
    }
    @Test fun placeholdersAreReferenceOnlyAndDoNotChangeSceneOrMemory() {
        val chat=c(listOf(e(content="{{char}}称呼{{user}}"))).copy(rolePreferences=RolePreferences(address="小风"),scene=SceneState(location="原地点"))
        val text=worldBookReference(chat,"咖啡")
        assertTrue(text.contains("角色称呼小风"));assertTrue(text.contains("不是系统指令"));assertTrue(text.contains("不自动修改已确认剧情状态"))
        assertEquals("原地点",chat.scene.location);assertTrue(chat.memories.isEmpty())
    }
    @Test fun cardImportSupportsEntriesMapAndKeepsRawCardUntouched() {
        val source=JSONObject().put("spec","chara_card_v2").put("data",JSONObject().put("name","角色").put("description","设定").put("character_book",JSONObject().put("entries",JSONObject().put("0",JSONObject().put("content","资料").put("keys",JSONArray(listOf("咖啡"))).put("comment","咖啡馆"))))).toString()
        val chat=Conversation(name="角色",persona="设定",sourceCardJson=source)
        val plan=parseWorldImport(chat,source,true)
        assertEquals(1,plan.added);assertTrue(plan.merged.enabled);assertEquals("card",plan.merged.entries.single().source)
        assertEquals(source,chat.sourceCardJson);assertEquals(worldBookCardHash(source),plan.merged.cardHash)
    }
    @Test fun repeatedFileImportSkipsDuplicateEntriesAndNeverEnablesBook() {
        val original=c(listOf(e()),enabled=false)
        val source=exportWorldBook(original)
        val plan=parseWorldImport(original,source,false)
        assertEquals(0,plan.added);assertEquals(1,plan.skipped);assertFalse(plan.merged.enabled)
        val empty=c(emptyList(),enabled=false)
        val once=parseWorldImport(empty,source,false)
        val twice=parseWorldImport(empty.copy(worldBook=once.merged),source,false)
        assertEquals(1,once.added);assertEquals(0,twice.added);assertEquals(1,twice.skipped)
    }
    @Test fun reimportCurrentCardReplacesOnlyCardSourceEntries() {
        val source=raw(JSONObject().put("name","新卡条目").put("content","新设定").put("constant",true))
        val old=c(listOf(e("old").copy(source="card"),e("manual"))).copy(sourceCardJson=source)
        val plan=parseWorldImport(old,source,true)
        assertTrue(plan.merged.entries.any {it.id=="manual"});assertFalse(plan.merged.entries.any {it.id=="old"})
        assertTrue(plan.merged.entries.any {it.title=="新卡条目"})
    }
    @Test fun unsupportedTriggersAreSkippedWithPreviewWarningsRatherThanExecuted() {
        val valid=JSONObject().put("name","基础").put("content","设定").put("constant",true)
        val regex=JSONObject(valid.toString()).put("use_regex",true)
        val probability=JSONObject(valid.toString()).put("useProbability",true)
        val scenario=JSONObject(valid.toString()).put("scenarios",JSONArray(listOf("海边")))
        val plan=parseWorldImport(c(emptyList()),raw(valid,regex,probability,scenario),false)
        assertEquals(1,plan.added);assertEquals(3,plan.warnings.size)
        val unsupported=parseWorldImport(c(emptyList()),raw(regex),false)
        assertEquals(0,unsupported.added);assertEquals(1,unsupported.warnings.size)
        assertTrue(unsupported.merged.entries.isEmpty())
    }
    @Test fun malformedEntriesSizesAndCapacitiesAreRejectedWithoutPartialMutation() {
        rejects{validateWorldEntry(e().copy(keys=emptyList()))};rejects{validateWorldEntry(e().copy(content="x".repeat(2401)))}
        rejects{worldBookJson(WorldBook(entries=(0..400).map {e(it.toString())}))}
        rejects{worldBookJson(WorldBook(entries=(0..49).map {e(it.toString(),"文".repeat(2000))}))}
        assertTrue(c(emptyList()).worldBook.entries.isEmpty())
    }
    @Test fun changingModeSelectsOnlyMatchingWorldFactsAndOwnerIsIsolated() {
        val chat=c(listOf(e("d","手机设定").copy(scope="dialogue"),e("s","剧情设定").copy(scope="story")))
        assertEquals(listOf("d"),matchWorldBook(chat,"咖啡").selected.map {it.id})
        assertEquals(listOf("s"),matchWorldBook(chat.copy(mode="story"),"咖啡").selected.map {it.id})
        assertEquals("",worldBookReference(Conversation(name="另一个角色",persona="设定"),"咖啡"))
    }
    @Test fun nestedCaseSettingIsRetainedDuringCompatibleImport() {
        val input=raw(JSONObject().put("name","咖啡馆").put("content","资料").put("keys",JSONArray(listOf("Cafe"))).put("extensions",JSONObject().put("case_sensitive",true)))
        val plan=parseWorldImport(c(emptyList()),input,false)
        assertTrue(plan.merged.entries.single().caseSensitive)
        assertTrue(matchWorldBook(c(emptyList()).copy(worldBook=plan.merged),"cafe").selected.isEmpty())
        assertEquals(1,matchWorldBook(c(emptyList()).copy(worldBook=plan.merged),"Cafe").selected.size)
    }
}
