<script setup lang="ts">
import { computed,ref } from 'vue';
import type {ActivityEntry} from './activity';
const props=defineProps<{entries:ActivityEntry[];worlds:{id:string;name:string}[]}>();
const emit=defineEmits<{clear:[]}>();
const term=ref(''),line=ref(''),confirm=ref(false),status=ref(''),limit=ref(80);
const rows=computed(()=>props.entries.filter(r=>(!line.value||r.world===line.value)&&[r.action,r.by,r.preview].join(' ').includes(term.value.trim())).slice().reverse());
async function copy(){try{await navigator.clipboard.writeText(rows.value.map(r=>new Date(r.at).toLocaleString()+' '+r.by+' · '+r.action+' '+r.preview).join('\n'));status.value='已复制';}catch{status.value='复制失败';}}
</script>
<template><main class="secondary standalone"><section class="section-wrap">
<header class="page-head"><h1>全局活动记录</h1><div><button class="quiet" @click="copy">复制记录</button><button class="quiet" @click="confirm=true">清空</button></div></header>
<div v-if="confirm" class="content-card">清空这台电脑的活动记录？<button class="quiet" @click="confirm=false">取消</button><button class="quiet danger" @click="emit('clear');confirm=false">确认清空</button></div>
<div class="history-filters"><input v-model="term" placeholder="搜索角色、消息或操作"/><select v-model="line" aria-label="按世界线筛选"><option value="">全部世界线</option><option v-for="w in worlds" :value="w.id" :key="w.id">{{w.name}}</option></select></div>
<p role="status">{{status}}</p><p v-if="!rows.length" class="hint">暂无匹配记录</p>
<article v-for="(r,i) in rows.slice(0,limit)" :key="i" class="detail-row"><div><b>{{r.by}} · {{r.action}}</b><p>{{r.preview}}</p></div><small>{{new Date(r.at).toLocaleString()}}</small></article>
<button v-if="rows.length>limit" class="quiet" @click="limit+=80">更多记录</button>
</section></main></template>
