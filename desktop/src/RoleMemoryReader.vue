<script setup lang="ts">
import {planTracks,planLabels} from './storyPlans';
import {computed,ref,watch} from 'vue';
import {memoryEvidenceCurrent,recalledMemories} from './conversationReview';
import {roleMemories,type Role} from './model';
import {memorySourceRoom} from './memoryRecall';
import {phoneHandoff} from './phoneHandoff';
import {knownStageFacts} from './storyStage';
import {appearanceExcerpt,stageAppearances} from './stageAppearances';
const props=defineProps<{actors:Role[];rooms?:Role[];guestEnabled?:boolean;linkedPhone?:boolean;initial:string;world:string;scene?:string;canDirect?:boolean}>();
defineEmits<{close:[];guide:[text:string]}>();
const picked=ref(props.initial),filter=ref('已启用'),query=ref(''),source=ref('');
const person=computed(()=>props.actors.find(r=>r.id===picked.value)??props.actors[0]);
watch(()=>person.value?.id,()=>{filter.value='已启用';query.value='';source.value='';});
const guests=computed(()=>filter.value==='客串原话' && person.value && props.guestEnabled!==false?stageAppearances(props.rooms??[],person.value).filter(r=>[r.room,r.frame.place,r.frame.line,r.answer].some(v=>v.toLowerCase().includes(query.value.trim().toLowerCase()))):[]);
const continuity=computed(()=>{
  const personRole=person.value;
  if(!personRole || !['手机承接','同场经历'].includes(filter.value))return [];
  const rows=filter.value==='手机承接'?phoneHandoff(personRole,props.linkedPhone!==false).rows.map(m=>({
    id:m.id,time:m.at,heading:(m.favorite?'收藏 · ':'')+'手机 · '+(m.mine?'我':m.speaker||personRole.name),text:m.text,quote:''
  })):knownStageFacts(props.rooms??[],personRole).map(e=>({
    id:e.room.id+':'+e.message.id,time:e.message.at,heading:e.label+' · '+e.room.name+' · '+e.message.stage!.place,text:e.fact,quote:e.quote
  }));
  const needle=query.value.trim().toLowerCase();
  return rows.reverse().filter(e=>[e.heading,e.text,e.quote].some(s=>s.toLowerCase().includes(needle)));
});
const tracks=computed(()=>{
  if(filter.value!=='约定进展'||!person.value)return [];
  const term=query.value.trim().toLowerCase();
  return planTracks(props.rooms??props.actors,person.value.world,[person.value.id]).filter(t=>t.steps.some(s=>
    [s.mark.title,s.mark.quote,s.room.name,planLabels[s.mark.state]].some(v=>v.toLowerCase().includes(term))));
});
const tabs=computed(()=>['已启用','已置顶','已停用','客串原话','手机承接','同场经历','约定进展',...(props.scene?['本幕预览']:[])]);
const preview=computed(()=>new Map(filter.value==='本幕预览'&&person.value&&props.scene
    ?recalledMemories(person.value,props.scene,props.rooms).map(row=>[row.memory.id,row.reason]):[]));
const rows=computed(()=>{
  if(!person.value)return [];
  const term=query.value.trim().toLocaleLowerCase();
  return roleMemories(person.value).filter(m=>{
    const matches=filter.value==='本幕预览'?preview.value.has(m.id):filter.value==='已停用'?m.enabled===false:m.enabled!==false&&(filter.value!=='已置顶'||m.pinned===true);
    return matches&&[m.topic,m.text,...(Array.isArray(m.keywords)?m.keywords:[])].some(v=>typeof v==='string'&&v.toLocaleLowerCase().includes(term));
  }).sort((a,b)=>Number(b.pinned===true)-Number(a.pinned===true)||Number(b.updatedAt||0)-Number(a.updatedAt||0)||a.id.localeCompare(b.id));
});

