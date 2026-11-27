<script setup lang="ts">
import {ref,onMounted} from 'vue';
import {invoke} from '@tauri-apps/api/core';
const props=defineProps<{readonlyView?:boolean}>();
type Entry={label:string;body:string;truncated:boolean};
const sent=ref(true),ids=ref<string[]>([]),selected=ref(''),entry=ref<Entry>(),notice=ref('');
let version=0;
function time(id:string){return new Date(Number(id.slice(0,16))).toLocaleString();}
async function refresh(direction=sent.value,clear=false){
  const token=++version;
  sent.value=direction;selected.value='';entry.value=undefined;notice.value='';
  ids.value=[];
  try{
    const result=await invoke<string[]>('raw_history',{sent:direction,id:null,clear});
    if(token===version)ids.value=result;
  }catch(e){if(token===version)notice.value=String(e)}
}
async function show(id:string){
  const token=++version;
  entry.value=undefined;notice.value='';
  if(selected.value===id){selected.value='';return;}
  selected.value=id;
  try{
    const result=await invoke<Entry>('raw_history',{sent:sent.value,id,clear:false});
    if(token===version)entry.value=result;
  }catch(e){if(token===version)notice.value=String(e)}
}
async function copy(){if(entry.value)try{await navigator.clipboard.writeText(entry.value.body);notice.value='已复制正文'}catch{notice.value='可以选中正文复制'}}
onMounted(()=>{void refresh()});
</script>
<template>
  <details open @toggle="!readonlyView && ($event.currentTarget as HTMLDetailsElement).open && refresh()">
    <summary class="detail-row">最终发送与接收 RAW</summary>
    <p class="hint">请求和回复各保留最近 12 条，每条最多 128 KB，仅保存在这台设备。</p>
    <div class="theme-buttons">
      <button class="button" :class="{primary:sent}" :aria-pressed="sent" @click="refresh(true)">发送的请求</button>
      <button class="button" :class="{primary:!sent}" :aria-pressed="!sent" @click="refresh(false)">收到的回复</button>
      <button class="quiet" @click="refresh()">刷新</button>
      <button v-if="!readonlyView" class="quiet" :disabled="!ids.length" @click="refresh(sent,true)">清空此栏</button>
    </div>
    <p v-if="!ids.length" class="hint">此栏暂无记录。发送模型请求后可刷新查看。</p>
    <div v-for="id in ids" :key="id">
      <button class="detail-row" :aria-expanded="selected===id" @click="show(id)">{{time(id)}} · #{{Number(id.slice(17))}}</button>
      <template v-if="selected===id && entry">
        <p>{{entry.label}} <button class="quiet" @click="copy">复制正文</button></p>
        <pre>{{entry.body}}</pre><small v-if="entry.truncated">已达到单条记录上限，显示开头部分。</small>
      </template>
    </div>
    <p role="status">{{notice}}</p>
  </details>
</template>
<style scoped>
summary{cursor:pointer}pre{white-space:pre-wrap;overflow-wrap:anywhere;user-select:text;max-height:52vh;overflow:auto;font-size:.88rem}
</style>
