<script setup lang="ts">
import {assistantEnabled} from './model';
import RoleMemoryReader from "./RoleMemoryReader.vue";
import {stageReport,type StageSample} from "./stageReport";
import {storyHandoff} from './storyPlans.ts';
import {stalePhoneRoute} from './phoneHandoff';
import {computed,nextTick,onBeforeUnmount,onMounted,ref,watch} from 'vue';
import {ArrowLeft,ChevronLeft,ChevronRight,ImagePlus,Clapperboard,Settings2,Copy,Maximize,Minimize,PenLine} from '@lucide/vue';
import type {StageStyle,StageAction,StageBufferInfo} from './linearStage';
import {narrativePreset,narrativePresets,chapterRanges,readStagePrefs,readingDelay,type StageReading,type ReadingLevel} from './stageReading';
import {lastStory} from './storyStage';
import StageRequestLog from './StageRequestLog.vue';
import StageScenery from './StageScenery.vue';
import StageArchive from './StageArchive.vue';
import StageLibraryPanel from './StageLibraryPanel.vue';
import {storePhoto} from './chatImages';
import type {Role,Workspace} from './model';
import WorkspaceFileReader from './WorkspaceFileReader.vue';
import {invoke} from '@tauri-apps/api/core';
import {assistantReadable,localFiles,type DeviceFile,type SyncSettings} from './deviceSync';
import {activeTier} from './remoteBackend';
const p=defineProps<{workspace:Workspace;samples?:StageSample[];room:Role;roles:Role[];guestEnabled?:boolean;linkedPhone?:boolean;world:string;busy:boolean;reading?:StageReading;changeReading:(value:StageReading)=>Promise<void>;bufferInfo:(batch:string)=>StageBufferInfo|undefined;run:(speech:string,note:string,anchor:string,style:StageStyle,action:StageAction,openingCast?:string[])=>Promise<void>;save:()=>Promise<void>}>();
const emit=defineEmits<{close:[];review:[];stop:[role:Role]}>();
const root=ref<HTMLDialogElement>(),picker=ref<HTMLInputElement>(), noteOpen=ref(false),looks=ref(false),slot=ref('calm');
const history=computed(()=>p.room.messages.filter(m=>m.mode==='story'&&!m.mine&&!m.revoked&&m.stage));
const browsing=ref(''),current=computed(()=>history.value.find(m=>m.id===browsing.value)||history.value[history.value.length-1]);
const frame=computed(()=>current.value?.stage);
const memoryOwner=ref(''),artOnly=ref(false);
const sourceFiles=ref<DeviceFile[]>(),sourceFile=ref<DeviceFile>(),fileIssue=ref('');
async function chooseSource(){
  pauseAuto();sourceFiles.value=[];fileIssue.value='正在读取共享文本…';
  try{
    const settings=await invoke<SyncSettings|null>('sync_read_local',{name:'sync_settings'});
    if(sourceFiles.value===undefined)return;
    const files=settings?.code && settings.tier>=2?await localFiles(settings.code):[];
    if(sourceFiles.value===undefined)return;
    sourceFiles.value=files.filter(f=>assistantReadable(f) && (!f.room||f.room===p.room.id));
    fileIssue.value=sourceFiles.value.length?'':'当前会话还没有可用的共享文本。';
  }catch{fileIssue.value='读取文件目录失败，请重新打开。';}
}
function useFileGuide(text:string){sourceFile.value=undefined;sourceFiles.value=undefined;noteOpen.value=true;useAsNote(text);}
const archiveOpen=ref(false),archive=ref<InstanceType<typeof StageArchive>>();
function findActor(name:string){return p.roles.find(r=>r.world===p.room.world && r.kind==='role' && r.name===name);}
const actor=computed(()=>frame.value?findActor(frame.value.speaker):p.room);
const dressing=ref('');
const costumes=computed(()=>(frame.value?.onStage??[frame.value?.speaker??p.room.name]).map(findActor).filter((r):r is Role=>!!r));
const costume=computed(()=>costumes.value.find(r=>r.id===dressing.value)??actor.value??costumes.value[0]);
function toggleCostume(){if(!looks.value)dressing.value=actor.value?.id??'';looks.value=!looks.value;settingsOpen.value=false;logOpen.value=false;}
const index=computed(()=>history.value.findIndex(m=>m.id===current.value?.id)), past=computed(()=>index.value>=0&&index.value<history.value.length-1);
const anchor=computed(()=>lastStory(p.room.messages)?.id??'');
const liveChoices=computed(()=>current.value?.id===anchor.value && !past.value);
const style=computed(()=>p.room.stageStyle??'step');
const short=computed(()=>style.value==='short');
const linear=computed(()=>style.value!=='step');
const handoff=computed(()=>storyHandoff(p.room,p.linkedPhone!==false,p.roles));
const changedPhone=computed(()=>linear.value && liveChoices.value && stalePhoneRoute(p.room.stageRoute,handoff.value,current.value?.at??0));
const route=computed(()=>!changedPhone.value && liveChoices.value && frame.value?.linear && p.room.stageRoute?.anchor===anchor.value && !!p.room.stageRoute?.short===short.value?p.room.stageRoute:undefined);
const options=computed(()=>!liveChoices.value?[]:linear.value?(route.value?.reactions.length===2?frame.value?.choices??[]:[]):frame.value?.linear?[]:frame.value?.choices??[]);
const tap=computed(()=>linear.value&&!past.value&&!options.value.length);
const expanded=ref(false),phase=ref<'narration'|'line'|'choice'>('line'),editor=ref(false);
watch(()=>current.value?.id,()=>{phase.value=frame.value?.narration?'narration':'line';},{immediate:true});
function advance(){
  if(!revealed.value){visibleCount.value=letters.value.length;return;}
  if(sending.value||p.busy||changing.value)return;
  if(phase.value==='narration'){phase.value='line';return;}
  if(past.value){flip(1);return;}
  if(options.value.length||fallback.value){phase.value='choice';pauseAuto();return;}
  if(linear.value)void act('',anchor.value,'next');
  else if(!frame.value)void act();
}
async function toggleScreen(){
  if(expanded.value){expanded.value=false;if(document.fullscreenElement)await document.exitFullscreen().catch(()=>{});}
  else {expanded.value=true;await document.documentElement.requestFullscreen?.().catch(()=>{});}
}
function nativeScreen(){if(!document.fullscreenElement)expanded.value=false;}
function escapeStage(){
  if(sourceFile.value)sourceFile.value=undefined;
  else if(sourceFiles.value)sourceFiles.value=undefined;
  else if(artOnly.value)artOnly.value=false;
  else if(memoryOwner.value)memoryOwner.value='';
  else if(quickReply.value)quickReply.value=false;
  else if(recall.value)recall.value=false;
  else if(editor.value)editor.value=false;
  else if(expanded.value)void toggleScreen();
  else if(archiveOpen.value)archive.value?.back();
  else emit('close');
}
const changing=ref(false),logOpen=ref(false),auto=ref(false);
const settingsOpen=ref(false),savingReading=ref(false),search=ref(''),copied=ref('');
const reading=computed(()=>readStagePrefs(p.reading));
const firstWait=ref(''),crossingWait=ref('');
watch(style,()=>{firstWait.value='';crossingWait.value='';});
const fallback=computed(()=>short.value && route.value?.remaining.length===1 && !options.value.length &&
  !history.value.slice(-(route.value.total-1)).some(m=>m.stage?.choices.length));
