<script setup lang="ts">
import {ref,onBeforeUnmount} from 'vue';
import {pickPack,finishPack} from './stageLibrary';
const preview=ref<Awaited<ReturnType<typeof pickPack>>>(),busy=ref(false),status=ref('');
let closed=false;
async function pick(){
  busy.value=true;status.value='正在读取素材包…';
  try{const value=await pickPack();if(closed&&value){await finishPack(value,false);return;}preview.value=value;status.value='';}
  catch(e){status.value=String(e);}finally{busy.value=false;}
}
async function finish(save:boolean){
  const item=preview.value;if(!item)return;
  busy.value=true;try{await finishPack(item,save);preview.value=undefined;status.value=save?'已导入「'+item.lib.manifest.title+'」':'';}
  catch(e){status.value=String(e);}finally{busy.value=false;}
}
onBeforeUnmount(()=>{closed=true;if(preview.value&&!busy.value)void finish(false);});
</script>
<template><div class="archive-import"><button class="button" :disabled="busy||!!preview" @click="pick">导入演出素材包</button>
<div v-if="preview" class="archive-preview"><strong>{{preview.lib.manifest.title}}</strong><span>{{preview.lib.manifest.characters.length}} 个角色预设 · {{preview.lib.manifest.shared.length}} 项通用素材</span>
<small>同编号的素材包会更新，已绑定的角色沿用原编号。</small><div><button class="button primary" :disabled="busy" @click="finish(true)">确认导入</button> <button class="button" :disabled="busy" @click="finish(false)">取消</button></div></div>
<small v-if="status" role="status">{{status}}</small></div></template>
<style scoped>.archive-import,.archive-preview{display:grid;gap:8px;justify-items:start}.archive-preview{padding:10px;border-radius:10px;background:var(--panel,#fff)}</style>
