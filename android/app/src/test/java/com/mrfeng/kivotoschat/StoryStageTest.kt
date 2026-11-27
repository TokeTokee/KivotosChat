package com.mrfeng.kivotoschat

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StoryStageTest {
    private val main=StandardTestDispatcher()
    private val models=ViewModelStore()
    private val frame=StageFrame("咖啡厅","cafe","向导","bright","门铃轻响。","想听听今天的发现吗？",listOf("先找个座位吧。","我们去窗边看一看吧。"),listOf("向导"))

    @Test fun truncatedChapterRegeneratesOnceWithSameBudgetAndKeepsShorterTarget()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="stage-truncate",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val targets=mutableListOf<String>()
        val budgets=mutableListOf<Int>()
        val prefixes=mutableListOf<List<ApiMessage>>()
        val script="""{"scene":{"place":"咖啡厅","onStage":["向导"]},"beats":[["向导","进来吧。"],{"speaker":"向导","line":"想坐哪里？","choices":["窗边。","里面。"],"reactions":["我开一点窗。","里面安静些。"]},["向导","跟我来。"]]}"""
        val vm=ChatViewModel(context,store){config,messages,_,_->
            targets+=JSONObject(messages.last().content).getJSONArray("targetLines").toString()
            budgets+=config.responseTokens
            prefixes.add(messages.dropLast(1))
            if(targets.size==1)completedReplyText(JSONObject("""{"finish_reason":"length","message":{"content":"半段剧本"}}"""))
            else script
        }
        models.put("stage-truncate",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        fun live()=vm.conversations.single()
        vm.stageTurn(room.id,live().stageAnchor(),"","",ReplyControl(),true,StageAction.Next)
        assertEquals(listOf("[30,40]","[15,20]"),targets)
        assertEquals(budgets[0],budgets[1])
        assertEquals(prefixes[0],prefixes[1])
        assertEquals(listOf("进来吧。"),live().messages.mapNotNull{it.stage?.line})
        assertEquals(listOf("我开一点窗。","里面安静些。"),live().stageRoute!!.remaining[0].reactions)
        vm.stageTurn(room.id,live().stageAnchor(),"","",ReplyControl(),true,StageAction.Prefetch)
        main.scheduler.runCurrent()
        assertEquals("[15,20]",targets.last())
        assertEquals(3,targets.size)
        assertEquals(1,live().messages.size)
    }

    @Test fun lengthRecoveryStopsAfterOneRetryAndLeavesOtherFailuresAlone()=runBlocking {
        val budget=StageBatchSizing(30..40)
        val attempted=mutableListOf<IntRange>()
        val failure=runCatching{budget.request({}){attempted+=it;throw OutputLengthLimit()}}.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("15～20"))
        assertEquals(listOf(30..40,15..20),attempted)
        val failed=runCatching{budget.request({}){attempted+=it;throw java.io.IOException("timeout")}}.exceptionOrNull()
        assertEquals("timeout",failed?.message)
        assertEquals(7..10,attempted.last())
        assertEquals(3,attempted.size)
        var cancelledAttempts=0
        val cancelled=runCatching{budget.request({throw CancellationException("stop")}){cancelledAttempts++;throw OutputLengthLimit()}}.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertEquals(1,cancelledAttempts)
        var minimumAttempts=0
        val minFailure=runCatching{StageBatchSizing(3..3).request({}){minimumAttempts++;throw OutputLengthLimit()}}.exceptionOrNull()
        assertTrue(minFailure?.message.orEmpty().contains("3 句"))
        assertEquals(1,minimumAttempts)
    }

    @Test fun unfinishedStopDuringPrefetchCanRecoverBeforeCurrentChapterEnds()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="stage-format",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val gate=CompletableDeferred<Unit>()
        val queries=mutableListOf<JSONObject>()
        val vm=ChatViewModel(context,store){_,messages,_,_->
            queries+=JSONObject(messages.last().content)
            val n=queries.size
            if(n==2)gate.await()
            if(n==2 || n==3){
                val partial="""{"scene":{"place":"图书馆"},"beats":[{"narration":"灯亮了。"},["向导","一。"],["向导","二。"],["向导","三。"]"""
                completedReplyText(JSONObject().put("finish_reason","stop").put("message",JSONObject().put("content",partial)))
            }else{
                val rows=(1..4).map{i->frame.copy(line="段"+n+"句"+i,narration="",choices=if(i==2)frame.choices else emptyList()).json()
                    .put("reactions",org.json.JSONArray(if(i==2)listOf("好，靠窗。","好，里面。") else emptyList()))}
                JSONObject().put("beats",org.json.JSONArray(rows)).toString()
            }
        }
        models.put("format-retry",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        fun live()=vm.conversations.single()
        suspend fun play(action:StageAction,line:String="")=vm.stageTurn(room.id,live().stageAnchor(),line,"",ReplyControl(),true,action)
        play(StageAction.Next)
        val head=live().stageRoute!!.batch
        play(StageAction.Prefetch);main.scheduler.runCurrent()
        assertTrue(vm.stageBufferInfo(head)!!.label.contains("正在准备"))
        play(StageAction.Next);play(StageAction.Prefetch);main.scheduler.runCurrent()
        assertEquals(2,queries.size)
        gate.complete(Unit);main.scheduler.runCurrent()
        assertTrue(vm.stageBufferInfo(head)!!.issue.contains("解析"))
        assertEquals("[15,20]",queries.last().getJSONArray("targetLines").toString())
        assertTrue(queries.last().has("rewrite"))
        assertEquals(2,live().messages.count{it.stage!=null})
        play(StageAction.RetryPrefetch);main.scheduler.runCurrent()
        assertTrue(vm.stageBufferInfo(head)!!.label.contains("已备两批"))
        assertEquals("[30,40]",queries[3].getJSONArray("targetLines").toString())
        play(StageAction.Choice,frame.choices[0]);play(StageAction.Next);play(StageAction.Next)
        assertEquals("段4句1",live().messages.last().stage?.line)
        assertEquals(5,queries.size)
    }
    @Test fun quickOpeningKeepsFullSizeForReservedChapter()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="fast-stage",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val targets=mutableListOf<String>()
        val script="""{"scene":{"place":"门口","onStage":["向导"]},"beats":[["向导","来啦。"],{"speaker":"向导","line":"坐哪儿？","choices":["这里。","窗边。"],"reactions":["好。","这边请。"]},["向导","到了。"]]}"""
        val vm=ChatViewModel(context,store){_,messages,_,_->
            val payload=JSONObject(messages.last().content)
            targets+=payload.getJSONArray("targetLines").toString()
            if(targets.size==2){
                val invalid=JSONObject(script)
                invalid.getJSONArray("beats").getJSONObject(1).remove("choices")
                invalid.getJSONArray("beats").getJSONObject(1).remove("reactions")
                invalid.toString()
            }else{
                if(targets.size==3)assertTrue(payload.getString("rewrite").contains("选择"))
                script
            }
        }
        models.put("fast-stage",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.stageTurn(room.id,"","","",ReplyControl(),true,StageAction.QuickStart)
        val head=vm.conversations.single().stageAnchor()
        assertTrue(runCatching{vm.stageTurn(room.id,head,"","",ReplyControl(),true,StageAction.QuickStart)}.isFailure)
        vm.stageTurn(room.id,head,"","",ReplyControl(),true,StageAction.Prefetch)
        main.scheduler.runCurrent()
        assertEquals(listOf("[6,10]","[30,40]","[15,20]"),targets)
        assertEquals(1,vm.conversations.single().messages.size)
    }

    @Test fun stepRepairUsesOriginalInputAndPublishesOnlyCorrectedScene()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="fix-stage",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val requests=mutableListOf<JSONObject>()
        val vm=ChatViewModel(context,store){config,messages,_,_->
            assertTrue(config.stageOutput)
            requests+=JSONObject(messages.last().content)
            if(requests.size==1)"""{"choices":[]}""" else "本幕：\n```JSON\n"+frame.json()+"\n```"
        }
        models.put("fix-stage",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.stageTurn(room.id,"","到了。","门口见",ReplyControl())
        assertEquals(2,requests.size)
        assertTrue(requests.last().getString("rewrite").contains("choices"))
        assertEquals("门口见",requests.last().getString("directorNote"))
        assertEquals(listOf("到了。",frame.body()),store.load().single().messages.map{it.text})
    }

    @Test fun structuredFenceKeepsQuotedTicksAndRejectsAmbiguousResponses() {
        val marked="说明\r\n```JSON\r\n"+frame.copy(line="我读到 ``` 三个符号。").json()+"\r\n```\r\n结束"
        assertTrue(decodeStage(marked,listOf("向导"),null).line.contains("```"))
        for(bad in listOf(marked+"\n{}",marked+"\n"+marked,marked.replace("```JSON","```bash")))
            assertTrue(runCatching{decodeStage(bad,listOf("向导"),null)}.isFailure)
        val data=frame.json().put("v",1.8)
        assertNull(stageFrame(data));assertNotNull(stageFrame(data.put("v",1L)))
    }

    @Test fun shortStagePlaysAndWarmsSuccessiveFlashBatches()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="flash-short",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val calls=mutableListOf<JSONObject>()
        val vm=ChatViewModel(context,store){cfg,messages,ctl,_->
            ctl.stageUsage=StageUsage(100,20,0)
            assertEquals("quick-fixture",cfg.model);assertTrue(cfg.shortStageOutput)
            val wire=nativeJsonRequest(cfg)!!
            assertFalse(wire.has("response_format"));assertEquals("disabled",wire.getJSONObject("thinking").getString("type"))
            assertEquals(1500,wire.getInt("max_tokens"))
            calls+=JSONObject(messages.last().content)
            val n=calls.size
            (1..8).joinToString("\n"){"@1：第"+n+"段第"+it+"句"}+"\n选项：坐窗边。｜我给你开窗。\n选项：坐里面。｜这边很安静。"
        }
        models.put(room.id,vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.config=ApiConfig(baseUrl="https://api.deepseek.com",model="long",intentModel="quick-fixture",jsonOutput=true)
        vm.setStageStyle(room.id,"short")
        fun live()=vm.conversations.single()
        suspend fun play(a:StageAction,line:String="")=vm.stageTurn(room.id,live().stageAnchor(),line,"",ReplyControl(),true,a)
        play(StageAction.Next);play(StageAction.Prefetch);main.scheduler.runCurrent()
        assertEquals(listOf("[8,10]","[8,10]"),calls.map{it.getJSONArray("targetLines").toString()})
        assertEquals(2,vm.stageSamples.size)
        assertEquals(20L,vm.stageSamples.first().usage!!.output)
        assertEquals("第1段第8句",calls.last().getJSONObject("handoff").getString("lastWords"))
        assertEquals("第1段第8句",calls.last().getJSONArray("upcoming").let{it.getJSONArray(it.length()-1).getString(3)})
        repeat(6){play(StageAction.Next)}
        play(StageAction.Choice,"坐窗边。");assertEquals("我给你开窗。",live().messages.last().stage?.line)
        play(StageAction.Next);assertEquals("第2段第1句",live().messages.last().stage?.line);assertEquals(2,calls.size)
        play(StageAction.Prefetch);main.scheduler.runCurrent()
        assertTrue(vm.stageBufferInfo(live().stageRoute!!.batch)!!.ready)
        assertTrue(vm.stageBufferInfo(live().stageRoute!!.batch)!!.timing.contains("备稿用时"))
        repeat(6){play(StageAction.Next)}
        play(StageAction.Choice,"坐里面。");play(StageAction.Next)
        assertEquals("第3段第1句",live().messages.last().stage?.line);assertEquals(3,calls.size)
        vm.stageTurn(room.id,live().stageAnchor(),"一起出发。","请留在图书馆。",ReplyControl(),true,StageAction.Write,listOf("向导"))
        assertEquals("一起出发。",calls.last().getString("teacherLine"))
        val saved=store.load().single()
        assertEquals("short",saved.stageStyle);assertTrue(saved.stageRoute!!.short)
        assertEquals(7,saved.stageRoute!!.remaining.size)
        assertEquals("请留在图书馆。",saved.stageRoute!!.direction)
        assertEquals("向导",calls.last().getJSONArray("openingCast").getString(0))
        play(StageAction.Prefetch);main.scheduler.runCurrent()
        assertEquals("请留在图书馆。",calls.last().getString("directorNote"))
    }

    @Test fun restoredShortRouteRegeneratesFromRevisedPhoneBeforePlayingBufferedLines()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val phone=ChatMessage(id="phone",mine=true,mode="dialogue",time=1,text="六点在东门会合。")
        val room=Conversation(id="phone-stage",name="向导",persona="",mode="story",stageStyle="short",messages=listOf(phone))
        val staleFrame=StageFrame("东门","studio","向导","calm","","旧场景开场。",emptyList(),listOf("向导"),true)
        val played=ChatMessage(id="head",time=2,mine=false,mode="story",text=staleFrame.body(),stage=staleFrame)
        val old=StageRoute("head",3,emptyList(),listOf(StageBeat(staleFrame.copy(line="旧稿第二句。"),emptyList())),short=true,phoneStamp=phoneHandoff(room,true).stamp)
        val corrected=phone.copy(text="改到展馆西门，六点十分见。")
        store.save(listOf(room.copy(messages=listOf(corrected,played),stageRoute=old)))
        val requests=mutableListOf<List<ApiMessage>>()
        val vm=ChatViewModel(context,store){_,messages,_,_->
            requests+=messages
            (1..8).joinToString("\n"){"@1：西门旁的第"+it+"个窗口开了。"}+"\n选项：去看展板。｜我来带路。\n选项：先歇一会。｜这边有椅子。"
        }
        models.put(room.id,vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.config=ApiConfig(baseUrl="https://api.deepseek.com",model="fixture",intentModel="fixture-flash")
        vm.stageTurn(room.id,"head","","",ReplyControl(),true,StageAction.Next)
        assertEquals(1,requests.size)
        val request=requests.single().joinToString("\n"){it.content}
        assertTrue(request.contains(corrected.text));assertFalse(request.contains("旧稿第二句。"))
        val saved=store.load().single()
        assertEquals(listOf("旧场景开场。","西门旁的第1个窗口开了。"),saved.messages.mapNotNull{it.stage?.line})
        assertEquals(phoneHandoff(saved,true).stamp,saved.stageRoute!!.phoneStamp)
    }

    @Test fun shortStageKeepsValidLinesWhenOptionsOrLastLineAreIncomplete(){
        val names=listOf("向导","优香")
        val raw="地点：图书馆\n旁白：雨停了。\n@1：进来吧。\n优香:书还在。\n@1：我来找。\n@1：\n选项 A：你先看。｜半句"
        val clipped=completedReplyText(JSONObject().put("finish_reason","length").put("message",JSONObject().put("content",raw)),true)
        assertFalse(clipped.contains("半句"))
        val beats=readShortStage(clipped,names,"图书馆",null)
        assertEquals(listOf("向导","优香","向导"),beats.map{it.frame.speaker})
        assertEquals("雨停了。",beats.first().frame.narration);assertTrue(beats.all{it.frame.choices.isEmpty()})
        assertTrue(runCatching{readShortStage(raw.replace("@1","@4"),names,null,null)}.isFailure)
        assertTrue(runCatching{readShortStage(raw,names,"车站",null)}.isFailure)
        assertEquals("deepseek-v4-flash",shortStageModel("","deepseek-v4-flash"))
        assertEquals("",shortStageModel("","deepseek-v4-pro"))
    }

    @Test fun shortContinuationRejectsReplayAndRepairsOptionsWithoutReplacingText(){
        val beats=readShortStage("@1：出门左转，直走两百米。\n@2：「「左转两百米，我记住了！」」\n@1：下车以后再给我回信。",listOf("普拉娜","阿罗娜"),null,null)
        assertEquals("左转两百米，我记住了！",beats[1].frame.line)
        assertTrue(runCatching{checkShortContinuation(beats,beats.take(2).map{it.frame})}.exceptionOrNull() is StageScriptFormatError)
        checkShortContinuation(beats,listOf(beats.first().frame))
        val fixed=repairShortOptions(beats,"选项A：「一起等车。」｜「在这里等。」\n选项B：先去买票。 → 我带路。")
        assertEquals(listOf("一起等车。","先去买票。"),fixed[1].frame.choices)
        assertEquals(listOf("在这里等。","我带路。"),fixed[1].reactions)
        assertEquals(beats.map{it.frame.line},fixed.map{it.frame.line})
    }

    @Test fun shortStageCarriesActualCastAndResolvesOnlyUniqueActorNames(){
        val names=listOf("天童爱丽丝","早濑优香","阿罗娜（Arona）","另一个优香")
        val raw=listOf("地点：图书馆","在场：＠１、@2、Arona","**＠１（沉思）：**书上少了一页。","退场：早濑优香、Arona",
            "【爱丽丝】我认得这个印章。","@1（天童爱丽丝）：看窗边。","入场：@3","【Arona】我找到借条了。","离场：@1").joinToString("\n")
        fun parse(text:String)=readShortStage(text,names,null,null)
        val beats=parse(raw)
        assertEquals("thoughtful",beats.first().frame.mood)
        assertEquals(listOf(names[0],names[0],names[0],names[2]),beats.map{it.frame.speaker})
        assertEquals(listOf(names.take(3),listOf(names[0]),listOf(names[0]),listOf(names[2])),beats.map{it.frame.onStage})
        for(wrong in listOf(raw.replace("早濑优香、Arona","优香、Arona"),raw.replace("、@2、Arona","、@2（爱丽丝）、Arona"),raw.replace("入场：@3","")))
            assertTrue(runCatching{parse(wrong)}.exceptionOrNull() is StageScriptFormatError)
        val next="@1：甲\n@1：乙\n@1：丙"
        assertTrue(runCatching{readShortStage(next,names,null,beats.last().frame)}.exceptionOrNull() is StageScriptFormatError)
        assertEquals(listOf(names[0]),readShortStage(next,names,null,beats.last().frame,newDirection=true).first().frame.onStage)
        assertEquals(beats,parse("意外访客：不要分给允许名单内的任何人。\n"+raw))
        assertTrue(runCatching{readShortStage(raw,names,null,null,listOf(names[0]))}.exceptionOrNull() is StageScriptFormatError)
    }

    @Test fun localStageFrameAppearsBeforeSlowSaveAndNeverCallsTheModel()=runBlocking{
        val shown=frame.copy(choices=emptyList(),linear=true)
        val next=StageBeat(shown.copy(line="这句已经备好。"),emptyList())
        val room=Conversation(id="cached",name="向导",persona="",mode="story",stageStyle="short",
            messages=listOf(ChatMessage(id="anchor",mine=false,time=1,mode="story",text=shown.body(),stage=shown)),
            stageRoute=StageRoute("anchor",3,emptyList(),listOf(next,next),"batch",short=true))
        var saved=listOf(room)
        val commit=CompletableDeferred<Unit>()
        val storage=object:ConversationStorage{
            override suspend fun load()=saved
            override suspend fun save(conversations:List<Conversation>){commit.await();saved=conversations}
        }
        val vm=ChatViewModel(RuntimeEnvironment.getApplication(),storage){_,_,_,_->error("Reading cached text must stay local")}
        models.put(room.id,vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        val preview=CompletableDeferred<ChatMessage>()
        val play=async{vm.stageTurn(room.id,"anchor","","",ReplyControl(),true,StageAction.Next,onLocalFrame={preview.complete(it)})}
        try{
            val ready=withTimeout(4000){preview.await()}
            assertEquals("这句已经备好。",ready.stage!!.line)
            assertFalse(play.isCompleted)
            assertEquals("anchor",saved.single().stageAnchor())
            commit.complete(Unit);play.await()
            assertEquals(ready.id,saved.single().stageAnchor())
            assertEquals(1,saved.single().stageRoute!!.remaining.size)
        }finally{commit.complete(Unit)}
    }

    @Test fun namedChoiceResponseAndNearbyActionSurviveRestoringRoute(){
        val names=listOf("阿罗娜","普拉娜")
        val raw="在场：@2、@1\n@1：图册夹着便签。\n普拉娜打开桌上的登记册。\n@2：从哪里查起？\n选项A：老师：查登记。\n回应A：@1：我去翻找。\n选项B：看纸条。\n回应B：@2：我来核对。\n@1：一起找找。\n@2：找到页码了。"
        val beats=readShortStage(raw,names,null,null)
        val pick=beats[1]
        assertEquals(listOf("查登记。","看纸条。"),pick.frame.choices)
        assertTrue(pick.frame.narration.contains("登记册"))
        val saved=StageRoute("save",4,emptyList(),beats.drop(1),short=true)
        assertEquals(names,readStageRoute(saved.json())!!.remaining[0].reactionSpeakers)
        val route=readStageRoute(saved.copy(reactions=pick.reactions,reactionSpeakers=pick.reactionSpeakers,remaining=beats.drop(2)).json())
        names.forEachIndexed{i,name->
            val played=queuedStage(route,"save",pick.frame,StageAction.Choice,pick.frame.choices[i])!!.first().frame
            assertEquals(name,played.speaker)
            assertEquals(listOf("我去翻找。","我来核对。")[i],played.line)
        }
        assertTrue(readShortStage("在场：@1\n@1：甲。\n@1：乙。\n@1：丙。\n选项A：一。\n回应B：甲。\n选项B：二。｜@2：乙。",names,null,null).all{it.reactions.isEmpty()})
    }
    @Test fun interleavedOpeningQuotesRetainNewStageDirectionsAndCastChanges(){
        val beats=readShortStage("在场：@1、@2\n@1：先把借阅登记簿找出来。\n@2：我们需要打开柜门。\n@1：纸条后面还有一行字。\n@2：钥匙藏在旧信封里。\n@1：先用铅笔把纸压平。",listOf("甲","乙"),null,null)
        val past=listOf(beats[0].frame,beats[2].frame)
        val next=shortContinuation(listOf(beats[0].copy(frame=beats[0].frame.copy(narration="甲把椅子拉近。")))+beats.drop(1),past,true)
        assertEquals(listOf(1,3,4).map{beats[it].frame.line},next.map{it.frame.line})
        assertEquals("甲把椅子拉近。",next[0].frame.narration)
        assertEquals(5,shortContinuation(beats,past.map{it.copy(onStage=listOf("甲"))},true).size)
        val pick=beats[0].copy(frame=beats[0].frame.copy(choices=listOf("甲","乙")),reactions=listOf("答一","答二"))
        assertEquals(5,shortContinuation(listOf(pick)+beats.drop(1),past,true).size)
    }
    @Test fun reportedCacheRateUsesOnlyCoveredInput(){
        val samples=listOf(null,StageUsage(100,0,0),StageUsage(900,10,810)).map{StageSample("w","c","flash","备稿",100,"成功",it)}
        val report=stageReport(samples)
        assertTrue(report.contains("81.0%（有数据 2/3）"));assertTrue(report.contains("缓存命中 —"))
        assertEquals(StageUsage(10,5,0),stageUsage(JSONObject("""{"prompt_tokens":10,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":0}}""")))
    }
    @Test fun rewriteLatestPhoneReplyInPlaceAndIgnoreStaleSelection()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val old=ChatMessage(text="先前回复",mine=false,mode="dialogue")
        val target=ChatMessage(text="最新回复",mine=false,mode="dialogue")
        val room=Conversation(name="向导",persona="自然",mode="dialogue",messages=listOf(old,target))
        store.save(listOf(room))
        val calls=mutableListOf<String>()
        val vm=ChatViewModel(context,store){cfg,rows,_,_->
            calls+=cfg.model
            assertTrue(rows.last().content.contains("更简短"))
            "好呀"
        }
        models.put("rewrite-floor",vm)
        repeat(400){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.rewriteFloor(room.id,vm.conversations.single().messages.first(),"更简短","")
        assertTrue(calls.isEmpty())
        vm.rewriteFloor(room.id,vm.conversations.single().messages.last(),"更简短","")
        repeat(400){main.scheduler.runCurrent();if(vm.busy)delay(5)}
        assertEquals(listOf(vm.config.model),calls)
        val messages=store.load().single().messages
        assertEquals(listOf(old.id,target.id),messages.map{it.id})
        assertEquals(listOf("先前回复","好呀"),messages.map{it.text})
    }

    @Before fun setup(){Dispatchers.setMain(main)}
    @After fun cleanup(){models.clear();main.scheduler.runCurrent();Dispatchers.resetMain()}
    @Test fun preparedChapterStaysOutOfHistoryAndCustomSpeechDiscardsIt()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val room=Conversation(id="guide",name="向导",persona="",mode="story")
        store.save(listOf(room))
        val queries=mutableListOf<JSONObject>()
        val vm=ChatViewModel(context,store){_,messages,_,_->
            queries+=JSONObject(messages.last().content)
            val batch=queries.size
            val rows=(1..4).map{i->frame.copy(line="段${batch}句${i}",narration="",choices=if(i==2)frame.choices else emptyList()).json()
                .put("reactions",org.json.JSONArray(if(i==2)listOf("好，靠窗。","好，里面。") else emptyList()))}
            JSONObject().put("beats",org.json.JSONArray(rows)).toString()
        }
        models.put("warm-stage",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        fun live()=vm.conversations.single()
        suspend fun turn(action:StageAction,line:String="")=vm.stageTurn(room.id,live().stageAnchor(),line,"",ReplyControl(),true,action)
        turn(StageAction.Next)
        turn(StageAction.Prefetch)
        main.scheduler.runCurrent()
        assertEquals(3,queries[1].getJSONArray("upcoming").length())
        assertEquals(1,live().messages.count{it.stage!=null})
        turn(StageAction.Next)
        turn(StageAction.Choice,frame.choices[0])
        assertEquals("好，靠窗。",live().messages.last().stage?.line)
        turn(StageAction.Next)
        turn(StageAction.Next)
        assertEquals("段2句1",live().messages.last().stage?.line)
        assertEquals(2,queries.size)
        turn(StageAction.Prefetch)
        main.scheduler.runCurrent()
        turn(StageAction.Write,"去天台")
        assertEquals("去天台",queries.last().getString("teacherLine"))
        assertEquals(0,queries.last().getJSONArray("upcoming").length())
        assertEquals("段4句1",live().messages.last().stage?.line)
        assertFalse(store.load().single().messages.any{it.stage?.line?.startsWith("段3")==true})
        turn(StageAction.Prefetch)
        main.scheduler.runCurrent()
        assertEquals(5,queries.size)
        vm.discardStageBuffer()
    }
    @Test fun fullTurnUsesPhoneHistoryAndSeparateNoteAndStoresOnlyDeliveredStory()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val room=Conversation(id="stage-room",name="向导",persona="温和",mode="story",
            messages=listOf(ChatMessage(text="我快到咖啡厅了",mine=false,mode="dialogue")))
        val store=ChatStore(context)
        store.save(listOf(room))
        val prompts=mutableListOf<List<ApiMessage>>()
        var output=frame.json().toString()
        val vm=ChatViewModel(context,store){_,messages,_,_->prompts+=messages;output}
        models.put("stage",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        assertTrue(vm.loaded)
        vm.stageTurn(room.id,"","","等会再让同伴进来",ReplyControl())
        val first=vm.conversations.single().messages.last()
        assertEquals(frame,first.stage)
        assertTrue(prompts.first().any{it.content.contains("我快到咖啡厅了")})
        assertEquals("",JSONObject(prompts.last().last().content).getString("teacherLine"))
        assertEquals("等会再让同伴进来",JSONObject(prompts.last().last().content).getString("directorNote"))
        vm.stageTurn(room.id,first.id,"我带了茶叶","",ReplyControl())
        val saved=store.load().single()
        assertEquals(listOf("我快到咖啡厅了",frame.body(),"我带了茶叶",frame.body()),saved.messages.map{it.text})
        assertEquals(saved.messages[2].id,saved.messages[3].replyToId)
        assertFalse(saved.messages.any{it.text.contains("等会再让同伴进来") || it.text.contains(frame.choices.first())})
        assertTrue(runCatching{vm.stageTurn(room.id,first.id,"过期选项","",ReplyControl())}.isFailure)
        output="bad format"
        assertTrue(runCatching{vm.stageTurn(room.id,saved.stageAnchor(),"保留草稿","",ReplyControl())}.isFailure)
        assertEquals(saved.messages,store.load().single().messages)
        val data=DeviceRows(listOf(saved),emptyList())
        val events=syncRows(data).map{SyncEvent(it.key,1,"android",it.value)}
        val copy=mergeDeviceRows(DeviceRows(emptyList(),emptyList()),events,JSONObject()).room.single()
        assertEquals(frame,copy.messages.last().stage)
    }
    @Test fun linearChapterReadsLocallyRejoinsAndRewritesOnlyUndeliveredLines()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val room=Conversation(id="stage-linear",name="向导",persona="",mode="story")
        val store=ChatStore(context)
        store.save(listOf(room))
        fun chapter(tag:String)=JSONObject().put("beats",org.json.JSONArray((0..3).map{i->
            frame.copy(line=tag+i,choices=if(i==1)frame.choices else emptyList()).json()
                .put("reactions",org.json.JSONArray(if(i==1)listOf("我去拿椅子。","来，窗户在这里。") else emptyList()))
        })).toString()
        var raw=chapter("原段")
        val requests=mutableListOf<List<ApiMessage>>()
        val vm=ChatViewModel(context,store){_,messages,_,_->requests+=messages;raw}
        models.put("stage-linear",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        fun live()=vm.conversations.single()
        suspend fun play(action:StageAction,line:String="",note:String=""){
            vm.stageTurn(room.id,live().stageAnchor(),line,note,ReplyControl(),true,action)
        }
        play(StageAction.Next)
        assertEquals("原段0",live().messages.last().stage?.line)
        play(StageAction.Next)
        assertEquals(1,requests.size)
        val saved=store.load().single()
        assertEquals(live().stageRoute,saved.stageRoute)
        val events=syncRows(DeviceRows(listOf(saved),emptyList())).map{SyncEvent(it.key,1,"android",it.value)}
        val remote=mergeDeviceRows(DeviceRows(emptyList(),emptyList()),events,JSONObject()).room.single()
        assertEquals(saved.stageRoute,remote.stageRoute)
        val left=queuedStage(saved.stageRoute,saved.stageAnchor(),saved.messages.last().stage,StageAction.Choice,frame.choices.first())!!
        val right=queuedStage(saved.stageRoute,saved.stageAnchor(),saved.messages.last().stage,StageAction.Choice,frame.choices.last())!!
        assertNotEquals(left.first().frame.line,right.first().frame.line)
        assertEquals(left.drop(1),right.drop(1))
        assertTrue(runCatching{play(StageAction.Next)}.isFailure)
        play(StageAction.Choice,frame.choices.last())
        assertEquals("来，窗户在这里。",live().messages.last().stage?.line)
        assertEquals(1,requests.size)
        val before=live()
        raw="{}"
        assertTrue(runCatching{play(StageAction.Write,"我想走走","换个方向")}.isFailure)
        assertEquals(before,live())
        raw=chapter("新段")
        play(StageAction.Write,"我想走走","换个方向")
        assertTrue(requests.last().none{it.content.contains("原段3")})
        assertFalse(live().stageRoute!!.json().toString().contains("原段"))
        assertEquals(listOf(frame.choices.last(),"我想走走"),live().messages.filter{it.mine}.map{it.text})
        play(StageAction.Next);play(StageAction.Choice,frame.choices.first());play(StageAction.Next)
        assertEquals("新段3",live().messages.last().stage?.line)
        assertEquals(3,requests.size)
        play(StageAction.Next)
        assertEquals(4,requests.size)
    }

    @Test fun stageUsesVisibleStoryAndDiscardsLateResultsAfterLeavingAndReturning()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val store=ChatStore(context)
        val role=Conversation(id="opened",name="向导",persona="",mode="story")
        store.save(listOf(role))
        lateinit var vm:ChatViewModel
        var calls=0
        vm=ChatViewModel(context,store){_,_,_,_->
            calls++
            vm.setVisibleChat(role.id,"dialogue")
            vm.setVisibleChat(role.id,"story")
            frame.json().toString()
        }
        models.put("opened",vm)
        repeat(300){if(!vm.loaded){main.scheduler.runCurrent();delay(5)}}
        vm.setVisibleChat(role.id,"dialogue")
        assertTrue(runCatching{vm.stageTurn(role.id,"","","",ReplyControl())}.isFailure)
        assertEquals(0,calls)
        vm.setVisibleChat(role.id,"story")
        assertTrue(runCatching{vm.stageTurn(role.id,"","这句不应提交","",ReplyControl())}.isFailure)
        assertEquals(1,calls)
        assertTrue(store.load().single().messages.isEmpty())
    }

    @Test fun nestedPlayerChoicePlaysBothBranchesWithoutAddingThePlayerAsAnActor(){
        val names=listOf("向导")
        fun actor(line:String)=frame.copy(line=line,choices=emptyList(),onStage=listOf("向导","Sensei")).json()
        fun option(line:String,reply:String)=JSONObject().put("line",line).put("reactions",org.json.JSONArray(listOf(reply)))
        val marker=actor("玩家尚未选这句。").put("speaker","Sensei").put("choices",org.json.JSONArray(listOf(
            option("看地图。","向导：我来展开。"),option("请介绍。","向导:从这里开始。")))).put("reactions",org.json.JSONArray())
        fun decode(mark:JSONObject,cast:List<String> = names)=readStageChapter(JSONObject().put("beats",org.json.JSONArray(
            listOf(actor("欢迎。"),actor("想先看哪里？"),mark,actor("这里。"),actor("到了。")))).toString(),1,cast)
        val beats=decode(marker)
        assertEquals(4,beats.size)
        beats.forEach{validateStage(it.frame,names,"咖啡厅");assertEquals(names,it.frame.onStage)}
        val choice=beats[1]
        val route=StageRoute("a",4,choice.reactions,beats.drop(2))
        fun play(i:Int)=queuedStage(route,"a",choice.frame,StageAction.Choice,choice.frame.choices[i])!!.map{it.frame.line}
        assertEquals(listOf("我来展开。","到了。"),play(0))
        assertEquals(listOf("从这里开始。","到了。"),play(1))
        assertTrue(runCatching{decode(JSONObject(marker.toString()).put("onStage",org.json.JSONArray(listOf("Sensei","陌生人"))))}.exceptionOrNull()?.message.orEmpty().contains("陌生人"))
        assertTrue(runCatching{decode(JSONObject(marker.toString()).put("choices",org.json.JSONArray()))}.isFailure)
        assertEquals("Sensei",decode(marker,listOf("Sensei","向导"))[2].frame.speaker)
    }

    @Test fun chapterLengthIsCheckedForNewTextAndReadingSpeedOrdersDelays(){
        fun chapter(count:Int)=JSONObject().put("beats",org.json.JSONArray((1..count).map{n->
            frame.copy(choices=if(n==2)frame.choices else emptyList()).json()
                .put("reactions",org.json.JSONArray(if(n==2)listOf("好的。","等一下。")else emptyList()))
        })).toString()
        for((level,range) in stageLengths.withIndex()){
            for(count in 3..29)assertEquals(count<=range.last,runCatching{readStageChapter(chapter(count),level)}.isSuccess)
        }
        assertTrue(stageReadingDelay(40,0)>stageReadingDelay(40,1))
        assertTrue(stageReadingDelay(40,1)>stageReadingDelay(40,2))
    }

    @Test fun archiveHonorsVisitsDeliveredRepliesAndLiveFavorites(){
        val first=ChatMessage(id="first",text=frame.body(),mine=false,stage=frame.copy(onStage=listOf("向导","来宾")))
        val answer=ChatMessage(id="answer",text="我选窗边。",mine=true)
        val second=first.copy(id="second",stage=frame.copy(place="图书馆"),replyToId="answer",favorite=true)
        val rows=archiveTurns(listOf(first,answer,second,first.copy(id="return"),first.copy(id="phone",mode="dialogue"),
            first.copy(id="withdrawn",status="withdrawn"),first.copy(id="draft",status="streaming")))
        assertEquals(listOf(1,2,3),rows.map{it.scene})
        assertEquals(listOf("first","return"),filterArchive(rows,"来宾",false).map{it.id})
        val hits=filterArchive(rows,"窗边",true)
        assertEquals(listOf("second"),hits.map{it.id})
        val text=buildString{writeStageScript(this,"分支","向导",hits)}
        assertTrue(text.contains("第 2 场 · 图书馆") && text.indexOf("我选窗边。") in 0 until text.indexOf(frame.line))
        assertFalse(text.contains(frame.choices[0])||text.contains("咖啡厅"))
        assertNull(archiveTurns(listOf(answer.copy(status="withdrawn"),second)).single().answer)
    }

    @Test fun badChoicesAndUnconfirmedCastOrPlaceAreRejected(){
        for(invalid in listOf(frame.copy(choices=listOf("同一句","同一句")),frame.copy(line=""),frame.copy(speaker="外人"),frame.copy(place="车站"),
            frame.copy(onStage=listOf("路人","向导")),frame.copy(onStage=listOf("路人")),frame.copy(onStage=listOf("向导","向导")))){
            assertTrue(runCatching{decodeStage(invalid.json().toString(),listOf("向导"),"咖啡厅")}.isFailure)
        }
    }
    @Test fun compactStageHistoryUsesCursorOnceAndKeepsRecentPhoneTurn(){
        val earlier=ChatMessage(id="old",text="已被摘要覆盖的唯一原句",mine=false,time=1)
        val latest=ChatMessage(id="phone",text="我刚走到展览大厅",mine=true,mode="dialogue",time=2)
        val room=Conversation(id="guide",name="向导",persona="",messages=listOf(earlier,latest),
            autoCompact=true,summaryThroughId=earlier.id,automaticSummary="之前约定参观展览")
        val body=lifeMessages(room,UserProfile(),"advance","",includeDialogue=true,stageBrief="写现场演出").joinToString {it.content}
        assertFalse(body.contains(earlier.text))
        assertEquals(1,body.split(latest.text).size-1)
        assertEquals(1,body.split(room.automaticSummary).size-1)
        val withoutPhone=lifeMessages(room,UserProfile(),"advance","",includeDialogue=false,stageBrief="写现场演出").joinToString {it.content}
        assertFalse(withoutPhone.contains(latest.text))
    }

    @Test fun summaryPayloadKeepsIdenticalDisplayNamesDistinctWithoutRepeatingIdentifiers(){
        val lines=(1..4).map{i->ChatMessage(id="message-$i",text="第${i}句",mine=false,speaker="同名",speakerId=if(i%2==0)"right" else "left")}
        val payload=summaryTranscript(Conversation(id="r",name="角色",persona="",messages=lines),lines)
        assertEquals(2,payload.getJSONArray("actors").length())
        assertEquals(listOf(0,1,0,1),(0..3).map{payload.getJSONArray("messages").getJSONArray(it).getInt(2)})
        assertFalse(payload.toString().contains("message-1"))
    }

    @Test fun sceneHeaderSupportsFortyDistinctDialogueBeatsAndCustomLimits(){
        val rows=org.json.JSONArray((1..40).map{i->JSONObject().put("speaker","向导").put("line","第${i}句").apply{
            if(i==8){put("choices",org.json.JSONArray(frame.choices));put("reactions",org.json.JSONArray(listOf("来。","好的。")))}
        }})
        val raw=JSONObject().put("scene",JSONObject().put("place","图书馆").put("backdrop","library").put("onStage",org.json.JSONArray(listOf("向导")))).put("beats",rows).toString()
        val beats=readStageChapter(raw,1,listOf("向导"),emptyList(),40)
        assertEquals(40,beats.size);assertEquals("图书馆",beats.last().frame.place)
        assertTrue(runCatching{readStageChapter(raw,1,listOf("向导"),emptyList(),39)}.isFailure)
    }

    @Test fun compactBatchAcceptsSeparateNarrationAndInheritedCast(){
        val wire="""{"scene":{"place":"资料室","onStage":["向导"]},"beats":[{"speaker":"旁白","line":"雨停了。"},{"speaker":"向导","line":"进来吧。","narration":null},{"speaker":"访客","line":"看哪本？","mood":"疑惑","choices":["红的。","蓝的。"],"reactions":["拿好了。","放桌上了。"]},{"speaker":"访客","line":"书在这里。"}]}"""
        val beats=readStageChapter(wire,1,listOf("向导","访客"))
        assertEquals("雨停了。",beats.first().frame.narration)
        assertEquals(listOf("向导","访客"),beats.last().frame.onStage)
        assertEquals(listOf("拿好了。","放桌上了。"),beats[1].reactions)
        assertTrue(runCatching{readStageChapter(wire,1,listOf("向导"))}.isFailure)
    }
    @Test fun usageIntensityPreservesCustomFrequency(){
        val custom=OnlineOutreachSettings(minMinutes=12,maxMinutes=42,dailyLimit=15)
        assertFalse(custom.atIntensity("base").enabled)
        assertEquals(custom.copy(minMinutes=30,maxMinutes=60,dailyLimit=8),custom.atIntensity("plus"))
        assertEquals(custom,custom.atIntensity("pro"))
        assertFalse(custom.copy(enabled=false).atIntensity("plus").enabled)
    }
}

