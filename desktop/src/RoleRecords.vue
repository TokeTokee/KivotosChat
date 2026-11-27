<script setup lang="ts">
import {computed,ref} from 'vue';
import Avatar from './Avatar.vue';
import {type Role,type Workspace} from './model';
import {roleRecordCard} from './roleRecord';
const props=defineProps<{workspace:Workspace}>();
defineEmits<{export:[role:Role];open:[role:Role];copy:[text:string]}>();
const query=ref(''),opened=ref('');
const world=(r:Role)=>props.workspace.worlds.find(w=>w.id===r.world)?.name??r.world;
const roles=computed(()=>props.workspace.conversations.filter(r=>r.kind==='role'&&(r.name+' '+world(r)).toLowerCase().includes(query.value.trim().toLowerCase())));
const current=computed(()=>roles.value.find(r=>r.id===opened.value));
const card=computed(()=>current.value?roleRecordCard(current.value):undefined);
</script>
<template><h3>角色卡记录</h3><input type="search" v-model="query" placeholder="搜索角色或世界线"/>
<div v-for="r in roles" :key="r.id"><button class="detail-row" :aria-expanded="r.id===opened" @click="opened=r.id===opened?'':r.id"><Avatar :name="r.name" :src="r.avatar"/>{{r.name}} · {{world(r)}}</button>
<section v-if="current===r&&card" class="content-card"><p>个人签名 · {{r.bio||'未设置'}}</p><h4>角色设定</h4><pre class="file-preview">{{r.persona}}</pre><h4>开场白</h4><p>{{r.greeting}}</p><p v-for="(g,i) in card.data.alternate_greetings" :key="i">备用开场白 · {{g}}</p><template v-if="card.data.creator_notes"><h4>作者备注</h4><pre class="file-preview">{{card.data.creator_notes}}</pre></template><template v-if="r.lore?.length"><h4>绑定世界书</h4><details v-for="e in r.lore" :key="e.id"><summary>{{e.title}}</summary><pre class="file-preview">{{e.text}}</pre></details></template><details><summary>完整 JSON</summary><pre class="file-preview">{{JSON.stringify(card,null,2)}}</pre></details><div class="actions"><button class="button" @click="$emit('copy',r.persona)">复制设定</button><button class="button" @click="$emit('export',r)">导出 JSON</button><button class="button" @click="$emit('open',r)">前往聊天</button></div></section></div></template>
<style scoped>pre,p{white-space:pre-wrap;overflow-wrap:anywhere}.detail-row{gap:.6rem;justify-content:flex-start}</style>
