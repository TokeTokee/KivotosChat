<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {ArrowLeft,Bookmark,ChevronRight,Play,Download} from '@lucide/vue';
import type {Role} from './model';
import {readingDelay,type StageReading} from './stageReading';
import {directorExcerpt,archiveTurns,archiveMatch,filterArchive,sceneCast,stageScript,playedScenes,playedSceneText,type ArchiveTurn} from './stageArchive';
import StageScenery from './StageScenery.vue';

const p=defineProps<{room:Role;roles:Role[];world:string;reading:StageReading;save:()=>Promise<void>}>();
const emit=defineEmits<{close:[];guide:[text:string]}>();
const query=ref(''),stars=ref(false),ids=ref<string[]>([]),selected=ref(''),auto=ref(false),status=ref(''),saving=ref(false);
const rows=computed(()=>archiveTurns(p.room.messages));
const recap=computed(()=>playedScenes(rows.value));
const filtered=computed(()=>filterArchive(rows.value,query.value,stars.value));
const resultPage=ref(0), resultSize=24;
const resultCount=computed(()=>Math.ceil(filtered.value.length/resultSize));
const visiblePage=computed(()=>Math.max(0,Math.min(resultPage.value,resultCount.value-1)));
const results=computed(()=>query.value.trim()?filtered.value.slice(visiblePage.value*resultSize,(visiblePage.value+1)*resultSize)
  .map(turn=>({turn,hit:archiveMatch(turn,query.value)!})):[]);
