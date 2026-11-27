<script setup lang="ts">
import {computed,nextTick,ref,watch} from 'vue';
import {AtSign,ChevronDown,Search,Check} from '@lucide/vue';
import Avatar from './Avatar.vue';
import type {Role} from './model';
type Person = Pick<Role, 'id' | 'name'> & Partial<Pick<Role, 'avatar' | 'tone'>>;
const p=defineProps<{people:Person[];label:string;value?:string;mention?:boolean}>();
const emit=defineEmits<{pick:[person:Person]}>();
const root=ref<HTMLElement>(),field=ref<HTMLInputElement>(),trigger=ref<HTMLButtonElement>();
const open=ref(false),query=ref('');
const current=computed(()=>p.people.find(r=>r.id===p.value));
const results=computed(()=>p.people.filter(r=>r.name.toLocaleLowerCase().includes(query.value.trim().toLocaleLowerCase())));
function close(focus=false){open.value=false;if(focus)trigger.value?.focus();}
watch(open,(active,_,cleanup)=>{
 if(!active)return;
 query.value='';void nextTick(()=>field.value?.focus());
 const outside=(e:PointerEvent)=>{if(!root.value?.contains(e.target as Node))close();};
 document.addEventListener('pointerdown',outside);cleanup(()=>document.removeEventListener('pointerdown',outside));
});
function pick(person:Person){close(true);emit('pick',person);}
</script>
<template><div ref="root" class="actor-picker" :class="{mention}" @keydown.esc.stop.prevent="close(true)" @focusout="e=>{if(e.relatedTarget && !root?.contains(e.relatedTarget as Node))close()}">
<button ref="trigger" type="button" class="trigger" :aria-label="label" :aria-expanded="open" @click="open=!open">
<Avatar v-if="current" :name="current.name" :src="current.avatar" size="small"/><AtSign v-else-if="mention" :size="17"/><span>{{current?.name||label}}</span><ChevronDown :size="15"/></button>
<div v-if="open" class="people"><label><Search :size="15"/><input ref="field" type="search" v-model="query" placeholder="搜索名字" aria-label="搜索角色" @keydown.enter.prevent="results.length===1 && pick(results[0]!)"/></label>
<div class="choices"><button type="button" v-for="r in results" :key="r.id" @click="pick(r)"><Avatar :name="r.name" :src="r.avatar" :tone="r.tone" size="small"/><span>{{r.name}}</span><Check v-if="r.id===value" :size="16"/></button><small v-if="!results.length">没有匹配的角色</small></div></div></div></template>
<style scoped>
.actor-picker{position:relative;display:inline-block;color:var(--ink,inherit)}.trigger,.choices button{display:flex;align-items:center;gap:8px;color:inherit;font:inherit;cursor:pointer}.trigger{padding:6px 10px;border:1px solid var(--line,#ccd7e3);border-radius:10px;background:var(--surface,#fff)}.trigger span{flex:1;text-align:left}.people{position:absolute;left:0;top:calc(100% + 4px);z-index:32;width:min(250px,66vw);background:var(--surface,#fff);border:1px solid var(--line,#ccd7e3);border-radius:12px;box-shadow:0 8px 25px #15284224;padding:8px}.mention .people{inset:auto 0 calc(100% + 4px) auto}.people label{display:flex;align-items:center;gap:7px;padding:5px}.people input{min-width:0;width:100%;background:transparent;color:inherit;font:inherit;border:0}.choices{max-height:230px;overflow:auto}.choices button{width:100%;border:0;border-radius:8px;padding:7px;background:transparent;text-align:left}.choices button:hover,.choices button:focus-visible{background:var(--blue-soft,#e8eef8)}.choices button>span:nth-child(2){flex:1}.choices small{display:block;padding:8px}
</style>
