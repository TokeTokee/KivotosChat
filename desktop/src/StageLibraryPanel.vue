<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {presets,media,bound,portrait,design,setDesign,type Media} from './stageLibrary';
import StagePackImport from './StagePackImport.vue';
import {storePhoto} from './chatImages';
import type {Role} from './model';
const p=defineProps<{role:Role;room:Role;place:string;save:()=>Promise<void>}>();
const error=ref(''),pending=ref(false),background=ref<HTMLInputElement>();
const key=ref(''),outfit=ref(0),mood=ref('calm');
const choices=computed(()=>presets.value.find(c=>c.key===key.value)??(!key.value?bound({...p.role,stagePreset:''}):undefined));
const sample=computed(()=>portrait({...p.role,stagePreset:key.value,stageOutfit:outfit.value},mood.value));
watch(()=>[p.role.id,p.role.stagePreset,p.role.stageOutfit],()=>{key.value=p.role.stagePreset??'';outfit.value=p.role.stageOutfit??0;},{immediate:true});
const labels={background:'地点背景',music:'背景音乐',sound:'换幕音效'} as const;
const kinds=Object.keys(labels) as Media['kind'][];
async function bind(){const r=p.role,old=[r.stagePreset,r.stageOutfit] as const;pending.value=true;error.value='';
 try{r.stagePreset=key.value;r.stageOutfit=outfit.value;await p.save();}catch(e){[r.stagePreset,r.stageOutfit]=old;error.value=String(e);}finally{pending.value=false;}}
async function custom(e:Event){const input=e.target as HTMLInputElement,f=input.files?.[0];input.value='';if(!f)return;const room=p.room.id,place=p.place;try{const id=await storePhoto(f);setDesign(room,place,'background','photo:'+id);}catch(err){error.value=String(err);}}

</script>
<template><section class="stage-library">
<header><strong>演出素材库</strong><StagePackImport/></header>
<div class="binding"><img v-if="sample" :src="sample" alt="预设预览"/><div><label>{{role.name}} 的角色预设<select v-model="key" @change="outfit=0"><option value="">按角色名匹配</option><option value="-">解除绑定</option><option v-for="c in presets" :key="c.key" :value="c.key">{{c.name}}</option></select></label>
<label v-if="choices">造型<select v-model="outfit"><option v-for="(o,i) in choices.outfits" :value="i" :key="i">{{o.name}}</option></select></label><label v-if="choices">表情预览<select v-model="mood"><option value="calm">平静</option><option value="bright">愉快</option><option value="thoughtful">沉思</option><option value="surprised">惊讶</option></select></label>
<button class="button" :disabled="pending" @click="bind">应用到角色</button></div></div>
<strong>通用素材</strong><small>{{place}}</small><div class="tracks"><label v-for="k in kinds" :key="k">{{labels[k]}}<select :value="design(room.id,place,k)" @change="setDesign(room.id,place,k,($event.target as HTMLSelectElement).value)"><option value="">{{k==='background'?'跟随地点':'关闭'}}</option><option v-if="k==='background'&&design(room.id,place,k).startsWith('photo:')" :value="design(room.id,place,k)">自定义图片</option><option v-for="a in media.filter(a=>a.kind===k)" :value="a.key" :key="a.key">{{a.name}}</option></select></label></div>
<button class="button" @click="background?.click()">为此地点选择图片</button><input hidden ref="background" type="file" accept="image/*" @change="custom"/><p v-if="error" role="alert">{{error}}</p></section></template>
<style scoped>.stage-library{margin:4px 16px 12px;padding:14px 16px;background:var(--surface);border-radius:14px;color:var(--ink)}.stage-library header,.binding,.tracks,.preview{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.stage-library header{justify-content:space-between}.binding{padding:10px 0;margin-bottom:8px;border-bottom:1px solid #cbd9df}.binding div,.tracks{display:flex;gap:9px;flex-wrap:wrap}.binding img,.preview img{height:82px;width:82px;object-fit:contain;background:#dce7ec;border-radius:8px}.stage-library label{display:grid;gap:3px;font-size:12px}.stage-library select{max-width:170px;padding:5px;border:1px solid #acbdc7;border-radius:7px}.stage-library small{margin-left:8px}.tracks{margin:8px 0}</style>