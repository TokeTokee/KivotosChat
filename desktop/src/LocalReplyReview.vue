<script setup lang="ts">
import {computed,ref} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {reviewConfig,reviewRows,saveReviewRows,saveReviewConfig} from './localReplyReview';
import {clampReviewRetries,defaultPhrases} from './replyReview';
const p=defineProps<{room:string;settings?:boolean}>();
const rows=computed(()=>reviewRows(p.room)),issue=ref('');
async function download(){try{await invoke('save_local_output',{kind:'refusal-log',text:JSON.stringify(rows.value,null,2)})}catch(e){issue.value=String(e)}}
</script>
<template><section v-if="settings||rows.length" class="content-card review-card">
<template v-if="settings">
  <h3>拒绝检测与自动重试</h3>
  <label class="toggle"><input type="checkbox" v-model="reviewConfig.enabled" @change="saveReviewConfig"><span>命中拒绝短语时隔离记录并按设定次数自动重发</span></label>
  <div class="fields">
    <label>自动重试次数（0–5）<select :value="reviewConfig.maxRetries" @change="(e)=>{reviewConfig.maxRetries=clampReviewRetries(Number((e.target as HTMLSelectElement).value));saveReviewConfig()}"><option v-for="n in [0,1,2,3,4,5]" :key="n" :value="n">{{n === 0 ? '0 次（仅记录不重试）' : `${n} 次`}}</option></select></label>
    <label>短回复字数阈值（0–2000）<input type="number" min="0" max="2000" :value="reviewConfig.minChars" @change="(e)=>{reviewConfig.minChars=Math.max(0,Math.min(2000,Math.floor(Number((e.target as HTMLInputElement).value)||0)));saveReviewConfig()}"></label>
  </div>
  <label class="phrases">识别短语（每行一条）<textarea rows="4" :value="reviewConfig.phrases.join('\n')" @change="(e)=>{reviewConfig.phrases=(e.target as HTMLTextAreaElement).value.split('\n').map(s=>s.trim()).filter(Boolean);saveReviewConfig()}"/></label>
  <div class="actions"><button class="quiet" @click="reviewConfig.phrases=[...defaultPhrases];saveReviewConfig()">恢复默认短语</button></div>
</template>
<details v-if="rows.length" class="log-box"><summary>本机会话拒绝记录 · {{rows.length}}</summary><details v-for="(row,i) in rows.slice().reverse()" :key="`${row.at}-${row.attempt}-${i}`" class="log-item"><summary>{{new Date(row.at).toLocaleString()}} · {{row.model}} · 第 {{row.attempt}} 次 · {{row.matched}}</summary><p class="log-text">{{row.text}}</p><button class="quiet danger" @click="saveReviewRows(room,rows.filter((_,n)=>n!==rows.length-1-i))">删除这条</button></details>
<div class="actions"><button class="quiet" @click="download">导出 JSON</button><button class="quiet danger" @click="saveReviewRows(room,[])">清空记录</button></div></details>
<p v-if="issue" class="inline-error">{{issue}}</p></section></template>
<style scoped>
.review-card{display:grid;gap:12px}
.toggle{display:inline-flex;align-items:center;gap:8px;cursor:pointer}
.toggle input{accent-color:var(--blue)}
.fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px 16px}
.fields label,.phrases{display:grid;gap:6px;font-weight:550;color:var(--ink)}
.fields input,.fields select,.phrases textarea{width:100%;padding:8px 10px;border:1px solid var(--line);border-radius:9px;background:var(--input);color:var(--ink);font-weight:400}
.phrases textarea{resize:vertical;min-height:84px;line-height:1.5}
.actions{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.log-box{border:1px solid var(--line);border-radius:10px;padding:10px 12px;background:var(--input);display:grid;gap:8px}
.log-box>summary,.log-item>summary{cursor:pointer;font-weight:550}
.log-item{border-top:1px solid var(--line);padding-top:8px;margin-top:6px}
.log-text{white-space:pre-wrap;overflow-wrap:anywhere;margin:6px 0;color:var(--ink)}
</style>
