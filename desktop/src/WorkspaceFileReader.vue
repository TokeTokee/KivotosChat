<script setup lang="ts">
import {fileAssistantAnswer} from './fileAssistantBackend';
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {fileStats,formatStats} from './fileStats';
import type {Workspace} from './model';
import {assistantReadable,type DeviceFile} from './deviceSync';

const props=defineProps<{file:DeviceFile;files?:DeviceFile[];workspace:Workspace;canDirect?:boolean;readOnly?:boolean;roomId?:string}>();
const emit=defineEmits<{close:[];guide:[string]}>();
const catalog=computed(()=>(props.files??[props.file]).filter(assistantReadable));
const selected=ref(props.file.id);
const current=computed(()=>catalog.value.find(f=>f.id===selected.value));
const lines=ref<string[]>([]),query=ref(''),page=ref(0),question=ref(''),answer=ref('');
const error=ref(''),busy=ref(false),loading=ref(false),answerSources=ref(''),asked=ref('');
const basket=ref<{id:string;name:string;text:string}[]>([]);
let job='';
const matched=computed(()=>lines.value.map((text,i)=>({text,n:i+1})).filter(r=>r.text.toLowerCase().includes(query.value.toLowerCase())));
const excerpt=computed(()=>matched.value.slice(page.value*40,page.value*40+40).map(r=>r.n+'  '+r.text.slice(0,500)).join('\n'));
const clip=computed(()=>excerpt.value.slice(0,4000));
const copyOpen=ref(false),first=ref(1),last=ref(40),find=ref(''),replacement=ref(''),writing=ref(false),copyResult=ref('');
const filterText=ref(''),skipBlank=ref(false),unique=ref(false);
const copyArgs=computed(()=>({first:first.value,last:last.value,contains:filterText.value,skipBlank:skipBlank.value,unique:unique.value,find:find.value,replace:find.value?replacement.value:''}));
const preview=ref('');let revision=0;
watch([selected,copyArgs],()=>{revision++;preview.value='';copyResult.value='';},{flush:'sync'});
async function previewCopy(){
  const file=current.value;if(!file || writing.value)return;
  const version=revision;writing.value=true;error.value='';
  try{
    const result=await invoke<{lines:number;changed:number;sample:{line:number;text:string}[]}>('sync_assistant_preview',{id:file.id,name:file.name,query:copyArgs.value});
    if(version===revision)preview.value='共 '+result.lines+' 行，替换 '+result.changed+' 处（预览前 8 行）\n'+result.sample.map(r=>r.line+'  '+r.text).join('\n');
  }catch(e){if(version===revision)error.value=String(e);}finally{writing.value=false;}
}
function copyOptions(){
  copyOpen.value=!copyOpen.value;filterText.value=query.value.trim();
  const rows=matched.value.slice(page.value*40,page.value*40+40);
  first.value=rows[0]?.n??1;last.value=rows[rows.length-1]?.n??first.value;
}
async function saveRange(format:'txt'|'xlsx'|'csv'|'docx'){
  const file=current.value;if(!file || writing.value)return;
  writing.value=true;error.value='';copyResult.value='';
  try{const ok=await invoke<boolean>('sync_assistant_copy',{id:file.id,name:file.name,query:{...copyArgs.value,format}});if(ok)copyResult.value='副本已保存';}
  catch(e){error.value=String(e);}finally{writing.value=false;}
}
const statistics=ref('');
const other=computed(()=>catalog.value.filter(f=>f.id!==selected.value));
const otherId=ref(''),diff=ref(''),nextDiff=ref<number|null>(null),diffLoading=ref(false);
let diffRevision=0;
watch([selected,otherId],()=>{diffRevision++;diffLoading.value=false;diff.value='';nextDiff.value=null;});
async function compare(start=0){
  const file=current.value,second=other.value.find(f=>f.id===otherId.value);if(!file||!second)return;
  const revision=++diffRevision;diffLoading.value=true;
  try{
    const r=await invoke<{count:number;next:number|null;differences:{line:number;left:string|null;right:string|null}[]}>('sync_assistant_compare',{id:file.id,name:file.name,other:second.id,otherName:second.name,start});
    if(revision===diffRevision){
      diff.value=['共有 '+r.count+' 个行号的内容不同。',...r.differences.map(x=>'第 '+x.line+' 行\n'+file.name+'　'+(x.left??'（无此行）')+'\n'+second.name+'　'+(x.right??'（无此行）'))].join('\n');
      nextDiff.value=r.next;
    }
  }catch(e){if(revision===diffRevision)error.value=String(e);}finally{if(revision===diffRevision)diffLoading.value=false;}
}
watch(selected,()=>{statistics.value='';});
async function stats(){
  const file=current.value;if(!file)return;
  try{const s=await fileStats(file);if(current.value?.id===file.id)statistics.value=formatStats(s);}
  catch(e){if(current.value?.id===file.id)error.value=String(e);}
}
const duplicate=computed(()=>basket.value.some(e=>e.id===selected.value&&e.text===clip.value));
function source(name:string,text:string){return '【'+name+'】\n'+text;}
const collected=computed(()=>basket.value.map(e=>source(e.name,e.text)).join('\n\n'));
const material=computed(()=>collected.value || (current.value&&excerpt.value ? source(current.value.name,excerpt.value).slice(0,16000) : ''));
watch([selected,()=>current.value?.name],async(_value,_old,cleanup)=>{
  let active=true;cleanup(()=>{active=false;});
  lines.value=[];page.value=0;query.value='';error.value='';copyOpen.value=false;skipBlank.value=false;unique.value=false;filterText.value='';find.value='';replacement.value='';copyResult.value='';
  const file=current.value;
  if(!file){loading.value=false;return;}
  loading.value=true;
  try{
    const text=await invoke<string>('sync_assistant_text',{id:file.id,name:file.name});
    if(active)lines.value=text.split(/\r?\n/);
  }catch(e){if(active)error.value=String(e)||'无法读取资料';}
  finally{if(active)loading.value=false;}
},{immediate:true});
function collect(){
  if(!current.value||!clip.value||duplicate.value)return;
  if([collected.value,source(current.value.name,clip.value)].filter(Boolean).join('\n\n').length>16000){
    error.value='摘录夹已满，请移除一段再添加。';return;
  }
  basket.value.push({id:selected.value,name:current.value.name,text:clip.value});error.value='';
}
async function ask(preset?:string){
  if(busy.value||!material.value)return;
  if(preset)question.value=preset;
  const sources=material.value,prompt=question.value.trim();
  if(!prompt)return;
  busy.value=true;error.value='';job=crypto.randomUUID();
  try{
    const reply=await fileAssistantAnswer(props.workspace,props.roomId,[
      {role:'system',content:'根据所选文件摘录回答。引用请注明文件名及原文行号，区分各份资料；没有依据的地方请说明。'},
      {role:'user',content:JSON.stringify({问题:prompt,摘录:sources})}],job);
    answer.value=reply;asked.value=prompt;answerSources.value=sources;
  }catch(e){error.value=String(e);}finally{job='';busy.value=false;}
}
async function save(withAnswer:boolean){
  try{await invoke('save_local_output',{kind:'delivery-md',text:withAnswer?'# '+asked.value+'\n\n'+answer.value+'\n\n## 原文摘录\n\n'+answerSources.value:'# 文件摘录\n\n'+material.value});}
  catch(e){error.value=String(e);}
}
onBeforeUnmount(()=>{if(job)void invoke('cancel_reply',{job}).catch(()=>{});});
</script>
<template><div class="reader"><section role="dialog" aria-modal="true" aria-label="Wi-Fi 文件助手">
<header><h2>{{readOnly?'阅读正文':'文件助手'}}</h2><button class="button" @click="emit('close')">关闭</button></header>
<label>当前文件<select v-model="selected"><option v-for="f in catalog" :key="f.id" :value="f.id">{{f.name}}</option></select></label>
<input type="search" v-model="query" @input="page=0" placeholder="搜索文件中的文字">
<pre class="file-preview">{{loading ? '正在读取…' : excerpt || '本页没有匹配文字。'}}</pre>
<nav><button class="button" :disabled="page===0" @click="page--">上一页</button><span>{{page+1}} / {{Math.max(1,Math.ceil(matched.length/40))}}</span><button class="button" :disabled="(page+1)*40>=matched.length" @click="page++">下一页</button>
<button class="button" v-if="!readOnly" :disabled="!clip||duplicate" @click="collect">{{duplicate?'本段已加入':'加入摘录夹'}}{{!duplicate&&excerpt.length>4000?'（前 4000 字符）':''}}</button></nav>
<template v-if="!readOnly"><details v-if="other.length"><summary>按行号对比两份文件</summary>
<label>对比文件<select v-model="otherId"><option value="">选择文件</option><option v-for="f in other" :key="f.id" :value="f.id">{{f.name}}</option></select></label>
<button class="button" :disabled="!other.some(f=>f.id===otherId)||diffLoading" @click="compare()">比较正文</button>
<pre v-if="diff">{{diff}}</pre><button class="button" v-if="nextDiff!==null" :disabled="diffLoading" @click="compare(nextDiff)">下一页差异</button></details>
<button class="button" @click="stats">统计正文与重复行</button><pre v-if="statistics">{{statistics}}</pre>
<div><button class="button" :disabled="!matched.length" @click="copyOptions">导出或替换文件副本</button>
<form v-if="copyOpen" class="copy-options" @submit.prevent="saveRange('txt')"><label>起始行<input v-model.number="first" type="number" min="1"/></label><label>结束行<input v-model.number="last" type="number" :min="first"/></label>
<label>仅保留包含以下文字的行<input v-model="filterText" maxlength="120"/></label><div class="copy-flags"><label><input type="checkbox" v-model="skipBlank"/>忽略空行</label><label><input type="checkbox" v-model="unique"/>合并相同的行</label></div>
<label>要替换的文字（可选）<input v-model="find" maxlength="120"/></label><label v-if="find">替换为<input v-model="replacement" maxlength="240"/></label><nav><button class="button" type="button" :disabled="writing" @click="previewCopy">预览副本</button><button class="button" :disabled="writing">另存 TXT</button><button class="button" type="button" :disabled="writing" @click="saveRange('xlsx')">另存 XLSX</button><button class="button" type="button" :disabled="writing" @click="saveRange('docx')">另存 DOCX</button><button class="button" type="button" :disabled="writing" @click="saveRange('csv')">另存 CSV</button></nav><pre v-if="preview" class="copy-preview">{{preview}}</pre></form><small role="status">{{copyResult}}</small></div>
<div v-if="basket.length" class="sources"><strong>摘录夹 · {{basket.length}} 段</strong>
<div v-for="(e,i) in basket" :key="e.id+e.text"><span>{{e.name}} · 第 {{e.text.split('  ')[0]}} 行起</span><button class="button" @click="basket.splice(i,1)">移除</button></div></div>
<label>{{basket.length?'向模型询问摘录夹':'向模型询问本页'}} · {{material.length}} / 16000 字符<textarea maxlength="500" v-model="question"></textarea></label>
<nav><button class="button" :disabled="busy||!material||!question.trim()" @click="ask()">提问</button><button class="button" v-if="basket.length>1" :disabled="busy" @click="ask('对照各段资料，列出一致点、差异和对应引文。')">对照摘录</button>
<button class="button" :disabled="busy||!material" @click="ask('根据摘录拟一条 100～250 字的下一幕剧情建议，保留人物、地点和未解决的线索。')">拟一条剧情建议</button>
<button class="button" :disabled="!material" @click="save(false)">导出摘录</button></nav>
<p v-if="busy">正在整理摘录…</p><template v-if="answer"><strong>{{asked}}</strong><template v-if="canDirect"><textarea v-model="answer" aria-label="可编辑的剧情建议"></textarea><button class="button" :disabled="!answer.trim()||answer.trim().length>1000" @click="emit('guide',answer.trim())">带入剧情建议</button></template><pre v-else>{{answer}}</pre>
<button class="button" @click="save(true)">导出回答及引文</button></template></template><p v-if="error" role="status">{{error}}</p></section></div></template>
<style scoped>
.reader{position:fixed;inset:0;background:#101d3655;z-index:94;display:grid;place-items:center}.reader section{background:var(--panel,#fff);color:var(--ink,#202a3a);padding:22px;width:min(700px,94vw);max-height:88vh;overflow:auto;border-radius:16px;display:grid;gap:10px}.reader header,.sources>div{display:flex;justify-content:space-between;align-items:center;gap:10px}.reader pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:30vh;overflow:auto}.reader nav{display:flex;gap:8px;flex-wrap:wrap;align-items:center}.reader label{display:grid;gap:5px}.reader textarea,.reader input,.reader select{width:100%;box-sizing:border-box}.reader button{padding:6px 12px}.sources{padding:12px;border:1px solid var(--line);border-radius:8px}
.copy-options{display:grid;grid-template-columns:1fr 1fr;gap:8px;padding:10px 0}.copy-options nav,.copy-preview{grid-column:1/-1}.copy-flags{display:flex;gap:10px;align-items:center}.copy-flags label{display:flex;align-items:center}.copy-flags input{width:auto}
</style>
