package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ConversationWorkbenchTest {
    private val table="| 名称 | 数量 |\n| :--- | ---: |\n| 苹果 | 12 |\n| 梨 | 3 |"
    private fun unzip(bytes:ByteArray):Map<String,ByteArray>{val result=linkedMapOf<String,ByteArray>();ZipInputStream(ByteArrayInputStream(bytes)).use{z->while(true){val e=z.nextEntry ?: break;result[e.name]=z.readBytes()}};return result}
    private fun xml(bytes:ByteArray)=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    @Test fun detectsRealMarkdownTable(){val t=replyTables(table).single();assertEquals(listOf("名称","数量"),t.header);assertEquals(listOf("梨","3"),t.rows[1])}
    @Test fun supportsTablesWithoutOuterPipes(){assertEquals(1,replyTables("A | B\n--- | ---\nx | y").size)}
    @Test fun escapedPipesAndCodeSpanStayInCell(){assertEquals(listOf("A|B","`x|y`"),markdownCells("| A\\|B | `x|y` |"))}
    @Test fun codeFenceIsNotAnExportableTable(){assertTrue(replyTables("```text\n$table\n```").isEmpty());assertTrue(replyTables("~~~\n$table\n~~~").isEmpty())}
    @Test fun multipleTablesRemainSeparate(){val ts=replyTables(table+"\n\n另一个表\n"+table);assertEquals(2,ts.size)}
    @Test fun ordinaryPipesAreNotTables(){assertTrue(replyTables("选A | B\n这不是表格").isEmpty())}
    @Test fun malformedRowDoesNotCorruptNextParagraph(){val t=replyTables(table+"\n单独 | 多 | 出的字段\n正文").single();assertEquals(2,t.rows.size)}
    @Test fun emptyTableCanStillExportItsHeader(){assertEquals(0,replyTables("|A|B|\n|---|---|").single().rows.size)}
    @Test fun csvPreservesUnicodeQuotesCommasAndNewlines(){val bytes=replyCsv(ReplyTable(listOf("字段","值"),listOf(listOf("说明","引号\"和,逗号\n换行"))));val s=bytes.toString(Charsets.UTF_8);assertTrue(s.startsWith("\uFEFF"));assertTrue(s.contains("\"引号\"\"和,逗号\n换行\""));assertTrue(s.endsWith("\r\n"))}
    @Test fun csvKeepsNegativeNumbersButDoesNotRunFormulaText(){val s=replyCsv(ReplyTable(listOf("a","b"),listOf(listOf("-12.5","=HYPERLINK(\"x\")")))).toString(Charsets.UTF_8);assertTrue(s.contains("\"-12.5\""));assertTrue(s.contains("\"'=HYPERLINK"))}
    @Test fun csvExportsAllRowsInsteadOfPreviewOnly(){val rows=(1..600).map{listOf(it.toString(),"数据$it")};assertTrue(replyCsv(ReplyTable(listOf("id","name"),rows)).toString(Charsets.UTF_8).contains("数据600"))}
    @Test fun wordIsValidOpenXmlAndIncludesTable(){val files=unzip(conversationWord("表格报告",table,"原回复"));assertTrue(files.containsKey("word/document.xml"));files.filterKeys{it.endsWith(".xml")||it.endsWith(".rels")}.values.forEach{xml(it)};val doc=xml(files.getValue("word/document.xml"));assertEquals(1,doc.getElementsByTagName("w:tbl").length);assertEquals(3,doc.getElementsByTagName("w:tr").length)}
    @Test fun wordPreservesLongContentAndFinalLine(){val text="正文内容\n".repeat(2500)+"最后一句要保留";assertTrue(unzip(conversationWord("报告",text,"原回复")).getValue("word/document.xml").toString(Charsets.UTF_8).contains("最后一句要保留"))}
    @Test fun wordEscapesXmlAndKeepsChinese(){val files=unzip(conversationWord("a<&", "正文<&\"\n中文","源"));val doc=xml(files.getValue("word/document.xml"));assertTrue(doc.documentElement.textContent.contains("正文<&\""));assertTrue(doc.documentElement.textContent.contains("中文"))}
    @Test fun wordCodeTableStaysText(){val files=unzip(conversationWord("代码","```\n$table\n```","原回复"));assertEquals(0,xml(files.getValue("word/document.xml")).getElementsByTagName("w:tbl").length)}
    @Test fun wordHeadingHasParagraphStyle(){val text=unzip(conversationWord("标题","# 要点\n正文","来源")).getValue("word/document.xml").toString(Charsets.UTF_8);assertTrue(text.contains("Heading1"));assertFalse(text.contains("# 要点"))}
    @Test fun attachmentActionsProduceEditableUsefulGoals(){assertEquals(listOf("总结","对比","提表格","查数据"),attachmentQuickActions.map{it.first});assertTrue(attachmentQuickActions.all{it.second.contains("附件")});assertTrue(attachmentQuickActions[2].second.contains("Markdown表格"))}
    @Test fun outcomesIncludeResearchOfficeAndReplies(){val c=Conversation(id="owner",name="助手",persona="",messages=listOf(ChatMessage(id="reply",text="结果",mine=false)),assistantTasks=listOf(AssistantTask(id="task",name="文档",input="",instruction="创建文档",mode="dialogue",members=emptyList())));val r=JSONObject().put("id","r").put("owner","owner").put("question","风险").put("stage","done").put("created",3);val rows=conversationOutcomes(c,listOf(r),"source");assertTrue(rows.map{it.kind}.containsAll(listOf("研读","电脑","回复")))}
    @Test fun foreignResearchIsNotMixedIntoCurrentConversation(){val c=Conversation(id="owner",name="a",persona="");assertTrue(conversationOutcomes(c,listOf(JSONObject().put("owner","other")),"s").isEmpty())}
    @Test fun filterSupportsKindActiveAndTextOrId(){val rows=listOf(ConversationOutcome("研读","abc123","资料","成本20",1,true,"处理中"),ConversationOutcome("回复","xyz","结果","正文",2,false,"已完成"));assertEquals(1,filteredOutcomes(rows,"全部","成本",false).size);assertEquals(1,filteredOutcomes(rows,"全部","abc",true).size);assertTrue(filteredOutcomes(rows,"回复","",true).isEmpty())}
    @Test fun outcomesAreNewestFirstAndDeduplicated(){val c=Conversation(name="a",persona="",messages=listOf(ChatMessage(id="old",text="旧",mine=false,time=1),ChatMessage(id="new",text="新",mine=false,time=3),ChatMessage(id="old",text="重复",mine=false,time=1)));assertEquals(listOf("new","old"),conversationOutcomes(c,emptyList(),"s").map{it.id})}
    @Test fun withdrawnOrPendingRepliesAreNotOfferedAsFinishedExports(){val c=Conversation(name="a",persona="",messages=listOf(ChatMessage(text="撤回",mine=false,status="withdrawn"),ChatMessage(text="运行中",mine=false,taskPending=true)));assertTrue(conversationOutcomes(c,emptyList(),"s").isEmpty())}
    @Test fun naturalCommandsOpenLocalExports(){assertEquals("word",conversationReplyExportKind("把刚才的回复保存成Word"));assertEquals("md",conversationReplyExportKind("请将这条回答导出为Markdown"));assertEquals("csv",conversationReplyExportKind("把上条回复导出成CSV"))}
    @Test fun newDocumentTasksDoNotGetStolenByLocalExport(){for(s in listOf("创建Word报告","把附件整理成Word","如何把刚才的回复保存成Word","不要把刚才的回复保存成Word"))assertNull(s,conversationReplyExportKind(s))}
    @Test fun outcomesCommandIsExplicit(){assertTrue(conversationOutcomesCommand("查看本会话成果"));assertTrue(conversationOutcomesCommand("请打开会话成果。"));assertFalse(conversationOutcomesCommand("如何打开会话成果"))}
    @Test fun linkedMobileJobsAreScopedAndDeduplicated(){
        fun detail(source:String)="mobile-tool:"+JSONObject().put("id","job").put("source",source)
        val c=Conversation(name="a",persona="",messages=listOf(ChatMessage(id="a",text="任务已登记",mine=false,detail=detail("server-a"),taskPending=true,time=2),ChatMessage(id="b",text="其他服务器任务",mine=false,detail=detail("server-b"),time=3)))
        val rows=conversationOutcomes(c,emptyList(),"server-a");assertEquals(1,rows.size);assertEquals("制作",rows.single().kind);assertTrue(rows.single().active)
    }
}
