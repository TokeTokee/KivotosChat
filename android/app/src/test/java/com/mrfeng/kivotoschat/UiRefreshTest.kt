package com.mrfeng.kivotoschat

import androidx.compose.ui.semantics.getOrNull
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import org.robolectric.shadows.ShadowDialog
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import com.mrfeng.kivotoschat.ui.theme.KivotosChatTheme
import org.junit.Assert.*
import org.junit.After
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.robolectric.RuntimeEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Exercises real Compose pages with isolated fixture data; never submits model or tool requests. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiRefreshTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val viewModels = ViewModelStore()
    private var vmDispatcher: TestDispatcher? = null
    @After fun disposeViewModels() {
        compose.runOnIdle { viewModels.clear() }
        if (vmDispatcher != null) Dispatchers.resetMain()
    }

    private fun systemBack() {
        compose.runOnIdle {
            val dialog = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }
            if (dialog is androidx.activity.ComponentDialog) dialog.onBackPressedDispatcher.onBackPressed()
            else compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        val directory = File("build/reports/ui-refresh").apply { mkdirs() }
        compose.runOnIdle {
            val view = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView
                ?: compose.activity.window.decorView
            check(view.width > 0 && view.height > 0)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun startupUsesItsOwnScreenAndCanRetryASingleReadFailure() {
        val context = RuntimeEnvironment.getApplication()
        android.provider.Settings.Global.putFloat(context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reads = 0
        val store = object : ConversationStorage {
            override suspend fun load(): List<Conversation> {
                if (++reads == 1) {
                    release.await()
                    throw java.io.IOException("fixture")
                }
                return emptyList()
            }
            override suspend fun save(conversations: List<Conversation>) {}
        }
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context, store); viewModels.put("startup", vm) }
        compose.setContent { KivotosChatTheme(darkTheme = false) { ChatApp(vm) } }
        compose.onNodeWithText("正在载入聊天").assertIsDisplayed()
        compose.onNodeWithText("KivotosChat").assertIsDisplayed()
        compose.onNodeWithText("联系人").assertDoesNotExist()
        capture("startup-kivotos")
        release.complete(Unit)
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.startupFailure != null }
        compose.onNodeWithText("正在载入聊天").assertDoesNotExist()
        compose.onNodeWithText("重新读取").assertIsDisplayed().performClick()
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("We can fix that").assertIsDisplayed()
        capture("welcome-kivotos")
        compose.onNodeWithText("进入手机对话").assertIsDisplayed().performClick()
        compose.onNodeWithText("联系人").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, reads) }
    }

    @Test fun narrowStoryComposerKeepsSendVisibleAndQueuesOrdinaryText(){
        val context=RuntimeEnvironment.getApplication()
        val history=ChatMessage(id="previous",text="先前剧情",mine=true,mode="story")
        val role=Conversation(id="narrow",name="向导",persona="",messages=listOf(history))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role))}
        val dispatcher=StandardTestDispatcher();vmDispatcher=dispatcher;Dispatchers.setMain(dispatcher)
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store);viewModels.put("narrow-story",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{KivotosChatTheme{Box(Modifier.width(300.dp)){ChatApp(vm)}}}
        compose.runOnIdle{vm.openConversationMessage(role.id,"story",history.id)}
        compose.onNode(hasSetTextAction()).performTextInput("我们在这里等一会儿。")
        val send=compose.onNodeWithContentDescription("发送")
        send.assertIsDisplayed().assertIsEnabled()
        send.performTouchInput{click()}
        compose.waitUntil(5000){(vm.queuedMessages(role.id,"story")+vm.conversations.single().messages).any{it.text=="我们在这里等一会儿。" && it.mine}}
        assertTrue(vm.queuedMessages(role.id,"dialogue").isEmpty())
    }

    @Test fun linearStageFromStoryMessageUsesOpenLaneWithAnOlderSavedDialogueMode(){
        val context=RuntimeEnvironment.getApplication()
        AppPreferences.get(context).updateStageReading(StageReading(reveal=3))
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val frame=StageFrame("图书馆","library","向导","calm","推开了门。","你好。",emptyList(),linear=true)
        val history=ChatMessage(id="previous",text="刚到门口。",mine=true,mode="story")
        val role=Conversation(id="guide",name="向导",persona="",mode="dialogue",messages=listOf(history))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role))}
        var calls=0
        lateinit var vm:ChatViewModel
        compose.runOnIdle{
            vm=ChatViewModel(context,store){_,_,_,_->
                calls++
                val beats=(1..4).map{index->
                    frame.copy(line="图书馆里的第${index}句。",choices=if(index==2)listOf("靠窗。","靠门。") else emptyList()).json()
                        .put("reactions",org.json.JSONArray(if(index==2)listOf("窗边请。","门边请。") else emptyList()))
                }
                org.json.JSONObject().put("beats",org.json.JSONArray(beats)).toString()
            }
            viewModels.put("opened-stage",vm)
        }
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{KivotosChatTheme{ChatApp(vm)}}
        compose.runOnIdle{vm.openConversationMessage(role.id,"story",history.id)}
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("线性剧情").performClick()
        compose.waitUntil(6000){dispatcher.scheduler.runCurrent();vm.conversations.single().stageStyle=="linear"}
        compose.runOnIdle{assertEquals("dialogue",vm.conversations.single().mode)}
        compose.onNodeWithText("开始新段").performClick()
        compose.waitUntil(5000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.any{it.stage!=null} || compose.onAllNodesWithText("请从角色的剧情会话进入。").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("推开了门。").performClick()
        compose.onNodeWithText("图书馆里的第1句。").assertIsDisplayed()
        compose.waitUntil(5000){dispatcher.scheduler.runCurrent();calls==2}
        compose.onNodeWithText("下一句").performClick()
        compose.waitUntil(5000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.count{it.stage!=null}==2}
        compose.onNodeWithText("推开了门。").performClick()
        compose.onNodeWithText("图书馆里的第2句。").performClick()
        compose.onNodeWithText("靠窗。").assertIsDisplayed()
        compose.waitUntil(5000){dispatcher.scheduler.runCurrent();calls==3}
        assertEquals(2,vm.conversations.single().messages.count{it.stage!=null})
        assertTrue(vm.conversations.single().messages.all{it.mode=="story"})
    }

    @Test fun stageMemoryReaderScopesSourcesAndFiltersToEachParticipant(){
        val m=MemoryEntry(id="m1",topic="约定",text="去图书馆取书。",keywords=listOf("借阅"),pinned=true,sourceIds=listOf("proof","gone"))
        val role=Conversation(id="a",name="向导",persona="",memories=listOf(m,m.copy(id="m2",enabled=false,text="旧地点。",pinned=false)),
            messages=listOf(ChatMessage(id="proof",mine=true,mode="dialogue",text="明天帮我取书。"),ChatMessage(id="gone",mine=true,text="别显示这条。",status="withdrawn")))
        val cameo=StageFrame("书店","library","向导","calm","","我带了蓝色书签。",emptyList(),listOf("向导","助手"),true)
        val other=role.copy(id="b",name="助手",memories=emptyList(),messages=listOf(
            ChatMessage(id="played",mine=false,mode="story",text=cameo.body(),stage=cameo,speakerId=role.id,storyRecord=StoryRecord("confirmed","","蓝色书签","在书店留下书签",witnesses=setOf(role.id),informed=setOf("b")))))
        compose.setContent{KivotosChatTheme{RoleMemoryReader(listOf(role,other),role.id,"图书馆借阅"){}}}
        compose.onNodeWithText(m.text).assertExists()
        compose.onNodeWithText("旧地点。").assertDoesNotExist()
        compose.onNodeWithText("查看来源原文").performClick()
        compose.onNodeWithText("我：明天帮我取书。").assertExists()
        compose.onNodeWithText("别显示这条。",substring=true).assertDoesNotExist()
        compose.onNodeWithText("客串原话").performClick()
        compose.onNodeWithText("向导：我带了蓝色书签。").assertExists()
        compose.onNodeWithText("助手 · 书店").assertExists()
        compose.onNodeWithText("手机承接").performScrollTo().performClick()
        compose.onNodeWithText("明天帮我取书。").assertExists()
        compose.onNodeWithText("别显示这条。",substring=true).assertDoesNotExist()
        compose.onNodeWithText("同场经历").performScrollTo().performClick()
        compose.onNodeWithText("亲历 · 助手 · 书店").assertExists()
        compose.onNodeWithText("原话 · 蓝色书签").assertExists()
        compose.onNodeWithText("已停用").performScrollTo().performClick()
        compose.onNodeWithText("旧地点。").assertExists()
        compose.onNodeWithText("本幕预览").performScrollTo().performClick()
        compose.onNodeWithText(m.text).assertExists()
        compose.onNodeWithText("助手").performClick()
        compose.onNodeWithText("这里还没有记忆。").assertExists()
        compose.onNodeWithText(m.text).assertDoesNotExist()
    }

    @Test fun longStageRevealKeepsParagraphBoundsOnSkip(){
        val line="老师，图书馆の窓から見える灯り……🌙 ".repeat(6)
        val frame=StageFrame("图书馆","library","向导","calm","",line,emptyList(),listOf("向导"),true)
        var end by mutableIntStateOf(1)
        var advances=0
        compose.setContent{Box(Modifier.size(340.dp,200.dp)){
            StageCinemaOverlay(frame,"line",emptyList(),true,false,1,false,false,false,"",
                {if(end<line.length)end=line.length else advances++},{},{},{},{},{},visibleEnd={end})
        }}
        val start=compose.onNodeWithText(line.take(1),useUnmergedTree=true).getUnclippedBoundsInRoot()
        val target=compose.onNode(SemanticsMatcher("继续演出"){it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label=="点台词继续"})
        target.performClick()
        assertEquals(start,compose.onNodeWithText(line,useUnmergedTree=true).getUnclippedBoundsInRoot())
        assertEquals(0,advances)
        target.performClick()
        assertEquals(1,advances)
    }

    @Test fun shortStageDirectorKeepsOnlySelectedActors(){
        val context=RuntimeEnvironment.getApplication()
        AppPreferences.get(context).updateStageReading(StageReading(prefetch=0,reveal=3))
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val cast=listOf("向导","助手","旅人")
        val start=StageFrame("车站","studio",cast.first(),"calm","","车来了。",emptyList(),cast,true)
        val room=Conversation(id="guide",name=cast.first(),persona="",mode="story",stageStyle="short",
            messages=listOf(ChatMessage(id="s1",text=start.body(),mine=false,mode="story",stage=start)))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(room)+cast.drop(1).map{Conversation(id=it,name=it,persona="")})}
        lateinit var vm:ChatViewModel
        val requests=mutableListOf<org.json.JSONObject>()
        compose.runOnIdle{
            vm=ChatViewModel(context,store){_,messages,_,_->
                val req=org.json.JSONObject(messages.last().content)
                requests+=req
                "在场：@1\n@1：他们已经走了。\n@1：我来收好车票。\n@1：接着去哪里？\n选项：等车。｜我去看看。\n选项：走吧。｜跟我来。"
            }
            viewModels.put("short-cast",vm)
        }
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.runOnIdle{vm.config=ApiConfig(model="long",intentModel="quick-fixture")}
        compose.setContent{KivotosChatTheme{StageEntry(vm,vm.conversations.first{it.id=="guide"})}}
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithContentDescription("自定义回答或剧情建议").performClick()
        compose.onNodeWithText("下一幕留场角色").assertExists()
        compose.onNodeWithText("角色记忆").performClick()
        compose.onNodeWithText("这里还没有记忆。").assertExists()
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("仅看画面").performClick()
        compose.onNodeWithText("车来了。").assertDoesNotExist()
        compose.onNode(SemanticsMatcher("退出纯画面"){it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label=="返回演出画面"}).performClick()
        compose.onNodeWithText("车来了。").assertExists()
        compose.onNodeWithContentDescription("自定义回答或剧情建议").performClick()
        for(name in cast.drop(1))compose.onNodeWithText(name).performClick()
        compose.onNodeWithText("向导").assertIsNotEnabled()
        compose.onNodeWithText("剧情建议").performTextInput("让另外两人坐车回去。")
        compose.onNodeWithText("发送").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.first{it.id=="guide"}.stageRoute!=null}
        assertEquals(listOf("向导"),vm.conversations.first{it.id=="guide"}.messages.last().stage!!.onStage)
        assertEquals("向导",requests.single().getJSONArray("openingCast").getString(0))
        compose.waitUntil(5000){
            dispatcher.scheduler.runCurrent()
            compose.onAllNodesWithText("他们已经走了。").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("他们已经走了。").assertExists()
    }

    @Test fun historyRebuildFromSettingsOnlyReadsChosenRoleAndOpensItsMemory() {
        val context=RuntimeEnvironment.getApplication()
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val msg=ChatMessage(id="m1",text="下周五去老地方还书。",mine=true,mode="dialogue")
        val role=Conversation(id="guide",name="向导",persona="",messages=listOf(msg,msg.copy(id="stage",text="另一轨的剧情",mode="story")))
        val other=role.copy(id="other",name="搭档",messages=listOf(msg.copy(id="m2",text="另一角色的私聊。")))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role,other))}
        val inputs=mutableListOf<String>()
        val models=mutableListOf<String>()
        lateinit var vm:ChatViewModel
        compose.runOnIdle{
            vm=ChatViewModel(context,store,ordinaryReplyRequest={api,messages,_,_->
                models+=api.model
                inputs+=messages.last().content
                if(inputs.size==1) """{"memories":[{"n":2,"s":9,"topic":"无效引用"}]}"""
                else """{"memories":[{"n":1,"s":1,"topic":"还书约定"}]}"""
            })
            viewModels.put("history-reader",vm)
        }
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.runOnIdle{vm.config=ApiConfig(baseUrl="https://example.org/v1",model="fixture",intentModel="fast-test")}
        compose.setContent{KivotosChatTheme{ChatApp(vm)}}
        compose.onNodeWithContentDescription("综合设置").assertIsDisplayed()
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("角色记忆").performScrollTo().performClick()
        compose.onNodeWithText("查看角色记忆与上下文").performClick()
        compose.onNodeWithText("向导").performClick()
        compose.onNodeWithText("向导 ▾").assertExists()
        systemBack()
        compose.onNodeWithText("AI 重新整理角色记忆").performClick()
        compose.onNodeWithText("手机对话").performClick()
        compose.onNodeWithText("向导").performClick()
        compose.waitUntil(8000){compose.onAllNodes(hasText("开始整理") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("整理使用快速模型").performClick()
        compose.onNodeWithText("开始整理").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.historyProgress.singleOrNull()?.status=="完成"}
        assertEquals(listOf("fast-test","fast-test"),models)
        assertEquals("fixture",vm.config.model)
        assertEquals(2,inputs.size)
        assertFalse(inputs.any{it.contains("另一轨的剧情")})
        assertFalse(inputs.any{it.contains("另一角色的私聊")})
        assertEquals(1,vm.historyProgress.single().saved)
        assertTrue(vm.conversations.single{it.id=="other"}.memories.isEmpty())
        compose.onNodeWithText("向导 · 完成").performClick()
        compose.onNodeWithText("向导 ▾").assertExists()
    }

    @Test fun opensStoryPlanEditorAndShowsSavedHistory(){
        val context=RuntimeEnvironment.getApplication()
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val dispatcher=kotlinx.coroutines.test.UnconfinedTestDispatcher();vmDispatcher=dispatcher;Dispatchers.setMain(dispatcher)
        val source=ChatMessage(id="source",mine=true,text="周五去图书馆还书。",mode="dialogue")
        val role=Conversation(id="guide",name="向导",persona="",mode="dialogue",messages=listOf(source))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role))}
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store);viewModels.put("plan-check",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{
            var open by remember{mutableStateOf(false)}
            var saved by remember{mutableStateOf(false)}
            KivotosChatTheme{
                Surface(Modifier.fillMaxSize()){
                    when {
                        open -> StoryPlanEditor(vm,role,source){open=false;saved=true}
                        saved -> RoleMemoryReader(vm.conversations,role.id,rooms=vm.conversations){}
                        else -> Button(onClick={open=true}){Text("记录约定进展")}
                    }
                }
            }
        }
        compose.onNodeWithText("记录约定进展").performClick()
        compose.onNodeWithText("约定名称").performTextInput("还书")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.first().messages.first().planMark!=null}
        compose.onNodeWithText("约定进展").performScrollTo().performClick()
        compose.onNodeWithText("查看经过 · 1 条").performClick()
        compose.onNodeWithText("收起经过").assertExists()
        assertEquals("还书",vm.conversations.first().messages.first().planMark?.title)
    }

    @Test fun roleContextInspectorPaginatesAndSwitchesRoles() {
        val context=RuntimeEnvironment.getApplication()
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val first=Conversation(id="guide",name="向导",persona="长设定".repeat(900),mode="dialogue",
            memories=listOf(MemoryEntry(topic="饮品",text="偏好乌龙茶",pinned=true)))
        val quote=StageFrame("书店","library","向导","calm","","蓝色书签留在柜台。",emptyList(),listOf("向导"),true)
        val other=Conversation(id="other",name="搭档",persona="",mode="dialogue",messages=listOf(
            ChatMessage(id="cameo",mine=false,mode="story",text=quote.body(),speakerId="guide",stage=quote)))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(first,other))}
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store);viewModels.put("prompt-reader",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        val actual=vm.inspectRoleContext(first,"dialogue","蓝色书签在哪里？")
        assertTrue(actual.messages.any{it.content.contains(quote.line)})
        compose.setContent{KivotosChatTheme{RoleContextPage(vm,first.id){}}}
        compose.waitUntil(5000){compose.onAllNodesWithText("偏好乌龙茶",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("context-inspector-tabs").performScrollToIndex(5)
        compose.onNodeWithText("召回明细").performClick()
        compose.onNodeWithText("试写下一句").performTextInput("想喝乌龙茶")
        compose.onNodeWithText("预览").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithText("已选 · 饮品 · 置顶",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("context-inspector-tabs").performScrollToIndex(0)
        compose.onNodeWithText("上下文").performClick()
        compose.onNodeWithText("下一页").performClick()
        compose.onNodeWithText("上一页").assertIsEnabled()
        compose.onNodeWithText("查找").performClick()
        compose.onNodeWithText("关键词").performTextInput("长设定")
        compose.onNodeWithText("下一处").performClick()
        compose.onNodeWithText("查看所在页").performClick()
        compose.onNodeWithText("复制").assertIsEnabled()
        compose.onNodeWithText("向导 ▾").performClick()
        compose.onNodeWithText("搭档").performClick()
        compose.onNodeWithText("选中记忆").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithText("（无相关记忆）").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("偏好乌龙茶",substring=true).assertDoesNotExist()
    }

    @Test fun shortStageRevealTapAndOverlayControls(){
        val context=RuntimeEnvironment.getApplication()
        AppPreferences.get(context).updateStageReading(StageReading(prefetch=0,reveal=0))
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val line="我还想听你讲讲那班车到站之前的故事。".repeat(5)
        val frame=StageFrame("车站","studio","向导","calm","雨声渐渐盖过了身后的脚步声。".repeat(4),line,emptyList(),linear=true)
        val msg=ChatMessage(id="s1",text=frame.body(),mine=false,mode="story",stage=frame)
        val role=Conversation(id="guide",name="向导",persona="",mode="story",messages=listOf(msg),stageStyle="short",
            stageRoute=StageRoute(msg.id,3,emptyList(),listOf(StageBeat(frame.copy(line="新的一句。"),emptyList()),StageBeat(frame,emptyList())),short=true))
        val store=ChatStore(context);runBlocking{store.save(listOf(role))}
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store);viewModels.put("reveal-controls",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{KivotosChatTheme{StageEntry(vm,vm.conversations.single())}}
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText(frame.narration).assertDoesNotExist()
        compose.onNodeWithContentDescription("自己发言").performClick()
        compose.onNodeWithText("我的台词").performTextInput("暂不发送")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("自己发言").performClick()
        compose.onNodeWithText("暂不发送").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        val next=compose.onNode(androidx.compose.ui.test.SemanticsMatcher("点台词继续"){
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label=="点台词继续"
        })
        next.performClick()
        compose.onNodeWithText(frame.narration).assertExists()
        next.performClick();next.performClick()
        compose.onNodeWithText(line).assertExists()
        assertEquals(1,vm.conversations.single().messages.size)
        compose.onNodeWithContentDescription("剧情回顾").performClick()
        compose.onNodeWithText("剧情回顾").assertExists()
        compose.onNodeWithText("返回演出").performClick()
        next.performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.size==2}
    }

    @Test fun linearModePlaysSavedLinesAndResumesAtTheChoice(){
        val context=RuntimeEnvironment.getApplication()
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        AppPreferences.get(context).updateStageReading(StageReading(prefetch=0,reveal=3))
        val first=StageFrame("咖啡厅","cafe","向导","calm","","你来了。",emptyList(),linear=true)
        val question=first.copy(line="先坐哪儿？",choices=listOf("坐窗边。","去里侧。"))
        val message=ChatMessage(id="seen",text=first.body(),mine=false,mode="story",stage=first)
        val rest=listOf(StageBeat(question,listOf("这里正好。","里面安静些。")),
            StageBeat(first.copy(line="好，坐吧。"),emptyList()),StageBeat(first.copy(line="咖啡到了。"),emptyList()))
        val role=Conversation(id="guide",name="向导",persona="",mode="story",messages=listOf(message),stageStyle="linear",memories=listOf(MemoryEntry(topic="书签",text="下次带上蓝色书签",origin="manual")),
            stageRoute=StageRoute(message.id,4,emptyList(),rest))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role))}
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store){_,_,_,_->error("本段已在本机")};viewModels.put("stage-linear-ui",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{KivotosChatTheme{StageEntry(vm,vm.conversations.single())}}
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("你来了。").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.last().stage?.line==question.line}
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("本段 2 / 4").assertIsDisplayed()
        capture("linear-stage")
        compose.onNodeWithText("先坐哪儿？").performClick()
        compose.onNodeWithText("去里侧。").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.last().stage?.line=="里面安静些。"}
        compose.onNodeWithText("自动阅读").performClick()
        compose.onNodeWithText("暂停阅读").assertExists()
        repeat(24){
            if(vm.conversations.single().messages.last().stage?.line!="咖啡到了。"){
                compose.mainClock.advanceTimeBy(300)
                dispatcher.scheduler.advanceTimeBy(300)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
                compose.waitForIdle()
            }
        }
        compose.waitUntil(3000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.last().stage?.line=="咖啡到了。"}
        compose.waitUntil(5000){
            dispatcher.scheduler.runCurrent()
            compose.onAllNodes(hasText("自动阅读") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("自动阅读").assertIsNotEnabled()
        val delivered=vm.conversations.single().messages.size
        compose.onNodeWithText("场记").performClick()
        compose.onNodeWithText("搜索地点、角色或原话").performTextInput("去里侧。")
        compose.onNodeWithText("匹配 1 幕").assertExists()
        compose.onNodeWithText("我　去里侧。").performClick()
        compose.onNodeWithText("里面安静些。").assertExists()
        compose.onNodeWithText("下一幕").performClick()
        compose.onNodeWithText("咖啡到了。").assertExists()
        compose.onNodeWithText("返回目录").performClick()
        compose.onNodeWithText("顺序回放").performClick()
        compose.onNodeWithText("我　去里侧。").assertExists()
        compose.onNodeWithText("回放结束").assertExists()
        compose.onNodeWithText("收藏此幕").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.single().messages.any{it.stage?.line=="里面安静些。"&&it.favorite}}
        compose.onNodeWithText("返回目录").performClick()
        compose.onNodeWithText("仅收藏").performClick()
        compose.onNodeWithText("第 1 场 · 咖啡厅").assertExists()
        compose.onNodeWithText("顺序回放").performClick()
        compose.onNodeWithText("带入剧情建议").performClick()
        compose.onNode(hasSetTextAction() and hasText("里面安静些。",substring=true)).assertExists()
        compose.onNodeWithText("角色记忆").performClick()
        compose.onNodeWithText("搜索主题、内容或关键词").performTextInput("书签")
        compose.onNodeWithText("带入剧情建议").performClick()
        compose.onNode(hasSetTextAction() and hasText("下次带上蓝色书签",substring=true) and hasText("里面安静些。",substring=true)).assertExists()
        compose.onNodeWithText("返回演出").performClick()
        assertEquals(delivered,vm.conversations.single().messages.size)
        compose.onNodeWithText("台词回顾").performClick()
        compose.onNodeWithText("搜索角色或台词").performTextInput("里侧")
        compose.onNodeWithText("我　去里侧。").assertExists()
        compose.onNodeWithText("复制台词").performClick()
        val clipboard=context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals("我：去里侧。",clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithText("我　去里侧。").performClick()
        compose.onNodeWithText("里面安静些。").assertIsDisplayed()
        compose.onNodeWithText("回到最新一幕").performClick()
        compose.onNodeWithText("演出设置").performClick()
        compose.onNodeWithText("标准 · 30～40 句").performClick()
        compose.onNodeWithText("短 · 6～10 句").performClick()
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("演出设置").performClick()
        compose.onNodeWithText("短 · 6～10 句").assertIsDisplayed()
        compose.runOnIdle{AppPreferences.get(context).updateStageReading(StageReading())}
    }

    @Test fun interactiveStageReopensSavedSceneAndAcceptsFreeReply() {
        val context=RuntimeEnvironment.getApplication()
        AppPreferences.get(context).updateStageReading(StageReading(reveal=3))
        val dispatcher=StandardTestDispatcher()
        vmDispatcher=dispatcher
        Dispatchers.setMain(dispatcher)
        val frame=StageFrame("咖啡厅","cafe","向导","bright","门铃轻轻响了一声。","老师，我们坐窗边好吗？",listOf("好，我帮你拉开椅子。","等一下，我有个好消息。"),listOf("向导","优香"))
        val first=ChatMessage(id="chapter",text=frame.body(),mine=false,mode="story",stage=frame)
        val role=Conversation(id="guide",name="向导",persona="",messages=listOf(first))
        val store=ChatStore(context)
        runBlocking{store.save(listOf(role,role.copy(id="guest",name="优香",messages=emptyList())))}
        val responseGate=kotlinx.coroutines.CompletableDeferred<Unit>()
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context,store){_,_,_,_->responseGate.await();frame.copy(line="好呀。").json().toString()};viewModels.put("stage-ui",vm)}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.setContent{KivotosChatTheme{StageEntry(vm,vm.conversations.first{it.id==role.id})}}
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("门铃轻轻响了一声。").performClick()
        compose.onNodeWithText("老师，我们坐窗边好吗？").performClick()
        compose.onNodeWithText("好，我帮你拉开椅子。").assertIsDisplayed()
        compose.onNodeWithText("等一下，我有个好消息。").assertIsDisplayed()
        compose.onNodeWithContentDescription("优香").assertExists()
        compose.onNodeWithContentDescription("全屏播放").performClick()
        compose.onNodeWithContentDescription("退出全屏").assertExists()
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,compose.activity.requestedOrientation)
        compose.onNodeWithContentDescription("退出全屏").performClick()
        compose.onNodeWithText("好，我帮你拉开椅子。").assertIsDisplayed()
        capture("interactive-stage")
        compose.onNodeWithText("素材库").performClick()
        compose.onNodeWithContentDescription("选择立绘角色").performClick()
        compose.onNode(hasText("优香") and hasClickAction()).performClick()
        compose.onNodeWithContentDescription("选择立绘角色").assertTextContains("优香")
        compose.onNodeWithText("素材库").performClick()
        compose.onNodeWithText("自己说……").performTextInput("我们先等一下吧")
        compose.onNodeWithText("发送").performClick()
        compose.onNodeWithContentDescription("自定义回答或剧情建议").performClick()
        compose.onNodeWithText("用户指导").assertIsDisplayed()
        responseGate.complete(Unit)
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.first{it.id=="guide"}.messages.any{it.stage?.line=="好呀。"}}
        compose.onNodeWithText("用户指导").assertIsDisplayed()
        compose.onNodeWithText("返回演出").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();compose.onNodeWithText("2 / 2").isDisplayed()}
        compose.onNodeWithText("门铃轻轻响了一声。").performClick()
        try{compose.waitUntil(5000){compose.onNodeWithText("好呀。").isDisplayed()}}catch(e:Throwable){
            capture("stage-after-free-reply");throw e
        }
        compose.onNodeWithText("好呀。").assertIsDisplayed()
        compose.onNodeWithText("上一幕").performClick()
        compose.onNodeWithText("门铃轻轻响了一声。").performClick()
        compose.onNodeWithText("老师，我们坐窗边好吗？").assertIsDisplayed()
        compose.onNodeWithText("回到最新一幕").performClick()
        compose.onNodeWithText("门铃轻轻响了一声。").performClick()
        compose.onNodeWithText("好呀。").assertIsDisplayed()
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("互动演出").performClick()
        compose.onNodeWithText("门铃轻轻响了一声。").performClick()
        compose.onNodeWithText("好呀。").assertIsDisplayed()
    }

    @Test fun toolsAreConciseAndSearchStillNavigates() {
        var destination = ""
        compose.setContent { KivotosChatTheme(darkTheme = false) {
            AssistantHubDialog("优香", 2, 3, emptySet(), {}, {}, { destination = it })
        } }
        compose.onNodeWithText("按目标选工具").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("routing", destination) }
        compose.onNodeWithText(hubModules.first().description).assertDoesNotExist()
        capture("tools-light")
        compose.onNode(hasSetTextAction()).performTextInput("复连")
        compose.onNodeWithText("电脑连接与复连").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("connection", destination) }
    }

    @Test fun descriptionsCanBeExpandedWithoutChangingRoutes() {
        compose.setContent { KivotosChatTheme(darkTheme = true) {
            AssistantHubDialog("优香", 0, 0, setOf("memory"), {}, {}, {})
        } }
        compose.onNodeWithText("显示说明").performClick()
        compose.onNodeWithText(hubModules.first().description).assertExists()
        capture("tools-dark")
    }

    @Test fun favoritesRemainEditableFromTheirOwnScreen() {
        var favorites by mutableStateOf(emptySet<String>())
        compose.setContent { KivotosChatTheme {
            AssistantHubDialog("优香", 0, 0, favorites, { id ->
                favorites = if (id in favorites) favorites - id else favorites + id
            }, {}, {})
        } }
        compose.onNodeWithText("添加常用工具").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("复连")
        compose.onNodeWithText("电脑连接与复连").performClick()
        compose.runOnIdle { assertTrue("connection" in favorites) }
        compose.onNodeWithText("电脑连接与复连").performClick()
        compose.runOnIdle { assertFalse("connection" in favorites) }
    }

    private fun messages(dark: Boolean, width: Int) {
        val question = ChatMessage(id = "question", text = "今天有点累，想找你聊一会儿。", mine = true, mode = "dialogue", time = 1731589800000)
        val answer = ChatMessage(id = "answer", text = "辛苦啦，老师。\n\n先把今天的事情放一放吧。想聊聊发生了什么，还是一起想想晚饭吃什么？", mine = false, mode = "dialogue", time = 1731589860000)
        var quoted = false
        compose.setContent { KivotosChatTheme(darkTheme = dark) {
            Surface(Modifier.width(width.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MessageBubble(question, "优香", "", true, onFavorite = {}, onQuoteReply = { quoted = true })
                    MessageBubble(answer, "优香", "", true, onFavorite = {}, onQuoteReply = { quoted = true })
                }
            }
        } }
        compose.onNodeWithText(question.text).assertIsDisplayed()
        compose.onNodeWithText(answer.text).assertIsDisplayed()
        capture(if (dark) "messages-dark-compact" else "messages-light")
        compose.onAllNodesWithContentDescription("消息操作")[1].performClick()
        compose.onNodeWithText("引用回复").performClick()
        compose.runOnIdle { assertTrue(quoted) }
    }

    private fun completeChat(dark: Boolean = false, fontScale: Float = 1f) {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("device-tier-v1", 0).edit().putInt("tier", 3).commit()
        val time = 1731589800000L
        runBlocking {
            val stickerStore = StickerStore(context)
            listOf("开心", "收到", "休息一下", "晚安", "谢谢", "加油").forEachIndexed { index, label ->
                val image = Bitmap.createBitmap(160,160,Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(android.graphics.Color.rgb(225 + index * 4, 235, 250 - index * 5))
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color=android.graphics.Color.rgb(55,90,145); textSize=60f; textAlign=android.graphics.Paint.Align.CENTER }
                canvas.drawText(label.take(1),80f,102f,paint)
                stickerStore.addBitmap(image,label)
            }
        }
        val completedTask=AssistantTask(id="ui-complete",name="本月数据汇总",input="示例数据",instruction="汇总示例数据",mode="dialogue",members=emptyList(),status="completed",kind="text",chatLinked=true,result="完整结果".repeat(200))
        val role = Conversation(id = "ui-role", name = "优香", persona = "细心、温和", mode = "dialogue", assistantTasks=listOf(completedTask), messages = listOf(
            ChatMessage(id = "u1", text = "今天有点累，想找你聊一会儿。", mine = true, mode = "dialogue", time = time),
            ChatMessage(id = "a1", text = "辛苦啦，老师。先把今天的事情放一放吧。", mine = false, mode = "dialogue", time = time + 60000),
            ChatMessage(id = "a2", text = "想聊聊发生了什么，还是一起想想晚饭吃什么？", mine = false, mode = "dialogue", time = time + 65000),
            ChatMessage(id="ui-complete-result",text="【任务回执 · 本月数据汇总】\n"+completedTask.result,mine=false,mode="dialogue",time=time+70000)
        ))
        runBlocking { ChatStore(context).save(listOf(role, Conversation(id = "ui-other", name = "阿罗娜", persona = "活泼", mode = "dialogue", messages = listOf(
            ChatMessage(id = "other-1", text = "老师，今天也要好好休息哦！", mine = false, mode = "dialogue", time = time - 86400000)
        )))) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("ui", vm) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KivotosChatTheme(darkTheme = dark) { ChatApp(vm) }
            }
        }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded || vm.error != null }
        assertNull(vm.error)
        assertTrue(vm.loaded)
        compose.runOnIdle { vm.config = vm.config.copy(model = "界面测试模型") }
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithText("阿罗娜").assertIsDisplayed()
        capture(if (dark) "conversations-dark-large-text" else "conversations-light")
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("聊天").performScrollTo().performClick()
        compose.onNodeWithText("聊天显示").performScrollTo().performClick()
        compose.onNodeWithText("队列状态与操作").assertExists()
        if (!dark) capture("display-settings")
        systemBack()
        compose.onNodeWithText("模型与 API").assertExists()
        compose.onNodeWithText("模型与 API").performClick()
        compose.waitUntil(10000){compose.onAllNodesWithText("开始配置",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("开始配置",useUnmergedTree=true).performScrollTo().performClick()
        if (!dark) capture("api-editor")
        systemBack()
        compose.onNodeWithText("开始配置").assertExists()
        systemBack()
        compose.onNodeWithText("聊天显示").assertExists()
        systemBack()
        systemBack()
        compose.onNodeWithText("优香").performClick()
        compose.onNodeWithText("发消息…").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithContentDescription("综合设置").assertIsDisplayed().performClick()
        compose.onNodeWithText("搜索设置").assertExists()
        systemBack()
        compose.onAllNodesWithText("本月数据汇总").assertCountEquals(1)
        capture(if (dark) "chat-dark-large-text" else "chat-light")
        compose.onNode(hasSetTextAction()).performTextInput("今晚吃点什么？")
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
        compose.onNodeWithContentDescription("更多操作").performClick()
        compose.onNodeWithText("工具与设置").assertIsDisplayed()
        if (!dark) capture("composer-actions")
        systemBack()
        compose.onNodeWithText("工具与设置").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithContentDescription("更多操作").performClick()
        compose.onNodeWithText("工具与设置").performClick()
        compose.onNodeWithText("按目标选工具").assertIsDisplayed()
        compose.onNodeWithText("连接与权限").performScrollTo().performClick()
        compose.onNodeWithText("电脑连接与复连").performScrollTo().performClick()
        if (!dark) capture("computer-connections")
        compose.onNodeWithText("主电脑连接配置").performScrollTo().performClick()
        compose.onNodeWithText("保存主电脑配置").performScrollTo().assertExists()
        systemBack()
        compose.onNodeWithText("主电脑连接配置").assertExists()
        systemBack()
        compose.onNodeWithText("主电脑 Hermes").performScrollTo().performClick()
        if (!dark) capture("hermes-overview")
        compose.onNodeWithText("Hermes 连接管理").performScrollTo().performClick()
        compose.onNodeWithText("生成主电脑配对码").assertExists()
        systemBack()
        compose.onNodeWithText("独立文字测试").assertExists()
        systemBack()
        systemBack()
        compose.onNodeWithText("角色与记忆").performScrollTo().performClick()
        compose.onNodeWithText("世界书").performScrollTo().performClick()
        systemBack()
        compose.onNodeWithText("世界书").assertExists()
        systemBack()
        compose.onNodeWithText("按目标选工具").assertExists()
        compose.onNodeWithText("制作与产物").performScrollTo().performClick()
        compose.onNodeWithText("制作与素材").performScrollTo().performClick()
        if (!dark) capture("mobile-tools")
        compose.onNodeWithText("权限与执行").performClick()
        systemBack()
        compose.onNodeWithText("制作与数据").assertIsSelected()
        systemBack()
        compose.onNodeWithText("制作与素材").assertExists()
        systemBack()
        systemBack()
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithContentDescription("更多操作").performClick()
        compose.onNodeWithText("角色记忆").performClick()
        compose.onNodeWithText("召回检查").performClick()
        systemBack()
        compose.onNodeWithText("已保存").assertIsSelected()
        if (!dark) capture("memory-page")
        systemBack()
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithContentDescription("表情").performClick()
        compose.onNodeWithContentDescription("表情库管理").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送表情：开心").assertIsDisplayed()
        if (!dark) capture("sticker-tray")
        compose.onNodeWithContentDescription("表情库管理").performClick()
        compose.onNodeWithText("开心").assertExists()
        if (!dark) capture("stickers-library")
        compose.onNodeWithText("多选").performClick()
        compose.onNodeWithContentDescription("选择表情：开心").performClick()
        compose.onNodeWithContentDescription("选择表情：收到").performClick()
        if (!dark) capture("sticker-multiselect")
        compose.onNodeWithText("删除所选（2）").performClick()
        compose.onNodeWithText("确认删除").performClick()
        compose.runOnIdle { assertEquals(4,vm.stickers.size) }
        systemBack()
        systemBack()
        compose.onNodeWithContentDescription("表情库管理").assertIsDisplayed()
        systemBack()
        compose.onNodeWithContentDescription("表情库管理").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertExists()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w640dp-h320dp-land-xhdpi")
    fun modeChooserButtonsRemainReachableInShortLandscapeWindow() {
        val context = RuntimeEnvironment.getApplication()
        runBlocking { ChatStore(context).save(listOf(Conversation(id = "landscape-role", name = "优香", persona = "细心"))) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("landscape", vm) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                KivotosChatTheme(darkTheme = false) { ChatApp(vm) }
            }
        }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.runOnIdle { vm.config = vm.config.copy(model = "") }
        compose.onNodeWithText("进入手机对话").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("进入剧情").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("配置聊天模型").performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(3000)
        compose.onNodeWithText("We can fix that").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("I").assertIsDisplayed()
        compose.onNodeWithText("开始一段对话").assertDoesNotExist()
        capture("mode-chooser-landscape")
        compose.onNodeWithText("进入剧情").performScrollTo().performClick()
        compose.onNodeWithText("开始一段对话").assertDoesNotExist()
        compose.onNodeWithContentDescription(modeSwitchDescription("story")).assertIsDisplayed()
    }

    @Test fun chatRelationshipReviewIsVisibleAndTheComposerDoesNotRefocusAfterReturning() {
        val context = RuntimeEnvironment.getApplication()
        val relationship = StoryRecord("proposed", "", "", relation = RoleRelationship("role", RELATIONSHIP_USER, "搭档"))
        val role = Conversation(id = "role", name = "关系体验", persona = "", mode = "dialogue", messages = listOf(
            ChatMessage(id = "evidence", text = "这条消息记录了关系变化。", mine = false,
                mode = "dialogue", storyRecord = relationship)))
        runBlocking { ChatStore(context).save(listOf(role)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("chat-experience", vm) }
        compose.setContent { KivotosChatTheme { ChatApp(vm) } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithText("关系体验").performClick()
        compose.onNodeWithText("关系环待更新 · 查看").assertIsDisplayed().performClick()
        compose.onNodeWithText("确认关系更新").assertIsDisplayed()
        compose.onNodeWithText("稍后").performClick()
        compose.onNodeWithText("关系环待更新 · 查看").assertIsDisplayed()

        val composer = compose.onNode(hasSetTextAction())
        composer.performTextInput("保留的草稿")
        composer.assertIsFocused()
        compose.onNodeWithText("这条消息记录了关系变化。").performTouchInput { click() }
        composer.assertIsNotFocused()
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        composer.assertIsNotFocused().assertTextEquals("保留的草稿")
    }

    @Test fun typedMentionsFilterAndButtonListScrollsWithAvatars() {
        val context=RuntimeEnvironment.getApplication()
        val members=(1..24).map{GroupMember("member-$it",if(it==1)"阿罗娜"else if(it==2)"普拉娜"else "成员$it","")}
        runBlocking { ChatStore(context).save(listOf(Conversation(id="mention-room",name="群聊测试",persona="",mode="dialogue",members=members))) }
        val dispatcher=StandardTestDispatcher();vmDispatcher=dispatcher;Dispatchers.setMain(dispatcher)
        lateinit var vm:ChatViewModel
        compose.runOnIdle { vm=ChatViewModel(context);viewModels.put("mentions",vm) }
        compose.setContent { KivotosChatTheme { ChatApp(vm) } }
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithText("群聊测试").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("@")
        compose.onNodeWithContentDescription("提及成员列表").assertIsDisplayed()
        compose.onNodeWithContentDescription("阿罗娜的头像").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("阿")
        compose.onNodeWithText("阿罗娜").assertIsDisplayed()
        compose.onNodeWithText("普拉娜").assertDoesNotExist()
        capture("mention-filter")
        compose.onNodeWithText("阿罗娜").performClick()
        compose.onNode(hasSetTextAction()).assertTextEquals("@阿罗娜 ")
        compose.onNodeWithContentDescription("提及成员列表").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("@完全不存在")
        compose.onNodeWithContentDescription("提及成员列表").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertTextEquals("@完全不存在")
        compose.onNodeWithContentDescription("提及角色").performClick()
        compose.onNodeWithContentDescription("提及成员列表").performScrollToNode(hasText("成员24"))
        compose.onNodeWithText("成员24").assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).assertTextEquals("@成员24 ")
    }

    @Test fun completedTaskStartsCompactAndKeepsDetailsAndFollowupInsideCard() {
        var continued=false
        compose.setContent{KivotosChatTheme{
            Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){Column(Modifier.padding(16.dp)){
                ChatTaskSummaryCard("done",ChatTaskSummary("月度报告已生成","已完成 · 2 份文件")) {
                    Text("详细任务回执："+"这是保留的完整结果。".repeat(60))
                    TextButton(onClick={continued=true}){Text("继续处理")}
                }
            }}
        }}
        compose.onNodeWithText("继续处理").assertDoesNotExist()
        capture("completed-task-compact")
        compose.onNodeWithText("月度报告已生成").performClick()
        compose.onNodeWithText("继续处理").assertExists()
        compose.onNodeWithText("月度报告已生成").performClick()
        compose.onNodeWithText("继续处理").assertDoesNotExist()
        compose.runOnIdle{assertFalse(continued)}
    }

    @Test fun modeSuggestionWaitsForATapAndOnlySwitchesWhenEnabled() {
        val context = RuntimeEnvironment.getApplication()
        val c = Conversation(id = "switch-role", name = "模式联动测试", persona = "", mode = "dialogue", messages = listOf(
            ChatMessage(id = "r", text = "明早我们在车站见。", mine = false, mode = "dialogue",
                modeSuggestion = ModeTransitionSuggestion("story", "见面可以在剧情里接上", "在车站见。"))))
        runBlocking { ChatStore(context).save(listOf(c)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm:ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("mode-suggestion", vm) }
        compose.setContent { KivotosChatTheme { ChatApp(vm) } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithText("模式联动测试").performClick()
        compose.onNodeWithText("建议进入剧情").assertIsDisplayed()
        compose.onNodeWithContentDescription(modeSwitchDescription("dialogue")).assertIsDisplayed()
        compose.runOnIdle { vm.setModeSuggestions(false) }
        compose.onNodeWithText("建议进入剧情").assertDoesNotExist()
        compose.runOnIdle { vm.setModeSuggestions(true) }
        compose.onNodeWithText("进入剧情").performClick()
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); !vm.busy }
        compose.onNodeWithContentDescription("推进剧情").assertIsDisplayed()
        compose.onNodeWithText("建议进入剧情").assertDoesNotExist()
    }

    @Test fun openingAnotherModeIsSilentAndExplicitSwitchUsesOverlay() {
        val context=RuntimeEnvironment.getApplication()
        val c=Conversation(id="mode-role",name="模式测试",persona="",mode="story",messages=listOf(ChatMessage(text="先前剧情",mine=true,mode="story")))
        runBlocking{ChatStore(context).save(listOf(c))}
        val dispatcher=StandardTestDispatcher();vmDispatcher=dispatcher;Dispatchers.setMain(dispatcher)
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context);viewModels.put("modes",vm)}
        compose.setContent{KivotosChatTheme{ChatApp(vm)}}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNodeWithText("模式测试").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();!vm.busy}
        compose.runOnIdle{assertNull(vm.error);assertEquals("dialogue",vm.conversations.single().mode)}
        compose.onNodeWithText("已切换为对话模式").assertDoesNotExist()
        val before=compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithContentDescription(modeSwitchDescription("dialogue")).performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();!vm.busy}
        compose.onNodeWithText("已切换为剧情模式").assertIsDisplayed()
        compose.onNodeWithContentDescription("推进剧情").assertIsDisplayed()
        assertEquals(before,compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top,1f)
        capture("mode-switch-toast")
        systemBack()
        compose.onNodeWithContentDescription(modeSwitchDescription("story")).performClick()
        compose.onNodeWithText("模式测试").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();!vm.busy}
        compose.runOnIdle{assertNull(vm.error)}
    }

    @Test fun directoryMenuFiltersHideAndOnlySendMessageRestoresCards() {
        val context=RuntimeEnvironment.getApplication()
        val rows=listOf(Conversation(id="a",name="目录甲",persona="",mode="dialogue"),Conversation(id="b",name="目录乙",persona="",mode="dialogue"))
        runBlocking{ChatStore(context).save(rows)}
        val dispatcher=StandardTestDispatcher();vmDispatcher=dispatcher;Dispatchers.setMain(dispatcher)
        lateinit var vm:ChatViewModel
        compose.runOnIdle{vm=ChatViewModel(context);viewModels.put("directory",vm)}
        compose.setContent{KivotosChatTheme{ChatApp(vm)}}
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.loaded}
        compose.onNodeWithText("进入手机对话").performClick()
        compose.onNode(hasText("消息") and hasClickAction()).assertExists()
        compose.onNodeWithText("联系人").assertIsDisplayed()
        compose.onNodeWithText("群聊").assertDoesNotExist()
        compose.onNodeWithContentDescription("消息页面菜单").performClick()
        compose.onNodeWithText("过滤会话").performClick()
        compose.onNodeWithText("草稿").performClick()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithContentDescription("收起筛选条件").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("展开筛选条件").assertIsDisplayed().performClick()
        capture("directory-filter")
        compose.onNodeWithContentDescription("移除草稿筛选").performClick()
        compose.onNodeWithContentDescription("收起筛选条件").assertDoesNotExist()
        val deleteDescription = "删除消息卡片，保留角色与聊天记录"
        compose.onNodeWithText("目录甲").performTouchInput { swipeRight() }
        compose.onNodeWithContentDescription(deleteDescription).assertDoesNotExist()
        compose.onNodeWithText("目录甲").performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription(deleteDescription).assertIsDisplayed()
        compose.onNodeWithText("目录乙").performTouchInput { swipeUp() }
        compose.onNodeWithContentDescription(deleteDescription).assertDoesNotExist()
        compose.onNodeWithText("目录甲").performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription(deleteDescription).performClick()
        compose.onNodeWithText("目录甲").assertDoesNotExist()
        compose.runOnIdle{assertEquals(2,vm.conversations.size)}
        compose.onNodeWithText("联系人").performClick()
        compose.onNodeWithText("目录甲").assertIsDisplayed().performClick()
        compose.onNodeWithText("角色资料").assertIsDisplayed()
        compose.onNodeWithText("发消息").assertIsDisplayed()
        capture("contact-profile")
        compose.onNode(hasText("动态") and hasClickAction()).performClick()
        compose.onNodeWithText("目录甲的动态").assertIsDisplayed()
        compose.onNodeWithText("还没有动态").assertIsDisplayed()
        compose.runOnIdle { vm.publishRoleMoment("a", "今天收到了新的地图。", null) { assertNull(it) } }
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.first().moments.isNotEmpty() && !vm.busy}
        compose.onNodeWithText("今天收到了新的地图。").assertIsDisplayed()
        compose.onNodeWithText("♡ 点赞").performClick()
        compose.waitUntil(10000){dispatcher.scheduler.runCurrent();vm.conversations.first().moments.first().liked && !vm.busy}
        compose.onNodeWithText("♥ 已赞").assertIsDisplayed()
        capture("contact-moments")
        systemBack()
        compose.onNodeWithText("发消息").performClick()
        compose.onNode(hasSetTextAction()).assertExists()
        systemBack()
        compose.onNodeWithText("角色资料").assertIsDisplayed()
        systemBack()
        compose.onNode(hasText("消息") and hasClickAction()).performClick()
        compose.onNodeWithText("目录甲").assertIsDisplayed()
        capture("message-directory-new")
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("应用").performScrollTo().performClick()
        compose.onNodeWithText("外观").performScrollTo().performClick()
        compose.onNodeWithText("深色").performClick()
        compose.runOnIdle{assertEquals(AppThemeMode.DARK,AppPreferences.get(context).themeMode)}
        compose.onNodeWithText("跟随系统").performClick()
        systemBack()
        compose.onNodeWithText("在线陪伴").performScrollTo().performClick()
        compose.onNodeWithText("在线群聊低强度陪伴").assertExists()
    }

    @Test fun stickerTrayUsesFiveColumnsAndRoutesSendSeparatelyFromManagement() {
        val stickers=(1..7).map{Sticker("00000000-0000-0000-0000-"+it.toString().padStart(12,'0'),"格子$it")}
        var sent:String?=null;var managed=false
        compose.setContent { KivotosChatTheme { StickerTray(stickers,onManage={managed=true},onSend={sent=it.id}) } }
        val settings=compose.onNodeWithContentDescription("表情库管理").fetchSemanticsNode().boundsInRoot
        val fourth=compose.onNodeWithContentDescription("发送表情：格子4").fetchSemanticsNode().boundsInRoot
        val fifth=compose.onNodeWithContentDescription("发送表情：格子5").fetchSemanticsNode().boundsInRoot
        assertEquals(settings.top,fourth.top,1f)
        assertTrue(fourth.left>settings.left)
        assertTrue(fifth.top>settings.top)
        assertEquals(settings.left,fifth.left,1f)
        compose.onNodeWithContentDescription("发送表情：格子1").performClick()
        compose.runOnIdle { assertEquals(stickers.first().id,sent);assertFalse(managed) }
        compose.onNodeWithContentDescription("表情库管理").performClick()
        compose.runOnIdle { assertTrue(managed) }
    }

    @Test fun outreachSubpagesReturnWithoutSavingDraft() {
        var closed=false
        var saved:OutreachSettings?=null
        compose.setContent { KivotosChatTheme {
            OutreachDialog(OutreachSettings(),"今日剩余 8 次",{closed=true},{saved=it})
        } }
        capture("outreach-overview")
        compose.onNodeWithText("时段与节奏").performScrollTo().performClick()
        compose.onNodeWithText("最短间隔（分钟）").performScrollTo()
        capture("outreach-schedule")
        systemBack()
        compose.onNodeWithText("保存设置").assertIsDisplayed()
        compose.runOnIdle { assertNull(saved);assertFalse(closed) }
        systemBack()
        compose.runOnIdle { assertTrue(closed);assertNull(saved) }
    }

    @Test fun toolPageBackUsesChildStateBeforeLeavingPage() {
        var detail by mutableStateOf(true)
        var closed = false
        compose.setContent { KivotosChatTheme {
            TaskPage("测试工具", { closed = true }) {
                ToolPageBackHandler(detail) { detail = false }
                Text(if(detail) "条目详情" else "工具列表")
            }
        } }
        systemBack()
        compose.onNodeWithText("工具列表").assertIsDisplayed()
        compose.runOnIdle { assertFalse(closed) }
        systemBack()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun momentReplyFocusesTheInlineComposerAndSavesTheIntendedTarget() {
        val context = RuntimeEnvironment.getApplication()
        val actor = Conversation(id = "moment-role", name = "角色甲", persona = "", moments = listOf(
            RoleMoment(id = "moment", text = "测试动态", roleComments = listOf(
                RoleMomentComment("moment-role", "角色甲", "测试原评论", time = 1L)
            ))
        ))
        runBlocking { ChatStore(context).save(listOf(actor)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("moments", vm) }
        compose.setContent { KivotosChatTheme {
            RoleMomentsPage(vm, vm.conversations, BASE_WORLDLINE, null, Modifier.fillMaxSize(), openProfile = {})
        } }
        compose.waitUntil(10_000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("测试原评论").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("回复测试内容")
        compose.onNodeWithText("回复 角色甲").assertExists()
        compose.onNodeWithContentDescription("发送评论").performClick()
        compose.waitUntil(10_000) {
            dispatcher.scheduler.runCurrent()
            vm.conversations.single().moments.single().comments == listOf("回复测试内容")
        }
        val post = vm.conversations.single().moments.single()
        assertEquals(0, post.userCommentInfo.getValue(0).targetRoleIndex)
        assertEquals("moment-role", post.pendingReplies.single().actorId)
    }

    @Test fun worldlinePageCreatesAnIndependentBranchFromTheSelectedStoryMessage() {
        val context = RuntimeEnvironment.getApplication()
        val node = ChatMessage(id = "checkpoint", text = "办公室的分支点", mine = true, time = 5, mode = "story")
        val after = node.copy(id = "future", text = "原线稍后去了车站", time = 10)
        val role = Conversation(id = "timeline-role", name = "角色甲", persona = "", mode = "story",
            messages = listOf(node, after), createdAt = 1)
        runBlocking { ChatStore(context).save(listOf(role)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        var switched = false
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("worldline", vm) }
        compose.setContent { KivotosChatTheme {
            if (vm.loaded) WorldlinePage(vm, close = {}, initialPoint = StoryBranchPoint(role.id, node.id)) { switched = true }
        } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("分支节点 · 办公室的分支点").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("验收分支")
        compose.onNodeWithText("创建并进入").performScrollTo().performClick()
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); switched && !vm.busy }
        val fork = vm.rolesInWorldline().single()
        assertNotEquals(role.id, fork.id)
        assertEquals(listOf(node.text), fork.messages.map { it.text })
        assertEquals(listOf(node.text, after.text), vm.rolesInWorldline(BASE_WORLDLINE).single().messages.map { it.text })
    }

    @Test fun messageListPullOpensWorldlinePickerOnlyAfterReachingTheTop() {
        val context = RuntimeEnvironment.getApplication()
        val line = Worldline("9ee68bc9-bb43-4a60-8a47-0d7366728b70", "快捷分支", strict = true)
        val rows = (1..20).map { Conversation(id = "test-role-$it", name = "本线角色$it", persona = "") } +
            Conversation(id = "branch-role", name = "分线角色", persona = "", worldline = line)
        runBlocking { ChatStore(context).save(rows) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("quick-worldline", vm) }
        compose.setContent { KivotosChatTheme { ChatApp(vm) } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("进入手机对话").performClick()
        val list = compose.onNodeWithContentDescription("会话列表")
        list.performScrollToIndex(13)
        list.performTouchInput { swipeDown(durationMillis = 550) }
        compose.onNodeWithText("切换世界线").assertDoesNotExist()
        list.performScrollToIndex(0)
        list.performTouchInput { swipeDown(durationMillis = 550) }
        compose.onNodeWithText("切换世界线").assertIsDisplayed()
        compose.onNodeWithText("快捷分支").performClick()
        compose.waitUntil(10000) { vm.activeWorldline == line.id }
        compose.onNodeWithText("分线角色").assertIsDisplayed()
        compose.onNodeWithText("切换世界线").assertDoesNotExist()
    }

    @Test fun strictWorldlineBlocksASecondRoomUntilTheTransitionIsConfirmed() {
        val context = RuntimeEnvironment.getApplication()
        val line = Worldline("92b456e1-b15f-4805-b1eb-d822622880cf", "同一条线", strict = true)
        val a = Conversation(id = "cafe", name = "咖啡会话", persona = "", mode = "story", worldline = line)
        val b = Conversation(id = "cake", name = "蛋糕会话", persona = "", mode = "story", worldline = line)
        runBlocking { ChatStore(context).save(listOf(a, b)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("strict-worldline", vm) }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.runOnIdle {
            vm.selectWorldline(line.id)
            assertTrue(vm.enqueueMessage(a.id, "story", "我和优香来到咖啡厅。"))
            val draft = "到蛋糕店了。"
            vm.updateDraft(b.id, "story", draft)
            assertFalse(vm.enqueueMessage(b.id, "story", draft))
            val pending = checkNotNull(vm.worldlineConflict)
            assertEquals("咖啡厅", pending.conflict.current.position.location)
            assertEquals("蛋糕店", pending.conflict.arrival.position.location)
            assertEquals(draft, draftFor(vm.drafts, b.id, "story"))
            assertTrue(vm.confirmWorldlineTransition(pending, "我离开咖啡厅，随后到了蛋糕店。"))
            assertNull(vm.worldlineConflict)
        }
    }

    @Test fun outreachDefaultsCanBeOpenedEditedAndSavedWhileAnotherOperationIsBusy() {
        val context = RuntimeEnvironment.getApplication()
        val role = Conversation(id = "busy-role", name = "角色甲", persona = "")
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val storage = object : ConversationStorage {
            override suspend fun load() = listOf(role)
            override suspend fun save(conversations: List<Conversation>) { gate.await() }
        }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context, storage); viewModels.put("busy-outreach", vm) }
        compose.setContent { KivotosChatTheme { ChatApp(vm) } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        compose.onNodeWithText("进入手机对话").performClick()
        compose.runOnIdle { vm.persist(vm.conversations); assertTrue(vm.busy) }
        compose.onNodeWithContentDescription("新增角色").performClick()
        compose.onNodeWithText("在线主动默认设置").performClick()
        compose.onNodeWithText("投递模式与话题").performScrollTo().performClick()
        compose.onNodeWithText("智能投递").performScrollTo().performClick()
        compose.onNodeWithText("返回概览").performClick()
        compose.onNodeWithText("保存设置").performClick()
        compose.runOnIdle {
            assertEquals(SMART_OUTREACH, vm.onlineOutreachDefaults().targetMode)
            assertTrue(vm.busy)
            gate.complete(Unit)
        }
    }

    @Test fun roleRingAlwaysShowsItsUserRelationship() {
        val context = RuntimeEnvironment.getApplication()
        val role = Conversation(id = "relation-role", name = "角色甲", persona = "")
        runBlocking { ChatStore(context).save(listOf(role)) }
        val dispatcher = StandardTestDispatcher()
        vmDispatcher = dispatcher
        Dispatchers.setMain(dispatcher)
        lateinit var vm: ChatViewModel
        compose.runOnIdle { vm = ChatViewModel(context); viewModels.put("user-relation", vm) }
        compose.setContent { KivotosChatTheme {
            if (vm.loaded) RelationshipRingPage(vm, role.id, close = {})
        } }
        compose.waitUntil(10000) { dispatcher.scheduler.runCurrent(); vm.loaded }
        val relationship = RoleRelationship(role.id, RELATIONSHIP_USER, "值日搭档")
        compose.onNodeWithText("与我的关系").performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNode(hasText("与我的关系") and hasText("未设置")).assertExists()
        compose.runOnIdle {
            assertTrue(vm.roleRelationships.isEmpty())
            assertTrue(vm.saveRelationship(relationship))
        }
        compose.onNode(hasText("与我的关系") and hasText("值日搭档")).assertExists()
        compose.onNodeWithContentDescription("查看与我的关系，值日搭档").assertExists()
        compose.runOnIdle { assertTrue(vm.saveRelationship(relationship.copy(label = ""))) }
        compose.onNode(hasText("与我的关系") and hasText("未设置")).assertHasClickAction()
    }

    @Test fun completeChatKeepsComposerAndToolsReachable() = completeChat()
    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h740dp-xhdpi")
    fun narrowChatSupportsLargeTextAndDarkTheme() = completeChat(dark = true, fontScale = 1.3f)

    @Test fun messageActionsRemainAvailableInLightTheme() = messages(false, 411)
    @Test fun messageActionsRemainAvailableOnNarrowDarkLayout() = messages(true, 320)
    @Test
    @Config(sdk=[28],qualifiers="zh-rCN-w904dp-h411dp-land-xhdpi")
    fun landscapeStageKeepsThreeBoundCostumesAndChoicesInsideTheFrame(){
        val names=listOf("天童爱丽丝","早濑优香","天童凯伊")
        val roles=names.map{Conversation(id=it,name=it,persona="")}
        val frame=StageFrame("夏莱办公室","studio",names[1],"calm","","我坐到旁边，陪你们一起。",listOf("坐窗边吧。","再等一会儿。"),names)
        var phase by mutableStateOf("line")
        var picked=""
        compose.setContent{
            KivotosChatTheme{BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=androidx.compose.ui.Alignment.Center){
                StageScenery(frame,names[1],roles,"stage-qa","fixture",Modifier.fillMaxSize(),highResolution=true){
                    StageCinemaOverlay(frame,phase,frame.choices,true,true,1,false,false,false,"",{phase="choice"},{picked=it},{},{},{},{})
                }
            }}
        }
        compose.waitUntil(15000){names.all{compose.onAllNodesWithTag("stage-portrait:"+it,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}}
        val stage=compose.onNodeWithTag("stage-surface",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        assertTrue("Ultra-wide viewport must fill the scene",stage.width/stage.height>2f)
        val actor=compose.onNodeWithTag("stage-portrait:"+names[1],useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val line=compose.onNodeWithText(frame.line).fetchSemanticsNode().boundsInRoot
        assertTrue(line.top>actor.top+actor.height*.60f)
        compose.onNodeWithText(frame.line).performClick()
        frame.choices.forEach{choice->
            val row=compose.onNodeWithText(choice)
            row.assertIsDisplayed()
            assertTrue(row.fetchSemanticsNode().boundsInRoot.bottom<line.top)
        }
        capture("landscape-stage-choices")
        compose.onNodeWithText(frame.choices[1]).performClick()
        assertEquals(frame.choices[1],picked)
    }
}
