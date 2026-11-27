package com.mrfeng.kivotoschat

import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import android.content.Context
import androidx.compose.runtime.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class ChatExtensionPanelTest {
    private fun await(label:String,timeout:Long,test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end){if(test())return;SystemClock.sleep(60)}
        check(test()){label}
    }

    @Test fun installedScriptReadsAndObservesTheActiveRoom() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("chat-extensions-v1",Context.MODE_PRIVATE)
        val old=prefs.getString("library",null)
        val supplied=File(c.cacheDir,"tavern-helper-test.json")
        val extension=if(supplied.exists()) JSONObject(supplied.readText()) else JSONObject()
            .put("id","test").put("name","Test").put("runtime","""
                export function activate(host){
                  globalThis.getChatMessages=()=>host.current.rows.map(r=>({message:r.text})).slice(-1);
                  globalThis.triggerSlash=s=>{const i=s.indexOf(' ');host.post(s.slice(0,i)==='/send'?'send':'draft',s.slice(i+1))};
                  globalThis.tavern_events={MESSAGE_RECEIVED:'rx'};
                  globalThis.eventOn=(name,f)=>host.onChange(f);
                }
            """)
        val certificate=File(c.cacheDir,"tavern-model-test.p12")
        val model=if(supplied.exists() && certificate.exists())ExtensionModelFixture(certificate) else null
        val script=JSONObject().put("id","room-test").put("name","Chat test").put("enabled",true)
            .put("content","""
                try { const initial=getChatMessages(-1)[0].message;
                if(typeof createWorldbookEntries==='function' && initial==='first'){
                  const service=await waitGlobalInitialized('FixtureService');
                  if(await service.plus(2)!==5)throw Error('service across WebViews');
                  const name=getChatWorldbookName('current');
                  await createWorldbookEntries(name,[{name:'fixture',content:'book entry',strategy:{type:'constant'}}]);
                  if(typeof uploadTavernFile==='function'){
                    if(typeof createCharacter==='function'){
                      if(!getCharacterNames().includes('A')||!(await createCharacter('本机测试',{description:'旧设定'})))throw Error('创建角色');
                      await updateCharacterWith('本机测试',r=>({...r,description:'新设定'}));
                      if((await getCharacter('本机测试')).description!=='新设定'||!await deleteCharacter('本机测试'))throw Error('原生联系人变更');
                      const opt={type:'character'},old=getScriptTrees(opt);
                      await replaceScriptTrees([...old,{type:'script',name:'未启用项',id:'fixture-tree',enabled:false,content:'void 0'}],opt);
                      if(!getScriptTrees(opt).some(s=>s.id==='fixture-tree'))throw Error('脚本树');
                      await replaceScriptTrees(old,opt);
                      await createChatMessages([{role:'assistant',message:'moved'}],{insert_before:0});
                      await rotateChatMessages(0,1,2);if(getChatMessages(0)[0].message!=='first')throw Error('重排楼层');
                      await deleteChatMessages([1]);
                    }
                    if(__MODEL__){
                      insertOrAssignVariables({qaInventory:12},{type:'chat'});
                      const reply=await generateRaw({user_input:'probe',ordered_prompts:['user_input'],tools:[{type:'function',function:{name:'phone_lookup',parameters:{type:'object'}}}],tool_choice:'required'});
                      if(reply.tool_calls?.[0]?.function.name!=='phone_lookup')throw Error('native structured generation');
                      await setChatMessages([{message_id:0,swipes:['first','chosen candidate'],swipe_id:1}]);
                    }
                    const f=await uploadTavernFile('phone-fixture.json',btoa('{"ok":true}'));
                    if(!(await (await getTavernFile(f)).json()).ok || !await deleteTavernFile(f))throw Error('extension file');
                    await createOrReplaceWorldbook('测试目录',[{content:'PHONE-SCENE',strategy:{type:'constant'}}]);
                    await rebindChatWorldbook('current','测试目录');
                    injectPrompts([{id:'marker',content:'ONCE',position:'in_chat',depth:0,role:'system'}],{once:true});
                  }
                  const stored=await getWorldbook(name);
                  if(stored[0].content!=='book entry')throw Error('worldbook did not persist');
                  await createChatMessages([{role:'user',message:'sample'}]);
                  const idx=getLastMessageId();await setChatMessages([{message_id:idx,message:'changed'}]);
                  if(typeof uploadTavernFile==='function'){
                    await setChatMessages([{message_id:idx,swipes:['draft','changed'],swipe_id:1,extra:{from:'phone'}}]);
                    if(getChatMessages(idx,{include_swipes:true})[0].extra.from!=='phone')throw Error('alternate page');
                  }
                  if(getChatMessages(idx)[0].message!=='changed')throw Error('edit failed');
                  await deleteChatMessages([idx]);
                  await createChatMessages([{role:'system',is_hidden:true,message:'hidden scene'}]);
                  const h=getLastMessageId();
                  if(getChatMessages(h,{hide_state:'hidden'})[0]?.role!=='system')throw Error('hidden narrator');
                  await setChatMessages([{message_id:h,is_hidden:false}]);
                  if(getChatMessages(h,{hide_state:'unhidden'})[0]?.message!=='hidden scene')throw Error('unhide');
                  await deleteChatMessages([h]);
                  const action=document.createElement('button');action.textContent='手机楼层测试';
                  parent.document.querySelector('#chat .mes_buttons').append(action);
                  action.onclick=()=>{const box=parent.document.querySelector('#send_textarea');
                    box.value+='-已提交';box.dispatchEvent(new Event('input',{bubbles:true}));parent.document.querySelector('#send_but').click()};

                }
                if(initial!=='first' && getVariables({type:'chat'}).qaInventory===12){
                  const first=getChatMessages(0,{include_swipes:true})[0];
                  if(first.message!=='chosen candidate'||first.swipe_id!==1)throw Error('candidate after reopen');
                  await triggerSlash('/setinput inventory restored');
                }else await triggerSlash('/setinput '+initial);
                eventOn(tavern_events.MESSAGE_RECEIVED,()=>triggerSlash('/send '+getChatMessages(-1)[0].message));
                } catch(e){console.error('Kivotos QA '+e.message+' '+e.stack);await triggerSlash('/setinput QA ERROR '+e.message)}
            """.replace("__MODEL__",(model!=null).toString()))
        val updateGrant="grant:"+grantSignature(extension,script)+":update"
        val scripts=JSONArray().put(script)
        if(supplied.exists())scripts.put(JSONObject().put("id","service").put("name","Card service").put("enabled",true)
            .put("cardOwner","A").put("content","await initializeGlobal('FixtureService',{base:z.object({base:z.number()}).parse(YAML.parse('base: 3')).base,plus(x){return this.base+x}})"))
        val lib=JSONObject().put("extension",extension).put("scripts",scripts)
        val drafts=CopyOnWriteArrayList<String>();val sends=CopyOnWriteArrayList<String>();val submissions=CopyOnWriteArrayList<String>()
        var currentDraft by mutableStateOf("")
        val actionBounds=java.util.concurrent.atomic.AtomicReference<androidx.compose.ui.geometry.Rect?>(null)
        var viewId by mutableStateOf<String?>(null)
        var room by mutableStateOf(Conversation(name="A",persona="",messages=listOf(ChatMessage(text="first",mine=true))))
        val initialRoom=room
        val dataStore=object:ConversationStorage{
            var saved=listOf(initialRoom)
            override suspend fun load()=saved
            override suspend fun save(conversations:List<Conversation>){saved=conversations}
        }
        try {
            prefs.edit().putBoolean(updateGrant,true).putString("library",lib.toString()).commit()
            ActivityScenario.launch(ComponentActivity::class.java).use{screen->
            screen.onActivity{activity->
                val vm=androidx.lifecycle.ViewModelProvider(activity,object:androidx.lifecycle.ViewModelProvider.Factory{
                    @Suppress("UNCHECKED_CAST") override fun <T:androidx.lifecycle.ViewModel> create(modelClass:Class<T>):T=ChatViewModel(c,dataStore) as T
                })[ChatViewModel::class.java]
                activity.setContent{if(vm.loaded)androidx.compose.foundation.layout.Column {
                    for(message in room.messages.filter{it.mode==room.mode && it.status !in setOf("withdrawn","revoked")})key(message.id){
                        Box(Modifier.onGloballyPositioned{layout->
                            val bounds=layout.boundsInWindow()
                            if(bounds.width>0 && bounds.height>0)actionBounds.set(bounds)
                        }){ChatScriptActions(room.id+":"+room.mode,message)}
                    }
                    ChatExtensionPanels(room,"Sensei",model?.config ?: ApiConfig(),{currentDraft=it;drafts.add(it)},{sends.add(it)},nativeDraft={currentDraft},onSubmitDraft={submissions.add(it)},onRecords={ patch ->
                if(patch.getString("kind").startsWith("characters."))vm.editChatScriptRecords(initialRoom.id,initialRoom.mode,patch) else when(patch.getString("kind")){
                    "book.read" -> scriptWorldBook(room.worldBook)
                    "book.write" -> {room=room.copy(worldBook=applyScriptWorldBook(room.worldBook,patch));scriptWorldBook(room.worldBook)}
                    else -> {
                        room=applyChatScriptEdit(room,patch)
                        val last=room.messages.last()
                        if(last.mine && last.text=="second")sends.add(last.text)
                        JSONObject().put("rows",chatScriptRows(room,"Sensei"))
                    }
                }
            },messageViewId=viewId)}}}
            await("initial chat context",65000){check(drafts.none{it.startsWith("QA ERROR")}){drafts.toString()};drafts.contains("first")}
            if(supplied.exists()){
                screen.onActivity{currentDraft="新草稿"}
                // Wait for the WebView to consume the native input event before clicking the bubble action.
                SystemClock.sleep(350)
                await("script button measured in the real native message layout",12000){actionBounds.get()!=null}
                screen.onActivity{activity->
                    val point=checkNotNull(actionBounds.get()).center
                    val time=SystemClock.uptimeMillis()
                    for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                        val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,point.x,point.y,0)
                        try{activity.dispatchTouchEvent(event)}finally{event.recycle()}
                    }
                }
                await("script reads native draft and submits through native composer",10000){submissions.contains("新草稿-已提交")}
                val baseline=listOf(ApiMessage("user","ordinary"))
                val key=room.id+":"+room.mode
                kotlinx.coroutines.runBlocking {
                    check(ChatExtensionPrompts.assemble("other:dialogue",baseline)===baseline)
                    val first=ChatExtensionPrompts.assemble(key,baseline)
                    check(first.count{it.content=="PHONE-SCENE"}==1 && first.count{it.content=="ONCE"}==1){first.toString()}
                    val second=ChatExtensionPrompts.assemble(key,baseline)
                    check(second.count{it.content=="PHONE-SCENE"}==1 && second.none{it.content=="ONCE"})
                }
            }
            screen.onActivity{room=room.copy(messages=room.messages+ChatMessage(text="second",mine=false))}
            await("incoming message callback",10000){sends.contains("second")}
            val savedRoom=room
            screen.onActivity{room=Conversation(name="B",persona="",messages=listOf(ChatMessage(text="different room",mine=false)))}
            await("switch to second room",15000){drafts.contains("different room")}
            if(supplied.exists()){
                screen.onActivity{
                    val html=ChatMessage(text="""<!doctype html><html><body><script>triggerSlash('/setinput floor '+getCurrentMessageId())</script></body></html>""",mine=false)
                    room=room.copy(messages=room.messages+html);viewId=html.id
                }
                await("HTML floor writes native composer",15000){drafts.contains("floor 1")}
            }
            if(model!=null){
                check(model.error==null){model.error.toString()}
                assertEquals("phone_lookup",model.body?.getJSONArray("tools")?.getJSONObject(0)?.getJSONObject("function")?.getString("name"))
                assertEquals("instrumented",model.body?.getString("model"))
            }
            if(model!=null){
                screen.onActivity{viewId=null;room=savedRoom}
                await("saved variables and selected candidate after model reply and reopen",15000){drafts.contains("inventory restored")}
                screen.onActivity{prefs.edit().remove("library").commit()}
                val ordinary=listOf(ApiMessage("system","core"),ApiMessage("user","ordinary"))
                await("uninstalled listeners preserve the exact native request",12000){kotlinx.coroutines.runBlocking{ChatExtensionPrompts.assemble(room.id+":"+room.mode,ordinary)===ordinary}}
            }
            assertEquals(listOf("second"),sends.toList())
            }
        } finally {model?.close();prefs.edit().remove(updateGrant).putString("library",old).commit()}
    }
}
