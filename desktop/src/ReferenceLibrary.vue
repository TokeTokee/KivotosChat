<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { makeId, type World } from './model';
import { fileChars, passages, type ReferenceFile } from './referenceLibrary';
const props=defineProps<{world:World;roles:{id:string;name:string}[];document?:{name:string;text:string}}>();
const emit=defineEmits<{save:[files:ReferenceFile[]]}>();
const pick=ref<HTMLInputElement>(),query=ref(''),error=ref('');
const hits=computed(()=>passages(props.world.library??[],query.value.slice(0,300)));
function collect(){
  const doc=props.document,files=props.world.library??[];
  if(!doc)return;
  if(!doc.text.trim()||doc.text.length>fileChars||files.length>=32||files.reduce((n,f)=>n+f.text.length,0)+doc.text.length>1000000){
    error.value='当前文件为空或超过资料库容量。';return;
  }
  emit('save',[...files,{id:makeId(),name:doc.name.slice(0,120),text:doc.text,enabled:false}]);error.value='';
}
watch(()=>props.world.id,()=>{query.value='';error.value='';});
async function add(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0],target=props.world.id;
  input.value=''; if(!file)return;
  try{
    if(!/\.(txt|md|csv|tsv|json|log)$/i.test(file.name)||file.size>512000)throw new Error('支持 500 KiB 以内的 UTF-8 文本。');
    const text=new TextDecoder('utf-8',{fatal:true}).decode(await file.arrayBuffer());
    if(target!==props.world.id)return;
    if(!text.trim()||text.includes('\0')||text.length>fileChars)throw new Error('正文为空、非文本或超过 128000 字。');
    const files=props.world.library??[];
    if(files.length>=32||files.reduce((n,f)=>n+f.text.length,0)+text.length>1000000)throw new Error('当前世界线最多保存 32 份、合计 100 万字。');
    emit('save',[...files,{id:makeId(),name:file.name.slice(0,120),text,enabled:false}]);error.value='';
  }catch(e){if(target===props.world.id)error.value=String(e);}
}
</script>
<template><section class="content-card"><div class="section-heading"><h3>资料库</h3>
  <button class="quiet" @click="pick?.click()">导入文本</button><input type="file" hidden ref="pick" accept=".txt,.md,.csv,.tsv,.json,.log" @change="add"></div>
  <p v-if="error" role="alert">{{error}}</p>
  <div v-for="file in world.library" :key="file.id" class="section-heading">
    <select aria-label="允许引用的会话" :value="file.role??''" @change="emit('save',world.library!.map(f=>f.id===file.id?{...f,role:($event.target as HTMLSelectElement).value}:f))"><option value="">本世界线全部会话</option><option v-for="r in roles" :key="r.id" :value="r.id">{{r.name}}</option></select>
    <label class="toggle-line"><input type="checkbox" :checked="file.enabled" @change="emit('save',world.library!.map(f=>f===file?{...f,enabled:!f.enabled}:f))">{{file.name}} · 允许聊天引用</label>
    <button class="quiet" @click="emit('save',world.library!.filter(f=>f.id!==file.id))">移除</button>
  </div>
  <template v-if="world.library?.length"><label class="search"><input v-model="query" placeholder="试查已启用的资料" maxlength="300"></label>
    <p v-if="query.trim()&&!hits.length" class="hint">没有匹配段落。</p>
    <details v-for="row in hits" :key="row.file+':'+row.start"><summary>{{row.name}} · 第 {{row.start+1}} 字符</summary><p class="multiline">{{row.text}}</p></details>
  </template>
  <button v-if="document" class="quiet" @click="collect">收录当前文件</button>
</section></template>
