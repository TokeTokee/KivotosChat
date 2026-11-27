<script setup lang="ts">
import {computed,ref} from 'vue';
import {readRolePack,type RoleEntry} from './rolePacks';
const p=defineProps<{worldId:string;worldName:string;save:(pack:string,entries:RoleEntry[],world:string)=>Promise<number>}>();
const file=ref<HTMLInputElement>(),pack=ref<Awaited<ReturnType<typeof readRolePack>>>(),busy=ref(false),status=ref(''),selection=ref<string[]>([]),query=ref(''),page=ref(0);
const filtered=computed(()=>pack.value?.entries.filter(r=>r.card.name.includes(query.value.trim()))??[]);
async function pick(e:Event){const input=e.target as HTMLInputElement,f=input.files?.[0];input.value='';if(!f)return;busy.value=true;status.value='正在读取角色包…';
try{pack.value=await readRolePack(f);selection.value=pack.value.entries.map(r=>r.id);query.value='';page.value=0;status.value='';}catch(err){status.value=String(err);}finally{busy.value=false;}}
async function save(){if(!pack.value)return;busy.value=true;try{const chosen=new Set(selection.value),n=await p.save(pack.value.id,pack.value.entries.filter(r=>chosen.has(r.id)),p.worldId);status.value='已加入 '+n+' 位角色，跳过 '+(chosen.size-n)+' 位已有角色';pack.value=undefined;}catch(err){status.value=String(err);}finally{busy.value=false;}}
</script>
<template><div><button class="button" :disabled="busy||!!pack" @click="file?.click()">批量导入角色</button><input hidden type="file" ref="file" accept=".zip" @change="pick"/>
<div v-if="pack" class="role-import-preview"><strong>{{pack.title}}</strong><small>加入「{{worldName}}」 · 同名角色保留原资料</small>
<input type="search" placeholder="搜索角色" v-model="query" @input="page=0"/><div><button class="button" @click="selection=pack.entries.map(r=>r.id)">全选</button> · <button class="button" @click="selection=[]">清空</button></div>
<label v-for="r in filtered.slice(page*8,page*8+8)" :key="r.id"><input type="checkbox" v-model="selection" :value="r.id"/><img :src="r.avatar" alt=""/>{{r.card.name}}</label>
<div v-if="filtered.length>8"><button class="button" :disabled="!page" @click="page--">上一页</button> {{page+1}} / {{Math.ceil(filtered.length/8)}} <button class="button" :disabled="(page+1)*8>=filtered.length" @click="page++">下一页</button></div>
<div><button class="button primary" :disabled="busy||!selection.length" @click="save">导入 {{selection.length}} 位</button> <button class="button" :disabled="busy" @click="pack=undefined">取消</button></div></div><small v-if="status" role="status">{{status}}</small></div></template>
<style scoped>.role-import-preview{display:grid;gap:7px;padding:8px 0;max-height:48vh;overflow:auto}.role-import-preview label{display:flex;gap:7px;align-items:center}.role-import-preview img{width:25px;height:25px;border-radius:50%;object-fit:cover}small{display:block}</style>
