package com.mrfeng.kivotoschat

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class OnlineGroupLifecycleTest {
    private val main=StandardTestDispatcher()
    private val models=ViewModelStore()
    @Before fun setup(){Dispatchers.setMain(main)}
    @After fun cleanup(){models.clear();main.scheduler.runCurrent();Dispatchers.resetMain()}
    private fun group(id:String)=Conversation(id=id,name=id,persona="",mode="dialogue",members=listOf(GroupMember("a","甲",""),GroupMember("b","乙","")))
    private suspend fun loaded(vm:ChatViewModel){repeat(300){main.scheduler.runCurrent();if(vm.loaded)return;delay(5)};error("not loaded")}
    private fun tick(seconds:Long){org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(seconds));main.scheduler.advanceTimeBy(seconds*1000);main.scheduler.runCurrent()}
    @Test fun foregroundLowInteractionKeepsManualSettingsAndSharesGlobalPacing()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val rows=(1..4).map{group("g$it")};val store=ChatStore(context);store.save(rows)
        AppPreferences.get(context).updateOnlineGroupLowIntensityEnabled(true)
        var calls=0
        val vm=ChatViewModel(context,store){_,_,_,_->calls++;"""{"events":[{"speakerId":"a","kind":"say","text":"今天想聊点什么？","afterMs":0}],"continue":true,"waitSeconds":1}"""}
        models.put("vm",vm);loaded(vm);vm.config=ApiConfig("https://example.invalid","fake","model",false)
        vm.onAppResumed();main.scheduler.runCurrent()
        repeat(7){tick(15);delay(10);main.scheduler.runCurrent()}
        assertEquals(1,calls)
        repeat(30){main.scheduler.runCurrent();delay(10)}
        val changed=vm.conversations.first{it.messages.isNotEmpty()}
        assertFalse(changed.interaction.enabled);assertFalse(changed.interaction.continuous)
        assertEquals(1,changed.messages.size)
        assertEquals(1,changed.interaction.memories.size)
        vm.onAppPaused();tick(600)
        assertEquals(1,calls)
    }
    @Test fun backgroundOnlineRoleNeedsBothOptInAndARunningService() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val role = Conversation(id = "one", name = "角色", persona = "", mode = "dialogue")
        val store = ChatStore(context)
        store.save(listOf(role))
        val preferences = AppPreferences.get(context)
        preferences.updateOnlineProactiveEnabled(true)
        preferences.updateBackgroundOnlineProactive(false)
        val vm = ChatViewModel(context, store)
        models.put("vm", vm)
        loaded(vm)
        vm.config = ApiConfig("https://example.invalid", "fake", "model", false)
        fun state() = vm.presenceRoleRows(android.os.SystemClock.elapsedRealtime()).single().state
        vm.onAppResumed()
        main.scheduler.runCurrent()
        assertEquals(PresenceRoleState.Local, state())
        vm.onAppPaused()
        assertEquals(PresenceRoleState.Background, state())
        preferences.updateBackgroundOnlineProactive(true)
        assertEquals(PresenceRoleState.Background, state())
        vm.onBackgroundOnlineOutreachState(true)
        assertEquals(PresenceRoleState.Local, state())
        preferences.updateOnlineProactiveEnabled(false)
        assertEquals(PresenceRoleState.GlobalOff, state())
        preferences.updateOnlineProactiveEnabled(true)
        vm.onBackgroundOnlineOutreachState(false)
        assertEquals(PresenceRoleState.Background, state())
        preferences.updateBackgroundOnlineProactive(false)
    }

    @Test fun leavingForegroundWhileReplyPendingPreventsLateMessages()=runBlocking {
        val context=RuntimeEnvironment.getApplication();val store=ChatStore(context);store.save(listOf(group("g")))
        AppPreferences.get(context).updateOnlineGroupLowIntensityEnabled(true)
        val started=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        val vm=ChatViewModel(context,store){_,_,_,_->started.complete(Unit);finish.await();"""{"events":[{"speakerId":"a","kind":"say","text":"晚来的话","afterMs":0}]}"""}
        models.put("vm",vm);loaded(vm);vm.config=ApiConfig("https://example.invalid","fake","model",false)
        vm.onAppResumed();main.scheduler.runCurrent()
        repeat(12){if(!started.isCompleted){tick(15);delay(20);main.scheduler.runCurrent()}}
        val next=org.robolectric.util.ReflectionHelpers.getField<Any>(vm,"lowGroupNext")
        val job=org.robolectric.util.ReflectionHelpers.getField<Any?>(vm,"presenceJob")
        assertTrue("foreground=${vm.foreground}, busy=${vm.busy}, error=${vm.error}, next=$next, clock=${android.os.SystemClock.elapsedRealtime()}, job=$job, roles=${vm.conversations}",started.isCompleted)
        vm.onAppPaused();finish.complete(Unit);tick(60)
        assertTrue(vm.conversations.single().messages.isEmpty())
        assertFalse(vm.conversations.single().interaction.enabled)
    }
}
