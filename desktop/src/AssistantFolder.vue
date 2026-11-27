<script setup lang="ts">
import {computed,onMounted,onBeforeUnmount,ref} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import WorkspaceWorkflow from './WorkspaceWorkflow.vue';
import {wireKeys} from './deviceSync';
const props=defineProps<{room:string;code:string}>();
type Entry={name:string;dir:boolean};
const path=ref(''),file=ref(''),to=ref(''),offset=ref(0),total=ref(0),rootOpen=ref(true);
const items=ref<Entry[]>([]),content=ref(''),more=ref(false),undoable=ref(false),confirmUndo=ref(false),busy=ref(false),issue=ref('');
const batch=ref(''),batchOpen=ref(false),history=ref(false),versionPage=ref(0),versionTotal=ref(0);
const versions=ref<{path:string;digest:string;at:number;size:number}[]>([]);
const find=ref(''),replacement=ref(''),done=ref('');
type Job={state:string;job:string;done?:number;total?:number;name?:string;detail?:string};
const analysisOpen=ref(false),analysisPaths=ref(''),question=ref('整理重点，标出来源。'),audioModel=ref('whisper-1'),media=ref(false);
const job=ref<Job>(),jobIssue=ref('');
let timer:ReturnType<typeof setTimeout>|undefined,alive=true;
async function monitor(pair:string,room:string,id:string){
  if(!alive)return;
  try{
    const state=await invoke<Job>('sync_workspace_files',{pair,query:{action:'folder-progress',room,job:id}});
    if(!alive||room!==props.room||id!==job.value?.job)return;
    job.value=state;jobIssue.value='';if(state.state!=='running')return;
  }catch(e){if(!alive||id!==job.value?.job)return;jobIssue.value=String(e);}
  if(alive)timer=setTimeout(()=>monitor(pair,room,id),2200);
}
const location=ref<{directory:string;custom:boolean;legacy:boolean}>();
const web=ref('');
const library=ref(false),keyword=ref(''),noteTitle=ref(''),noteBody=ref('');
const results=ref<{hits:{path:string;line:number;text:string}[];more:boolean;skipped:number}>();
function selectHit(relative:string){const split=relative.lastIndexOf('/');path.value=split<0?'':relative.slice(0,split);open({name:relative.slice(split+1),dir:false});}
const current=computed(()=>file.value||path.value);
const join=(name:string)=>path.value?path.value+'/'+name:name;
async function run(command:string,change?:boolean,version?:{path:string;digest:string},page=versionPage.value){
  if(busy.value)return;
  busy.value=true;issue.value='';
  try{
    const pair=(await wireKeys(props.code)).pair,room=props.room;
    const request=<T,>(action:string,args:Record<string,unknown>={})=>invoke<T>('sync_workspace_files',{pair,query:{room,action,...args}});
    if(command==='analysis'||command==='transcribe'){
      const paths=command==='analysis'?analysisPaths.value.split(/\r?\n/).map(s=>s.trim()).filter(Boolean):[file.value];
      if(!paths.length&&file.value)paths.push(file.value);
      const state=await request<Job>('folder-process',{paths,type:command,question:question.value,model:audioModel.value});
      job.value=state;localStorage.setItem('folder-job:'+pair+':'+room,state.job);
      clearTimeout(timer);if(state.state==='running')void monitor(pair,room,state.job);return;
    }
    if(command==='bind'){
      if(!await invoke<boolean>('sync_workspace_folder',{pair,room,choose:!!change}))return;
      path.value='';file.value='';offset.value=0;
    }
    if(command==='web-read'||command==='web-search'){
      const result=await request<{path:string}>('folder-'+command,{keyword:web.value.trim()});file.value=result.path;path.value='';offset.value=0;library.value=false;done.value='已保存来源 · '+result.path;
    }
    if(command==='open-desktop'||command==='open-status'){done.value=(await request<{state:string}>('folder-'+command,{path:file.value})).state;return;}
    if(command==='search'){results.value=await request('folder-search',{path:path.value,keyword:keyword.value});return;}
    if(command==='note'){const result=await request<{path:string}>('folder-note',{title:noteTitle.value,text:noteBody.value});done.value='笔记已保存 · '+result.path;noteBody.value='';}
    if(command==='legacy'){
      const result=await request<{count:number;path:string}>('folder-restore-legacy');
      done.value='已取回 '+result.count+' 个文件 · '+result.path;path.value='';file.value='';offset.value=0;
    }
    if(!location.value||command==='bind'||command==='legacy'){
      location.value=await request('folder-location');
    }
    if(command==='snapshot'){
      await request('folder-snapshot',{path:file.value});done.value='已保存此文件的快照。';return;
    }
    if(command==='restore' && version){
      const result=await request<{name:string}>('folder-restore',{original:version.path,digest:version.digest});
      done.value='已另存恢复副本「'+result.name+'」。';return;
    }
    if(command==='versions'){
      const result=await request<{versions:typeof versions.value;total:number}>('folder-versions',{offset:page});
      versionPage.value=page;versions.value=result.versions;versionTotal.value=result.total;history.value=true;return;
    }
    if(command==='batch'){
      const moves=batch.value.split(/\r?\n/).filter(s=>s.trim()).map(line=>{const parts=line.split('=>').map(s=>s.trim());if(parts.length!==2||!parts[0]||!parts[1])throw Error('每行填写 原路径 => 新路径');return {from:parts[0],to:parts[1]};});
      const result=await request<{count:number}>('folder-move',{moves});done.value='已移动 '+result.count+' 个文件。';batchOpen.value=false;batch.value='';offset.value=0;
    }
    if(command==='edit'){
      const office=/\.(docx|pptx|xlsx)$/i.test(file.value);
      const copy=await request<{name:string;count:number}>(office?'folder-office':'folder-edit',{path:file.value,find:find.value,replace:replacement.value,edit:{op:'replace',find:find.value,value:replacement.value}});
      done.value='已替换 '+copy.count+' 处，另存为「'+copy.name+'」。';
    }
    if(command==='move'||command==='undo'){
      await request('folder-'+command,{path:file.value,to:to.value});file.value='';offset.value=0;confirmUndo.value=false;
    }
    if(file.value){
      const page=await request<{text:string;more:boolean;media?:boolean}>('folder-read',{path:file.value,offset:offset.value});
      media.value=!!page.media;content.value=page.text;more.value=page.more;
    }else{
      const page=await request<{items:Entry[];total:number;undo:boolean}>('folder-list',{path:path.value,offset:offset.value});
      items.value=page.items;total.value=page.total;undoable.value=page.undo;
    }
  }catch(e){issue.value=String(e);}finally{busy.value=false;}
}
function open(entry:Entry){
  media.value=false;const next=join(entry.name);offset.value=0;content.value='';more.value=false;done.value='';find.value='';replacement.value='';
  if(entry.dir)path.value=next;else{file.value=next;to.value=next;}
  void run('load');
}
function back(){media.value=false;content.value='';done.value='';find.value='';replacement.value='';more.value=false;history.value=false;confirmUndo.value=false;if(file.value)file.value='';else path.value=path.value.split('/').slice(0,-1).join('/');offset.value=0;void run('load');}
function page(delta:number){offset.value+=delta*(file.value?6000:50);void run('load');}
onMounted(async()=>{void run('load');const pair=(await wireKeys(props.code)).pair;
  const id=localStorage.getItem('folder-job:'+pair+':'+props.room);
  if(id&&alive){job.value={job:id,state:'running'};void monitor(pair,props.room,id);}
});
onBeforeUnmount(()=>{alive=false;clearTimeout(timer);});
</script>
<template><section class="content-card assistant-folder"><h3>共享工作文件夹</h3>
  <p class="hint">{{location?.custom?'本会话指定的文件夹':'手机和电脑共用的文件夹'}}<br/><strong>{{location?.directory}}</strong></p>
  <div class="sync-actions"><button class="button" :disabled="busy" @click="run('bind',true)">选择电脑文件夹</button><button class="quiet" :disabled="busy" @click="run('bind',false)">恢复共用文件夹</button><button v-if="location?.legacy" class="quiet" :disabled="busy" @click="run('legacy')">取回旧版会话文件</button></div>
  <button class="quiet" @click="library=!library">{{library?'收起资料检索':'检索资料与保存笔记'}}</button>
  <div v-if="library" class="job-form"><label>搜索文件名、文本与代码正文<input v-model="keyword" maxlength="120" @keydown.enter.prevent="run('search')"/></label>
  <button class="button" :disabled="busy||!keyword.trim()" @click="run('search')">搜索当前目录和子目录</button>
  <template v-if="results"><small>{{results.hits.length}} 个匹配文件{{results.more?' · 搜索已达单次上限':''}}{{results.skipped?' · '+results.skipped+' 项未检索正文':''}}</small>
  <button class="detail-row" v-for="hit in results.hits" :key="hit.path" :disabled="busy" @click="selectHit(hit.path)">{{hit.path}} {{hit.line?' · 第 '+hit.line+' 行 · '+hit.text:''}}</button></template>
  <label>公开网页地址或检索词<input v-model="web" maxlength="2048"/></label>
  <div class="sync-actions"><button class="button" :disabled="busy||!web.trim()" @click="run('web-read')">阅读网页并保存来源</button><button class="quiet" :disabled="busy||!web.trim()" @click="run('web-search')">用 DeepSeek 检索来源</button></div>
  <label>笔记标题<input v-model="noteTitle" maxlength="80"/></label><label>正文<textarea v-model="noteBody" rows="3" maxlength="12000"/></label>
  <button class="button" :disabled="busy||!noteTitle.trim()||!noteBody.trim()" @click="run('note')">保存到工作文件夹</button></div>
  <WorkspaceWorkflow :key="room" :room="room" :code="code" :file="file"/>
  <div class="root-header">
    <button type="button" class="quiet root-toggle" :aria-expanded="rootOpen" @click="rootOpen=!rootOpen">{{rootOpen?'▾':'▸'}} <strong>{{current||'工作区根目录'}}</strong><small v-if="!file&&total"> · {{total}} 项</small></button>
    <button type="button" class="quiet" @click="rootOpen=!rootOpen">{{rootOpen?'收起':'展开'}}</button>
  </div>
  <template v-if="rootOpen">
  <div class="sync-actions"><button v-if="current" class="quiet" :disabled="busy" @click="back">返回上层</button><button class="quiet" :disabled="busy" @click="run('load')">刷新</button></div>
  <div class="sync-actions"><button class="quiet" :disabled="busy" @click="history?history=false:run('versions',false,undefined,0)">{{history?'收起快照':'历史快照'}}</button><button v-if="!file" class="quiet" :disabled="busy" @click="batchOpen=!batchOpen">批量移动或重命名</button></div>
  <button v-if="!media||!file" class="quiet" @click="analysisOpen=!analysisOpen">{{analysisOpen?'收起资料整理':'整理一份或多份资料'}}</button>
  <div v-if="analysisOpen" class="job-form"><label>工作区文件（每行一个相对路径，最多 12 份）<textarea v-model="analysisPaths" rows="3" :placeholder="file||'资料/名单.docx'"/></label>
    <label>整理要求<input v-model="question" maxlength="1000"/></label><button class="button" :disabled="busy||(!file&&!analysisPaths.trim())" @click="run('analysis')">开始整理</button></div>
  <div v-if="media&&file" class="job-form"><label>转写模型<input v-model="audioModel"/></label><button class="button" :disabled="busy||!audioModel.trim()" @click="run('transcribe')">发送此媒体给模型并转写</button></div>
  <small v-if="job" role="status">{{job.state==='done'?'已保存 '+job.name:job.state==='failed'?job.detail:'正在处理 · '+(job.done||0)+' / '+(job.total||'…')}} {{jobIssue}}</small>
  <div v-if="batchOpen"><label>每行填写 原路径 =&gt; 新路径<textarea v-model="batch" rows="4" placeholder="名单.txt => 资料/名单.txt"/></label><button class="button" :disabled="busy||!batch.trim()" @click="run('batch')">确认批量移动</button></div>
  <div v-if="history"><small v-if="!versions.length">还没有快照</small><div v-for="v in versions" :key="v.digest+v.path">{{v.path}} · {{new Date(v.at*1000).toLocaleString()}} <button class="quiet" :disabled="busy" @click="run('restore',false,v)">恢复为副本</button></div>
  <button v-if="versionPage" class="quiet" :disabled="busy" @click="run('versions',false,undefined,versionPage-40)">上一页快照</button><button v-if="versionPage+40<versionTotal" class="quiet" :disabled="busy" @click="run('versions',false,undefined,versionPage+40)">下一页快照</button></div>
  <template v-if="!file"><button v-for="entry in items" class="detail-row" :key="entry.name" :disabled="busy" @click="open(entry)">{{entry.dir?'▸ ':''}}{{entry.name}}</button><small v-if="!items.length&&!issue&&!busy">文件夹为空</small>
    <button v-if="undoable" class="quiet" :disabled="busy" @click="confirmUndo=!confirmUndo">撤回最近一次移动</button>
    <button v-if="confirmUndo" class="button" :disabled="busy" @click="run('undo')">确认恢复原路径</button>
  </template><template v-else><pre>{{content}}</pre><div class="sync-actions" v-if="/\.(docx|pptx|xlsx|pdf|png|jpe?g|txt|md|csv|tsv|log|json)$/i.test(file)"><button class="button" :disabled="busy" @click="run('open-desktop')">在电脑上打开文件</button><button v-if="done.includes('电脑确认')" class="quiet" @click="run('open-status')">查看打开结果</button></div><button class="quiet" :disabled="busy" @click="run('snapshot')">保存当前快照</button><template v-if="/\.(docx|xlsx|pptx|txt|md|csv)$/i.test(file)"><label>查找正文<input v-model="find" maxlength="120"/></label><label>替换为<input v-model="replacement" maxlength="240"/></label><button class="button" :disabled="busy||!find||find===replacement" @click="run('edit')">生成修订副本</button></template><label>新文件名或工作区相对路径<input v-model="to"/></label><button class="button" :disabled="busy||!to||to===file" @click="run('move')">确认移动或重命名</button></template>
  <div class="sync-actions"><button v-if="offset" class="quiet" :disabled="busy" @click="page(-1)">上一页</button><button v-if="file?more:offset+50<total" class="quiet" :disabled="busy" @click="page(1)">下一页</button></div>
  <small v-if="done" role="status">{{done}}</small><span v-if="issue" role="alert">{{issue}}</span>
  </template></section></template>
<style scoped>.assistant-folder{display:grid;gap:.65rem}.assistant-folder .root-header{display:flex;align-items:center;justify-content:space-between;gap:.5rem;padding-top:.25rem;border-top:1px solid var(--line)}.assistant-folder .root-toggle{display:inline-flex;align-items:center;gap:.35rem;padding-left:0;color:var(--ink)}.assistant-folder pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:18rem;overflow:auto}.assistant-folder .job-form{display:grid;gap:.5rem}.assistant-folder textarea,.assistant-folder input{width:100%}.assistant-folder .sync-actions{display:flex;flex-wrap:wrap;gap:.5rem}</style>
