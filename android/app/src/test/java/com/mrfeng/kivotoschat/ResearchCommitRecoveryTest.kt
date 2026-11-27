package com.mrfeng.kivotoschat

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class ResearchCommitRecoveryTest {
    private val dispatcher=StandardTestDispatcher()
    private val vms=ViewModelStore()
    @Before fun setup(){Dispatchers.setMain(dispatcher)}
    @After fun cleanup(){vms.clear();dispatcher.scheduler.runCurrent();Dispatchers.resetMain()}
    private val context get()=RuntimeEnvironment.getApplication()
    private fun conversation()=Conversation(id="a",name="优香",persona="",mode="dialogue")
    private fun row(id:String,owner:String="a")=JSONObject().put("id",id).put("role",owner).put("mode","dialogue").put("text",id).put("time",1000)
    private fun queue(rows:List<JSONObject>){context.getSharedPreferences("outgoing-batches",0).edit().putString("queue",JSONArray(rows).toString()).commit()}
    private fun rows():List<JSONObject>{val a=JSONArray(context.getSharedPreferences("outgoing-batches",0).getString("queue","[]"));return List(a.length()){a.getJSONObject(it)}}
    private suspend fun loaded(vm:ChatViewModel){repeat(200){dispatcher.scheduler.runCurrent();if(vm.loaded)return;delay(10)};error("not loaded: ${vm.error}")}
    private class PausingStore(val backing:ChatStore):ConversationStorage {
        val entered=CompletableDeferred<Unit>();val resume=CompletableDeferred<Unit>()
        var pause=true
        override suspend fun load()=backing.load()
        override suspend fun save(conversations:List<Conversation>){if(pause){pause=false;entered.complete(Unit);resume.await()};backing.save(conversations)}
    }
    @Test fun researchHoldsConversationWriteStateWhileStoreIsSuspended()=runBlocking {
        val backing=ChatStore(context);backing.save(listOf(conversation()))
        val store=PausingStore(backing)
        val vm=ChatViewModel(context,store);vms.put("research",vm);loaded(vm)
        vm.cloudConfig=ApiConfig("https://example.invalid","x".repeat(32),"")
        val submit=CoroutineScope(dispatcher).launch {
            vm.submitResearchChat("a","查看原生技能",ResearchChatCommand("skills"),JSONArray(),vm.researchChatScope(),null)
        }
        dispatcher.scheduler.runCurrent()
        assertTrue(store.entered.isCompleted)
        try { assertTrue("Queue must be blocked during suspended local research write",vm.busy) }
        finally {submit.cancel();dispatcher.scheduler.runCurrent()}
        assertFalse(vm.busy)
    }
    @Test fun coldQueueStartsWithoutNewUserInputButDoesNotRetryPausedRows()=runBlocking {
        ChatStore(context).save(listOf(conversation(),conversation().copy(id="review"),conversation().copy(id="error")))
        queue(listOf(row("normal"),row("review-msg","review").put("review",JSONObject()),row("error-msg","error").put("dispatchError","original failure")))
        val vm=ChatViewModel(context);vms.put("queue",vm);loaded(vm)
        // Empty API configuration fails locally; a dispatchError proves the recovered consumer tried the normal row without a network call.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        dispatcher.scheduler.advanceTimeBy(6000);dispatcher.scheduler.runCurrent()
        assertTrue(rows().first{it.getString("id")=="normal"}.optString("dispatchError").isNotBlank())
        assertTrue(rows().first{it.getString("id")=="review-msg"}.has("review"))
        assertEquals("original failure",rows().first{it.getString("id")=="error-msg"}.optString("dispatchError"))
    }
    @Test fun pendingHermesReplyKeepsRecoveredQueuePaused()=runBlocking {
        context.getSharedPreferences("device-tier-v1", 0).edit().putInt("tier", 3).commit()
        ChatStore(context).save(listOf(conversation()))
        val hermes=HermesChatStore(context)
        hermes.select("a",true)
        hermes.save("a",JSONObject().put("scope","old-server").put("phase","reply").put("mode","dialogue").put("body",JSONObject().put("id","original")))
        queue(listOf(row("later")))
        val vm=ChatViewModel(context);vms.put("hermes",vm);loaded(vm)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        dispatcher.scheduler.advanceTimeBy(6000);dispatcher.scheduler.runCurrent()
        assertFalse(rows().single().has("dispatchError"))
        assertTrue(vm.conversations.single().messages.isEmpty())
        assertEquals("original",hermes.pending("a")!!.getJSONObject("body").getString("id"))
    }

    @Test fun offlineChatWaitsForConsentAndFallsBackWithoutDeletingTheOriginalJob() = runBlocking {
        context.getSharedPreferences("device-tier-v1", 0).edit().putInt("tier", 3).commit()
        val store = ChatStore(context)
        store.save(listOf(conversation(), conversation().copy(id = "b")))
        var available = false
        var calls = 0
        val vm = ChatViewModel(context, store, chatBackendProbe = { _, _ -> BackendCheck(available, "离线") }) { _, prompt, _, _ ->
            if (!prompt.first().content.startsWith("你是会话联动分析器")) calls++
            """{"message":"收到"}"""
        }
        vms.put("offline", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.selectChatBackend("a", ConversationBackend.Hermes)
        vm.selectChatBackend("b", ConversationBackend.OpenClaw)
        vm.hermesChatStore.save("a", JSONObject().put("scope", "old-server").put("phase", "reply")
            .put("mode", "dialogue").put("body", JSONObject().put("id", "original")))
        assertFalse(vm.refreshChatBackend("a"))
        assertTrue(vm.enqueueMessage("a", "dialogue", "回复我一下"))
        assertTrue(vm.enqueueMessage("b", "dialogue", "我继续等"))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        dispatcher.scheduler.advanceTimeBy(6000)
        dispatcher.scheduler.runCurrent()
        assertEquals(0, calls)
        assertEquals("离线", vm.chatBackendIssue("b")?.reason)
        vm.useChatBackendFallback("a")
        repeat(200) {
            dispatcher.scheduler.advanceTimeBy(100)
            dispatcher.scheduler.runCurrent()
            if (calls == 0 || vm.busy) delay(5)
        }
        assertEquals(1, calls)
        assertTrue(vm.chatBackendFallingBack("a"))
        assertFalse(vm.chatBackendFallingBack("b"))
        assertEquals(listOf("我继续等"), vm.queuedTexts("b", "dialogue"))
        assertEquals("original", vm.hermesChatStore.pending("a")!!.getJSONObject("body").getString("id"))
        vm.hideChatBackendBanner("a", true)
        assertTrue(HermesChatStore(context).bannerHidden("a"))
        var restored = true
        vm.restoreChatBackend("a") { restored = it }
        dispatcher.scheduler.runCurrent()
        assertFalse(restored)
        assertTrue(vm.chatBackendFallingBack("a"))
        available = true
        vm.restoreChatBackend("a") { restored = it }
        dispatcher.scheduler.runCurrent()
        assertTrue(restored)
        assertTrue(vm.usesHermes("a"))
        assertFalse(vm.chatBackendBannerHidden("a"))
    }

    @Test fun approvedRelationshipFromNormalDialoguePersistsInItsOwnWorldline() = runBlocking {
        val store = ChatStore(context)
        val alt = Worldline("61e3dea6-8e8b-4218-a847-0a97653ea3dd", "其他世界线")
        store.save(listOf(conversation(), conversation().copy(id = "b", worldline = alt)))
        val userText = "那我们就一起开店，做生意搭档吧。"
        val reply = "好，我们就正式当合伙人。"
        val vm = ChatViewModel(context, store) { _, messages, _, _ ->
            assertTrue(messages.any { it.content.contains("relationshipUpdate") })
            JSONObject().put("message", reply).put("relationshipUpdate", JSONObject().put("first", "a")
                .put("second", RELATIONSHIP_USER).put("label", "合伙人").put("userEvidence", "做生意搭档吧")
                .put("replyEvidence", "正式当合伙人")).toString()
        }
        vms.put("reply", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.requestReply(vm.conversations.first { it.id == "a" }, userText)
        repeat(200) {
            dispatcher.scheduler.advanceTimeBy(100)
            dispatcher.scheduler.runCurrent()
            if (vm.busy) delay(5)
        }
        val message = vm.conversations.first { it.id == "a" }.messages.last()
        val record = checkNotNull(message.storyRecord)
        assertTrue(record.isRelationshipOnly())
        assertTrue(vm.roleRelationships.isEmpty())
        var result = "未返回"
        vm.resolveStoryRecord("a", message.id, record, true, vm.storyReviewRevision(BASE_WORLDLINE)) {
            result = it.orEmpty()
        }
        repeat(200) {
            dispatcher.scheduler.runCurrent()
            if (vm.busy) delay(5)
        }
        assertEquals("", result)
        assertEquals("合伙人", vm.roleRelationships.single().label)
        assertTrue(vm.roleRelationships.single().chatEnabled)
        assertFalse(vm.roleRelationships.single().roomEnabled)
        assertTrue(relationshipRing(vm.roleRelationships, "b", setOf("b", RELATIONSHIP_USER)).isEmpty())
        assertEquals("confirmed", store.load().first { it.id == "a" }.messages.last().storyRecord?.state)
    }

    @Test fun storyAdvanceRejectsAnUnlinkedDraftAndPublishesTheRepairedOpening() = runBlocking {
        val store = ChatStore(context)
        val history = listOf(
            ChatMessage(text = "老师跟爱丽丝走进游戏厅。", mine = false, mode = "story", time = 100),
            ChatMessage(text = "（到了咖啡厅）", mine = true, mode = "dialogue", time = 200),
            ChatMessage(text = "爱丽丝从游戏厅出发，到咖啡厅和老师会合。", mine = false, mode = "dialogue", time = 300))
        store.save(listOf(conversation().copy(mode = "story", messages = history)))
        var drafts = 0
        val vm = ChatViewModel(context, store) { _, messages, _, _ ->
            if (messages.first().content.startsWith("你是剧情接续编辑")) {
                JSONObject().put("handoff", JSONObject().put("evidence", "到了咖啡厅")
                    .put("opening", "老师在咖啡厅等，爱丽丝才从游戏厅出发").put("anchor", "咖啡厅")).toString()
            } else {
                assertTrue(messages.last { it.role == "user" }.content.contains("爱丽丝才从游戏厅出发"))
                drafts++
                if (drafts == 1) "老师和爱丽丝继续挑选游戏厅的奖品。" else "爱丽丝收好游戏币，沿着街道朝咖啡厅走去。"
            }
        }
        vms.put("story-handoff", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.setModeSuggestions(false)
        vm.startStoryLife("a", "advance")
        suspend fun runUntilIdle() {
            repeat(200) {
                dispatcher.scheduler.advanceTimeBy(100)
                dispatcher.scheduler.runCurrent()
                if (vm.busy) delay(4)
            }
        }
        runUntilIdle()
        assertEquals(1, drafts)
        assertEquals(3, store.load().single().messages.size)
        val job = vm.lifeRows().single()
        assertEquals("new", job.getString("state"))
        vm.checkLifeNow(job.getString("id"))
        runUntilIdle()
        assertEquals(2, drafts)
        assertTrue(store.load().single().messages.last().text.contains("朝咖啡厅走去"))
    }

    @Test fun strictSceneChecksTheCastBeforeSendingAndKeepsTheIncomingRoleOutOfPrivateHistory() = runBlocking {
        val line = Worldline("7511a96f-b12d-410d-bfa7-379b8a22abc8", "校园", strict = true)
        val cafe = StoryPosition("咖啡厅")
        val first = conversation().copy(mode = "story", worldline = line, name = "日奈", messages = listOf(
            ChatMessage(text = "（到了咖啡厅）", mine = true, mode = "story", time = 100, confirmedStoryPosition = cafe),
            ChatMessage(text = "日奈把只告诉你的私事写在蓝色订单上。", mine = false, mode = "story", time = 110)))
        val outsider = first.copy(id = "b", name = "爱丽丝", messages = emptyList())
        val store = ChatStore(context)
        store.save(listOf(first, outsider))
        var calls = 0
        val vm = ChatViewModel(context, store) { _, prompt, _, _ ->
            calls++
            assertFalse(prompt.last().content.contains("蓝色订单"))
            if (calls == 1) "爱丽丝到了。" else """
                我收起桌上的东西，在咖啡厅留出对面的位置。日奈继续留在这儿，我们把方才那一幕轻轻收住。
                等候的时候，门口几次传来脚步声。又过了一会儿，爱丽丝来到咖啡厅，找到桌子边等候的我们。
                我们一起和爱丽丝打了个招呼。大家在咖啡厅坐定，留出空当接下来的话。
            """.trimIndent()
        }
        vms.put("strict-scene-cast", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.selectWorldline(line.id)
        vm.startStoryLife(outsider.id, "advance")
        assertTrue(requireNotNull(vm.worldlineConflict).advancing)
        vm.dismissWorldlineConflict()
        val text = "（向爱丽丝打招呼）"
        vm.updateDraft(outsider.id, "story", text)
        assertFalse(vm.enqueueMessage(outsider.id, "story", text))
        assertTrue(rows().isEmpty())
        val pending = requireNotNull(vm.worldlineConflict)
        val change = requireNotNull(pending.sceneChange)
        assertEquals(setOf(first.id), change.from.stamp.present)
        val choice = defaultStrictSceneChoice(change)
        val revised = vm.draftStrictSceneTransition(pending, choice)
        assertEquals(2, calls)
        assertTrue(vm.confirmStrictSceneTransition(pending, choice, revised))
        val saved = requireNotNull(vm.currentStrictScene(line.id))
        assertEquals(setOf(first.id, outsider.id), saved.stamp.present)
        assertEquals("咖啡厅", saved.stamp.position.location)
        assertFalse(strictSceneRosterReference(outsider, vm.conversations, saved).contains("蓝色订单"))
        assertTrue(vm.enqueueMessage(outsider.id, "dialogue", "手机消息可以照常发送"))
    }

    @Test fun strictCrossRoomDraftNeedsAValidTransitionAndStillLetsPhoneMessagesThrough() = runBlocking {
        val line = Worldline("7511a96f-b12d-410d-bfa7-379b8a22abc8", "校园", strict = true)
        val cafeRoom = conversation().copy(mode = "story", worldline = line,
            messages = listOf(ChatMessage(text = "（到了咖啡厅）", mine = true, mode = "story", time = 10,
                confirmedStoryPosition = StoryPosition("咖啡厅"))))
        val shopRoom = cafeRoom.copy(id = "b", name = "爱丽丝", messages = emptyList())
        val store = ChatStore(context)
        store.save(listOf(cafeRoom, shopRoom))
        val vm = ChatViewModel(context, store)
        vms.put("strict-cross-room", vm)
        loaded(vm)
        val text = "（到了蛋糕店）"
        vm.updateDraft(shopRoom.id, "story", text)
        assertFalse(vm.enqueueMessage(shopRoom.id, "story", text))
        val prompt = requireNotNull(vm.worldlineConflict)
        assertEquals("咖啡厅", prompt.conflict.current.position.location)
        assertTrue(rows().isEmpty())
        val wrongDeparture = "我从车站来到蛋糕店。"
        vm.updateDraft(shopRoom.id, "story", wrongDeparture)
        assertFalse(vm.enqueueMessage(shopRoom.id, "story", wrongDeparture))
        val contradictory = requireNotNull(vm.worldlineConflict)
        assertTrue(contradictory.conflict.wrongDeparture)
        assertFalse(vm.confirmWorldlineTransition(contradictory, contradictory.conflict.draftTransition))
        vm.updateDraft(shopRoom.id, "story", text)
        assertFalse(vm.enqueueMessage(shopRoom.id, "story", text))
        assertFalse(vm.confirmWorldlineTransition(prompt, "我离开了车站，来到蛋糕店。"))
        assertEquals(text, draftFor(vm.drafts, shopRoom.id, "story"))
        assertTrue(vm.confirmWorldlineTransition(prompt, prompt.conflict.draftTransition))
        assertNull(vm.worldlineConflict)
        assertEquals("蛋糕店", vm.currentWorldlinePosition(line.id)?.position?.location)
        assertTrue(vm.enqueueMessage(cafeRoom.id, "dialogue", "我到车站了。"))
        assertEquals("蛋糕店", vm.currentWorldlinePosition(line.id)?.position?.location)
        assertEquals(2, rows().size)
    }

    @Test fun separateContinuityAnalysisPersistsRelationshipAndModeWhenTheChatModelReturnsOnlyText() = runBlocking {
        val store = ChatStore(context)
        store.save(listOf(conversation()))
        var reviews = 0
        val vm = ChatViewModel(context, store) { _, messages, _, _ ->
            if (messages.first().content.startsWith("你是会话联动分析器")) {
                reviews++
                JSONObject().put("relationshipUpdate", JSONObject().put("label", "恋人")
                    .put("userEvidence", "愿意成为我的唯一吗").put("replyEvidence", "我也只想成为老师的那一个"))
                    .put("modeSuggestion", JSONObject().put("target", "story").put("reason", "可以接着写见面的场景")
                        .put("evidence", "我已经在门口了")).toString()
            } else JSONObject().put("message", "我也只想成为老师的那一个。我这就来开门。").toString()
        }
        vms.put("continuity-review", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.requestReply(vm.conversations.single(), "愿意成为我的唯一吗？我已经在门口了。")
        repeat(250) {
            dispatcher.scheduler.advanceTimeBy(100)
            dispatcher.scheduler.runCurrent()
            if (vm.busy) delay(4)
        }
        val saved = store.load().single().messages.first { it.storyRecord?.relation != null }
        assertEquals(1, reviews)
        assertEquals("恋人", saved.storyRecord?.relation?.label)
        assertEquals("proposed", saved.storyRecord?.state)
        assertEquals("story", saved.modeSuggestion?.target)
        assertTrue(vm.roleRelationships.isEmpty())
    }

    @Test fun explicitMutualRelationshipPersistsWithoutTheModelsOptionalField() = runBlocking {
        val store = ChatStore(context)
        store.save(listOf(conversation()))
        val vm = ChatViewModel(context, store) { _, _, _, _ ->
            JSONObject().put("message", "我也爱你，愿意。以后就一起走下去吧。").toString()
        }
        vms.put("certain-relation", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.requestReply(vm.conversations.single(), "我爱你，你愿意和我成为恋人吗")
        repeat(200) {
            dispatcher.scheduler.advanceTimeBy(100)
            dispatcher.scheduler.runCurrent()
            if (vm.busy) delay(4)
        }
        assertEquals("恋人", vm.roleRelationships.single().label)
        assertEquals("confirmed", store.load().single().messages.firstNotNullOf { it.storyRecord }.state)
    }

    @Test fun aNewUserMessageSupersedesAnUnfinishedCharacterReply() = runBlocking {
        val store = ChatStore(context)
        store.save(listOf(conversation()))
        val entered = CompletableDeferred<Unit>()
        var callCount = 0
        val vm = ChatViewModel(context, store) { _, prompt, control, _ ->
            if (prompt.first().content.startsWith("你是会话联动分析器")) return@ChatViewModel "{}"
            ++callCount
            if (callCount == 1) {
                entered.complete(Unit)
                while (!control.isStopped) kotlinx.coroutines.delay(20)
                control.checkStopped()
            }
            JSONObject().put("message", "我收到新消息了").toString()
        }
        vms.put("interrupt", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        vm.requestReply(vm.conversations.single(), "第一条")
        repeat(200) {
            dispatcher.scheduler.runCurrent()
            if (!entered.isCompleted) delay(4)
        }
        assertTrue(entered.isCompleted)
        assertTrue(vm.enqueueMessage("a", "dialogue", "改一下，先看这条"))
        repeat(150) {
            dispatcher.scheduler.advanceTimeBy(40)
            dispatcher.scheduler.runCurrent()
            if (vm.busy) delay(2)
        }
        assertFalse(vm.busy)
        assertEquals(1, callCount)
        assertEquals("正在回复…", vm.chatActivityLabel("a", "dialogue"))
        assertNull(vm.chatActivityLabel("a", "story"))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        repeat(200) {
            dispatcher.scheduler.advanceTimeBy(100)
            dispatcher.scheduler.runCurrent()
            if (callCount < 2 || vm.busy) delay(4)
        }
        assertEquals(2, callCount)
        val stored = store.load().single().messages
        assertEquals(listOf("第一条", "改一下，先看这条"), stored.filter { it.mine }.map { it.text })
        assertEquals(listOf("我收到新消息了"), stored.filterNot { it.mine }.map { it.text })
        assertNull(vm.chatActivityLabel("a", "dialogue"))
    }

    @Test fun followupSaveAndQueuedChatPreserveBothConversations()=runBlocking {
        val backing=ChatStore(context);backing.save(listOf(conversation(),conversation().copy(id="b")))
        val cfg=ApiConfig("https://example.invalid","x".repeat(32),"")
        val source=hermesConfigScope(cfg)
        val researchStore=ResearchChatStore(context)
        val engine=ResearchChatEngine(researchStore::load,researchStore::save,{_,_->error("unexpected network")},{source},{_,_->},{})
        val request=nativePageRequest(JSONArray().put(JSONObject().put("name","资料.txt").put("text","费用120")),"",1)
        val parent=engine.register("a",source,"核对费用",request,true,"parent-user")
        val result=JSONObject().put("schema","kivotos-hermes-native-result-v1").put("operation","readset").put("modelCalled",false)
            .put("documents",JSONArray().put(JSONObject().put("id","D1").put("name","资料.txt").put("sha256","a".repeat(64)).put("content","1|费用120")))
        researchStore.save(listOf(JSONObject(parent.toString()).put("stage","done").put("readResult",result).put("answer","费用120")))
        val store=PausingStore(backing)
        var requests=0
        val vm=ChatViewModel(context,store){_,prompt,_,_->if(!prompt.first().content.startsWith("你是会话联动分析器"))requests++;"{\"message\":\"收到\"}"}
        vms.put("interleaving",vm);loaded(vm)
        vm.cloudConfig=cfg;vm.config=ApiConfig("https://example.invalid","fake","model",false)
        val submit=CoroutineScope(dispatcher).launch{vm.submitResearchFollowup("a",parent.getString("id"),"确认费用","追问资料：确认费用",source,null,false)}
        dispatcher.scheduler.runCurrent()
        assertTrue(store.entered.isCompleted);assertTrue(vm.busy)
        assertTrue(vm.enqueueMessage("b","dialogue","另一条普通消息"))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
        dispatcher.scheduler.advanceTimeBy(6000);dispatcher.scheduler.runCurrent()
        assertEquals(0,requests)
        store.resume.complete(Unit)
        repeat(300){dispatcher.scheduler.advanceTimeBy(100);dispatcher.scheduler.runCurrent();if(submit.isCompleted && !vm.busy && vm.queuedTexts("b","dialogue").isEmpty())return@repeat;delay(10)}
        assertTrue(submit.isCompleted);assertEquals(1,requests)
        val saved=backing.load()
        assertTrue(saved.first{it.id=="a"}.messages.any{it.mine&&it.text.contains("确认费用")})
        assertTrue(saved.first{it.id=="a"}.messages.any{it.detail.startsWith("research-chat:")})
        assertTrue(saved.first{it.id=="b"}.messages.any{it.mine&&it.text=="另一条普通消息"})
        assertEquals(saved,vm.conversations)
    }

    @Test fun alreadyCommittedQueueEntryIsNotReplayedOnRestart()=runBlocking {
        ChatStore(context).save(listOf(conversation().copy(messages=listOf(ChatMessage(id="accepted",text="hello",mine=true,mode="dialogue")))))
        queue(listOf(row("accepted")))
        val vm=ChatViewModel(context);vms.put("known",vm);loaded(vm)
        dispatcher.scheduler.advanceTimeBy(6000);dispatcher.scheduler.runCurrent()
        assertTrue(rows().isEmpty())
        assertEquals(1,vm.conversations.single().messages.size)
    }
}