watch([query,stars],()=>{resultPage.value=0;});
const groups=computed(()=>{
  const scenes=new Map<number,ArchiveTurn[]>();
  for(const turn of filtered.value){const existing=scenes.get(turn.scene);if(existing)existing.push(turn);else scenes.set(turn.scene,[turn]);}
  return [...scenes].map(([scene,turns])=>({scene,turns,place:turns[0]!.frame.place,cast:[...new Set(turns.flatMap(sceneCast))].join('、')}));
});
const playing=computed(()=>{
  const byId=new Map(rows.value.map(row=>[row.id,row]));
  return ids.value.flatMap(id=>byId.get(id)??[]);
});
const index=computed(()=>playing.value.findIndex(row=>row.id===selected.value));
const current=computed(()=>playing.value[index.value]);
function start(turns:ArchiveTurn[],at?:string){if(!turns.length)return;ids.value=turns.map(t=>t.id);selected.value=at??turns[0]!.id;auto.value=false;status.value='';}
function back(){if(selected.value){ids.value=[];selected.value='';auto.value=false;status.value='';}else emit('close');}
defineExpose({back});
function pause(){auto.value=false;}
function hidden(){if(document.hidden)pause();}
onMounted(()=>{window.addEventListener('blur',pause);document.addEventListener('visibilitychange',hidden);});
onBeforeUnmount(()=>{window.removeEventListener('blur',pause);document.removeEventListener('visibilitychange',hidden);});
function step(n:number){pause();const next=playing.value[index.value+n];if(next)selected.value=next.id;}
watch([auto,current,()=>p.reading.speed,playing],(_,__,cleanup)=>{
  const page=current.value;
  if(!page&&selected.value){back();return;}
  if(!auto.value)return;
  if(!page||document.hidden||index.value>=playing.value.length-1){pause();return;}
  const ms=readingDelay(page.frame.line.length+page.frame.narration.length+(page.answer?.length??0),p.reading.speed);
  const timer=window.setTimeout(()=>{if(auto.value&&!document.hidden){const next=playing.value[index.value+1];if(next)selected.value=next.id;}},ms);
  cleanup(()=>clearTimeout(timer));
});
async function favorite(){
  const message=p.room.messages.find(m=>m.id===selected.value);
  if(!message||saving.value)return;
  const before=message.favorite;saving.value=true;status.value='';message.favorite=!before;
  try{await p.save();}catch(e){message.favorite=before;status.value=String(e);}finally{saving.value=false;}
}
async function download(){
  if(saving.value||!filtered.value.length)return;saving.value=true;status.value='';
  try{if(await invoke('save_local_output',{kind:'stage',text:stageScript(p.world,p.room.name,filtered.value)}))status.value='已导出剧本';}
  catch(e){status.value=String(e);}finally{saving.value=false;}
}
</script>
<template><section class="archive" :data-font="reading.size">
<header><button :aria-label="selected?'返回目录':'返回演出'" @click="back"><ArrowLeft :size="19"/></button><div><small>{{world}} · {{room.name}}</small><h2>场记</h2></div>
<button v-if="current" class="star" :aria-pressed="current.favorite" :disabled="saving" @click="favorite"><Bookmark :size="16"/>{{current.favorite?'取消收藏':'收藏此幕'}}</button></header>
<template v-if="current">
<StageScenery :frame="current.frame" :room="room" :roles="roles" :turn="current.id"/>
<div class="replay"><small>第 {{current.scene}} 场 · {{index+1}} / {{playing.length}}</small>
<p v-if="current.answer" class="answer"><b>我</b>　{{current.answer}}</p>
<p class="narration">{{current.frame.narration}}</p><strong>{{current.frame.speaker}}</strong><p class="speech">{{current.frame.line}}</p>
<nav><button :disabled="!index" @click="step(-1)">上一幕</button><button :disabled="index>=playing.length-1" @click="auto=!auto">{{auto?'暂停回放':'自动回放'}}</button><button :disabled="index>=playing.length-1" @click="step(1)">下一幕</button></nav>
<button @click="pause();emit('guide',directorExcerpt(current))">带入剧情建议</button>
<small v-if="index===playing.length-1">回放结束</small></div></template>
<div v-else class="catalog">
<input v-model="query" type="search" aria-label="搜索地点、角色或原话" placeholder="搜索地点、角色或原话"/>
<details v-if="recap.length && !query.trim()"><summary>前情提要</summary><button class="scene-row scene-recap" v-for="scene in recap" :key="scene.number" @click="start(rows.filter(r=>r.scene===scene.number))">{{playedSceneText(scene)}}</button></details>
<div class="actions"><button :aria-pressed="stars" @click="stars=!stars"><Bookmark :size="15"/>仅收藏</button>
<button :disabled="!filtered.length" @click="start(filtered)"><Play :size="15"/>顺序回放</button>
<button :disabled="!filtered.length||saving" @click="download"><Download :size="15"/>导出剧本</button></div>
<p v-if="!groups.length">{{rows.length?'没有匹配的片段。':'演过的片段会出现在这里。'}}</p>
<template v-if="query.trim()"><div class="actions"><span>匹配 {{filtered.length}} 幕</span>
<button v-if="resultCount>1" :disabled="!visiblePage" @click="resultPage=visiblePage-1">上一页</button><small v-if="resultCount>1">{{visiblePage+1}} / {{resultCount}}</small><button v-if="resultCount>1" :disabled="visiblePage>=resultCount-1" @click="resultPage=visiblePage+1">下一页</button></div>
<button v-for="{turn,hit} in results" :key="turn.id" class="scene-row search-hit" @click="start(rows,turn.id)"><span><small>第 {{turn.scene}} 场 · {{turn.frame.place}}</small><b>{{hit.source}}　{{hit.excerpt}}</b></span><ChevronRight :size="17"/></button></template>
<template v-else><button v-for="g in groups" :key="g.scene" class="scene-row" @click="start(g.turns)"><span><b>第 {{g.scene}} 场 · {{g.place}}</b><small>{{g.turns.length}} 幕 · {{g.cast}}</small></span><ChevronRight :size="17"/></button></template>
</div><p v-if="status" role="status">{{status}}</p></section></template>
<style scoped>
.archive{background:var(--surface,#fff);color:var(--ink,#24364a)}.archive header,.actions,.replay nav{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.archive header{padding:14px 18px}.archive h2{margin:2px 0 0;font-size:20px}.archive small,.narration{color:#526678}.star{margin-left:auto}.archive button{display:inline-flex;align-items:center;justify-content:center;gap:6px;border:0;background:var(--surface);padding:8px 12px;border-radius:9px;color:inherit;font:inherit;cursor:pointer}.archive button:disabled{opacity:.45;cursor:default}.archive button[aria-pressed=true]{color:#174e74;background:#dbeafa}.replay,.catalog{padding:16px 22px}.replay p{white-space:pre-wrap}.replay .answer{border-left:3px solid #7fadc3;padding:6px 12px}.replay .speech{font-size:19px;line-height:1.65}.archive[data-font="0"] .speech{font-size:16px}.archive[data-font="2"] .speech{font-size:24px}.archive[data-font="0"] .narration{font-size:12px}.archive[data-font="2"] .narration{font-size:17px}.archive .scene-recap{white-space:pre-line;display:block;line-height:1.6}.catalog details{margin-top:10px}.catalog summary{cursor:pointer}.catalog input{box-sizing:border-box;width:100%;padding:9px 12px;border-radius:9px;border:1px solid #b4c5ce;font:inherit}.actions{margin:12px 0}.search-hit b{font-weight:500;overflow-wrap:anywhere}.archive .scene-row{width:100%;justify-content:space-between;text-align:left;margin:3px 0;padding:12px 14px;background:var(--surface)}.scene-row span{display:grid;gap:4px}.archive [role=status]{padding:0 20px}
</style>
