<script lang="ts">
import { onMounted,onBeforeUnmount,ref } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { remoteRpc,serviceConfig,type RemoteJob } from './remoteBackend';
import { advanceDelivery,deliveryRequest,digestText,nativeFile,newDelivery,type Delivery,type NativeFile } from './hermesDelivery';
import type { LocalDocument } from './docText';
const saved=ref<Delivery|null>(null), busy=ref(false), error=ref(''), jobState=ref('');
const store='sync_native_delivery';
let ready=false, stopRequested=false;
async function persist(run:Delivery|null){
  await invoke('sync_write_local',{name:store,value:run});
  saved.value=run;
}
async function guarded(action:()=>Promise<void>){
  if(busy.value)return;
  busy.value=true;error.value='';
  try{await action();}catch(e){error.value=String(e);}finally{busy.value=false;}
}
async function tick(){
  await guarded(async()=>{
    const run=saved.value;
    if(!run||!['active','stopping'].includes(run.state))return;
    if(stopRequested && !run.attempted){await persist({...run,state:'stopped'});stopRequested=false;return;}
    if(stopRequested && run.state==='active'){await persist({...run,state:'stopping'});stopRequested=false;return;}
    const id=run.ids[run.phase],thread=run.thread;
    const stopping=run.state==='stopping';
    const body=stopping?{action:'hermes-stop',id,thread}:run.submitted?{action:'hermes-get',id,thread}:deliveryRequest(run);
    if(!run.attempted&&!stopping)await persist({...run,attempted:true});
    const {job}=await remoteRpc<{job:RemoteJob}>('workshop',body,run.server);
    if(job?.id!==id||job.thread!==thread)throw new Error('收到其他任务的回执。');
    jobState.value=job.state;
    if(stopping||stopRequested){
      const state=['running','dispatching','stopping','queued'].includes(job.state)?'stopping':'stopped';
      await persist({...run,state,attempted:true,submitted:true});stopRequested=false;return;
    }
    if(job.state==='completed'){
      try{await persist(await advanceDelivery(run,job.output??''));}catch(e){await persist({...run,state:'failed',detail:String(e)});}
    }else if(['running','dispatching','stopping','queued'].includes(job.state)){if(!run.submitted)await persist({...run,submitted:true,attempted:true});}
    else await persist({...run,state:'failed',detail:job.detail||job.state});
  });
}
</script>
<script setup lang="ts">
const props=defineProps<{source?:LocalDocument}>();
const goal=ref('');
const labels=['读取选定资料','Hermes 选择下一步','检索全文','Hermes 整理证据','写入并校验副本'];
let timer:ReturnType<typeof setInterval>|undefined;
onMounted(async()=>{
  if(!busy.value)await guarded(async()=>{saved.value=await invoke<Delivery|null>('sync_read_local',{name:store});ready=true;});
  if(!disposed)timer=setInterval(()=>{if(ready&&!error.value&&['active','stopping'].includes(saved.value?.state??''))void tick();},1800);
});
let disposed=false;
onBeforeUnmount(()=>{disposed=true;clearInterval(timer);});
function begin(){return guarded(async()=>{
  if(!ready){saved.value=await invoke<Delivery|null>('sync_read_local',{name:store});ready=true;}
  if(saved.value||!props.source)return;
  const cfg=await serviceConfig();if(cfg?.tier!==3)throw new Error('请在 Pro 档位设置服务器。');
  const file=nativeFile(props.source.name,props.source.text);
  const capability=await remoteRpc<{nativeDeliveryVersion:number;worker:{ready:boolean;linkVersion?:number}}>('workshop',{action:'hermes-status'},cfg.server);
  if(capability.nativeDeliveryVersion!==1||!capability.worker.ready||(capability.worker.linkVersion??0)<7)throw new Error('请连接已就绪的 Hermes v7 或更新版工作端。');
  jobState.value='';stopRequested=false;await persist(await newDelivery(cfg.server,goal.value,file));goal.value='';
});}
async function stop(){
  stopRequested=true;
  if(!busy.value)await tick();
}
async function exportCopy(){return guarded(async()=>{
  const r=saved.value;
  if(r?.state!=='complete'||!r.plan||await digestText(r.plan.text)!==r.receipt)throw new Error('交付正文尚未通过校验。');
  await invoke('save_local_output',{kind:r.plan.name.endsWith('.md')?'delivery-md':'delivery-txt',text:r.plan.text});
});}
const files=ref<NativeFile[]>([]),keywords=ref(''),offset=ref(1);
const emit=defineEmits<{read:[request:Record<string,unknown>]}>();
const searchError=ref('');
function addFile(){
  try{
    if(!props.source)return;
    const file=nativeFile(props.source.name,props.source.text);
    if(files.value.some(f=>f.name.toLowerCase()===file.name.toLowerCase()))throw new Error('已选资料中有同名文件。');
    if(files.value.length>=5||[...files.value,file].reduce((n,f)=>n+Array.from(f.text).length,0)>24000)throw new Error('每组最多 5 份资料，共 24,000 字。');
    searchError.value='';files.value.push(file);
  }catch(e){searchError.value=String(e);}
}
function read(operation:'readpage'|'searchset'){
  const term=keywords.value.trim();
  if(operation==='searchset'&&(!term||term.split(/\s+/).length>6)){searchError.value='全文检索需要一至六个查找词。';return;}
  if(operation==='readpage'&&(!Number.isInteger(offset.value)||offset.value<1||offset.value>20000)){searchError.value='起始行应在 1–20,000 之间。';return;}
  searchError.value='';emit('read',{operation,files:files.value.map(f=>({...f})),keywords:term,...(operation==='readpage'?{offset:offset.value}:{})});
}
</script>
<template>
<details class="content-card"><summary>多资料检索</summary>
  <div class="files-filters"><button class="button" :disabled="!source" @click="addFile">加入当前资料</button>
  <button v-for="(f,i) in files" class="quiet" :key="f.name" @click="files.splice(i,1)">{{f.name}} ×</button></div>
  <div v-if="files.length" class="files-filters"><label>查找词 <input v-model="keywords" maxlength="80"></label>
    <label>起始行 <input v-model.number="offset" type="number" min="1" max="20000"></label>
    <button class="button" @click="read('readpage')">发送资料并读取指定页</button>
    <button class="button" @click="read('searchset')">发送资料并检索全文</button></div>
  <p v-if="searchError" role="status">{{searchError}}</p>
