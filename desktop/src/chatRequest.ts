import {runRequestChain} from './requestHookChain.ts';
import {invoke,Channel} from '@tauri-apps/api/core';
import {ref} from 'vue';
import {acknowledgeGrant,addons,type ScriptRow} from './chatExtensions.ts';
export type ProviderRoute={id:string;base:string;model:string;name?:string};
type Grant='request'|'switch'|'update';
const revision=ref(0);
const key=(id:string)=>'kivotos.extension.grant.'+id;
const signatures=new WeakMap<ScriptRow,{runtime:string;content:string;pending:Promise<string>;value?:string}>();
let runtimeSource='',runtimeDigest:Promise<string>;
async function digest(value:string){const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(value));return Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,'0')).join('')}
function signature(row:ScriptRow,runtime:string){
  const cached=signatures.get(row);if(cached?.runtime===runtime&&cached.content===row.content)return cached;
  if(runtimeSource!==runtime){runtimeSource=runtime;runtimeDigest=digest(runtime)}
  const pending=runtimeDigest.then(hash=>digest(JSON.stringify([hash,row.id,row.content])));
  const entry:{runtime:string;content:string;pending:Promise<string>;value?:string}={runtime,content:row.content,pending};
  signatures.set(row,entry);void pending.then(value=>{entry.value=value;revision.value++});return entry;
}
export function granted(row:ScriptRow,right:Grant){
  void revision.value;const runtime=addons.value.extension?.runtime;
  if(row.messageId||!runtime)return false;
  try{const g=JSON.parse(localStorage.getItem(key(row.id))??'null');return !!g&&g[right]===true&&g.signature===signature(row,runtime).value&&typeof g.signature==='string'}catch{return false}
}
export async function grant(row:ScriptRow,right:Grant,enabled:boolean){
  const runtime=addons.value.extension?.runtime;if(!runtime)return;
  const sig=await signature(row,runtime).pending;
  if(addons.value.extension?.runtime!==runtime||!addons.value.scripts.some(s=>s.id===row.id&&s.content===row.content))return;
  const prior=JSON.parse(localStorage.getItem(key(row.id))??'null');
  localStorage.setItem(key(row.id),JSON.stringify({...prior?.signature===sig?prior:{},signature:sig,[right]:enabled}));if(enabled)acknowledgeGrant(row.id,right);revision.value++;
}
export const retryLimit=ref(Math.max(0,Math.min(3,Number(globalThis.localStorage?.getItem('kivotos.continuations')??1)||0)));
export function saveRetries(n:number){retryLimit.value=Math.max(0,Math.min(3,Math.floor(n)||0));localStorage.setItem('kivotos.continuations',String(retryLimit.value))}
type Phase='before'|'after';
type Slot={index:number;phase:Phase};
export type Peer={room:string;script:ScriptRow;slots:Slot[];observe:boolean;call:(slot:Slot,value:unknown,signal?:AbortSignal)=>Promise<any>;notify:(kind:string,value:unknown)=>void};
const peers=new Set<Peer>();
const activeTurns=new Map<string,AbortController>();
export function cancelRequestTurn(job:string){activeTurns.get(job)?.abort()}
export function attachRequestPeer(peer:Peer){peers.add(peer);return ()=>{peers.delete(peer)}}
type Row={role:string;content:string};
const encoder=new TextEncoder();
function bytes(s:string){return encoder.encode(s).length}
function merge(a:string,b:string){
 const end=Array.from(a).slice(-200),head=Array.from(b).slice(0,200);
 for(let n=Math.min(end.length,head.length);n>0;n--)if(end.slice(-n).join('')===head.slice(0,n).join(''))return a+b.slice(head.slice(0,n).join('').length);
 return a+b;
}
export const chatPreview=ref<Record<string,string>>({});
export const requestDiagnostics=ref<{room:string;summary:string}[]>([]);
function report(room:string,summary:string){requestDiagnostics.value=[{room,summary},...requestDiagnostics.value].slice(0,60)}
const diagnosticsKey='kivotos.request-diagnostics.v1';
type TurnRecord={turnId:string;inputTextBytes:number;bodyBytes:number;responseType:"sse"|"json"|null;dropReason:'timeout'|null;error:'failed'|'cancelled'|null;timings:{prepareMs:number|null;waitMs:number;totalMs:number}};
function recentTurns():TurnRecord[]{
 try{
   const items=JSON.parse(localStorage.getItem(diagnosticsKey)??'[]');if(!Array.isArray(items))return [];
   return items.slice(-60).filter(r=>r&&typeof r.turnId==='string'&&/^[a-f0-9-]{36}$/i.test(r.turnId)&&Number.isSafeInteger(r.inputTextBytes)&&
     Number.isFinite(r.timings?.totalMs)&&[null,'failed','cancelled'].includes(r.error))
     .map(r=>({turnId:r.turnId,inputTextBytes:r.inputTextBytes,bodyBytes:Number.isSafeInteger(r.bodyBytes)?r.bodyBytes:0,responseType:r.responseType==='json'?'json':r.responseType==='sse'?'sse':null,dropReason:r.dropReason==='timeout'?'timeout':null,error:r.error,timings:{prepareMs:Number.isFinite(r.timings.prepareMs)?r.timings.prepareMs:null,waitMs:Number.isFinite(r.timings.waitMs)?r.timings.waitMs:0,totalMs:r.timings.totalMs}}));
 }catch{return []}
}
export function diagnosticExport(){return {schema:'kivotos.request-diagnostics.v1',turns:recentTurns()}}
type ReplyMeta={model:string;finishReason:string;promptBytes?:number};
export async function withChatRequest(room:string,req:ProviderRoute&{job:string;messages:Row[]},routes:ProviderRoute[],alive:()=>boolean,onMetadata?:(value:ReplyMeta)=>void){
 if(req.model==='openclaw/main')return invoke<string>('generate_reply',{...req,chatPlugins:true});
 const started=performance.now();
 const record:TurnRecord={turnId:/^[a-f0-9-]{36}$/i.test(req.job)?req.job:crypto.randomUUID(),inputTextBytes:req.messages.reduce((n,r)=>n+bytes(r.content),0),bodyBytes:0,responseType:null,error:null,dropReason:null,timings:{prepareMs:null,waitMs:0,totalMs:0}};
 try{return await runTurn(room,req,routes,alive,record,onMetadata)}
 catch(error){record.error=alive()?'failed':'cancelled';throw error}
 finally{
   record.timings.totalMs=Math.round(performance.now()-started);
   try{localStorage.setItem(diagnosticsKey,JSON.stringify([...recentTurns().slice(-59),record]))}catch{/* A storage quota must not interrupt delivery. */}
 }
}
async function runTurn(room:string,req:ProviderRoute&{job:string;messages:Row[]},routes:ProviderRoute[],alive:()=>boolean,record:TurnRecord,onMetadata?: (value:ReplyMeta)=>void){
 const list=[...peers].filter(p=>p.room===room&&granted(p.script,'request')).sort((a,b)=>addons.value.scripts.findIndex(s=>s.id===a.script.id)-addons.value.scripts.findIndex(s=>s.id===b.script.id));
 let firstToken:number|null=null;
 const started=performance.now();
 let batch='',prefix='',lastBodyBytes=0;
 // Tauri starts a new channel sequence for each invocation, including a continuation.
 function wireChannels(){
   const onTransport=new Channel<{bodyBytes?:number;responseType?:'json'|'sse'}>();
   onTransport.onmessage=info=>{
     if(typeof info.bodyBytes==='number'&&Number.isSafeInteger(info.bodyBytes)&&info.bodyBytes>=0){
       lastBodyBytes=info.bodyBytes;record.bodyBytes+=info.bodyBytes;record.timings.prepareMs??=Math.round(performance.now()-started);
     }
     if(info.responseType==='json'||info.responseType==='sse')record.responseType=info.responseType;
   };
   const stream=new Channel<string>();
   stream.onmessage=delta=>{
     if(!alive())return;
     if(delta===''){prefix=merge(prefix,batch);batch='';return}
     firstToken??=Math.max(1,Math.round(performance.now()-started));
     batch+=delta;
     if(!list.some(p=>p.slots.some(s=>s.phase==='after'))&&!/^\s*[\`{\[]/.test(batch))
       chatPreview.value[req.job]=merge(prefix,batch);
   };
   return {onTransport,onChunk:stream};
 }
 if(!list.some(p=>p.observe||p.slots.length)){
   try{
     const reply=await invoke<string|({text:string}&ReplyMeta)>('generate_reply',{...req,...wireChannels(),chatPlugins:true,continuations:retryLimit.value,replyMetadata:!!onMetadata});
     if(typeof reply==='string')return reply;
     onMetadata?.({...reply,promptBytes:lastBodyBytes});return reply.text
   }
   finally{delete chatPreview.value[req.job]}
 }
 const controller=new AbortController();
 const check=()=>{if(controller.signal.aborted||!alive())throw Error('已停止生成')};
 const send=(event:string,v:unknown)=>list.forEach(p=>{if(peers.has(p)&&granted(p.script,'request'))p.notify(event,v)});
 let route:ProviderRoute=req,acc='',res:any,settings:any,attempt=0;
 if(req.messages.length<1||req.messages.length>100||req.messages.reduce((n,r)=>n+bytes(r.content),0)>240000)throw Error('对话上下文过长');
 let initialHistory=req.messages;
 const limit=retryLimit.value;let lastRoute=route,lastSettings:any;
 const baseEvent=()=>({chatId:room,turnId:req.job,attempt});
 const chain=(phase:Phase,view:()=>any,apply:(v:any,p:Peer,e:any)=>Promise<void>)=>
   runRequestChain(list,phase,p=>peers.has(p)&&granted(p.script,'request'),check,view,apply,controller.signal,v=>report(room,v),(ms,timeout)=>{record.timings.waitMs+=ms;if(timeout)record.dropReason='timeout'});

 activeTurns.set(req.job,controller);
 try{
 for(;attempt<=limit;attempt++){
  check();
  const history=attempt?[...initialHistory,{role:'assistant',content:acc},{role:'user',content:'请从上一段结束处继续，只输出新增内容。'}]:req.messages;
  try{
   settings=await invoke<any>('prepare_turn',{base:route.base,model:route.model,messages:history,continued:attempt>0});check();
   settings.body.stream=true;batch='';prefix=acc;
   await chain('before',()=>{
    const {messages,model,stream,...options}=settings.body;const clipped=messages.reduce((n:number,m:Row)=>n+bytes(m.content),0)>240000||messages.length>100;
    return {...baseEvent(),provider:{id:route.id,baseHost:new URL(route.base).host},model,stream,options,headers:settings.headers,messages:clipped?messages.slice(-24).map((m:Row)=>({...m,content:Array.from(m.content).slice(0,1200).join('')})):messages,truncatedContext:clipped,truncated:attempt>0,layout:null};
   },async(v,p,event)=>{
    if(typeof v!=='object'||Array.isArray(v))throw Error('补丁必须为对象');
    const {providerId,...patch}=v;
    if("patchId" in patch)throw Error("请求钩子不接受 patchId");
    const next=providerId===undefined?route:granted(p.script,'switch')&&routes.find(r=>r.id===providerId);
    if(!next||next.model==="openclaw/main")throw Error('渠道未授权或不存在');
    const patched=await invoke<any>('patch_turn',{body:next.base===route.base?settings.body:{model:next.model,messages:settings.body.messages,stream:settings.body.stream},headers:next.base===route.base?settings.headers:{},base:next.base,patch,truncated:event.truncatedContext});check();
    if(next.id!==route.id){const note=p.script.id+' · allowModelSwitch · '+next.id+' · 0 ms';report(room,note);p.notify('diagnostic',note);send('model_changed',{id:next.id,model:next.model,baseHost:new URL(next.base).host})}
    settings={...settings,...patched};route=next;settings.body.model=next.model;
   });check();
   if(attempt>0&&Number(settings.body.max_tokens)<1024)delete settings.body.max_tokens;
   const next=await invoke<any>('send_turn',{id:route.id,base:route.base,...settings,...wireChannels(),job:req.job});check();
   const combined=merge(acc,next.text);if(bytes(combined)>200000)throw Error('合并正文超过 200000 字节');
   if(attempt===0)initialHistory=settings.body.messages;
   acc=combined;res=next;lastRoute=route;lastSettings=settings;
   if(!['length','max_tokens','max_output_tokens'].includes(next.finishReason))break;
  }catch(e){check();if(!res||!acc)throw e;route=lastRoute;settings=lastSettings;res.finishReason='length';report(room,'continuation · '+String(e).slice(0,140));send('diagnostic','continuation · '+String(e).slice(0,140));break}
 }
 check();const totalMs=Math.round(performance.now()-started),tokens=res.usage?.completion_tokens;
 Object.assign(res,baseEvent(),{attempt:Math.min(attempt,limit),requestModel:route.model,text:res.finishReason==='tool_calls'?'':acc,timings:{ttftMs:firstToken,totalMs,tps:typeof tokens==='number'&&totalMs>(firstToken??0)?tokens*1000/(totalMs-(firstToken??0)):null}});delete res.elapsed;
 const toolResult=res.finishReason==='tool_calls';
 let extractionError:unknown;
 try{res.text=await invoke<string>('finish_turn',{model:route.model,base:route.base,text:res.text,meta:res,tools:settings.body.tools??null,seq:settings.seq,legacy:true})}
 catch(e){if(!toolResult)throw e;extractionError=e;report(room,'tool_calls · '+String(e).slice(0,140));res.text=''}
 res.textSource=toolResult?(extractionError?'tool_calls':'tool_arguments'):'content';
 await chain('after',()=>res,async v=>{
   if(typeof v.text!=='string'||!v.text.trim()||bytes(v.text)>200000||
      ('reasoning' in v&&(typeof v.reasoning!=='string'||bytes(v.reasoning)>200000))||
      Object.keys(v).some(k=>k!=='text'&&k!=='reasoning'))throw Error('回复补丁无效');
   res.text=v.text;if('reasoning' in v)res.reasoning=v.reasoning;
 });
 check();if(!res.text){send('diagnostic','tool_calls · '+String(extractionError));throw Error('工具调用没有可用正文')}
 report(room,JSON.stringify({requestModel:res.requestModel,responseModel:res.responseModel,...res.timings,usage:res.usage}));send('generation_ended',res);onMetadata?.({finishReason:res.finishReason,model:res.responseModel||res.requestModel,promptBytes:lastBodyBytes});return res.text as string;
 }catch(e){if(controller.signal.aborted||!alive())send('generation_stopped',baseEvent());throw e}finally{activeTurns.delete(req.job);delete chatPreview.value[req.job]}
}