const quickReply=ref(false),quickText=ref(''),quickField=ref<HTMLInputElement>(),recall=ref(false);
async function openReply(){
  if(past.value||sending.value||changing.value)return;
  pauseAuto();issue.value='';quickText.value='';quickReply.value=true;
  await nextTick();quickField.value?.focus();
}
const letters=computed(()=>Array.from((phase.value==='narration'?frame.value?.narration:frame.value?.line)??''));
const visibleCount=ref(0);
const revealed=computed(()=>!!browsing.value||reading.value.reveal===3 || visibleCount.value>=letters.value.length);
const displayed=computed(()=>revealed.value?letters.value.join(''):letters.value.slice(0,visibleCount.value).join(''));
watch([()=>current.value?.id,phase,letters],()=>{visibleCount.value=0;},{immediate:true,flush:'sync'});
watch([letters,phase,()=>reading.value.reveal,quickReply,recall,editor,memoryOwner,browsing,artOnly],(_,__,cleanup)=>{
  const interval=[62,32,15,0][reading.value.reveal]!;
  if(!interval){visibleCount.value=letters.value.length;return;}
  if(artOnly.value||memoryOwner.value||browsing.value||quickReply.value||recall.value||editor.value||visibleCount.value>=letters.value.length)return;
  const timer=window.setInterval(()=>{
    if(++visibleCount.value>=letters.value.length)window.clearInterval(timer);
  },interval);
  cleanup(()=>window.clearInterval(timer));
},{immediate:true,flush:'post'});
const settingRows=[
  {key:'length',label:'新段长度',labels:['短 · 6～10 句','标准 · 30～40 句','长 · 45～55 句']},
  {key:'speed',label:'自动阅读速度',labels:['慢','标准','快']},
  {key:'size',label:'台词字号',labels:['小','标准','大']}
] as const;
const low=ref(30),high=ref(40);
watch(()=>[reading.value.minLines,reading.value.maxLines],()=>{low.value=reading.value.minLines;high.value=reading.value.maxLines;},{immediate:true});
const selectedLength=computed(()=>chapterRanges.findIndex(([min,max])=>min===reading.value.minLines && max===reading.value.maxLines));
const validRange=computed(()=>Number.isInteger(low.value)&&Number.isInteger(high.value)&&low.value>=3&&high.value<=60&&low.value<=high.value);
async function saveReading(patch:Partial<StageReading>){
  if(savingReading.value)return;
  savingReading.value=true;
  try{await p.changeReading({...reading.value,...patch});}catch(e){issue.value=String(e);}finally{savingReading.value=false;}
}
function setReading(key:'speed'|'length'|'size',value:number){
  const level=value as ReadingLevel;
  return saveReading(key==='length'?{length:level,minLines:chapterRanges[level][0],maxLines:chapterRanges[level][1]}:{[key]:level});
}
const kind=ref('全部');
const transcript=computed(()=>{
  const targets=new Map(history.value.map(m=>[m.replyTo,m.id]));
  const favorites=new Set(history.value.filter(m=>m.favorite).map(m=>m.id));
  const term=search.value.trim().toLocaleLowerCase();
  return p.room.messages.flatMap(m=>{
    const target=m.stage?m.id:m.mine?targets.get(m.id):undefined;
    if(!target || m.mode!=='story' || m.revoked)return [];
    const rows=[{id:m.id,name:m.mine?'我':m.stage!.speaker,text:m.stage?.line??m.text,kind:m.mine?'我的回答':'角色台词',target}];
    if(m.stage?.narration)rows.unshift({id:m.id+'/narration',name:'旁白',text:m.stage.narration,kind:'旁白',target});
    return rows.filter(row=>(kind.value==='全部'||row.kind===kind.value||(kind.value==='仅收藏'&&favorites.has(row.target)))&&(row.name+' '+row.text).toLocaleLowerCase().includes(term));
  });
});
const recallList=ref<HTMLDivElement>();
async function openRecall(){
  pauseAuto();search.value='';kind.value='全部';recall.value=true;
  await nextTick();
  if(recallList.value)recallList.value.scrollTop=recallList.value.scrollHeight;
}
function openLog(){pauseAuto();settingsOpen.value=false;looks.value=false;logOpen.value=!logOpen.value;copied.value='';}
async function jump(target:string,part:string){if(sending.value)return;pauseAuto();browsing.value=target;logOpen.value=false;issue.value='';await nextTick();if(current.value?.id===target)phase.value=part==='旁白'?'narration':'line';}
async function copyLog(){
  try{await navigator.clipboard.writeText(transcript.value.map(m=>m.name+'：'+m.text).join('\n'));copied.value='已复制';}
  catch{copied.value='剪贴板不可用';}
}
watch([search,kind],()=>{copied.value='';});
async function switchStyle(value:StageStyle){
  if(style.value===value||sending.value||changing.value)return;
  pauseAuto();void p.run('','',anchor.value,'linear','release');
  const old=p.room.stageStyle;changing.value=true;p.room.stageStyle=value;issue.value='';browsing.value='';
  try{await p.save();}catch(e){p.room.stageStyle=old;issue.value=String(e);}finally{changing.value=false;}
}
const openingCast=ref<string[]>();
const onScreen=computed(()=>frame.value?.onStage??[frame.value?.speaker??p.room.name]);
function toggleActor(name:string){
  const picked=openingCast.value??onScreen.value;
  openingCast.value=picked.includes(name)?picked.filter(n=>n!==name):[...picked,name];
}
const moods:Record<string,string>={calm:'平静',bright:'愉快',thoughtful:'沉思',surprised:'惊讶'};
const speech=ref(''),note=ref(''),issue=ref(''),sending=ref(false),fetching=ref(false),uploading=ref(false);
function useAsNote(excerpt:string){
  const combined=[note.value,excerpt].filter(s=>s.trim()).join('\n');
  pauseAuto();archiveOpen.value=false;memoryOwner.value='';browsing.value='';editor.value=true;
  if(combined.length>1000){issue.value='建议合并后超过 1000 字。请先缩短草稿，再选这条。';return;}
  note.value=combined;issue.value='';
}
const canAuto=computed(()=>!artOnly.value&&!quickReply.value && !recall.value && !archiveOpen.value && !editor.value && linear.value && !!route.value && (reading.value.prefetch>0 || !!route.value.remaining.length) && !past.value && phase.value!=='choice' && !settingsOpen.value && !noteOpen.value && !logOpen.value && !looks.value && !note.value && !speech.value);
const prefetchKey=computed(()=>linear.value && !past.value && reading.value.prefetch>0 && route.value  ? JSON.stringify([style.value,p.room.id,p.room.world,route.value.batch??'legacy',reading.value.minLines,reading.value.maxLines,reading.value.flash,reading.value.narrative,route.value.remaining.length*2<=route.value.total]):'');
watch(changedPhone,changed=>{
  if(changed){
    pauseAuto();
    if(phase.value==='choice')phase.value='line';
    void p.run('','',anchor.value,'linear','release');
  }
},{immediate:true});
watch(()=>reading.value.prefetch,value=>{if(!value)void p.run('','',anchor.value,'linear','release');});
const warmIssue=ref('');
async function prepare(retry=false){
  const key=prefetchKey.value;
  if(!key)return;
  warmIssue.value='';
  try{await p.run('','',anchor.value,style.value,retry?'retryPrefetch':'prefetch');}
  catch(error){if(key===prefetchKey.value)warmIssue.value=error instanceof Error?error.message:String(error);}
}
watch(prefetchKey,key=>{warmIssue.value='';if(key)void prepare();},{immediate:true,flush:'post'});
const buffer=computed<StageBufferInfo|undefined>(()=>{
  if(!route.value||past.value)return;
  if(!reading.value.prefetch)return {label:'连续备稿已关闭'};
  if(warmIssue.value)return {label:'下一批备稿失败',issue:warmIssue.value};
  return p.bufferInfo(route.value.batch??'')??{label:'尚未开始备稿'};
});
let retries=0;
const retryStatus=ref('');
watch(()=>JSON.stringify([p.room.id,p.room.world,route.value?.batch,style.value,reading.value.prefetch]),()=>{retries=0;retryStatus.value='';},{flush:'sync'});
watch([()=>buffer.value?.issue,prefetchKey,changedPhone,()=>p.busy],([problem,key,stale,busy],_,cleanup)=>{
  retryStatus.value='';
  if(!problem||!key||stale||busy||retries>=3||/401|403|密钥|请先配置|请先在|填写快速|已取消|场景已变化/.test(problem))return;
  const delay=[3000,9000,24000][retries]!;
  retryStatus.value='将在 '+delay/1000+' 秒后重试';
  const timer=window.setTimeout(()=>{retries++;retryStatus.value='';void prepare(true);},delay);
  cleanup(()=>window.clearTimeout(timer));
},{flush:'post'});
function pauseAuto(){auto.value=false;}
function visibility(){if(document.hidden)pauseAuto();}
watch([auto,canAuto,anchor,phase,sending,()=>p.busy,revealed],(_,__,cleanup)=>{
  if(!auto.value)return;
  if(!canAuto.value){pauseAuto();return;}
  if(sending.value||p.busy||!revealed.value)return;
  const shown=frame.value,expected=anchor.value;
  const ms=readingDelay((shown?.narration.length??0)+(shown?.line.length??0),reading.value.speed);
  const timer=window.setTimeout(()=>{if(auto.value&&canAuto.value&&!document.hidden)void act('',expected,'auto');},ms);
  cleanup(()=>window.clearTimeout(timer));
});
function flip(step:number){pauseAuto();browsing.value=history.value[index.value+step]?.id??'';issue.value='';}
async function act(line='',expected=anchor.value,action:StageAction='write',custom=false){
  if(sending.value || changing.value || past.value || p.busy)return;
  if(action==='auto' && phase.value==='narration'){phase.value='line';return;}
  if(action==='auto' && (options.value.length || fallback.value)){pauseAuto();phase.value='choice';return;}
  if(action!=='auto')pauseAuto();
  sending.value=true;fetching.value=!((route.value?.remaining.length || buffer.value?.ready) && ['choice','next','auto'].includes(action));issue.value='';
  const direction=custom||action==='next'||action==='auto'||(linear.value&&action==='choice')?'':note.value;
  const openingBatch=linear.value && !route.value;
  const crossingBatch=linear.value && route.value?.remaining.length===0 && (action==='next'||action==='auto');
  const started=performance.now();
  const submittedCast=short.value && editor.value && action==='write' && !custom?openingCast.value:undefined;
  const wasEditing=editor.value, priorNote=note.value, priorSpeech=speech.value;
  try {
    await p.run(line.trim(),direction.trim(),expected,style.value,action,submittedCast);
    const elapsed=((performance.now()-started)/1000).toFixed(1)+' 秒';
    if(openingBatch){firstWait.value='首批等待 '+elapsed;crossingWait.value='';}
    if(crossingBatch)crossingWait.value='最近跨批等待 '+elapsed;
    const editorUnchanged=editor.value===wasEditing && priorNote===note.value && priorSpeech===speech.value && (!submittedCast || openingCast.value===submittedCast);
    if(custom){quickReply.value=false;quickText.value='';}
    if(editorUnchanged){
      if(submittedCast)openingCast.value=undefined;
      if(!custom && speech.value.trim()===line.trim())speech.value='';
      if(!custom && note.value===direction){note.value='';noteOpen.value=false;}
      editor.value=false;
    }
    browsing.value='';
  }
  catch(e){pauseAuto();issue.value=e instanceof Error?e.message:String(e);}
  finally{fetching.value=false;sending.value=false;}
}
const requestReport=computed(()=>stageReport((p.samples??[]).filter(r=>r.world===p.room.world && r.owner===p.room.id).slice(0,12),[firstWait.value,crossingWait.value]));
async function changePortrait(target:Role,which:string,key?:string){
 const before=target.stagePortraits?.[which];
 const set=(value?:string)=>{const portraits={...target.stagePortraits};if(value)portraits[which]=value;else delete portraits[which];target.stagePortraits=portraits;};
 set(key);
 try{await p.save();}catch(e){set(before);throw e;}
}
async function removePortrait(){
 const target=costume.value,which=slot.value;if(!target||uploading.value)return;uploading.value=true;
 try{await changePortrait(target,which);}catch(e){issue.value=String(e);}finally{uploading.value=false;}
}
async function upload(e:Event){
 const input=e.target as HTMLInputElement,file=input.files?.[0];input.value='';if(!file)return;
 const target=costume.value,which=slot.value;if(!target)return;uploading.value=true;
 try {const key=await storePhoto(file,true);await changePortrait(target,which,key);looks.value=false;}
 catch(e){issue.value=String(e);}finally{uploading.value=false;}
}
onMounted(async()=>{document.addEventListener('fullscreenchange',nativeScreen);window.addEventListener('blur',pauseAuto);document.addEventListener('visibilitychange',visibility);await nextTick();root.value?.showModal();});
onBeforeUnmount(()=>{if(expanded.value&&document.fullscreenElement)void document.exitFullscreen().catch(()=>{});document.removeEventListener('fullscreenchange',nativeScreen);void p.run('','',anchor.value,'linear','release');window.removeEventListener('blur',pauseAuto);document.removeEventListener('visibilitychange',visibility);if(sending.value)emit('stop',p.room);});
</script>
<template>
<dialog ref="root" class="stage-dialog" :class="{theater:expanded}" aria-label="互动演出" @cancel.prevent="escapeStage">
<WorkspaceFileReader v-if="sourceFile && assistantEnabled(room)" :room-id="room.id" :file="sourceFile" :files="sourceFiles" :workspace="workspace" can-direct @guide="useFileGuide" @close="sourceFile=undefined"/>
<section v-else-if="sourceFiles" class="stage-sources"><h2>从 Wi-Fi 文件助手取材</h2><p v-if="fileIssue">{{fileIssue}}</p><button v-for="f in sourceFiles" :key="f.id" @click="sourceFile=f">{{f.name}}</button><button @click="sourceFiles=undefined">返回演出</button></section>
<div v-else-if="memoryOwner" class="stage-memory-wrap"><RoleMemoryReader :linked-phone="linkedPhone" :rooms="roles" :guest-enabled="guestEnabled" :actors="costumes.length?costumes:(actor?[actor]:[])" :initial="memoryOwner" :scene="frame?[frame.place,frame.narration,frame.line].join(' '):''" :world="world" can-direct @guide="useAsNote" @close="memoryOwner=''"/></div>
<StageArchive v-else-if="archiveOpen" ref="archive" :room="room" :roles="roles" :world="world" :reading="reading" :save="save" @guide="useAsNote" @close="archiveOpen=false"/>
<section v-else class="stage-shell" :class="{artOnly}" :data-font="reading.size">
<header><button aria-label="退出演出" @click="emit('close')"><ArrowLeft/></button><div><small>{{world}}</small><strong>互动演出</strong></div>
<button class="settings-toggle" aria-label="演出设置" :aria-expanded="settingsOpen" @click="settingsOpen=!settingsOpen;looks=false;logOpen=false"><Settings2 :size="18"/></button><button v-if="costume" @click="toggleCostume"><ImagePlus :size="17"/>素材库</button></header>
<div class="playbar"><div class="styles" aria-label="演出模式"><button v-for="s in (['step','short','linear'] as const)" :key="s" :aria-pressed="style===s" :disabled="sending||changing" @click="switchStyle(s)">{{s==='step'?'逐幕互动':s==='short'?'短线性':'线性剧情'}}</button></div><button :aria-expanded="logOpen" @click="openLog">台词回顾</button></div>
<small v-if="short" class="short-mode-note">Flash · 常规目标 8～10 句，快速开场 4～6 句</small>
<div v-if="settingsOpen" class="reading-settings">
<label>叙事风格 <select aria-label="叙事风格" :value="narrativePreset(reading.narrative).id" :disabled="savingReading" @change="saveReading({narrative:narrativePreset(($event.target as HTMLSelectElement).value).id})"><option v-for="preset in narrativePresets" :key="preset.id" :value="preset.id">{{preset.label}}</option></select></label>
<small>{{narrativePreset(reading.narrative).guide || '新备稿跟随角色设定和本轮剧情建议。'}}</small><label v-for="row in settingRows.filter(row=>!short||row.key!=='length')" :key="row.key">{{row.label}}<select :value="row.key==='length'?selectedLength:reading[row.key]" :disabled="savingReading" @change="setReading(row.key,Number(($event.target as HTMLSelectElement).value))"><option v-if="row.key==='length'&&selectedLength<0" :value="-1" disabled>自定义</option><option v-for="(label,i) in row.labels" :key="label" :value="i">{{label}}</option></select></label><label>文字渐入速度<select :value="reading.reveal" :disabled="savingReading" @change="saveReading({reveal:Number(($event.target as HTMLSelectElement).value) as StageReading['reveal']})"><option v-for="(v,i) in ['慢','标准','快','立即显示']" :value="i">{{v}}</option></select></label><template v-if="!short"><label>每批最少句数<input type="number" min="3" max="60" v-model.number="low"/></label><label>每批最多句数<input type="number" min="3" max="60" v-model.number="high"/></label><button :disabled="savingReading||!validRange" @click="saveReading({minLines:low,maxLines:high})">保存句数</button><small>遇到输出超限或剧本 JSON 不完整，会缩短本批并最多自动重试一次。</small></template><label class="stage-check"><input type="checkbox" :checked="!!reading.prefetch" @change="saveReading({prefetch:($event.target as HTMLInputElement).checked?10:0})"/>连续备稿</label>
<StageRequestLog v-if="short" :report="requestReport"/></div>
<div v-if="logOpen" class="script-panel"><div class="script-search"><input v-model="search" aria-label="搜索已播放台词" placeholder="搜索角色或台词"/><button :disabled="!transcript.length" @click="copyLog"><Copy :size="16"/>{{copied||'复制台词'}}</button></div>
<div class="transcript"><p v-if="!transcript.length">{{search.trim()?'没有匹配的台词':'还没有已播放的台词。'}}</p><button v-for="m in transcript" :key="m.id" :disabled="sending" @click="jump(m.target,m.kind)"><b>{{m.name}}</b> {{m.text}}</button></div></div>
<div v-if="looks&&costume" class="costume"><select v-if="costumes.length>1" :value="costume.id" aria-label="立绘角色" @change="dressing=($event.target as HTMLSelectElement).value"><option v-for="person in costumes" :key="person.id" :value="person.id">{{person.name}}</option></select><span v-else>{{costume.name}}</span><select v-model="slot" aria-label="表情"><option v-for="(label,k) in moods" :key="k" :value="k">{{label}}</option></select><button :disabled="uploading" @click="picker?.click()">导入图片</button><button v-if="costume.stagePortraits?.[slot]" :disabled="uploading" @click="removePortrait">移除</button><input ref="picker" hidden type="file" accept="image/png,image/jpeg,image/webp" @change="upload"/></div>
<StageLibraryPanel v-if="looks&&costume" :role="costume" :room="room" :place="frame?.place??room.name" :save="save"/>
<StageScenery :frame="frame" :turn="current?.id" :room="room" :roles="roles">
  <button v-if="artOnly" class="art-return" aria-label="返回演出画面" @click="artOnly=false"></button>
  <template v-else>
  <button v-if="past" class="vn-latest" @click="browsing=''">回到最新</button>
  <button class="vn-recall" aria-label="剧情回顾" @click="openRecall()">❮ 回顾</button>
  <button v-if="!past" class="vn-speak" aria-label="自己发言" title="自己发言" :disabled="sending||changing" @click="openReply"><PenLine :size="17"/></button>
  <div class="vn-hit" @click="advance"></div>
  <div class="vn-hud"><button v-if="canAuto||auto" :aria-pressed="auto" @click="auto=!auto">{{auto?'暂停':'自动'}}</button><button @click="pauseAuto();archiveOpen=true">场记</button><button aria-label="自定义回答或剧情建议" title="用户指导" @click="openingCast=undefined;editor=!editor;pauseAuto()"><PenLine :size="15"/></button></div>
  <div v-if="changedPhone && !editor" class="vn-buffer" role="status">承接资料已更新 · 点台词续写</div>
  <div v-else-if="buffer && !editor" class="vn-buffer" role="status">
    <span>{{buffer.label}}<small v-for="detail in [firstWait,crossingWait,buffer.timing].filter(Boolean)" :key="detail"> · {{detail}}</small></span><small v-if="buffer.issue&&route">本段还可读 {{route.remaining.length}} 句</small>
    <template v-if="buffer.issue || buffer.label==='尚未开始备稿'"><small v-if="buffer.issue">{{buffer.issue}} {{retryStatus}}</small><button @click.stop="prepare(true)">重新备稿</button></template>
  </div>
  <button v-if="frame" class="vn-dialogue" aria-label="点台词继续" :disabled="revealed&&(sending||changing)" @click="advance">
    <span v-if="phase!=='narration'" class="vn-name">{{frame.speaker}}</span>
    <span :key="(current?.id??'')+phase" class="vn-text">{{displayed}}</span><span class="vn-arrow" aria-hidden="true">{{!revealed?'…':phase==='line'&&(options.length||fallback)?'选择回应 ▸':'▾'}}</span>
  </button>
  <button v-else class="vn-start" :disabled="sending" @click="advance">{{sending?'准备中…':'开始演出'}}</button>
  <div v-if="phase==='choice'&&options.length" class="vn-options"><button v-for="c in options" :key="c" :disabled="busy||sending" class="vn-choice" @click="act(c,current?.id,'choice')">{{c}}</button></div>
  <div v-if="phase==='choice'&&fallback" class="vn-options"><button class="vn-choice" @click="act('',anchor,'next')">听下去</button><button class="vn-choice" @click="openReply">自己回答…</button></div>
  <div v-if="quickReply" class="vn-edit vn-quick" @keydown.esc.stop.prevent="quickReply=false"><form @submit.prevent="act(quickText,anchor,'write',true)"><label>我的台词<input ref="quickField" v-model="quickText" aria-label="我的台词" maxlength="1000" placeholder="自己说……"/></label><button :disabled="sending||!quickText.trim()">发送</button><button type="button" :disabled="sending" @click="quickReply=false">取消</button></form><span v-if="issue" role="alert">{{issue}}</span></div>
  <div v-if="recall" class="vn-recall-sheet" @keydown.esc.stop.prevent="recall=false"><header><strong>剧情回顾</strong><button @click="recall=false">返回演出</button></header><div class="recall-tools"><input v-model="search" type="search" aria-label="回顾搜索" placeholder="搜索角色或台词"/><select v-model="kind" aria-label="回顾筛选"><option v-for="k in ['全部','角色台词','旁白','我的回答','仅收藏']" :key="k">{{k}}</option></select><button :disabled="!transcript.length" @click="copyLog">{{copied||'复制结果'}}</button></div><div class="vn-history" ref="recallList"><p v-if="!transcript.length">{{search.trim()||kind!=='全部'?'没有匹配的台词。':'还没有已播放的台词。'}}</p><button v-for="m in transcript" :key="m.id" @click="jump(m.target,m.kind);recall=false"><b>{{m.name}}</b>{{m.text}}</button></div></div>
  <button class="vn-expand" :aria-label="expanded?'退出全屏':'全屏播放'" @click="toggleScreen"><component :is="expanded?Minimize:Maximize" :size="16"/></button>
  <div v-if="editor" class="vn-edit"><button v-if="activeTier>=2 && assistantEnabled(room)" @click="chooseSource">从 Wi-Fi 文件助手取材</button><button v-if="frame" @click="pauseAuto();editor=false;artOnly=true">仅看画面</button><button v-if="actor" @click="pauseAuto();memoryOwner=actor.id">角色记忆</button><div v-if="short && frame" class="vn-cast-edit"><strong>下一幕留场角色</strong><button v-for="name in onScreen" :key="name" :aria-pressed="(openingCast??onScreen).includes(name)" :disabled="sending||((openingCast??onScreen).length===1&&(openingCast??onScreen).includes(name))" @click="toggleActor(name)">{{name}}</button><button v-if="openingCast" @click="openingCast=undefined">跟随剧情</button></div><label class="stage-check"><input type="checkbox" :disabled="savingReading||short" :checked="short||reading.flash" @change="saveReading({flash:($event.target as HTMLInputElement).checked})"/>演出使用 Flash API（快速任务识别模型）</label><StageRequestLog v-if="short" :report="requestReport"/><form @submit.prevent="act(speech)"><input v-model="speech" maxlength="1000" aria-label="自定义回答" placeholder="自己说……"/><button :disabled="sending||!speech.trim()">发送</button></form><form @submit.prevent="act()"><textarea v-model="note" maxlength="1000" rows="3" aria-label="剧情建议" placeholder="给下一段的剧情建议"></textarea><button :disabled="sending||(!note.trim()&&!openingCast)">按建议推进</button></form><button @click="editor=false">返回演出</button><span role="alert">{{issue}}</span></div>
  <div v-if="expanded && (fetching||issue)&&!editor" class="vn-status" role="status">{{issue||'正在准备下一幕…'}}</div>
  </template>
