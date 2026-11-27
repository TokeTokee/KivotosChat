<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue';
import {bound,portrait as presetPortrait} from './stageLibrary';
import {photoData} from './chatImages';
import type {Role} from './model';

const props=defineProps<{name:string;role?:Role;mood:string;speaking:boolean;ensemble:boolean;motion?:string;turn?:string}>();
const body=ref<HTMLElement>();
let movement:Animation|undefined;
watch([()=>props.turn,()=>props.speaking,body],()=>{
  movement?.cancel();
  if(!body.value||!props.speaking||matchMedia('(prefers-reduced-motion: reduce)').matches)return;
  const frames:Record<string,string[]>={left:['0 0','-6% 0'],right:['0 0','6% 0'],hop:['0 0','0 -3.5%','0 0'],nod:['0 0','0 1.6%','0 0']};
  const cue=props.motion && frames[props.motion];
  if(cue)movement=body.value.animate(cue.map(translate=>({translate})),{duration:420,easing:'ease-in-out',fill:'forwards'});
},{flush:'post',immediate:true});
onBeforeUnmount(()=>movement?.cancel());
const portrait=ref('');
const preset=computed(()=>presetPortrait(props.role,props.mood));
const framing=computed(()=>{
  const preset=bound(props.role),outfit=preset?.outfits[props.role?.stageOutfit??0]??preset?.outfits[0];
  const x=!portrait.value && Number.isFinite(outfit?.focusX)?outfit!.focusX!:.5;
  const y=!portrait.value && Number.isFinite(outfit?.focusY)?outfit!.focusY!:.18;
  return {transform:'translate('+(-Math.min(.92,Math.max(.08,x))*100)+'%,'+(-Math.min(.39,Math.max(.08,y))*100)+'%)'};
});
const imageId=computed(()=>props.role?.stagePortraits?.[props.mood] || (!preset.value&&props.role?.stagePortraits?.calm) || '');
watch(imageId,async (id,_,cleanup)=>{
  let current=true;
  cleanup(()=>{current=false;});
  portrait.value='';
  if(id){
    const data=await photoData(id).catch(()=>'');
    if(current)portrait.value=data;
  }
},{immediate:true});
</script>
<template>
<div ref="body" class="actor" :class="{listening:!speaking}" :data-mood="mood">
  <img v-if="portrait||preset" class="figure" :style="framing" :src="portrait||preset" :alt="name"/>
  <span v-else class="medallion"><img v-if="role?.avatar" :src="role.avatar" :alt="name"/><template v-else>{{name.slice(0,1)}}</template></span>
  <span v-if="ensemble" class="caption">{{name}}</span>
</div>
</template>
<style scoped>
.actor{position:relative;flex:1;min-width:0;height:100%;display:grid;place-items:center;transition:opacity .24s ease,filter .24s ease,scale .24s ease}
.actor:not(.listening){z-index:1}.actor.listening{filter:brightness(.76) saturate(.83);scale:.96}
.figure{position:absolute;left:50%;top:30.5%;width:auto;max-width:none;height:162%;transform:translateX(-50%);object-fit:contain;object-position:center top;filter:drop-shadow(0 8px 12px #17223655)}
.medallion{display:grid;place-items:center;width:min(74%,92px);aspect-ratio:1;border:3px solid white;border-radius:50%;background:#c8deec;color:#28445a;font-size:39px;overflow:hidden;box-shadow:0 5px 22px #10213838}
.medallion img{width:100%;height:100%;object-fit:cover}
.caption{position:absolute;bottom:9px;left:50%;transform:translateX(-50%);max-width:90%;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;border-radius:14px;padding:3px 10px;background:#132d4ce6;color:#fff;font-size:12px}
.actor:not(.listening)[data-mood=surprised]{animation:pop .4s ease-out}
@keyframes enter{from{transform:translateY(5px)}to{transform:none}}@keyframes pop{50%{transform:translateY(-5px)}}
@media(prefers-reduced-motion:reduce){.actor{animation:none!important}}
</style>
