package com.mrfeng.kivotoschat

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class WorldBookImportFlowTest {
    private val c=Conversation(name="验证角色",persona="",mode="dialogue")
    private fun item(i:Int)=JSONObject().put("name","条目$i").put("content","星海餐厅资料$i").put("keys",JSONArray(listOf("星海"))).put("enabled",true).put("constant",false)
    @Test fun actualOrRepresentative244EntryV3BookImportsPersistsExportsAndReimports() {
        val actual=System.getenv("KIVOTOS_WORLDBOOK_SOURCE_FILE")?.let(::File)?.takeIf {it.isFile}
        val raw=actual?.readText(Charsets.UTF_8) ?: JSONObject().put("spec","lorebook_v3").put("data",JSONObject().put("entries",JSONArray((1..244).map(::item)))).toString()
        val plan=parseWorldImport(c,raw,false)
        assertEquals(244,plan.added);assertEquals(0,plan.skipped);assertTrue(plan.warnings.joinToString("\n"),plan.warnings.isEmpty())
        assertTrue(c.worldBook.entries.isEmpty());assertTrue(plan.merged.enabled)
        val saved=c.copy(worldBook=plan.merged.copy(enabled=true))
        val loaded=conversationsFromJson(conversationsToJson(listOf(saved))).single()
        assertEquals(saved.worldBook,loaded.worldBook)
        val exported=exportWorldBook(loaded)
        assertEquals(244,JSONObject(exported).getJSONArray("entries").length())
        val reimport=parseWorldImport(loaded,exported,false)
        assertEquals(0,reimport.added);assertEquals(244,reimport.skipped)
        val matches=matchWorldBook(loaded,"基沃托斯的夏莱，星海咖啡")
        assertTrue(matches.selected.size<=16);assertTrue(matches.selected.any {!it.constant});assertTrue(matches.characters<=2400)
        val payload=cloudRolePayload(loaded,OutreachSettings(),true)
        assertEquals(244,payload.getJSONObject("worldBook").getJSONArray("entries").length())
        System.getenv("KIVOTOS_WORLDBOOK_NORMALIZED_FILE")?.let {File(it).writeText(payload.toString(),Charsets.UTF_8)}
        System.getenv("KIVOTOS_WORLDBOOK_REPORT_FILE")?.let {File(it).writeText(JSONObject().put("actualFileTested",actual!=null).put("sourceEntries",244).put("imported",plan.added).put("warnings",plan.warnings.size).put("exported",244).put("duplicateReimportSkipped",reimport.skipped).put("normalizedBookBytes",worldBookJson(plan.merged).toString().toByteArray(Charsets.UTF_8).size).put("maxSelected",matches.selected.size).toString(2),Charsets.UTF_8)}
    }
    @Test fun entirelyUnsupportedOrEmptyBooksReturnVisiblePreviewWithoutMutation() {
        val old=c.copy(worldBook=WorldBook(entries=listOf(WorldEntry(title="旧资料",content="保留",constant=true))))
        val regex=item(1).put("use_regex",true)
        val bad=parseWorldImport(old,JSONObject().put("entries",JSONArray(listOf(regex))).toString(),false)
        assertEquals(old.worldBook,bad.merged);assertEquals(0,bad.added)
        assertTrue(bad.warnings.single().contains("正则"));assertTrue(bad.warnings.single().contains("条目1"))
        val empty=parseWorldImport(old,"{\"entries\":[]}",false)
        assertEquals(old.worldBook,empty.merged);assertTrue(empty.warnings.single().contains("为空"))
    }
    @Test fun storageCapacityAndGenerationBudgetAreIndependent() {
        val raw=JSONObject().put("entries",JSONArray((1..400).map(::item))).toString()
        val plan=parseWorldImport(c,raw,false)
        assertEquals(400,plan.merged.entries.size)
        assertTrue(worldBookJson(plan.merged).toString().toByteArray().size<=MAX_WORLD_BOOK_BYTES)
        val active=c.copy(worldBook=plan.merged.copy(enabled=true,budget=1000))
        assertEquals(16,matchWorldBook(active,"星海").selected.size)
        assertTrue(matchWorldBook(active,"星海").characters<=1000)
        try{parseWorldImport(c,JSONObject().put("entries",JSONArray((1..401).map(::item))).toString(),false);fail("over-capacity book accepted")}
        catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("401"))}
    }
}
