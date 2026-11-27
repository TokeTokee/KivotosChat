<script setup lang="ts">
import { ref,watch,nextTick,computed } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { reportBlocks,slideReport,wordReport } from './officeExport';
import { useFileActivity } from './fileActivity';
import type {Provider} from './model';
const body=ref('');
const props=defineProps<{provider?:Provider;content?:{title:string;text:string;kind?:string}}>(), emit=defineEmits<{close:[]}>();
const record=useFileActivity(),box=ref<HTMLDialogElement>(),kind=ref('docx'),busy=ref(false),error=ref(''),chart=ref(false),title=ref('');
const chosen=ref<number[]>([]),names=ref<string[]>([]);
const tables=computed(()=>{
  const items:{name:string;rows:string[][]}[]=[];
  try{
    let heading='';
    for(const b of reportBlocks(body.value)){
      if(b.type==='heading')heading=b.text;
      else if(b.type==='table')items.push({name:heading||'表格 '+(items.length+1),rows:b.rows});
    }
  }catch{return [];}
  return items;
});
watch(()=>props.content,async value=>{
  body.value=value?.text??'';error.value='';title.value=value?.title.slice(0,100)??'';kind.value=value?.kind??'docx';chart.value=false;
  names.value=tables.value.map(t=>t.name);chosen.value=tables.value.slice(0,20).map((_,i)=>i);
  await nextTick();if(value&&!box.value?.open)box.value?.showModal();if(!value&&box.value?.open)box.value.close();
},{immediate:true});
watch(tables,items=>{names.value=items.map(t=>t.name);chosen.value=items.slice(0,20).map((_,i)=>i);});
async function prepare(){
  const p=props.provider,origin=props.content;if(!p||!origin||busy.value)return;
  busy.value=true;error.value='';
  try{
    const answer=await invoke<string>('generate_reply',{id:p.id,base:p.base,model:p.model,messages:[
      {role:'system',content:'你是文件助手。根据要求整理可直接交付的 Markdown 正文，Excel 数据用有标题的 Markdown 表格。保留原数字，缺少事实时留空。'},
      {role:'user',content:JSON.stringify({要求:title.value,参考:body.value.slice(-24000),格式:kind.value})}]});
    if(props.content===origin&&answer.trim())body.value=answer;
  }catch(e){error.value=String(e);}finally{busy.value=false;}
}
async function save(){
  if(!props.content||busy.value||!title.value.trim())return;
  busy.value=true;error.value='';
  try{
    let saved=false;
    if(kind.value==='xlsx'){
      const selected=tables.value.flatMap((t,i)=>chosen.value.includes(i)?[{name:names.value[i]??'',rows:t.rows}]:[]);
      if(!selected.length||selected.length>20)throw Error('可为一份工作簿选择 1–20 张表。');
      saved=await invoke<boolean>('save_local_spreadsheet',{tables:selected,title:title.value,chart:chart.value});
    }
    else{const encoded=kind.value==='docx'?await wordReport(title.value,body.value):await slideReport(title.value,body.value,chart.value);
      saved=await invoke<boolean>('save_office_delivery',{kind:kind.value,title:title.value,encoded});}
    if(saved){record('导出 '+kind.value.toUpperCase(),title.value);emit('close');}
  }catch(e){error.value=String(e);}finally{busy.value=false;}
}
</script>
<template><dialog ref="box" class="dialog" aria-label="导出 Office 副本" @cancel.prevent="!busy&&emit('close')">
  <form class="dialog-content office-form" @submit.prevent="save"><header><h3>导出 Office 副本</h3><button type="button" class="icon" aria-label="关闭" :disabled="busy" @click="emit('close')">×</button></header><div class="form-grid">
    <label>标题 <input v-model="title" maxlength="100"></label>
    <label>格式 <select v-model="kind"><option value="docx">Word 文档</option><option value="pptx">PowerPoint 演示文稿</option><option value="xlsx">Excel 表格</option></select></label></div>
    <label>文档正文<textarea v-model="body" rows="6" :disabled="busy"/></label>
    
    <small v-if="kind==='xlsx'&&!tables.length">可粘贴 Markdown 表格，或让模型按要求生成。</small>
    <fieldset v-if="kind==='xlsx'"><legend>工作表 · 已选 {{chosen.length}} / {{tables.length}}</legend>
      <div v-for="(table,i) in tables" :key="i" class="files-filters">
        <label><input type="checkbox" v-model="chosen" :value="i">{{table.rows[0]?.join(' / ')}}</label>
        <input v-if="chosen.includes(i)" v-model="names[i]" maxlength="120" :aria-label="'第 '+(i+1)+' 张工作表名称'" placeholder="工作表名称">
      </div></fieldset>
    <label v-if="kind!=='docx'&&tables.length"><input type="checkbox" v-model="chart">为分类和数值列生成图表</label>
    <p class="inline-error" role="alert" v-if="error">{{error}}</p><footer class="office-footer"><button v-if="provider" type="button" class="quiet prepare" :disabled="busy" @click="prepare">{{busy?'处理中…':'用当前模型整理正文'}}</button><button class="button" type="button" :disabled="busy" @click="emit('close')">取消</button><button class="button primary" :disabled="busy||!title.trim()||kind==='xlsx'&&(!chosen.length||chosen.length>20)">另存副本</button></footer>
  </form></dialog></template>
