package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray
import java.nio.file.Files
import java.util.UUID
class ResearchEvidenceTest {
    fun snapshot()=JSONObject().put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","方案.txt").put("sha256","abc").put("content","201|成本120\n202|交期5天").put("matches",JSONArray().put("225|PAGE225"))))
    @Test fun citationsResolveNativeLinesAndHitSnippets(){val r=researchCitations("比较[D1:201-202]，标记[D1:225]",snapshot());assertEquals(2,r.size);assertTrue(r.all{it.located})}
    @Test fun unseenLinesAndUnknownSourcesAreNotValidated(){assertTrue(researchCitations("[D1:203] [D2:201] [D1:0] [D1:202-201]",snapshot()).none{it.located})}
    @Test fun missingSnapshotNeverUsesCurrentOrInventedSource(){assertFalse(researchCitations("[D1:201]",null).single().located)}
    @Test fun hugeRangesAreBounded(){assertFalse(researchCitations("[D1:1-999999]",snapshot()).single().located)}
    @Test fun exportIncludesOriginalIdentityEvidenceAndLimits(){val id=UUID.randomUUID().toString();val report=researchReport(JSONObject().put("id",id).put("state","completed").put("output","结果[D1:201]"),snapshot());assertTrue(report.contains(id));assertTrue(report.contains("成本120"));assertTrue(report.contains("不证明模型论断"));assertTrue(report.contains("abc"))}
    @Test fun unfinishedResultsCannotBeExportedAsFinal(){try{researchReport(JSONObject().put("state","failed"),snapshot());fail()}catch(_:IllegalArgumentException){}}
    @Test fun storedEvidenceIsImmutableAndSeparatedByServer(){
        val root=Files.createTempDirectory("evidence-test").toFile()
        try{val id=UUID.randomUUID().toString();val a=ResearchEvidenceStore(root,"server-a");a.save(id,snapshot());assertNotNull(ResearchEvidenceStore(root,"server-a").load(id));assertNull(ResearchEvidenceStore(root,"server-b").load(id));try{a.save(id,JSONObject().put("changed",true));fail()}catch(_:IllegalArgumentException){}}finally{root.deleteRecursively()}
    }
    @Test fun pageStartIsExplicitAndBounded(){assertEquals(201,nativePageRequest(JSONArray().put(JSONObject().put("name","a.txt").put("text","x")),"key",201).getInt("offset"));try{nativePageRequest(JSONArray().put(JSONObject().put("name","a.txt").put("text","x")),"",0);fail()}catch(_:IllegalArgumentException){}}
    @Test fun removalOnlyAffectsOneLocalSnapshot(){val root=Files.createTempDirectory("evidence-remove").toFile();try{val s=ResearchEvidenceStore(root,"a");val a=UUID.randomUUID().toString();val b=UUID.randomUUID().toString();s.save(a,snapshot());s.save(b,snapshot());assertTrue(s.remove(a));assertNull(s.load(a));assertNotNull(s.load(b));try{s.remove("../bad");fail()}catch(_:IllegalArgumentException){}}finally{root.deleteRecursively()}}
}
