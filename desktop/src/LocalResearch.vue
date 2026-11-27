<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import type {LocalDocument} from './docText';
import type {Provider} from './model';
import {useFileActivity} from './fileActivity';
import {digestText} from './hermesDelivery';
import {emptyStudy,makeStudySession,studyCitations,studyMessages,studyTurnText,type StudyQuote,type StudyTurn} from './studyHistory';
import {completedStudies,mergeStudyTurns,type SharedStudyTurn} from './studyHistory';
import {studies,latestStudy,pendingStudyTurns} from './studyStore';
const props=defineProps<{world:string;shared?:SharedStudyTurn[];source?:LocalDocument;provider?:Provider}>();
const emit=defineEmits<{share:[turns:SharedStudyTurn[]];export:[content:{title:string;text:string}]}>();
const record=useFileActivity();
type Source=LocalDocument&{digest:string};
const history=ref(emptyStudy(props.world)),docs=ref<Source[]>([]),term=ref(''),chosen=ref<StudyQuote[]>([]);
const question=ref(''),status=ref(''),loaded=ref(false),sending=ref(false);
const session=computed(()=>history.value.sessions.find(s=>s.id===history.value.active));
const previous=computed(()=>session.value?.turns[session.value.turns.length-1]);
const quotes=computed(()=>chosen.value.length?chosen.value:previous.value?.quotes??[]);
function resetDraft(){docs.value=[];chosen.value=[];term.value='';question.value='';status.value='';}
watch(()=>props.world,async world=>{
  loaded.value=false;sending.value=false;history.value=emptyStudy(world);resetDraft();
  try{const current=await studies.edit(world,h=>{mergeStudyTurns(h,props.shared??[]);});if(props.world===world){history.value=current;loaded.value=true;emit('share',completedStudies(current));}}
  catch(e){if(props.world===world)status.value=String(e);}
},{immediate:true});
watch(()=>props.shared,async rows=>{if(!loaded.value||!rows)return;const world=props.world;
  if(rows.some(t=>!history.value.sessions.some(s=>s.id===t.session&&s.turns.some(a=>a.id===t.id&&a.stage==='complete'))))await studies.edit(world,h=>{mergeStudyTurns(h,rows);});
});
watch(latestStudy,value=>{if(value?.world===props.world){history.value=value;emit('share',completedStudies(value));}},{flush:'sync'});
async function showSession(id?:string){
  const world=props.world;
  try{
    await studies.edit(world,h=>{
      const found=id?h.sessions.find(s=>s.id===id):makeStudySession();if(!found)throw Error('该研读会话已移除。');
      if(!id)h.sessions.unshift(found);h.active=found.id;
    });
    if(props.world===world)resetDraft();
  }catch(e){if(props.world===world)status.value=String(e);}
}
async function add(){
  const f=props.source,world=props.world,id=history.value.active;if(!f)return;
  const digest=await digestText(f.text);
  if(props.world!==world||history.value.active!==id)return;
  if(docs.value.some(d=>d.digest===digest&&d.name===f.name)){status.value='这份资料已加入。';return;}
  if(docs.value.length>=5){status.value='每组最多五份资料。';return;}
  docs.value.push({...f,digest});status.value='';
}
function remove(file:Source){
  docs.value=docs.value.filter(s=>s!==file);
  chosen.value=chosen.value.filter(q=>!(q.digest===file.digest&&q.name===file.name));
}
const snippets=computed(()=>{
  const result:StudyQuote[]=[];const q=term.value.trim();
  for(const doc of docs.value){
    let pos=q?doc.text.indexOf(q):0,hits=0;
    while(pos>=0&&pos<doc.text.length&&hits++<10){
      const offset=Math.max(0,pos-100),end=Math.min(doc.text.length,pos+Math.max(q.length,20)+200);
      result.push({name:doc.name,digest:doc.digest,offset,text:doc.text.slice(offset,end)});
      if(!q)break;
      pos=doc.text.indexOf(q,end);
    }
  }
  return result;
});
const same=(a:StudyQuote,b:StudyQuote)=>a.digest===b.digest&&a.offset===b.offset&&a.name===b.name&&a.text===b.text;
function choose(q:StudyQuote){
  if(chosen.value.some(s=>same(s,q)))chosen.value=chosen.value.filter(s=>!same(s,q));
  else if(chosen.value.length<15)chosen.value.push(q);else status.value='每轮最多选十五处引文。';
}
async function answer(world:string,id:string,turnId:string,provider:Provider){
  if(pendingStudyTurns.has(turnId))return;
  pendingStudyTurns.add(turnId);
  try{
    const original=await studies.load(world);
    const messages=studyMessages(original,world,id,turnId);
    const text=await invoke<string>('generate_reply',{id:provider.id,base:provider.base,model:provider.model,messages,job:crypto.randomUUID()});
    await studies.edit(world,h=>{
      const turn=h.sessions.find(s=>s.id===id)?.turns.find(t=>t.id===turnId);
      if(!turn||turn.stage==='complete')return;
      const refs=Array.from(text.matchAll(/\[S(\d+)\]/g),m=>Number(m[1]));
      if(!refs.length||refs.some(n=>n<1||n>turn.quotes.length))throw Error('答复缺少可对应原文的引用编号。');
      turn.stage='complete';turn.answer=text;delete turn.detail;
    });
    if(world===props.world)record('完成研读轮次',id);
  }catch(err){
    try{await studies.edit(world,h=>{const turn=h.sessions.find(s=>s.id===id)?.turns.find(t=>t.id===turnId);
      if(turn&&turn.stage!=='complete'){turn.stage='failed';turn.detail=String(err).slice(0,350);}});}
    catch(saveError){if(world===props.world)status.value='未能保存研读结果。'+String(saveError);}
  }finally{pendingStudyTurns.delete(turnId);}
}
async function send(){
  const world=props.world,provider=props.provider,id=history.value.active;
  if(!loaded.value||sending.value||!provider||!question.value.trim()||!quotes.value.length||session.value?.turns.some(t=>pendingStudyTurns.has(t.id)))return;
  const turn:StudyTurn={id:crypto.randomUUID(),at:Date.now(),question:question.value.trim(),quotes:quotes.value.map(q=>({...q})),answer:'',stage:'pending'};
  sending.value=true;status.value='';let target=id;
  try{
    await studies.edit(world,h=>{
      let current=h.sessions.find(s=>s.id===id);
      if(id&&!current)throw Error('原研读会话已移除。');
      if(!current){current=makeStudySession();h.sessions.unshift(current);h.active=current.id;}
      target=current.id;if(!current.turns.length)current.title=turn.question.slice(0,48);
      current.turns.push(turn);
    });
    if(props.world===world){sending.value=false;if(history.value.active===target){question.value='';chosen.value=[];}}
    await answer(world,target,turn.id,provider);
  }catch(e){if(props.world===world)status.value=String(e);}
  finally{if(props.world===world)sending.value=false;}
}
function retry(turn:StudyTurn){
  const current=session.value;if(!props.provider||!current||current.turns.some(t=>pendingStudyTurns.has(t.id)))return;
  return answer(props.world,current.id,turn.id,props.provider);
}
async function save(text:string){
  try{if(await invoke('save_local_output',{kind:'summary',text})){status.value='已保存研究副本。';record('保存研读副本',session.value?.title??'所选引文');}}
  catch(e){status.value=String(e);}
}
</script>
<template><details class="content-card"><summary>多资料研读与引文</summary>
  <div class="files-filters"><label v-if="history.sessions.length">本世界线的研读 <select :value="history.active" @change="showSession(($event.target as HTMLSelectElement).value)">
    <option v-for="s in history.sessions" :key="s.id" :value="s.id">{{s.title}} · {{s.turns.length}} 轮</option></select></label>
    <button v-if="loaded" class="quiet" @click="showSession()">新建研读</button></div>
  <details v-for="(turn,i) in session?.turns" :key="turn.id" :open="i===session!.turns.length-1">
    <summary>第 {{i+1}} 轮 · {{turn.question}}</summary>
    <pre v-if="turn.answer" class="file-preview">{{turn.answer}}</pre>
    <p v-else>{{pendingStudyTurns.has(turn.id)?'模型正在研读…':turn.detail||'尚未取得本轮答复。'}}</p>
    <button v-if="turn.stage!=='complete'&&!pendingStudyTurns.has(turn.id)" class="quiet" :disabled="!provider" @click="retry(turn)">按原问题与引文重试</button>
    <details><summary>本轮原引用 · {{turn.quotes.length}}</summary><pre class="file-preview">{{studyCitations(turn.quotes)}}</pre></details>
    <div v-if="turn.answer" class="files-filters"><button class="quiet" @click="save(studyTurnText(turn))">保存回答与引文</button>
      <button class="quiet" @click="emit('export',{title:turn.question,text:studyTurnText(turn)})">导出为 Office</button></div>
  </details>
  <div class="files-filters"><button class="button" :disabled="!source||!loaded" @click="add">加入当前正文</button>
    <button v-for="s in docs" class="quiet" :key="s.digest+s.name" @click="remove(s)">{{s.name}} ×</button></div>
  <label v-if="docs.length">检索原文 <input v-model="term" maxlength="120" placeholder="输入关键词"></label>
  <details v-for="e in snippets" :key="e.digest+e.name+e.offset"><summary>{{e.name}} · 第 {{e.offset+1}} 字</summary>
    <p class="multiline">{{e.text}}</p><button class="quiet" @click="choose(e)">{{chosen.some(s=>same(s,e))?'移除引用':'收录引用'}}</button></details>
  <div v-if="quotes.length"><label>{{previous?'追问':'研究问题'}} <textarea v-model="question" maxlength="1600" placeholder="比较资料中的共识和分歧"></textarea></label>
    <button class="button" :disabled="sending||!provider||!question.trim()||session?.turns.some(t=>pendingStudyTurns.has(t.id))" @click="send">
      {{chosen.length?'发送所选':'沿用上轮'}} {{quotes.length}} 段引文至 {{provider?.name||'模型服务'}}</button>
    <button class="quiet" @click="save(studyCitations(quotes))">保存引文</button></div>
  <p v-if="status" role="status">{{status}}</p>
</details></template>
