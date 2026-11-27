<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {activeTier,generateConversationReply,remoteRpc,serviceConfig} from './remoteBackend';
import {batchHistory,batchInputs,batchKey,makeBatch,readBatchStatus,storeBatch,submitBatch,type Batch,type BatchFile,type BatchInput,type JobStatus} from './independentBatch';
import {useFileActivity} from './fileActivity';
import type {LocalDocument} from './docText';
import type {Workspace} from './model';
const props=defineProps<{workspace:Workspace;source?:LocalDocument}>();
const record=useFileActivity(),open=ref(false),busy=ref(false),notice=ref(''),server=ref('');
const draft=ref(''),backend=ref<Batch['backend']>('cloud'),target=ref<Batch['target']>('auto'),inputs=ref<BatchInput[]>([]);
const history=ref<Batch[]>([]),selected=ref(''),jobs=ref<Record<string,JobStatus>>({}),cancelId=ref('');
const editor=ref(true),picker=ref<HTMLInputElement>();
const roleId=ref(''),includeContext=ref(false),plan=ref<string[]>([]),planNote=ref('');
const roles=computed(()=>props.workspace.conversations.filter(r=>r.world===world.value && r.kind==='role'));
const role=computed(()=>roles.value.find(r=>r.id===roleId.value) ?? roles.value[0]);
const context=computed(()=>includeContext.value && role.value ? role.value.name+'\n'+role.value.persona.slice(0,6000) : '');
const batch=computed(()=>history.value.find(b=>b.id===selected.value));
const world=computed(()=>props.workspace.selectedWorld);
let epoch=0, ticker:ReturnType<typeof setInterval>|undefined;
function active(v:number){return v===epoch && open.value && activeTier.value===3;}
function setBatch(b:Batch){
  history.value=[b,...history.value.filter(x=>x.id!==b.id)];
  selected.value=b.id;
}
async function loaded(v:number) {
  const c=await serviceConfig();
  if(!active(v))return;
  if(!c?.server || c.tier!==3)throw new Error('请先保存 Pro 服务器配置。');
  if(server.value && server.value!==c.server)throw new Error('服务器已切换，请收起并重新打开批量制作。');
  server.value=c.server;
  return c.server;
}
async function run(action:(v:number,endpoint:string)=>Promise<void>) {
  if(busy.value)return;
  const v=epoch;busy.value=true;notice.value='';
  try {const endpoint=await loaded(v);if(endpoint && active(v))await action(v,endpoint);}
  catch(err){if(active(v))notice.value=err instanceof Error?err.message:String(err);}
  finally{if(active(v))busy.value=false;}
}
async function statuses(b:Batch,v:number){
  const results=await readBatchStatus(b,body=>remoteRpc('workshop',body,b.server));
  if(!active(v) || selected.value!==b.id)return;
  jobs.value=results;
  if(b.tasks.some(t=>!t.accepted && results[t.id])){
    b.tasks.forEach(t=>{if(results[t.id])t.accepted=true;});
    await storeBatch(b);
  }
}
function refresh(){return run(async(v)=>{if(batch.value)await statuses(batch.value,v);});}
watch([open,world,activeTier],async()=>{
  const v=++epoch;
  clearInterval(ticker);busy.value=false;notice.value='';history.value=[];jobs.value={};selected.value='';cancelId.value='';server.value='';
  editor.value=true;inputs.value=[];draft.value='';
  roleId.value='';includeContext.value=false;plan.value=[];planNote.value='';
  if(!active(v))return;
  await run(async(version,endpoint)=>{
    const rows=await batchHistory(endpoint,world.value);if(!active(version))return;
    history.value=rows;selected.value=rows[0]?.id ?? '';editor.value=!rows.length;
    if(rows[0])await statuses(rows[0],version);
  });
  if(active(v))ticker=setInterval(()=>{
    if(document.hidden || !batch.value || editor.value)return;
    if(batch.value.tasks.some(t=>t.accepted && !['complete','repaired','failed','cancelled'].includes(jobs.value[t.id]?.displayState ?? '')))void refresh();
  },10000);
});
onBeforeUnmount(()=>{epoch++;clearInterval(ticker);});
async function pickFiles(e:Event) {
  const input=e.target as HTMLInputElement,selected=Array.from(input.files??[]),v=epoch;
  input.value='';if(!selected.length)return;
  if(inputs.value.length+selected.length>5 || selected.some(f=>f.size>24003)){
    notice.value='最多 5 份文本，合计 6,000 字。';return;
  }
  try{
    const files=await Promise.all(selected.map(async f=>({name:f.name,text:await f.text()})));
    if(active(v))inputs.value=batchInputs([...inputs.value,...files]);
  }catch(err){if(active(v))notice.value=String(err);}
}
function useDocument(){
  const file=props.source;if(!file)return;
  try{inputs.value=batchInputs([...inputs.value,{name:'current.txt',text:file.text}]);notice.value='';}
  catch(err){notice.value=String(err);}
}
watch([draft,backend,role,context,inputs],()=>{plan.value=[];planNote.value='';});
function previewPlan(){
  return run(async(v,endpoint)=>{
    if(!role.value || backend.value!=='hermes' || !draft.value.trim() || draft.value.length>1600)throw new Error('请选择角色并填写 1–1,600 字的制作目标。');
    const messages=[{role:'system',content:'把制作目标规划为1至5项互相独立的离线制作任务。每项可使用附带的相同输入资料。只输出 JSON {"steps":[{"goal":"独立任务要求"}],"note":"说明"}。每项目标最多 1400 字，无可执行要求时返回空数组。仅规划。'},
      {role:'user',content:JSON.stringify({goal:draft.value,files:batchInputs(inputs.value),context:context.value})}];
    const fingerprint=await batchKey(endpoint,JSON.stringify([role.value.id,messages]));
    const name='sync_plan_'+fingerprint.slice(13);
    let job=await invoke<string|null>('sync_read_local',{name});
    if(!job){job=crypto.randomUUID();await invoke('sync_write_local',{name,value:job});}
    if(!active(v))return;
    const result=await generateConversationReply(props.workspace,{...role.value,remoteBackend:{kind:'hermes'}},
      {id:'',base:'',model:'',messages,job});
    if(!active(v))return;
    const parsed=JSON.parse(result.replace(/^\s*```(?:json)?\s*|\s*```\s*$/gi,'')) as {steps:{goal:string}[];note?:string};
    if(!Array.isArray(parsed.steps)||parsed.steps.length>5||parsed.steps.some(s=>typeof s?.goal!=='string'||!s.goal.trim()||s.goal.length>1400))throw new Error('Hermes 返回的计划格式无效。');
    plan.value=parsed.steps.map(s=>s.goal.replace(/[\r\n]+/g,' ').trim());
    planNote.value=String(parsed.note||'规划已生成。').slice(0,500);
  });
}
function send(create:boolean){
  return run(async(v,endpoint)=>{
    const b=create?makeBatch(endpoint,world.value,draft.value,inputs.value,backend.value,target.value,context.value):batch.value;
    if(!b || b.server!==endpoint || b.world!==world.value)throw new Error('请选择当前服务器和世界线的任务。');
    if(create){jobs.value={};setBatch(b);editor.value=false;}
    await submitBatch(b,body=>remoteRpc('workshop',body,endpoint),async updated=>{
      await storeBatch(updated);
      if(active(v))setBatch(updated);
    },()=>active(v));
    if(!active(v))return;
    notice.value='已登记 '+b.tasks.filter(t=>t.accepted).length+' 项任务。';
    record('登记独立批量制作',b.tasks.map(t=>t.goal).join(' / '));
    await statuses(b,v);
  });
}
function choose(){jobs.value={};cancelId.value='';editor.value=false;void refresh();}
function saveFile(f:BatchFile){return run(async(v,endpoint)=>{
  if(!batch.value || batch.value.server!==endpoint)throw new Error('请重新读取任务状态。');
  if(await invoke<boolean>('save_workshop_artifact',{server:endpoint,job:f.jobId,idx:f.idx,digest:f.sha256}) && active(v))
    {notice.value='已校验并保存 '+f.name;record('保存批量制作产物',f.name);}
});}
function cancel(){return run(async(v,endpoint)=>{
  const b=batch.value,id=cancelId.value;
  if(!b || b.server!==endpoint || !b.tasks.some(t=>t.id===id && t.accepted))return;
  await remoteRpc('workshop',{action:'cancel',id},endpoint);
  if(active(v)){cancelId.value='';await statuses(b,v);record('取消制作任务',id);}
});}
const labels:Record<string,string>={generating:'编写中',queued:'等待执行',running:'正在执行',complete:'已完成',repaired:'已修复',failed:'失败',cancelled:'已取消',unknown:'结果待核对'};
</script>
<template>
<details class="independent" @toggle="open=($event.target as HTMLDetailsElement).open">
  <summary>独立批量制作</summary>
  <div v-if="open" class="batch-body">
    <div v-if="history.length" class="batch-actions"><select aria-label="已登记的批次" v-model="selected" :disabled="busy" @change="choose">
      <option v-for="b in history" :value="b.id" :key="b.id">{{ new Date(b.at).toLocaleString() }} · {{ b.tasks.length }} 项</option></select>
      <button type="button" class="button" :disabled="busy" @click="editor=!editor">{{ editor?'查看批次':'新建一批' }}</button></div>
    <fieldset v-if="editor" :disabled="busy" class="batch-editor">
      <label>制作要求<textarea v-model="draft" rows="4" placeholder="每行一项，最多五项；各项独立执行。"/></label>
      <div class="batch-actions"><label>程序编写<select v-model="backend"><option value="cloud">云端模型</option><option value="hermes">Hermes</option></select></label>
        <label>执行设备<select v-model="target"><option value="auto">主电脑优先，手机后备</option><option value="android">指定手机</option></select></label></div>
      <template v-if="backend==='hermes' && roles.length">
        <label>规划角色<select v-model="roleId"><option value="">默认 · {{roles[0]?.name}}</option><option v-for="r in roles" :key="r.id" :value="r.id">{{r.name}}</option></select></label>
        <label class="batch-actions"><input type="checkbox" v-model="includeContext"/>随任务发送此角色的设定</label>
        <button type="button" class="button" :disabled="busy || !draft.trim()" @click="previewPlan">让 Hermes 规划所选输入</button>
        <p v-if="planNote">{{planNote}}</p><ol v-if="plan.length"><li v-for="(g,i) in plan" :key="i">{{g}}</li></ol>
        <button v-if="plan.length" type="button" class="button" :disabled="busy" @click="draft=plan.join('\n')">填入制作要求</button>
      </template>
      <div class="batch-actions"><input hidden ref="picker" type="file" multiple accept=".txt,.csv,.json,.md,.tsv" @change="pickFiles"/>
        <button type="button" class="button" @click="picker?.click()">添加文本或 CSV</button>
        <button v-if="source" type="button" class="button" @click="useDocument">加入当前资料</button></div>
      <details v-for="f in inputs" :key="f.name"><summary>{{ f.name }} · {{ f.text.length }} 字</summary><pre>{{ f.text }}</pre>
        <button type="button" class="quiet" @click="inputs=inputs.filter(x=>x.name!==f.name)">移除</button></details>
      <p class="hint">所列输入会随每项任务发给已配置的服务器。生成程序会使用模型额度。</p>
      <button type="button" class="button primary" :disabled="busy || !draft.trim()" @click="send(true)">确认并登记这一批</button>
    </fieldset>
    <template v-else-if="batch">
      <div class="batch-actions"><span>已登记 {{ batch.tasks.filter(t=>t.accepted).length }} / {{batch.tasks.length}}</span>
        <button type="button" class="button" :disabled="busy" @click="refresh">刷新进度</button>
        <button v-if="batch.tasks.some(t=>!t.accepted)" type="button" class="button" :disabled="busy" @click="send(false)">用原编号继续登记</button></div>
      <div v-for="t in batch.tasks" :key="t.id" class="batch-task"><b>{{t.goal}}</b>
        <small>{{labels[jobs[t.id]?.displayState ?? ''] ?? jobs[t.id]?.displayState ?? (t.accepted?'等待状态回执':'等待登记确认')}}</small>
        <p v-if="jobs[t.id]?.error">{{jobs[t.id]?.error}}</p>
        <button v-for="f in jobs[t.id]?.files" :key="f.jobId+'/'+f.idx" type="button" class="quiet" :disabled="busy" @click="saveFile(f)">保存 {{f.name}} · {{f.size}} B</button>
        <button v-if="t.accepted && ['generating','running','queued','native-queued','unknown'].includes(jobs[t.id]?.state ?? '') && cancelId!==t.id" type="button" class="quiet" @click="cancelId=t.id">停止此项</button>
        <div v-if="cancelId===t.id" class="batch-actions"><span>确认停止此任务？</span><button type="button" class="button" :disabled="busy" @click="cancel">确认停止</button><button type="button" class="quiet" @click="cancelId=''">返回</button></div>
      </div>
    </template>
    <p v-if="notice" role="status">{{notice}}</p>
  </div>
</details>
</template>
<style scoped>
.batch-body{display:grid;gap:12px;padding-block:12px}.batch-body label{display:grid;gap:5px}.batch-body pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:12rem;overflow:auto}
.batch-editor{display:grid;gap:10px;border:0;padding:0;min-width:0}
.batch-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.batch-body .button{justify-self:start}.batch-task{display:grid;gap:5px;justify-items:start;border-top:1px solid var(--border);padding-top:10px;overflow-wrap:anywhere}.batch-task small{color:var(--muted)}
</style>
