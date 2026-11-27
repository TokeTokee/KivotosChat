<script setup lang="ts">
import {slotGroups,publishSlots} from './nativeScriptSlots';
import {clearDisplayed,setDisplayed,setDisplayedActions,setDisplayRange} from './scriptDisplay';
import {createExtensionVault} from './chatExtensionVault.js';
import {listenChatPrompts,hasChatPrompts,withChatPrompts} from './chatExtensionPrompts';
import {invoke,Channel} from '@tauri-apps/api/core';
import {consoleButton,hookWaitMs,panelMaxHeight,changesScriptTree,addons} from './chatExtensions';
import {attachRequestPeer,granted,type Peer,type ProviderRoute} from './chatRequest';
import {ref,watch,onBeforeUnmount,nextTick} from 'vue';import type {Extension,ScriptRow} from './chatExtensions';
const p=defineProps<{records:(room:string,value:Record<string,unknown>)=>Promise<unknown>;routes?:ProviderRoute[];provider?:{id:string;base:string;model:string}|null;extension:Extension;script:ScriptRow;room:string;nativeDraft:string;editDraft:(before:string,text:string)=>string;persona:string;name:string;user:string;rows:{id:string;name:string;text:string;mine:boolean}[]}>(),emit=defineEmits<{draft:[string];send:[string];submitDraft:[string]}>();
const frame=ref<HTMLIFrameElement>(),issue=ref(''),height=ref(32);let channel:MessagePort|undefined;
const varsKey=()=>JSON.stringify(['chat-extension-vars',p.extension.id,p.script.id]);
const sharedKey=(scope:string)=>JSON.stringify(['chat-extension-shared',p.extension.id,scope,scope==='global'?'':scope==='character'?p.room.slice(0,p.room.lastIndexOf(':')):p.room]);
const shared=()=>Object.fromEntries(['global','chat','character','message'].map(k=>[k,JSON.parse(localStorage.getItem(sharedKey(k))??'{}')]));
const safeRoute=(r:ProviderRoute)=>({id:r.id,displayName:r.name||r.model,model:r.model,baseHost:(()=>{try{return new URL(r.base).host}catch{return ''}})()});
const snapshot=()=>({provider:p.provider?safeRoute(p.provider):null,models:(p.routes??[]).map(safeRoute),room:p.room,draft:p.nativeDraft,shared:shared(),persona:p.persona,user:p.user,name:p.name,rows:p.rows.map(r=>({...r})),vars:JSON.parse(localStorage.getItem(varsKey())??'null')});
const vault=createExtensionVault(p.extension.id);
const waiting=new Map<number,(parts:unknown)=>void>();
let unsubscribe:(()=>void)|undefined,sequence=0;
const box=ref<HTMLElement>(),expanded=ref(false),title=ref('');let focus:HTMLElement|null=null,oldOverflow='';
const runtimeButton=ref<string>();
let scriptReady=false, closeEpoch=0, viewportReady=false, dispatched=false;
function closePanel(){
 if(!expanded.value)return;
 closeEpoch++;viewportReady=false;dispatched=false;
 channel?.postMessage({kind:'consoleClose',epoch:closeEpoch});
 channel?.postMessage({kind:'event',name:'kivotos:panel-closed',args:[]});
 box.value?.hidePopover?.();expanded.value=false;
 document.body.style.overflow=oldOverflow;focus?.focus();window.removeEventListener('keydown',escapePanel,true)
}
function escapePanel(e:KeyboardEvent){if(e.key==='Escape'){e.preventDefault();closePanel()}}
async function panel(value:any){
 if(!value?.open){closePanel();return}
 if(expanded.value)return;
 focus=document.activeElement instanceof HTMLElement?document.activeElement:null;oldOverflow=document.body.style.overflow;
 title.value=String(value.title??p.script.name).slice(0,100);expanded.value=true;await nextTick();if(!expanded.value)return;box.value?.showPopover?.();document.body.style.overflow='hidden';box.value?.focus();window.addEventListener('keydown',escapePanel,true)
}
function dispatchConsole(){
 if(!expanded.value||!scriptReady||!viewportReady||dispatched||!channel)return;
 dispatched=true;
 channel.postMessage({kind:'consoleOpen',epoch:closeEpoch,id:p.script.id,label:runtimeButton.value??consoleButton(p.script),fallback:p.script.name});
}
async function openConsole(){
 if(!p.script.consoleMode||p.script.messageId||expanded.value)return;
 const epoch=++closeEpoch;
 await panel({open:true,title:runtimeButton.value??consoleButton(p.script)});
 await new Promise<void>(resolve=>requestAnimationFrame(()=>resolve()));
 if(epoch!==closeEpoch)return;
 viewportReady=true;dispatchConsole();
}
defineExpose({openConsole,runtimeButton});
watch(()=>p.script.consoleMode,()=>closePanel());
const pending=new Map<number,(data:any)=>void>();
let peer:Peer|undefined;
let detach:(()=>void)|undefined;
function clearHooks(){
 slotGroups.delete(frameId);closePanel();peer=undefined;detach?.();detach=undefined;for(const done of [...pending.values()])done({error:'脚本窗口已关闭'});
 unsubscribe?.();unsubscribe=undefined;
 for(const finish of [...waiting.values()])finish([]);
}
function collect(history:string[]):Promise<unknown>{
 const id=++sequence;
 return new Promise(resolve=>{
   const timer=setTimeout(()=>finish([]),2200);
   const finish=(parts:unknown)=>{clearTimeout(timer);waiting.delete(id);resolve(parts)};
   waiting.set(id,finish);channel?.postMessage({kind:'prepare',id,history});
 });
}
let currentJob='', generationId='', cancelledJob='';
async function generate(port:MessagePort,id:number,input:unknown){
 const config=p.provider;
 if(currentJob||!config){port.postMessage({kind:'result',id,error:currentJob?'已有模型请求进行中':'请先配置聊天模型'});return}
 const envelope=input as {messages?:unknown;layout?:Record<string,number>;stream?:boolean;generationId?:string;options?:Record<string,unknown>};
 const messages=Array.isArray(input)?input:envelope?.messages;
 const job=crypto.randomUUID();currentJob=job;generationId=envelope?.generationId??'';
 const onChunk=envelope?.stream?new Channel<string>():undefined;
 if(onChunk)onChunk.onmessage=delta=>{if(currentJob===job)port.postMessage({kind:'progress',value:{id:generationId,delta}})};
 try{
   const advanced=envelope.options!==undefined;
   if(advanced && !Array.isArray(messages))throw Error('脚本消息无效');
   let outgoing=messages;
   if(Array.isArray(messages)&&hasChatPrompts(p.room)){
     const projected=messages.map(m=>({...m,content:Array.isArray(m.content)?m.content.filter((x:{type:string})=>x.type==='text').map((x:{text:string})=>x.text).join('\n'):m.content}));
     const originals=new Map(projected.map((m,i)=>[m,messages[i]]));
     outgoing=(await withChatPrompts(p.room,projected,(before,after,expand)=>{
       const original=originals.get(before);
       if(Array.isArray(original?.content))originals.set(after,{...original,content:original.content.map((part:{type:string;text?:string})=>
         part.type==='text'?{...part,text:expand(part.text??'')}:part)});
     },envelope.layout)).map(m=>originals.get(m)??m);
   }
   if(channel!==port||currentJob!==job||cancelledJob===job)throw Error('脚本已关闭');
   const value=await invoke<unknown>(advanced?'generate_script_structured':onChunk?'generate_script_stream':'generate_reply',{...{id:config.id,base:config.base,model:config.model},messages:outgoing,job,chatPlugins:true,onChunk,options:envelope.options});
   port.postMessage({kind:'result',id,value});
 }catch(error){port.postMessage({kind:'result',id,error:String(error)})}
 finally{if(currentJob===job)currentJob=''}
}
const frameId=crypto.randomUUID(),reloadKey=ref(0);
function ready(){
 clearDisplayed(frameId);if(channel){clearHooks();channel.close()}scriptReady=false;runtimeButton.value=undefined;const pair=new MessageChannel();channel=pair.port1;
 channel.onmessage=e=>{try{const {type,value,id}=e.data;
 if(channel!==pair.port1)return;
 if(type==='scriptReady'){scriptReady=true;dispatchConsole();return}
 if(type==='consoleButtons'&&Array.isArray(value)){runtimeButton.value=value.find(s=>typeof s==='string'&&s.length)??p.script.name;return}
 if(type==='scriptError'){issue.value=String(value).slice(0,400);return}
 if(type==='requestHooks'){
   if(!p.script.messageId&&granted(p.script,'request')&&Array.isArray(value?.slots)){
    const slots=value.slots.slice(0,64).filter((v:any)=>Number.isSafeInteger(v.index)&&['before','after'].includes(v.phase));
    if(peer){peer.slots=slots;peer.observe=value.observe===true;return}
    peer={script:p.script,room:p.room,slots,observe:value.observe===true,notify:(name,data)=>pair.port1.postMessage(name==='diagnostic'?{kind:'diagnostic',value:data}:{kind:'event',name,args:[data]}),
    call:(slot,v,signal)=>new Promise((resolve,reject)=>{const n=++sequence;const deadline=Math.max(5000,hookWaitMs.value+500);const timer=setTimeout(()=>finish({error:'native-hook-timeout'}),deadline);
    const stop=()=>finish({error:"已停止生成"});signal?.addEventListener("abort",stop,{once:true});
    function finish(a:any){clearTimeout(timer);signal?.removeEventListener("abort",stop);pending.delete(n);a.error?reject(Error(String(a.error))):resolve(a.value)}pending.set(n,finish);pair.port1.postMessage({kind:slot.phase==='before'?'request':'response',id:n,index:slot.index,value:v})})};detach=attachRequestPeer(peer);
   }return
 }
 if(type==='requestResult'){pending.get(id)?.(e.data);return}
 if(type==='uiSlots'&&!p.script.messageId){publishSlots(frameId,p.room,value,(key,row)=>pair.port1.postMessage({kind:'event',name:'kivotos:slot',args:[key,row]}));return}
 if(type==='panel'){if(!p.script.consoleMode||!closeEpoch||expanded.value&&e.data.epoch===closeEpoch)void panel(value);return}
 if(type==='reload'){clearHooks();if(currentJob)void invoke('cancel_reply',{job:currentJob}).catch(()=>{});reloadKey.value++;return}
 if(type==='storage'&&Number.isSafeInteger(id)){
   vault.execute(value).then(value=>pair.port1.postMessage({kind:'result',id,value}),error=>pair.port1.postMessage({kind:'result',id,error:String(error)}));return;
 }
 if(type==='promptHooks'){if(value===true && !unsubscribe)unsubscribe=listenChatPrompts(p.room,collect);else if(value!==true){unsubscribe?.();unsubscribe=undefined;}return}
 if(type==='prepared'){waiting.get(id)?.(value);return}
 if(type==='height'&&Number.isFinite(value)){height.value=Math.min(720,Math.max(1,value));return}
 if(type==='cancelTurn' && granted(p.script,'request')){void p.records(p.room,{kind:'generation.stop',job:value});return}
 if(type==='cancel'&&currentJob&&value===generationId){cancelledJob=currentJob;void invoke('cancel_reply',{job:currentJob}).catch(()=>{});return}
 if(type==='records'&&Number.isSafeInteger(id)){
   const port=pair.port1;
   Promise.resolve().then(()=>{
     if(value?.kind==='display.range'){
       const ids=value.ids,available=new Set(p.rows.map(r=>r.id));
       if(ids!==null&&(!Array.isArray(ids)||ids.length>available.size||ids.some(id=>!available.has(id))))throw Error('楼层区间已变化');
       setDisplayRange(frameId,p.room,ids);return {};
     }
     if(value?.kind==='display.actions'){
       const row=p.rows.find(r=>r.id===value.row);
       if(!row||row.text!==value.before){
         if(Array.isArray(value.buttons)&&value.buttons.length===0){setDisplayedActions(frameId,p.room,value.row,value.before,[],()=>{});return {}}
         throw Error('楼层已经变化');
       }
       setDisplayedActions(frameId,p.room,row.id,row.text,value.buttons,button=>{
         if(channel===port)port.postMessage({kind:'event',name:'kivotos:tavern-helper:bubble-action',args:[row.id,button]});
       });return {};
     }
     if(value?.kind==='display'){const row=p.rows.find(r=>r.id===value.row);
       if(!row||row.text!==value.before)throw Error('楼层已经变化');
       setDisplayed(frameId,p.room,row.id,row.text,value.text,p.script.messageId?[]:value.frames);return {}}
     if(value?.kind==='generation.stop'&&!granted(p.script,'request'))throw Error('需要请求权限');
     if(value?.kind==='registry.write'&&p.script.messageId)throw Error('楼层不可修改脚本树');
     if(value?.kind==='registry.write'&&changesScriptTree(value.scripts,value.registry)&&!granted(p.script,'update'))throw Error('请授权更新脚本树');
     return p.records(p.room,value)
   })
     .then(value=>port.postMessage({kind:'result',id,value}),e=>port.postMessage({kind:'result',id,error:String(e)}));
   return;
 }
 if(type==='generate'&&Number.isSafeInteger(id)){void generate(pair.port1,id,value);return}
 if(type==='event' && value && typeof value.name==='string' && Array.isArray(value.args) && JSON.stringify(value).length<=64000){
   window.dispatchEvent(new CustomEvent('chat-extension-event',{detail:{source:p.script.id,room:p.room,kind:'event',name:value.name,args:value.args}}));return
 }
 if(type==='shared' && ['global','chat','character','message'].includes(value?.scope)){
   let data=value.data;
   if(value.scope==='message'){
     if(!p.rows.some(r=>r.id===value.row))return;
     data={...JSON.parse(localStorage.getItem(sharedKey('message'))??'{}'),[value.row]:data};
   }
   const raw=JSON.stringify(data);if(raw.length>150000)throw Error('变量超过容量');
   localStorage.setItem(sharedKey(value.scope),raw);window.dispatchEvent(new Event('chat-extension-shared'));return;
 }
 if(type==='draftEdit'){
   if(typeof value?.text==='string' && value.text.length<=8000 && typeof value.before==='string'){
     const actual=p.editDraft(value.before,value.text);
     if(actual!==value.text)channel?.postMessage({kind:'draft',value:actual});
   }
   return;
 }
 if(type==='draftSubmit'&&typeof value==='string'&&value.length<=8000){emit('submitDraft',value);return}
 if(type==='vars'){const raw=JSON.stringify(value);if(raw.length>150000)throw Error('脚本变量超过容量');localStorage.setItem(varsKey(),raw)}
 else if(typeof value==='string'&&value.length<=8000){if(type==='draft')emit('draft',value);if(type==='send'&&value.trim())emit('send',value)}
 }catch(e){issue.value=String(e)}};
 frame.value?.contentWindow?.postMessage({panelMaxHeight:p.script.messageId?420:panelMaxHeight.value,fetchBridgeTimeout:hookWaitMs.value,rights:{request:granted(p.script,'request'),switch:granted(p.script,'switch'),update:granted(p.script,'update')},runtime:p.extension.runtime,script:JSON.parse(JSON.stringify({...p.script,disabledComponents:addons.value.registry?.disabledComponents??[]})),context:snapshot()},'*',[pair.port2]);

}
const deliver=(event:Event)=>{const data=(event as CustomEvent).detail;if(data.room===p.room&&data.source!==p.script.id)channel?.postMessage(data)};
window.addEventListener('chat-extension-event',deliver);
const refresh=()=>channel?.postMessage({kind:'shared',value:shared()});
window.addEventListener('chat-extension-shared',refresh);
watch(panelMaxHeight,value=>channel?.postMessage({kind:'panelLimit',value:p.script.messageId?420:value}));
watch(hookWaitMs,value=>channel?.postMessage({kind:'hookWait',value}));
watch(()=>p.nativeDraft,value=>channel?.postMessage({kind:'draft',value}));
watch(()=>JSON.stringify(addons.value.registry?.disabledComponents??[]),()=>reloadKey.value++);
watch(()=>[p.provider?.id,p.provider?.model,p.provider?.base],()=>{channel?.postMessage(snapshot());channel?.postMessage({kind:'event',name:'model_changed',args:[snapshot().provider]})});
watch(()=>[granted(p.script,'request'),granted(p.script,'switch'),granted(p.script,'update')],()=>{clearHooks();reloadKey.value++});
watch(()=>p.routes,()=>channel?.postMessage(snapshot()));
watch(()=>p.rows,()=>channel?.postMessage(snapshot()));onBeforeUnmount(()=>{clearDisplayed(frameId);clearHooks();vault.close();window.removeEventListener('chat-extension-event',deliver);window.removeEventListener('chat-extension-shared',refresh);channel?.close();if(currentJob)void invoke('cancel_reply',{job:currentJob}).catch(()=>{})});
</script><template><div ref="box" :popover="expanded?'manual':undefined" :class="{expanded,parked:script.consoleMode && !script.messageId && !expanded}" tabindex="-1" @click.self="closePanel"><div v-if="expanded" class="panelbar"><strong>{{title}}</strong><button class="button" @click="closePanel">关闭</button></div><iframe :key="reloadKey" ref="frame" :style="{height:expanded?'100%':Math.min(height,p.script.messageId?420:panelMaxHeight)+'px'}" :title="script.name" sandbox="allow-scripts" src="http://chat-panel.localhost/index.html" @load="ready"></iframe><small class="inline-error" v-if="issue">{{issue}}</small></div></template><style scoped>
.parked iframe{height:1px!important}.parked{position:fixed;left:-10000px;top:0;width:1px;height:1px;overflow:hidden;pointer-events:none}
.expanded:popover-open,.expanded{position:fixed;inset:0;width:100vw;height:100dvh;max-width:none;max-height:none;box-sizing:border-box;margin:0;padding:0;border:0;background:var(--surface);color:var(--ink);z-index:1000;display:flex;flex-direction:column}
.panelbar{display:flex;align-items:center;justify-content:space-between;padding:8px 16px;border-bottom:1px solid var(--line)}
.expanded iframe{flex:1;min-height:0}.expanded::backdrop{background:#0008}
iframe{border:0;width:100%;display:block}.inline-error{padding:6px 12px}
</style>