</StageScenery>
<div class="paper"><div class="turn"><nav v-if="history.length"><button aria-label="上一幕" :disabled="index<=0||sending" @click="flip(-1)"><ChevronLeft/></button><small>{{index+1}} / {{history.length}}</small><button aria-label="下一幕" :disabled="!past||sending" @click="flip(1)"><ChevronRight/></button></nav></div></div>
<div class="controls"><template v-if="!past">
<div v-if="linear" class="play-next"><small v-if="route">本段 {{route.total-route.remaining.length}} / {{route.total}}</small><button v-if="canAuto" :aria-pressed="auto" @click="auto=!auto">{{auto?'暂停阅读':'自动阅读'}}</button><button v-if="tap&&!route" :disabled="sending||busy||changing" title="先生成短开场，后续按设置的批量续写" @click="act('',anchor,'quickStart')">快速开场</button><button v-if="tap" :disabled="sending||busy||changing" @click="short&&!route?act('',anchor,'next'):advance()">{{!route?'开始新段':route.remaining.length?'下一句':'续写下一段'}} <ChevronRight :size="15"/></button></div>
<form @submit.prevent="act(speech)"><input @focus="pauseAuto" v-model="speech" maxlength="1000" placeholder="自己说……" aria-label="自己的台词"/><button :disabled="!speech.trim()||sending||busy">发送</button></form>
<div class="tools"><button @click="noteOpen=!noteOpen"><Clapperboard :size="16"/>{{note?'已写剧情建议':'剧情建议'}}</button>
<button v-if="(!linear&&!options.length)||note.trim()" :disabled="sending||busy" @click="act()">{{note.trim()?'按建议推进':frame?'承接最新剧情':'开始演出'}}</button>
<button v-if="sending" @click="emit('stop',room)">停止</button></div>
<div v-if="noteOpen" class="castpick"><select aria-label="建议到场角色" value="" @change="e=>{const s=e.target as HTMLSelectElement;if(s.value)note=(note+' 让'+s.value+'适时到场。').trim().slice(0,1000);s.value='';}"><option value="">建议谁到场…</option><option v-for="member in roles.filter(r=>r.world===room.world&&r.kind==='role'&&r.id!==room.id)" :key="member.id" :value="member.name">{{member.name}}</option></select></div>
<button v-if="noteOpen && activeTier>=2 && assistantEnabled(room)" @click="chooseSource">从 Wi-Fi 文件助手取材</button>
<textarea v-if="noteOpen" v-model="note" maxlength="1000" placeholder="给导演的建议，例如让某位角色稍后到场" aria-label="幕后剧情建议"/>
</template>
<button v-else @click="browsing=''">回到最新一幕</button>
<button v-if="current && room.reviews?.some(r=>r.source===current?.id)" @click="pauseAuto();emit('review')">本幕有待确认的变化 · 查看</button>
<button v-if="issue&&/严格|场景|入场|转场/.test(issue)" @click="emit('close')">返回剧情处理转场</button>
<p v-if="fetching" role="status">正在准备下一幕…</p><p v-if="issue" role="alert">{{issue}}</p>
</div></section></dialog>
</template>
<style scoped>
.stage-shell .open-archive{position:absolute;top:10px;right:14px;color:#fff;background:#18354cde;border-radius:16px}
.stage-shell .settings-toggle{margin-left:auto}.reading-settings,.script-panel{padding:6px 18px 12px}.reading-settings{display:flex;gap:12px;flex-wrap:wrap}.reading-settings label{display:grid;gap:4px;flex:1;min-width:110px;font-size:13px}.reading-settings select,.script-search input{padding:7px 9px;border:1px solid #bbc9d0;border-radius:8px;background:var(--surface)}.script-search{display:flex;gap:8px}.script-search input{flex:1;min-width:0}.stage-shell .transcript button{display:block;text-align:left;width:100%}.stage-shell[data-font="0"] .line{font-size:16px}.stage-shell[data-font="2"] .line{font-size:24px}.stage-shell[data-font="0"] .action{font-size:13px}.stage-shell[data-font="2"] .action{font-size:17px}.playbar{display:flex;align-items:center;justify-content:space-between;gap:6px;padding:0 16px 10px}.styles{display:inline-flex;padding:3px;background:var(--surface);border-radius:12px}.styles button{border-radius:9px}.styles button[aria-pressed=true]{color:#173f5c;background:var(--surface);box-shadow:0 1px 5px #253e5126}.transcript{max-height:160px;overflow:auto;padding:4px 20px;border-top:1px solid #dae4e8}.transcript p{margin:6px 0}.transcript b,.play-next small{color:#496678}.play-next{display:flex;align-items:center;justify-content:flex-end;gap:10px}.play-next small{margin-right:auto}.stage-shell .advance-line{display:flex;width:100%;justify-content:space-between;padding:4px 0;text-align:left}.advance-line svg{flex:none;color:#3e6e8a}.stage-dialog{padding:0;border:0;border-radius:20px;width:min(670px,94vw);max-height:93vh;color:#192a40;background:var(--surface);box-shadow:0 28px 90px #071b3e60}.stage-dialog::backdrop{background:#112139a8}.stage-shell{overflow:auto;color:var(--ink)}.stage-shell button,.stage-shell input,.stage-shell textarea,.stage-shell select{font:inherit;color:inherit}.stage-shell button{border:0;background:transparent;cursor:pointer;display:inline-flex;align-items:center;justify-content:center;gap:5px;padding:7px 10px}.stage-shell button:disabled{opacity:.46;cursor:default}.stage-shell header,.tools,.costume,.turn,.turn nav,form{display:flex;align-items:center;gap:8px}.stage-shell header{padding:10px 16px}.stage-shell header div{display:grid}.stage-shell header small{font-size:11px;color:var(--ink)}.looks{margin-left:auto}.castpick select{border-radius:8px;padding:6px;color:inherit;background:var(--surface)}.paper,.controls,.costume{padding:12px 24px}.turn{justify-content:space-between}.turn b{color:var(--ink)}.turn nav{font-variant-numeric:tabular-nums}.turn nav button{padding:2px}.action{color:#57616a;line-height:1.6;font-size:14px}.line{font-size:19px;line-height:1.65;margin:4px 0}.controls{display:grid;gap:8px;border-top:1px solid #ced9dd}.choice{justify-content:space-between!important;text-align:left;border:1px solid #b5cbd5!important;background:white!important;border-radius:9px}.controls input,.controls textarea,.costume select{min-width:0;padding:9px;border-radius:8px;background:var(--surface);border:1px solid #bbc9d0}.controls input{flex:1}.tools{flex-wrap:wrap;color:var(--ink)}.controls [role=alert]{color:#a03c39}.controls p{margin:0}.costume{flex-wrap:wrap}.costume input[hidden]{display:none}

.short-mode-note{display:block;padding:4px 18px;color:#52647a}.stage-dialog{width:min(920px,96vw);background:var(--surface)}.stage-shell{background:var(--surface)}.stage-dialog.theater{position:fixed;inset:0;margin:0;width:100vw;max-width:100vw;height:100dvh;max-height:100dvh;border-radius:0;background:#08111d}.theater .stage-shell{height:100%;display:grid;place-items:center;background:#08111d}.theater .stage-shell>:not(.scene){display:none}.stage-shell :deep(.scene){width:100%;height:auto;aspect-ratio:16/9;background-color:#182b41}.theater :deep(.scene){width:min(100vw,177.7778dvh);max-height:100dvh}.vn-hit{position:absolute;inset:0;cursor:pointer}.vn-hud{position:absolute;z-index:3;right:2%;top:3%;display:flex;gap:4px}.stage-shell .vn-hud button{background:#fffef5;color:#223443;border-radius:3px;font-size:13px;font-weight:750;min-width:42px;padding:5px 10px}.stage-shell .vn-hud button:first-child{background:#ffde58}.stage-shell .vn-dialogue{position:absolute;inset:auto 0 0;width:100%;min-height:31%;flex-direction:column;align-items:stretch;justify-content:flex-start;padding:2% 9% 4%;background:linear-gradient(0deg,#091a2bf7,#101e30d6 68%,#13233880);border-radius:0;text-align:left;color:#fff}.vn-name{font-weight:750;font-size:clamp(15px,2.2vw,22px);color:#fff;border-bottom:1px solid #aad6ec70;padding-bottom:.25em;margin-bottom:.12em}.vn-text{white-space:pre-line;line-height:1.45;font-size:clamp(15px,2vw,22px);text-shadow:0 1px 3px #0008;animation:reveal .16s ease-out}.stage-shell[data-font="2"] .vn-text{font-size:clamp(17px,2.5vw,27px)}.stage-shell[data-font="0"] .vn-text{font-size:clamp(13px,1.8vw,18px)}.vn-arrow{position:absolute;right:8%;bottom:5%;color:#64dbf2}.stage-shell .vn-expand{position:absolute;z-index:3;bottom:2%;right:1%;background:#152a3bd9;color:white;border-radius:4px;padding:6px}.vn-options,.vn-edit{position:absolute;z-index:4;inset:0;display:flex;flex-direction:column;justify-content:center;align-items:center;gap:9px;background:#0d1d352e}.stage-shell .vn-choice,.stage-shell .vn-start{background:linear-gradient(102deg,#e3f7fd,#fff 30%,#fff 70%,#d9f2fa);color:#183851;box-shadow:0 2px 9px #102b4455;clip-path:polygon(2% 0,100% 0,98% 100%,0 100%);min-height:42px;width:66%;max-width:660px;padding:.6em 1.5em}.stage-shell .vn-choice:hover{background:#d4f3ff}.vn-start{position:absolute;left:17%;top:47%}.vn-edit{background:#152637eb;color:white}.vn-edit form{display:flex;width:80%;background:white;color:#253d55;border-radius:6px;padding:5px}.vn-edit input,.vn-edit textarea{width:100%;min-width:0;border:0;padding:6px}.vn-edit textarea{resize:vertical;font:inherit;line-height:1.45}.vn-status{position:absolute;top:12%;right:2%;max-width:75%;background:#16324b;color:white;padding:4px 10px;border-radius:4px}.stage-shell .paper{padding:4px 12px}.theater .vn-options{pointer-events:none}.vn-options .vn-choice{pointer-events:auto}.vn-hud,.stage-shell .vn-expand{z-index:5}.vn-edit{z-index:6}@keyframes reveal{from{opacity:.3}to{opacity:1}}@media(prefers-reduced-motion:reduce){.vn-text{animation:none}}

.stage-shell :deep(.scene){container-type:inline-size}.stage-shell .vn-name{font-size:clamp(15px,2.7cqw,35px)}.stage-shell .vn-text{font-size:clamp(14px,2.35cqw,32px)}.stage-shell[data-font="0"] .vn-text{font-size:clamp(13px,2cqw,26px)}.stage-shell[data-font="2"] .vn-text{font-size:clamp(17px,2.8cqw,38px)}.stage-shell .vn-choice,.stage-shell .vn-start{font-size:clamp(14px,2.45cqw,32px);min-height:clamp(36px,5.25cqw,70px)}.stage-shell .vn-hud button{font-size:clamp(12px,1.5cqw,19px)}
.stage-check{display:flex!important;align-items:center;gap:8px}.reading-settings input[type=number]{width:6em}.vn-edit .stage-check{color:#253c50;background:white;border-radius:6px;padding:6px 10px;font-size:14px}.vn-buffer{position:absolute;z-index:4;right:2%;top:clamp(48px,10%,72px);max-width:70%;display:flex;align-items:center;gap:6px;flex-wrap:wrap;color:white;background:#19354ae8;padding:5px 9px;border-radius:6px;font-size:clamp(11px,1.2cqw,15px);pointer-events:none}.vn-buffer small{max-width:32em;overflow-wrap:anywhere}.vn-buffer button{padding:2px 8px;pointer-events:auto;color:#15384e;background:#ecf5ff}

.stage-shell .vn-recall,.stage-shell .vn-speak{position:absolute;z-index:5;background:#f5fbffed;color:#19354e;border-radius:3px;box-shadow:0 2px 7px #08203850;padding:6px 10px;font-weight:700}
.vn-recall{left:2%;top:3%}.vn-speak{right:2%;top:46%}.stage-shell :deep(.location){left:calc(2% + 76px);max-width:30%;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.vn-quick form{max-width:500px;padding:12px;border-left:4px solid #64c3e9;align-items:center}.vn-quick label{flex:1;min-width:0;font-size:12px;font-weight:bold}.vn-quick input{display:block;box-sizing:border-box;font:inherit;font-size:16px}
.vn-recall-sheet{position:absolute;inset:0;z-index:7;padding:3% 6%;color:#f1f8ff;background:#10273bf5;display:flex;flex-direction:column}.vn-recall-sheet header{justify-content:space-between;border-bottom:1px solid #74a1bf}.vn-history{overflow:auto;padding:8px 0}.stage-shell .vn-history button{display:grid;justify-items:start;justify-content:start;white-space:pre-line;width:100%;text-align:left;line-height:1.5;color:white;border-bottom:1px solid #ffffff26}.vn-history b{color:#8fdcf7}
.stage-shell .vn-dialogue{max-height:49%;overflow:auto}.vn-text{animation:none}
.vn-cast-edit{display:flex;align-items:center;gap:5px;max-width:95%;flex-wrap:wrap;justify-content:center}.vn-cast-edit strong{font-size:13px}.stage-shell .vn-cast-edit button{background:#edf5fa;color:#24394a;border-radius:4px}.stage-shell .vn-cast-edit button[aria-pressed=true]{background:#a9e5ff;color:#153b55}.vn-edit{overflow:auto}
.stage-memory-wrap{height:min(76dvh,700px)}.theater .stage-memory-wrap{height:100dvh}.stage-shell .vn-memory,.stage-shell .vn-latest{position:absolute;z-index:3;background:#18374de6;color:#def0ff;border-radius:5px;padding:4px 9px;font-size:13px}.vn-memory{right:3%;bottom:24%}.vn-latest{top:15%;left:2%}.recall-tools{display:flex;gap:6px;flex-wrap:wrap;margin:6px 0}.recall-tools input,.recall-tools select{border:0;border-radius:4px;padding:5px;min-width:0}.recall-tools input{flex:1}.recall-tools button{color:white}
.stage-shell.artOnly :deep(.location),.stage-shell.artOnly :deep(.actor .caption),.stage-shell.artOnly .controls{display:none}.stage-shell .art-return{position:absolute;z-index:5;inset:0;background:transparent;border:0;border-radius:0}
.stage-sources{background:var(--panel,#fff);color:var(--ink,#202a3a);padding:24px;display:grid;gap:10px;max-height:85vh;overflow:auto}.stage-sources button{padding:10px;text-align:left}
</style>
