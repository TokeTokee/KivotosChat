<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {wireKeys} from './deviceSync';
import {operations} from './workspaceOffice';
const props=defineProps<{room:string;code:string;file:string}>();
type Step=Record<string,unknown>&{op:string};
type Status={job:string;state:string;done:number;total:number;name?:string;detail?:string;path?:string};
const stage=ref<Step[]>([]),kind=ref('snapshot'),office=ref('replace'),arg=ref(''),value=ref(''),format=ref('docx');
const open=ref(false),busy=ref(false),issue=ref(''),tasks=ref<Status[]>([]),advanced=ref(''),showExtra=ref(false);
const options:Record<string,string>={snapshot:'保存快照',edit:'替换文本',office:'编辑 Office 文档',documentTool:'Office 文档工具',analysis:'分析正文',transcribe:'转写音视频',skill:'应用文档技能（Markdown）',export:'导出文件'};
const nativeTools:Record<string,string>={"pdf":"导出正文 PDF","outline": "文档大纲", "annotated": "带标注的正文", "stats": "文档统计", "issues": "排版问题", "validate": "校验格式", "forms": "查看表单", "table": "Word 插入表格", "sheet": "Excel 添加工作表", "slide": "PowerPoint 添加幻灯片"};
const tool=ref('outline'),rows=ref(3),cols=ref(3);
const states:Record<string,string>={running:'运行中',pausing:'本步骤完成后暂停',paused:'已暂停',failed:'待重试',done:'已完成',ready:'待运行'};
const template=ref(''),templateTitle=ref(''),showTemplate=ref(false);
async function exchange(save:boolean){
  if(busy.value)return;busy.value=true;issue.value='';
  try{
    if(save){const item=await request('folder-flow-save-template',{steps:stage.value,title:templateTitle.value}) as {path:string};template.value=item.path;}
    else{const item=await request('folder-flow-load-template',{template:template.value.trim()}) as {steps:Step[]};stage.value=item.steps;}
  }catch(e){issue.value=String(e);}finally{busy.value=false;}
}
const fields=computed(()=>kind.value==='edit'||kind.value==='office'&&['replace','section','align','cell','formula'].includes(office.value));
function add(){
  issue.value='';
  try{
    const op=kind.value;let s:Step={op};
    if(op==='office'){
      const extra=advanced.value.trim()?JSON.parse(advanced.value):{};
      s.edit={op:office.value,value:value.value,find:arg.value,align:value.value||'center',cell:arg.value||'A1',...extra};
    }else if(op==='edit'){if(!arg.value)throw Error('请填写查找内容');s={op,find:arg.value,replace:value.value};}
    else if(op==='skill'){if(!arg.value.trim())throw Error('请填写工作区中的技能文件路径');s.skillPath=arg.value.trim();s.question=value.value||'按所选技能整理这份文件';}
    else if(op==='documentTool'){s.tool=tool.value;if(tool.value==='sheet')s.value=value.value.trim();if(tool.value==='table'){s.rows=rows.value;s.cols=cols.value;}}
    else if(op==='analysis')s.question=value.value||'整理重点并标明来源';
    else if(op==='transcribe')s.model=value.value||'whisper-1';
    else if(op==='export')s.format=format.value;
    if(stage.value.length>=24)throw Error('每次最多 24 步');
    stage.value.push(s);arg.value='';value.value='';advanced.value='';
  }catch(e){issue.value=String(e);}
}
let timer:ReturnType<typeof setTimeout>|undefined,alive=true;
async function request(action:string,args:Record<string,unknown>={}){
  const {pair}=await wireKeys(props.code);return invoke('sync_workspace_files',{pair,query:{action,room:props.room,...args}});
}
async function refresh(){
  clearTimeout(timer);if(!alive)return;
  try{const list=(await request('folder-flow-list') as {tasks:Status[]}).tasks;if(!alive)return;tasks.value=list;}catch(e){if(alive)issue.value=String(e);}
  if(alive&&tasks.value.some(s=>s.state==='running'||s.state==='pausing'))timer=setTimeout(refresh,1400);
}
async function reuse(id:string){try{const result=await request('folder-flow-plan',{job:id}) as {steps:Step[]};stage.value=result.steps;}catch(e){issue.value=String(e);}}
async function action(name:string,args:Record<string,unknown>){
  if(busy.value)return;busy.value=true;issue.value='';
  try{await request(name,args);await refresh();}catch(e){issue.value=String(e);}finally{busy.value=false;}
}
function title(s:Step){return s.op==='documentTool'?nativeTools[String(s.tool)]:s.op==='office'?operations[String((s.edit as Record<string,unknown>).op)]:options[s.op];}
onMounted(refresh);onBeforeUnmount(()=>{alive=false;clearTimeout(timer);});
</script>
<template><section class="flow"><button class="quiet" type="button" @click="open=!open">{{open?'收起文件流程':'文件流程与任务进度'}}</button>
<template v-if="open"><button class="quiet" @click="showTemplate=!showTemplate">工作区流程插件</button>
<div v-if="showTemplate" class="task"><label>流程插件路径<input v-model="template" placeholder="资料核对.flow.json"/></label><button class="button" :disabled="busy||!template.trim()" @click="exchange(false)">载入并预览步骤</button>
<label>保存当前步骤为插件<input v-model="templateTitle" maxlength="60"/></label><button class="button" :disabled="busy||!templateTitle.trim()||!stage.length" @click="exchange(true)">保存流程插件</button></div>
<p class="hint" v-if="!file">先选一份工作区文件，再为它安排处理步骤。</p>
<template v-else><strong>起始文件 · {{file}}</strong><label>添加步骤<select v-model="kind"><option v-for="(label,key) in options" :key="key" :value="key">{{label}}</option></select></label>
<label v-if="kind==='office'">编辑方式<select v-model="office"><option v-for="(label,key) in operations" :key="key" :value="key">{{label}}</option></select></label>
<template v-if="kind==='documentTool'"><label>文档操作<select v-model="tool"><option v-for="(label,key) in nativeTools" :key="key" :value="key">{{label}}</option></select></label>
<label v-if="tool==='sheet'">工作表名称<input v-model="value" maxlength="31"/></label>
<template v-if="tool==='table'"><label>行数<input type="number" min="1" max="150" v-model.number="rows"/></label><label>列数<input type="number" min="1" max="40" v-model.number="cols"/></label></template></template>
<label v-if="fields||kind==='skill'">{{kind==='skill'?'工作区技能路径（如 技能/校对/SKILL.md）':['cell','formula'].includes(office)&&kind==='office'?'单元格地址':office==='section'&&kind==='office'?'章节标题':'查找内容'}}<input v-model="arg"/></label>
<label v-if="!['snapshot','export','documentTool'].includes(kind)">{{kind==='transcribe'?'转写模型':kind==='analysis'?'整理要求':'新内容或参数'}}<input v-model="value" :placeholder="kind==='transcribe'?'whisper-1':kind==='analysis'?'整理重点并标明来源':''"/></label>
<label v-if="kind==='export'">文件格式<select v-model="format"><option v-for="f in ['docx','xlsx','txt','md','csv']" :key="f">{{f}}</option></select></label>
<template v-if="kind==='office'"><button class="quiet" @click="showExtra=!showExtra">更多编辑参数</button><label v-if="showExtra">工作表、图表或排版参数（JSON）<textarea v-model="advanced" placeholder='{"part":"Sheet1","series":1,"point":2,"recalc":true}'/></label></template>
<button class="button" @click="add">加入该步骤</button>
<ol><li v-for="(s,i) in stage" :key="i">{{title(s)}} <button class="quiet" v-if="i" @click="stage.splice(i-1,0,stage.splice(i,1)[0]!)">上移</button><button class="quiet" @click="stage.splice(i,1)">移除</button></li></ol>
<button class="button primary" :disabled="busy||!stage.length" @click="action('folder-flow',{path:file,steps:stage})">开始流程</button></template>
<div v-for="t in tasks" :key="t.job" class="task"><strong>{{t.name||t.path}}</strong><progress :value="t.done" :max="t.total"/><small>{{states[t.state]||t.state}} · {{t.done}} / {{t.total}} {{t.detail}}</small>
<button v-if="file" class="quiet" @click="reuse(t.job)">套用这些步骤</button>
<button v-if="t.state==='running'" class="quiet" :disabled="busy" @click="action('folder-flow-pause',{job:t.job})">暂停</button>
<button v-if="['paused','failed','ready'].includes(t.state)" class="quiet" :disabled="busy" @click="action('folder-flow-resume',{job:t.job})">继续流程</button></div>
<button class="quiet" @click="refresh">刷新流程记录</button><small v-if="issue" role="alert">{{issue}}</small></template></section></template>
<style scoped>.flow,.flow label,.task{display:grid;gap:.4rem}.flow{padding:.7rem;border:1px solid var(--border,#dce4ef);border-radius:.65rem}.flow select,.flow input,.flow textarea{width:100%}.flow button{justify-self:start}.task{padding-block:.5rem}.task progress{width:100%}</style>
