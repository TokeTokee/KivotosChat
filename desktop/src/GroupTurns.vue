<script setup lang="ts">
import { ref, onBeforeUnmount, watch, nextTick } from 'vue';
const props=defineProps<{canRun:boolean; job?:string; draft:string; delivered:number; run:()=>Promise<boolean>; cancel:(job:string)=>void}>();
const rounds=ref(2), remaining=ref(0), running=ref(false);
let version=0,owned:string|undefined;
let startedCount:number|undefined;
function pause(){
  version++;running.value=false;
  if(startedCount!==undefined && props.delivered>startedCount)remaining.value=Math.max(0,remaining.value-1);
  startedCount=undefined;
  if(owned)props.cancel(owned);
  owned=undefined;
}
function stop(){pause();remaining.value=0;}
async function start(){
  if(running.value || props.job || props.draft.trim() || !props.canRun)return;
  if(!remaining.value)remaining.value=rounds.value;
  const token=++version;
  running.value=true;
  try {
    while(remaining.value>0 && version===token){
      if(props.draft.trim() || !props.canRun)break;
      startedCount=props.delivered;
      const done=props.run();
      await nextTick();
      if(version!==token)return;
      owned=props.job;
      if(!await done || version!==token)break;
      owned=undefined;startedCount=undefined;remaining.value--;
      if(remaining.value)await new Promise(resolve=>setTimeout(resolve,900));
    }
  }finally{if(token===version){running.value=false;owned=undefined;startedCount=undefined;}}
}
watch(()=>props.draft, value=>{if(value.trim() && remaining.value)stop();});
onBeforeUnmount(stop);
defineExpose({stop});
</script>
<template>
  <details><summary>群聊接话<template v-if="remaining"> · {{running?'进行中':'已暂停'}} {{remaining}} 轮</template></summary>
    <div class="history-filters">
      <label>轮数 <select aria-label="自由接话轮数" v-model.number="rounds" :disabled="!!remaining">
        <option v-for="n in 6" :key="n" :value="n">{{n}}</option></select></label>
      <button v-if="running" class="quiet" @click="pause">暂停接话</button>
      <button v-else class="quiet" :disabled="!canRun||!!job||!!draft.trim()" @click="start">{{remaining?'继续接话':'开始接话'}}</button>
      <button v-if="remaining" class="quiet" @click="stop">结束</button>
    </div>
  </details>
</template>
