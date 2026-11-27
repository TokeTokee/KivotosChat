package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class TaskChatTest {
    private fun task()=AssistantTask(id="task",name="写文件",input="资料",instruction="创建txt文件",mode="dialogue",members=listOf(GroupMember("a","阿罗娜","","avatar-a"),GroupMember("p","普拉娜","","avatar-p")),status="queued",attempts=0,kind="computer_files",executor="openclaw",chatLinked=true)
    private fun chat()=Conversation(id="owner",name="助手群",persona="",fileAssistantEnabled=true)
    @Test fun confirmationAppendsRequestAndReceiptOnce() {
        val t=task();val once=withTaskChat(chat(),t,"创建txt文件")
        val twice=withTaskChat(once,t,"创建txt文件")
        assertEquals(once,twice);assertEquals(2,once.messages.size)
        assertTrue(once.messages.first().mine);assertEquals("complete",once.messages.first().status)
        assertEquals(chat().name,once.messages.last().speaker);assertEquals("",once.messages.last().avatarId)
        assertTrue(once.messages.all {it.mode=="dialogue"})
    }
    @Test fun progressAndFailureReturnToSameChatWithoutDuplicatingRequest() {
        val t=task();val accepted=withTaskChat(chat(),t,"创建txt文件")
        val running=withTaskChat(accepted,t.copy(status="running",attempts=1))
        assertEquals(2,running.messages.size)
        val failed=withTaskChat(running,t.copy(status="interrupted",attempts=1,detail="连接超时，电脑可能仍在执行。"))
        assertEquals(3,failed.messages.size)
        assertEquals(chat().name,failed.messages.last().speaker)
        assertTrue(failed.messages.last().text.contains("电脑可能仍在执行"))
        assertEquals(failed,withTaskChat(failed,t.copy(status="interrupted",attempts=1,detail="连接超时，电脑可能仍在执行。")))
    }
    @Test fun manualTasksStayInTaskCenterAndLegacyDefaultsOff() {
        val original = chat()
        assertEquals(original, withTaskChat(original, task().copy(chatLinked = false), "不要加入聊天"))
        val rows=tasksJson(listOf(task()));assertTrue(tasksFromJson(rows).single().chatLinked)
        rows.getJSONObject(0).remove("chatLinked");assertFalse(tasksFromJson(rows).single().chatLinked)
    }
    @Test fun completeResultUsesSavedTextAndKeepsExistingMessages() {
        val existing=ChatMessage(id="old",text="普通聊天",mine=true)
        val c=chat().copy(messages=listOf(existing))
        val t=task().copy(status="completed",attempts=1,result="原始任务结果")
        val next=withTaskChat(c,t)
        assertEquals(existing,next.messages.first())
        assertTrue(next.messages.last().text.contains("原始任务结果"))
        assertEquals(1,next.messages.count {it.id=="task-result"})
    }
    @Test fun fileAssistantKeepsUnconfirmedOutcomeFactual() {
        val task = task().copy(status = "interrupted", attempts = 1, detail = "电脑可能仍在执行，不要重复提交")
        val rows = withTaskChat(chat(), task, "写入文件").messages
        assertEquals(chat().name, rows.last().speaker)
        assertTrue(rows.last().text.contains("电脑可能仍在执行"))
        assertTrue(roleConversationHistory(rows).isEmpty())
    }
    @Test fun fileCreativeStyleIsPersistedAndSentOnlyAsStyle() {
        val c=chat().copy(members=task().members.map {it.copy(persona="活泼或冷静".repeat(500))})
        val style=taskCharacterStyle(c)
        assertTrue(style.contains("阿罗娜"));assertTrue(style.contains("普拉娜"));assertTrue(style.length<=1500)
        val t=task().copy(characterStyle=style)
        assertEquals(style,tasksFromJson(tasksJson(listOf(t))).single().characterStyle)
        val payload=org.json.JSONObject(openClawTaskPayload(t)).getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(payload.contains("characterStyle"));assertTrue(payload.contains("用户指定原文"))
        val textPayload=org.json.JSONObject(openClawTaskPayload(t.copy(kind="text"))).getJSONArray("messages").getJSONObject(0).getString("content")
        assertFalse(textPayload.contains("活泼或冷静"))
    }
    @Test fun semanticIntentCarriesOnlyBoundedContextAndCannotExecute() {
        val c=chat().copy(mode="dialogue",messages=(1..12).map {ChatMessage(text="上下文$it"+"字".repeat(600),mine=true,mode="dialogue")})
        val messages=taskIntentMessages(c,"把刚才那个文件改一下")
        val data=org.json.JSONObject(messages.last().content)
        assertEquals(6,data.getJSONArray("recent").length())
        assertTrue(data.getJSONArray("recent").getJSONObject(0).getString("text").length<=500)
        assertTrue(messages.first().content.contains("不执行任务"))
        assertEquals("computer_files",parseTaskIntent("""{"kind":"computer_files","goal":"创建计划.txt","reason":""}""").kind)
        assertEquals("clarify",parseTaskIntent("""{"kind":"clarify","goal":"","reason":"请指定文件名"}""").kind)
        for(raw in listOf("""{"kind":"run_shell","goal":"命令","reason":""}""", """{"kind":"computer_files","goal":"","reason":""}""", """{"kind":"clarify","goal":"","reason":""}""")) {
            try {parseTaskIntent(raw);fail()} catch(_:IllegalArgumentException) {}
        }
        try {taskIntentMessages(c.copy(mode="story"),"创建文件");fail()} catch(_:IllegalArgumentException) {}
        try {taskIntentMessages(c.copy(fileAssistantEnabled=false),"创建文件");fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun recognitionSwitchIsPerConversationAndRequiresAssistantDialogue() {
        val on=chat().copy(mode="dialogue",quickTaskRecognition=true)
        assertTrue(quickTaskRecognitionActive(on,"dialogue"))
        assertFalse(quickTaskRecognitionActive(on,"story"))
        assertFalse(quickTaskRecognitionActive(on.copy(fileAssistantEnabled=false),"dialogue"))
        assertFalse(quickTaskRecognitionActive(on.copy(quickTaskRecognition=false),"dialogue"))
        assertFalse(quickTaskRecognitionActive(chat().copy(mode="dialogue"),"dialogue"))
        val longMessage="字".repeat(12000)
        assertEquals(longMessage,org.json.JSONObject(taskIntentMessages(on,longMessage).last().content).getString("userMessage"))
    }
    @Test fun recognitionPreferencePersistsAndLegacyConversationsStayOff() {
        val on=chat().copy(quickTaskRecognition=true)
        val rows=conversationsToJson(listOf(on))
        assertTrue(conversationsFromJson(rows).single().quickTaskRecognition)
        rows.getJSONObject(0).remove("quickTaskRecognition")
        assertFalse(conversationsFromJson(rows).single().quickTaskRecognition)
        val disabled=conversationsFromJson(conversationsToJson(listOf(on.copy(fileAssistantEnabled=false)))).single()
        assertFalse(disabled.quickTaskRecognition)
    }
    @Test fun taskMessageLabelsCanBeSeparatedFromBodyWithoutChangingStoredMessage() {
        val receipt=ChatMessage(text="【任务回执 · 创建计划】\n已提交电脑",mine=false)
        val display=taskMessagePresentation(receipt)!!
        assertEquals("任务回执",display.kind);assertEquals("创建计划",display.title);assertEquals("已提交电脑",display.body)
        assertEquals("角色回应",taskMessagePresentation(receipt.copy(text="【角色回应 · 创建计划】\n老师，交给我们吧！"))!!.kind)
        assertNull(taskMessagePresentation(receipt.copy(mine=true)))
        assertNull(taskMessagePresentation(receipt.copy(text="普通消息")))
        assertNull(taskMessagePresentation(receipt.copy(text="【任务回执 · 尚未完整的标题")))
    }
    @Test fun originalCreativeRequestSurvivesIntentNormalizationAndPersistence() {
        val original="用txt写一下你们今天的计划吧，放在我的电脑上就行"
        val t=task().copy(instruction="在电脑创建txt，写入‘你们今天的计划’",originalRequest=original,characterStyle="阿罗娜：活泼。普拉娜：冷静。")
        assertEquals(original,tasksFromJson(tasksJson(listOf(t))).single().originalRequest)
        val rows=tasksJson(listOf(t));rows.getJSONObject(0).remove("originalRequest")
        assertEquals("",tasksFromJson(rows).single().originalRequest)
        val content=org.json.JSONObject(openClawTaskPayload(t)).getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(content.contains(original));assertTrue(content.contains("不能仅写标题"));assertTrue(content.contains("逐字"))
        val prompt=taskIntentMessages(chat().copy(mode="dialogue"),original).first().content
        assertTrue(prompt.contains("禁止把创作主题改成逐字写入"))
    }
    @Test fun receiptLinksRequireRealTaskIds() {
        val t=task().copy(status="running",attempts=1)
        val c=chat().copy(assistantTasks=listOf(t))
        val receipt=ChatMessage(id=t.id+"-result",text="【任务回执 · 写文件】\n结果",mine=false)
        assertEquals(t,taskForReceipt(c,receipt))
        assertNull(taskForReceipt(c,receipt.copy(id="fake")))
        assertNull(taskForReceipt(c,receipt.copy(mine=true)))
        assertNull(taskForReceipt(c.copy(assistantTasks=emptyList()),receipt))
        assertNull(taskForReceipt(c,ChatMessage(text="普通角色回复", mine=false)))
    }
    @Test fun snapshotQueriesUseReadOnlyRouteAndRemainChatLinked() {
        val t=task().copy(kind="computer_snapshots",instruction="查看hello.txt的历史版本")
        assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        val payload=org.json.JSONObject(openClawTaskPayload(t))
        assertEquals("openclaw/filehistory",payload.getString("model"))
        val content=payload.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(content.contains("不写入、删除、恢复"));assertFalse(content.contains("characterStyle"))
        assertTrue(pendingTaskBatch(chat().copy(assistantTasks=listOf(t))).isEmpty())
        assertEquals("interrupted",recoverTask(t.copy(status="running",attempts=1)).status)
        assertEquals("computer_snapshots",parseTaskIntent("""{"kind":"computer_snapshots","goal":"列出快照","reason":""}""").kind)
        try {tasksFromJson(tasksJson(listOf(t.copy(executor="direct"))));fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun snapshotRequestsDoNotGainWriteOrRestoreRouting() {
        for(text in listOf("查看hello.txt的历史版本", "列出电脑快照", "请帮我校验这个快照", "用OpenClaw查看备份记录")) {
            assertTrue(text,requestedComputerSnapshotTask(text));assertFalse(requestedComputerFileTask(text))
            assertEquals("openclaw",requestedTaskExecutor(text))
            assertTrue(isTextTaskCandidate(text,"dialogue",true));assertFalse(isTextTaskCandidate(text,"story",true))
        }
        for(text in listOf("恢复hello.txt的历史版本", "她说查看快照", "不要列出快照", "今天我们聊聊历史版本")) assertFalse(requestedComputerSnapshotTask(text))
    }
    private fun receipt()=org.json.JSONObject("""{"schema":"kivotos-tool-receipt-v1","source":"pc-plugin","id":"12345678-1234-4123-8123-123456789abc","agent":"filework","storageOk":true,"events":[{"seq":1,"tool":"write","time":"2026-10-20T00:00:00Z","status":"returned","path":"hello.txt","observed":{"size":12,"sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]}""")
    private fun reply(content: String)=org.json.JSONObject().put("choices",org.json.JSONArray().put(org.json.JSONObject().put("finish_reason","stop").put("message",org.json.JSONObject().put("content",content))))
    @Test fun toolReceiptIsSeparateFromModelTextAndPersistsInChatTask() {
        val raw=reply("助手声称成功").put("kivotos_receipt",receipt()).toString()
        val parsed=parseOpenClawExecution(raw,"computer_files")
        assertEquals("助手声称成功",parsed.text)
        val t=task().copy(status="completed",attempts=1,result=parsed.text,toolReceipt=parsed.toolReceipt)
        assertEquals(t,tasksFromJson(tasksJson(listOf(t))).single())
        val body=withTaskChat(chat(),t).messages.last().text
        assertTrue(body.contains("插件直返"));assertTrue(body.contains("hello.txt"));assertTrue(body.contains("12字节"));assertTrue(body.contains("SHA256"))
        assertTrue(body.contains("助手声称成功"));assertFalse(openClawTaskPayload(t).contains("kivotos-tool-receipt-v1"))
    }
    @Test fun modelClaimsNeverBecomeIndependentToolReceiptAndLegacyStillWorks() {
        val fake=parseOpenClawExecution(reply(receipt().toString()).toString(),"computer_files")
        assertEquals("",fake.toolReceipt)
        assertTrue(toolReceiptText(task().copy(result="成功")).contains("未取得独立凭据"))
        val invalid=reply("done").put("kivotos_receipt",receipt().put("agent","filehistory"))
        assertEquals("done",parseOpenClawExecution(invalid.toString(),"computer_files").text)
        assertEquals("",parseOpenClawExecution(invalid.toString(),"computer_files").toolReceipt)
    }
    @Test fun invalidReceiptCannotIntroducePathsToolNamesOrRawContent() {
        for(path in listOf("../secret","C:/secret","/root/secret","x\nsecret")) {
            val r=receipt();r.getJSONArray("events").getJSONObject(0).put("path",path)
            try {validatedToolReceipt(r,"computer_files");fail(path)} catch(_:IllegalArgumentException) {}
        }
        val r=receipt().put("private_token","PRIVATE");r.getJSONArray("events").getJSONObject(0).put("raw_content","PRIVATE")
        assertFalse(validatedToolReceipt(r,"computer_files").contains("PRIVATE"))
        r.getJSONArray("events").getJSONObject(0).put("tool","exec")
        try {validatedToolReceipt(r,"computer_files");fail()} catch(_:IllegalArgumentException) {}
    }
    @Test fun incompleteReceiptDoesNotClaimSuccessfulOperation() {
        val r=receipt().put("truncated",true).put("storageOk",false)
        r.getJSONArray("events").getJSONObject(0).remove("observed")
        r.getJSONArray("events").getJSONObject(0).put("status","started")
        val text=toolReceiptText(task().copy(toolReceipt=r.toString()))
        assertTrue(text.contains("尚无返回记录"));assertTrue(text.contains("记录不完整"));assertTrue(text.contains("未确认持久保存"));assertFalse(text.contains("SHA256"))
    }
    @Test fun unexpectedToolDoesNotHideFileEvidenceOrPromiseLaterVerification() {
        val r=receipt();val events=org.json.JSONArray()
        events.put(org.json.JSONObject().put("seq",1).put("tool","unexpected").put("unexpectedTool","exec").put("time","2026-10-20T00:00:00Z").put("status","returned").put("command","PRIVATE"))
        events.put(r.getJSONArray("events").getJSONObject(0).put("seq",2));r.put("events",events)
        val clean=validatedToolReceipt(r,"computer_files");assertFalse(clean.contains("PRIVATE"))
        val t=task().copy(toolReceipt=clean,status="completed",attempts=1)
        val body=toolReceiptText(t);assertTrue(body.contains("边界外工具（exec）"));assertTrue(body.contains("SHA256"));assertTrue(body.contains("12字节"))
        assertEquals(chat().name,withTaskChat(chat(),t).messages.last().speaker)
    }
}