</details>
<details class="content-card"><summary>Hermes 受控资料交付</summary>
  <template v-if="!saved"><p v-if="source">{{source.name}} · {{source.text.length}} 字符</p>
    <label>整理目标 <textarea v-model="goal" maxlength="1000"></textarea></label>
    <button class="button" :disabled="busy||!source||!goal.trim()" @click="begin">授权读取当前资料、选择工具并写入副本</button></template>
  <template v-else><p>{{labels[saved.phase]}} · {{saved.state}} {{jobState}}</p>
    <template v-if="['active','stopping'].includes(saved.state)"><button class="quiet" :disabled="busy" @click="tick">核对原任务</button>
      <button v-if="saved.state==='active'" class="quiet" @click="stop">停止后续步骤</button><button v-else class="quiet" :disabled="busy" @click="guarded(()=>persist(null))">清除本机交付记录</button></template>
    <template v-else><p v-if="saved.detail">{{saved.detail}}</p>
      <template v-if="saved.state==='complete'&&saved.plan"><pre class="file-preview">{{saved.plan.text}}</pre><button class="button" @click="exportCopy">保存 {{saved.plan.name}}</button></template>
      <button class="quiet" :disabled="busy" @click="guarded(()=>persist(null))">清除本机交付记录</button></template></template>
  <p v-if="error" role="status">{{error}}</p>
</details>
</template>
