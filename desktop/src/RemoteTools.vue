<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { activeTier, remoteRpc, serviceConfig, hermesThread, type RemoteJob } from './remoteBackend';
import { newQqRoute, qqSavedOptions } from './remoteTools';
import QqExtras from './QqExtras.vue';
import {useFileActivity} from './fileActivity';
const record=useFileActivity();
import HermesDelivery from './HermesDelivery.vue';
import IndependentBatch from './IndependentBatch.vue';
import type { Workspace } from './model';
import type { LocalDocument } from './docText';
const props=defineProps<{workspace:Workspace;source?:LocalDocument;seed?:string}>();
const panel=ref<'workshop'|'hermes'|'qq'>('workshop');
const activeRoles=computed(()=>props.workspace.conversations.filter(r=>r.world===props.workspace.selectedWorld&&r.kind==='role'));
const roleId=ref('');
const role=computed(()=>activeRoles.value.find(r=>r.id===roleId.value)??activeRoles.value[0]);
const busy=ref(false), notice=ref(''), details=ref(''), peer=ref(''), users=ref(''), limit=ref(10), skill=ref('');
const kind=ref<'private'|'group'>('private');
type Route=Record<string,unknown>&{id:string;roleId:string;revision:number;kind:'private'|'group';peer:string;enabled:boolean;dailyLimit:number;allowedUsers:string[];includeReferences:boolean};
const resourceRoute=ref(''),loadedServer=ref(''), reminderEnabled=ref(false),groupReminderConsent=ref(false),stickerEnabled=ref(false),qqBackend=ref('deepseek');
const qqConnection=ref(''),editingRoute=ref<Route>();
const autoContact=ref(false),groupContactConsent=ref(false),minGap=ref(60),maxGap=ref(180),memoryEnabled=ref(true),memoryAutoUse=ref(true),contextEnabled=ref(false);
const routeAction=ref<{route:Route;action:'delete'|'clear-history';server:string}>(),removeStickers=ref(false);
const resource=computed(()=>routes.value.find(r=>r.id===resourceRoute.value));
type Artifact={name:string;size:number;sha256:string;idx:number;jobId:string};
type Step={index:number;state:string;goal:string;error?:string;canRetry:boolean;jobId:string;files:Artifact[]};
type Flow={id:string;source:string;state:string;steps:Step[];computerReport?:{jobId:string;state:string;files:Artifact[];error?:string};computerReportIssue?:string};
type Job={id:string;title:string;state:string;displayState?:string;files?:Artifact[]};
const routes=ref<Route[]>([]), jobs=ref<Job[]>([]), flows=ref<Flow[]>([]), hermes=ref<RemoteJob[]>([]);
const worker=ref('');
let epoch=0;
const goals=ref(''), includeDoc=ref(false), hermesFlow=ref(false);
const typed=ref(false),computerReport=ref(false),executionTarget=ref('auto');
const evidence=ref<{name:string;text:string;sha256?:string}[]>([]);
const selectedInputs=ref<string[]>([]);
watch([panel,()=>panel.value==='hermes'?role.value?.id:'',()=>props.workspace.selectedWorld,()=>activeTier.value],()=>{epoch++;busy.value=false;routes.value=[];jobs.value=[];flows.value=[];hermes.value=[];worker.value='';notice.value='';details.value='';evidence.value=[];selectedInputs.value=[];resourceRoute.value='';loadedServer.value='';includeDoc.value=false;});
async function run(callback:(server:string,valid:()=>boolean)=>Promise<void>) {
  if(busy.value)return;
  const version=epoch;
  busy.value=true;notice.value='';
  try {const cfg=await serviceConfig(); if(version!==epoch)return;
    if(!cfg||cfg.tier!==3)throw new Error('请在设备与数据中选择 Pro。');
    await callback(cfg.server,()=>version===epoch);
  } catch(error){if(version===epoch)notice.value=String(error);}
  finally{if(version===epoch)busy.value=false;}
}
function refresh() {return run(async(server,valid)=>{
  if(panel.value==='qq') {
    const reply=await remoteRpc<{routes:Route[];configured:boolean;selfId:string}>('qq',{action:'list'},server);
    if(valid()){loadedServer.value=server;qqConnection.value=reply.configured?'已配置 · QQ '+reply.selfId:'服务器尚未配置 QQ';routes.value=reply.routes.filter(r=>activeRoles.value.some(person=>person.id===r.roleId));}
  } else if(panel.value==='hermes' && role.value) {
    const r=await remoteRpc<{worker:{connected:boolean;ready:boolean};jobs:RemoteJob[]}>('workshop',{action:'hermes-list',thread:hermesThread(role.value)},server);
    if(valid()){worker.value=r.worker.ready&&r.worker.connected?'工作端就绪':'工作端离线或未就绪';hermes.value=r.jobs;}
  } else if(panel.value==='workshop') {
    const [a,b]=await Promise.all([remoteRpc<{jobs:Job[]}>('workshop',{action:'list'},server),remoteRpc<{workflows:Flow[]}>('workshop',{action:'workflow-list'},server)]);
    if(valid()){loadedServer.value=server;jobs.value=a.jobs;flows.value=b.workflows;}
  }
  if(valid())notice.value='已刷新。';
});}
function saveArtifact(file:Artifact){
  return run(async(server,valid)=>{
    if(server!==loadedServer.value)throw new Error('服务器已切换，请重新刷新产物。');
    const saved=await invoke<boolean>('save_workshop_artifact',{job:file.jobId,idx:file.idx,digest:file.sha256,server});
    if(valid()&&saved){notice.value='产物已校验并保存。';record('保存工作流产物',file.name);}
  });
}
function continueFrom(id:string){
  return run(async(server,valid)=>{
    if(server!==loadedServer.value)throw new Error('服务器已切换，请重新刷新任务。');
    const found=await remoteRpc<{inputs:{name:string;text:string}[];artifacts:{name:string;text:string;sha256:string}[]}>('workshop',{action:'continuation-inputs',id},server);
    if(valid()){evidence.value=[...found.inputs,...found.artifacts];selectedInputs.value=[];notice.value='请选择要交给下一次制作的原输入或产物。';}
  });
}
function actOnFlow(flow:Flow, action:string, step?:Step){
  return run(async(server,valid)=>{
    if(server!==loadedServer.value)throw new Error('服务器已切换，请重新刷新流程。');
    const body={action,id:flow.id,...(step?{step:step.index,expectedJob:step.jobId}:{})};
    await remoteRpc('workshop',body,server);
    const r=await remoteRpc<{workflows:Flow[]}>('workshop',{action:'workflow-get',id:flow.id},server);
    if(valid()&&r.workflows[0]) flows.value=flows.value.map(f=>f.id===flow.id?r.workflows[0]!:f);
  });
}
function submitFlow(){
  return run(async(server,valid)=>{
    const steps=goals.value.split(/\r?\n/).map(s=>s.trim()).filter(Boolean);
    if(!steps.length||steps.length>5||steps.some(s=>s.length>1400)||new Set(steps).size!==steps.length)throw new Error('请填写 1–5 个不同步骤，每行一步，每步最多 1,400 字符。');
    if(steps.length===1&&(typed.value||computerReport.value))throw new Error('产物依赖与流程报告至少需要两个步骤。');
    const inputs=evidence.value.filter((_,i)=>selectedInputs.value.includes(String(i))).map(({name,text})=>({name,text}));
    if(includeDoc.value&&props.source)inputs.push({name:'current.txt',text:props.source.text});
    if(inputs.length>5||new Set(inputs.map(f=>f.name)).size!==inputs.length||inputs.reduce((n,f)=>n+f.text.length,0)>6000)throw new Error('输入最多 5 份、合计 6,000 字符，名称须各不相同。');
    const payload={...(steps.length===1?{action:'create',prompt:steps[0]}:{action:'workflow-create',goals:steps,typed:typed.value,artifactGraph:typed.value,computerReportOnComplete:computerReport.value}),inputs,generationBackend:hermesFlow.value?'hermes':'cloud',executionTarget:executionTarget.value,hermesContext:''};
    const hash=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(server+JSON.stringify(payload)));
    const fingerprint=Array.from(new Uint8Array(hash),b=>b.toString(16).padStart(2,'0')).join('');
    const old=await invoke<{fingerprint:string;id:string}|null>('sync_read_local',{name:'sync_desktop_submission'});
    const id=old?.fingerprint===fingerprint?old.id:crypto.randomUUID();
    await invoke('sync_write_local',{name:'sync_desktop_submission',value:{fingerprint,id}});
    if(!valid())return;
    const accepted=await remoteRpc<{accepted:boolean;id:string}>('workshop',{...payload,id},server);
    if(!accepted.accepted||accepted.id!==id)throw new Error('尚未确认任务编号，请刷新核对。');
    await invoke('sync_write_local',{name:'sync_desktop_submission',value:null});
    if(valid()){goals.value='';includeDoc.value=false;evidence.value=[];selectedInputs.value=[];notice.value='已提交 '+id;record('提交制作流程',id);}
    if(steps.length===1){
      const recent=await remoteRpc<{jobs:Job[]}>('workshop',{action:'job',id},server);
      if(valid()&&recent.jobs[0]){loadedServer.value=server;jobs.value=[recent.jobs[0],...jobs.value.filter(j=>j.id!==id)];}
    }else{
      const recent=await remoteRpc<{workflows:Flow[]}>('workshop',{action:'workflow-get',id},server);
      if(valid()&&recent.workflows[0]){loadedServer.value=server;flows.value=[recent.workflows[0],...flows.value.filter(f=>f.id!==id)];}
    }
  });
}
function editBinding(r:Route){
  editingRoute.value=r;roleId.value=r.roleId;peer.value=r.peer;kind.value=r.kind;users.value=r.allowedUsers.join(',');limit.value=r.dailyLimit;
  const reminder=r.reminders as {enabled?:boolean;groupConsent?:boolean}|undefined;
  reminderEnabled.value=!!reminder?.enabled;groupReminderConsent.value=!!reminder?.groupConsent;stickerEnabled.value=r.stickerSending===true;
  qqBackend.value=r.replyBackend==='hermes'?'hermes':'deepseek';
  const policy=r.proactive as {enabled?:boolean;groupConsent?:boolean;min?:number;max?:number}|undefined;
  autoContact.value=!!policy?.enabled;groupContactConsent.value=!!policy?.groupConsent;minGap.value=policy?.min??60;maxGap.value=policy?.max??180;
  memoryEnabled.value=(r.memory as {enabled?:boolean})?.enabled===true;memoryAutoUse.value=(r.memory as {autoUse?:boolean})?.autoUse===true;contextEnabled.value=(r.context as {enabled?:boolean})?.enabled===true;
}
function resetBinding(){
  editingRoute.value=undefined;peer.value='';users.value='';limit.value=10;reminderEnabled.value=false;groupReminderConsent.value=false;stickerEnabled.value=false;qqBackend.value='deepseek';
  autoContact.value=false;groupContactConsent.value=false;minGap.value=60;maxGap.value=180;memoryEnabled.value=true;memoryAutoUse.value=true;contextEnabled.value=false;
}
watch([panel,()=>props.workspace.selectedWorld,()=>activeTier.value],()=>{resetBinding();qqConnection.value='';routeAction.value=undefined;});
function reviewRouteAction(route:Route,action:'delete'|'clear-history'){routeAction.value={route,action,server:loadedServer.value};removeStickers.value=false;}
function applyRouteAction(){return run(async(server,valid)=>{
  const target=routeAction.value;
  if(!target||target.server!==server||!routes.value.some(r=>r.id===target.route.id&&r.revision===target.route.revision))throw new Error('绑定已变化，请刷新后重新核对。');
  const result=await remoteRpc<{routes:Route[]}>('qq',{action:target.action,id:target.route.id,revision:target.route.revision,
    ...(target.action==='delete'?{deleteStickerLibrary:removeStickers.value}:{clearMemories:false})},server);
  if(valid()){routes.value=result.routes.filter(r=>activeRoles.value.some(p=>p.id===r.roleId));routeAction.value=undefined;resourceRoute.value='';resetBinding();notice.value='服务器已确认。';}
});}
function probe(){return run(async(server,valid)=>{
  const r=await remoteRpc<{ready:boolean;reason:string}>('qq',{action:'probe'},server);
  if(valid())qqConnection.value=r.ready?'机器人已登录，账号已核对':'连接未就绪 · '+r.reason;
});}
function bind() {return run(async(server,valid)=>{
  if(!role.value)throw new Error('请先选择本世界线的角色。');
  const old=editingRoute.value;
  if(old && (old.roleId!==role.value.id || old.includeReferences || server!==loadedServer.value))throw new Error('请重新选择本角色的绑定；带手机私有资料的绑定须由原设备重新发布。');
  const route=await newQqRoute(role.value,kind.value,peer.value.trim(),users.value,limit.value);
  if(!valid())return;
  if(reminderEnabled.value&&kind.value==='group'&&!groupReminderConsent.value)throw new Error('请确认允许向此群发送到时提醒。');
  if(autoContact.value&&kind.value==='group'&&!groupContactConsent.value)throw new Error('请确认允许向此群主动发言。');
  if(!Number.isInteger(minGap.value)||!Number.isInteger(maxGap.value)||minGap.value<1||maxGap.value>1440||minGap.value>maxGap.value)throw new Error('请填写 1–1440 分钟的有效间隔。');
  const settings={reminders:{enabled:reminderEnabled.value,groupConsent:kind.value==='group'&&groupReminderConsent.value},stickerSending:stickerEnabled.value,replyBackend:qqBackend.value,
    proactive:{...old?.proactive as object,enabled:autoContact.value,groupConsent:kind.value==='group'&&groupContactConsent.value,min:minGap.value,max:maxGap.value},
    memory:{enabled:memoryEnabled.value,autoUse:memoryEnabled.value&&memoryAutoUse.value},context:{enabled:contextEnabled.value}};
  const existing=old?{...qqSavedOptions(old),id:old.id,expectedRevision:old.revision,enabled:old.enabled}:{};
  const r=await remoteRpc<{routes:Route[]}>('qq',{action:'save',route:{...route,...existing,...settings}},server);
  if(valid()){resetBinding();loadedServer.value=server;routes.value=r.routes.filter(row=>activeRoles.value.some(p=>p.id===row.roleId));notice.value='绑定设置已保存。';}
});}
function stopRoute(r:Route) {return run(async(server,valid)=>{
  if(server!==loadedServer.value)throw new Error('服务器已切换，请刷新绑定。');
  const reply=await remoteRpc<{routes:Route[]}>('qq',{action:'pause',id:r.id,revision:r.revision},server);
  if(valid()){routes.value=reply.routes.filter(row=>activeRoles.value.some(p=>p.id===row.roleId));notice.value='已暂停自动回复。';}
});}
function resumeRoute(r:Route){return run(async(server,valid)=>{
  const person=activeRoles.value.find(p=>p.id===r.roleId);
  if(!person||r.includeReferences)throw new Error('此绑定附带手机私有参考资料，请在原设备恢复。');
  const route=await newQqRoute(person,r.kind,r.peer,r.allowedUsers.join(','),r.dailyLimit);
  if(!valid())return;
  if(server!==loadedServer.value)throw new Error('服务器已切换，请刷新绑定。');
  const reply=await remoteRpc<{routes:Route[]}>('qq',{action:'save',route:{...route,...qqSavedOptions(r),id:r.id,expectedRevision:r.revision}},server);
  if(valid()){routes.value=reply.routes.filter(row=>activeRoles.value.some(p=>p.id===row.roleId));notice.value='角色设定已重新发布，自动回复已恢复。';}
});}
function native(operation:'read'|'skills'|'skill'|Record<string,unknown>) {return run(async(server,valid)=>{
  if(!role.value)return;
  let req:Record<string,unknown>=typeof operation==='string'?{operation}:operation;
  if(operation==='read'){if(!props.source||props.source.text.length>12000)throw new Error('只读工具单次接收 1–12,000 字符。');
    req={operation,name:'document.txt',text:props.source.text};}
  if(operation==='skill')req.name=skill.value.trim();
  const thread=hermesThread(role.value);
  const state=await remoteRpc<{worker:{ready:boolean;connected:boolean;nativeCatalog?:{ready:boolean;checkedAt:number}}}>('workshop',{action:'hermes-list',thread},server);
  const catalog=state.worker.nativeCatalog;
  if(!state.worker.connected || !state.worker.ready || !catalog?.ready || Math.abs(Date.now()/1000-catalog.checkedAt)>180)throw new Error('只读工具目录未就绪，请核对主电脑连接。');
  if(!valid())return;
  const result=await remoteRpc<{job:RemoteJob}>('workshop',{action:'hermes-native-submit',id:crypto.randomUUID(),thread,request:req},server);
  if(valid()){hermes.value=[result.job,...hermes.value];notice.value='已登记，可刷新查看原编号结果。';}
});}
function inspect(job:RemoteJob,stop=false) {return run(async(server,valid)=>{
  const r=await remoteRpc<{job:RemoteJob}>('workshop',{action:stop?'hermes-stop':'hermes-get',id:job.id,thread:job.thread},server);
  if(valid()){hermes.value=hermes.value.map(j=>j.id===job.id?r.job:j);details.value=r.job.output||r.job.detail||r.job.state;}
});}
</script>
<template>
<section v-if="activeTier===3" class="content-card">
  <div class="section-heading"><h3>服务器工具</h3><button class="button" :disabled="busy" @click="refresh">刷新</button></div>
  <div class="form-grid"><label>服务 <select v-model="panel"><option value="workshop">任务与工作流</option><option value="hermes">Hermes 工具</option><option value="qq">QQ 绑定</option></select></label>
    <label v-if="panel!=='workshop'">本世界线角色 <select v-model="roleId" :disabled="panel==='qq'&&!!editingRoute"><option v-for="r in activeRoles" :key="r.id" :value="r.id">{{r.name}}</option><option value="">默认 · {{activeRoles[0]?.name || '无角色'}}</option></select></label></div>
  <template v-if="panel==='workshop'">
    <IndependentBatch :workspace="workspace" :source="source"/>
    <details class="content-card"><summary>创建制作任务或工作流</summary><div class="form-grid">
      <button v-if="seed" type="button" class="quiet" @click="goals=seed">使用聊天交办的要求</button>
      <textarea v-model="goals" rows="4" :placeholder="typed?'研读 资料:current.txt -> 摘录.txt\nWord 1:摘录.txt -> 报告.docx':'每行一步，例如先整理数据并输出 CSV，再根据该 CSV 制作图表。'"></textarea>
      <label v-if="source"><input type="checkbox" v-model="includeDoc">附带当前正文 · {{source.name}}</label>
      <label v-for="(input,i) in evidence" :key="i"><input v-model="selectedInputs" type="checkbox" :value="String(i)">{{input.sha256?'原产物':'原输入'}} · {{input.name}}</label>
      <label><input type="checkbox" v-model="hermesFlow">由 Hermes 编写步骤</label>
      <label><input type="checkbox" v-model="typed">指定工具与步骤间的产物依赖</label>
      <label><input type="checkbox" v-model="computerReport">流程完成后由主电脑制作 Word 报告</label>
      <label>执行设备 <select v-model="executionTarget"><option value="auto">自动分配</option><option value="android">仅手机</option></select></label>
      <button class="button" :disabled="busy||!goals.trim()" @click="submitFlow">确认步骤并交给服务端执行</button></div></details>
    <details v-for="f in flows" :key="f.id"><summary>工作流 {{f.id.slice(0,8)}} · {{f.state}}</summary>
      <div v-for="s in f.steps" :key="s.index"><p>{{s.index+1}}. {{s.goal}} · {{s.state}} {{s.error}}</p>
        <button v-for="a in s.files" :key="a.jobId+a.idx" class="quiet" @click="saveArtifact(a)">保存 {{a.name}}</button>
        <button v-if="s.canRetry&&f.source!=='qq'" class="quiet" @click="actOnFlow(f,'workflow-step-retry',s)">重试此步骤</button></div>
      <button v-if="f.state==='running'&&f.source!=='qq'" class="quiet" @click="actOnFlow(f,'workflow-pause')">暂停流程</button>
      <button v-if="['paused','blocked'].includes(f.state)&&f.source!=='qq'" class="quiet" @click="actOnFlow(f,'workflow-resume')">继续原流程</button>
      <button v-if="['paused','blocked','running'].includes(f.state)&&f.source!=='qq'" class="quiet" @click="actOnFlow(f,'workflow-stop')">停止后续步骤</button>
      <p v-if="f.computerReport||f.computerReportIssue">主电脑报告 · {{f.computerReport?.state}} {{f.computerReport?.error||f.computerReportIssue}}</p>
      <button v-for="file in f.computerReport?.files" :key="file.jobId+file.idx" class="quiet" @click="saveArtifact(file)">保存 {{file.name}}</button></details>
    <details v-for="j in jobs" :key="j.id"><summary>{{j.title}} · {{j.displayState||j.state}}</summary><p>{{j.id}}</p>
      <button v-for="f in j.files" :key="f.jobId+f.idx" class="quiet" @click="saveArtifact(f)">保存 {{f.name}} · {{f.size}} B</button>
      <button class="quiet" @click="continueFrom(j.id)">用原输入或产物继续制作</button></details>
  </template>
  <template v-if="panel==='hermes'"><p>{{worker}}</p><div class="form-grid">
    <button class="button" :disabled="busy||!role" @click="native('skills')">读取技能目录</button>
    <input v-model="skill" placeholder="技能名" maxlength="160"><button class="button" :disabled="busy||!skill.trim()||!role" @click="native('skill')">读取说明</button>
    <button v-if="source" class="button" :disabled="busy||!role" @click="native('read')">发送当前正文给只读工具</button></div>
    <HermesDelivery :source="source" @read="native" />
    <article v-for="j in hermes" :key="j.id"><b>{{j.prompt?.slice(0,60)||j.id}} · {{j.state}}</b> <button class="quiet" @click="inspect(j)">查看结果</button><button v-if="['queued','dispatching','running'].includes(j.state)" class="quiet" @click="inspect(j,true)">停止</button></article>
    <pre v-if="details" class="file-preview">{{details}}</pre></template>
  <template v-if="panel==='qq'">
    <div class="section-heading"><p>{{qqConnection}}</p><button class="quiet" :disabled="busy" @click="probe">检查机器人登录</button></div>
    <div class="form-grid"><select aria-label="绑定类型" v-model="kind" :disabled="!!editingRoute"><option value="private">私聊</option><option value="group">群聊</option></select>
      <input v-model="peer" :readonly="!!editingRoute" :placeholder="kind==='private'?'对方 QQ 号':'群号'">
      <input v-if="kind==='group'" v-model="users" placeholder="允许回应的成员 QQ 号">
      <label>每日额度 <input type="number" v-model.number="limit" min="1" max="200"></label>
      <label>文字回复 <select v-model="qqBackend"><option value="deepseek">云端模型</option><option value="hermes">Hermes</option></select></label>
      <label><input type="checkbox" v-model="reminderEnabled">启用 QQ 提醒</label>
      <label v-if="reminderEnabled&&kind==='group'"><input type="checkbox" v-model="groupReminderConsent">允许向本群发送到时提醒</label>
      <label><input type="checkbox" v-model="stickerEnabled">允许角色使用此绑定的表情</label>
      <details><summary>主动联系与记忆</summary>
        <label><input type="checkbox" v-model="autoContact">角色可主动发消息</label>
        <template v-if="autoContact"><label>最短间隔（分钟）<input type="number" v-model.number="minGap" min="1" max="1440"></label>
          <label>最长间隔（分钟）<input type="number" v-model.number="maxGap" min="1" max="1440"></label>
          <label v-if="kind==='group'"><input type="checkbox" v-model="groupContactConsent">允许向此群主动发言</label></template>
        <label><input type="checkbox" v-model="memoryEnabled">整理 QQ 长期记忆</label>
        <label v-if="memoryEnabled"><input type="checkbox" v-model="memoryAutoUse">自动保存有原文依据的日常偏好</label>
        <label><input type="checkbox" v-model="contextEnabled">记住本绑定的话题</label>
      </details>
      <button class="button" :disabled="busy||!role||!peer" @click="bind">{{editingRoute?'保存绑定与角色设定':'发布角色名称和设定并开启绑定'}}</button>
      <button v-if="editingRoute" class="quiet" @click="resetBinding">退出编辑</button>
    </div>
    <p v-for="r in routes" :key="r.id">{{activeRoles.find(p=>p.id===r.roleId)?.name}} · {{r.peer}} · {{r.enabled?'自动回复已开':'已暂停'}} · 今日 {{r.attemptsToday??0}}/{{r.dailyLimit}}
      <button v-if="!r.includeReferences" class="quiet" @click="editBinding(r)">编辑绑定</button>
      <button v-if="r.enabled" class="quiet" @click="stopRoute(r)">暂停</button><button v-else class="quiet" @click="resumeRoute(r)">重新发布角色设定并恢复</button>
      <button class="quiet" @click="resourceRoute=resourceRoute===r.id?'':r.id">管理提醒、素材与记录</button>
      <button class="quiet" @click="reviewRouteAction(r,'clear-history')">清空 QQ 上下文</button>
      <button class="quiet danger" @click="reviewRouteAction(r,'delete')">删除绑定</button></p>
    <section v-if="routeAction" class="content-card inline-error" role="alert">
      <h4>{{routeAction.action==='delete'?'删除绑定':'清空 QQ 上下文'}} · QQ {{routeAction.route.peer}}</h4>
      <p>{{routeAction.action==='delete'?'此绑定的外部聊天记录、记忆和提醒也会移除。':'外部聊天上下文和话题将清空，长期记忆与已安排的提醒会保留。'}}</p>
      <label v-if="routeAction.action==='delete'"><input type="checkbox" v-model="removeStickers">同时删除服务器上的绑定表情库</label>
      <button class="button danger" :disabled="busy" @click="applyRouteAction">确认{{routeAction.action==='delete'?'删除':'清空'}}</button>
      <button class="quiet" :disabled="busy" @click="routeAction=undefined">取消</button>
    </section>
    <QqExtras v-if="resource&&loadedServer" :key="loadedServer+resource.id" :route="resource" :server="loadedServer"/>
  </template>
  <p v-if="notice" role="status">{{notice}}</p>
</section>
</template>