const originals=computed(()=>{
  const memory=rows.value.find(m=>m.id===source.value);
  const ids=new Set(Array.isArray(memory?.sourceIds)?memory.sourceIds:[]);
  const owner=person.value&&memory?memorySourceRoom(person.value,memory,props.rooms??[]):undefined;
  return owner?.messages.filter(m=>ids.has(m.id)&&!m.revoked&&!m.failed&&m.text.trim())??[];
});
</script>
<template><section class="memory-reader" aria-label="角色记忆">
<header><div><small>{{world}} · {{person?.name}}</small><h3>角色记忆</h3></div><button @click="$emit('close')">返回</button></header>
<nav v-if="actors.length>1" aria-label="选择角色"><button v-for="r in actors" :key="r.id" :aria-pressed="r.id===person?.id" @click="picked=r.id">{{r.name}}</button></nav>
<input type="search" v-model="query" aria-label="搜索角色记忆" placeholder="搜索主题、内容或关键词"/>
<nav aria-label="记忆筛选"><button v-for="k in tabs" :key="k" :aria-pressed="filter===k" @click="filter=k;source=''">{{k}}</button><small>共 {{filter==='约定进展'?tracks.length:filter==='客串原话'?guests.length:['手机承接','同场经历'].includes(filter)?continuity.length:rows.length}} 条</small></nav>
<small v-if="filter==='本幕预览'">按当前画面在本机预估可能引用的记忆。</small>
<div v-if="filter==='约定进展'" class="memory-list"><p v-if="!tracks.length">{{query.trim()?'没有匹配的约定。':'从聊天消息的「…」记录约定，或在演出中确认角色的约定事件。'}}</p>
<article v-for="t in tracks" :key="t.id"><b>{{t.last.mark.title}}</b> · {{planLabels[t.last.mark.state]}}<p>{{t.last.mark.quote}}</p>
<details><summary>查看经过 · {{t.steps.length}} 条</summary><div v-for="s in t.steps" :key="s.room.id+s.message.id"><small>{{new Date(s.message.at).toLocaleString()}} · {{s.room.name}} · {{s.message.mode==='story'?'剧情':'手机'}} · {{planLabels[s.mark.state]}}</small><p>{{s.mark.quote}}</p></div></details>
<button v-if="canDirect" @click="$emit('guide',t.last.mark.title+'（'+planLabels[t.last.mark.state]+'） '+t.last.mark.quote)">带入剧情建议</button></article></div>
<div v-else-if="['手机承接','同场经历'].includes(filter)" class="memory-list">
<p v-if="!continuity.length">{{filter==='手机承接' && linkedPhone===false?'当前只分析剧情。在设置开启对话与剧情联动后，这里会列出手机原话。':query.trim()?'没有匹配的记录。':filter==='同场经历'?'这里会显示该角色亲历或后来获知的已确认演出事件。':'这里会列出与这个角色的手机原话。'}}</p>
<article v-for="e in continuity" :key="e.id"><b>{{e.heading}}</b> <small>{{new Date(e.time).toLocaleString()}}</small><p>{{e.text}}</p>
<blockquote v-if="e.quote && e.quote!==e.text">原话 · {{e.quote}}</blockquote><button v-if="canDirect" @click="$emit('guide',e.heading+'：'+e.text.slice(0,320))">带入剧情建议</button></article></div>
<div v-else-if="filter==='客串原话'" class="memory-list"><p v-if="!guests.length">{{query.trim()?'没有匹配的原话。':'还没有这个角色在其他演出中说过的台词。'}}</p>
<article v-for="g in guests" :key="g.roomId+':'+g.message.id"><b>{{g.room}} · {{g.frame.place}}</b><p v-if="g.answer">老师：{{g.answer}}</p><p>{{g.frame.speaker}}：{{g.frame.line}}</p>
<button v-if="canDirect" @click="$emit('guide','接续这段经历：'+appearanceExcerpt(g))">带入剧情建议</button></article></div>
<div v-else class="memory-list"><p v-if="!rows.length">{{query.trim()?'没有匹配的记忆。':'这里还没有记忆。'}}</p>
<article v-for="m in rows" :key="m.id"><b>{{m.pinned?'★ ':''}}{{m.topic}}</b><p>{{m.text}}</p><small v-if="preview.has(m.id)">{{preview.get(m.id)}}</small>
<small v-if="Array.isArray(m.keywords)">{{m.keywords.join(' · ')}}</small>
<button v-if="canDirect && person && m.enabled!==false && memoryEvidenceCurrent(person,m,undefined,rooms)" @click="$emit('guide','让'+person?.name+'想起这件事：'+m.text)">带入剧情建议</button>
<button v-if="Array.isArray(m.sourceIds)&&m.sourceIds.length" :aria-expanded="source===m.id" @click="source=source===m.id?'':m.id">{{source===m.id?'收起原文':'查看来源原文'}}</button>
<template v-if="source===m.id"><p v-if="!originals.length">本机没有可显示的来源原文。</p><blockquote v-for="msg in originals" :key="msg.id">{{msg.mine?'我':msg.speaker||person?.name}}：{{msg.text}}</blockquote></template>
</article></div></section></template>
<style scoped>
.memory-reader{box-sizing:border-box;height:100%;min-height:0;overflow:auto;display:flex;flex-direction:column;gap:.65rem;padding:clamp(12px,2.3vw,30px);background:var(--surface);color:var(--ink);text-align:left}.memory-reader header,.memory-reader nav{display:flex;gap:.4rem;align-items:center;flex-wrap:wrap}.memory-reader header{justify-content:space-between}.memory-reader h3,.memory-reader p{margin:.3em 0}.memory-reader button,.memory-reader input{padding:.45rem .7rem;color:var(--ink);background:var(--surface);border:1px solid #c6d8e6;border-radius:6px}.memory-reader button[aria-pressed=true]{color:white;background:#295e89}.memory-reader article{margin-bottom:6px;padding:.7rem 1rem;background:var(--surface);border-radius:8px}.memory-reader article p,.memory-reader blockquote{white-space:pre-wrap;overflow-wrap:anywhere}.memory-reader article button{display:block;margin-top:.4em}.memory-reader blockquote{border-inline-start:2px solid #a6c7df;margin:.4em 0;padding-left:.7em}
</style>
