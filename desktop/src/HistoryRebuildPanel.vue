<script setup lang="ts">
import {computed,ref,watch} from 'vue';
import {roleMemories,type Workspace} from './model';
import {historyBatches,historyPassages,historyLimits,type HistorySource,type HistoryProgress} from './historyMemory';

const props=defineProps<{work:Workspace; running:boolean; runFlash:boolean;runSource:HistorySource;runLimit:number; progress:HistoryProgress[]}>();
const emit=defineEmits<{start:[ids:string[],limit:number,flash:boolean,source:HistorySource];stop:[];resume:[];inspect:[id:string]}>();
const flash=ref(props.runFlash);
const query=ref(''), chosen=ref<string[]>([]), limit=ref(props.runLimit), source=ref<HistorySource>(props.runSource);
const sourceLabels={all:'全部记录',dialogue:'手机对话',story:'现场剧情'} as const;
const scopeSource=computed(()=>props.running?props.runSource:source.value);
const scopeLimit=computed(()=>props.running?props.runLimit:limit.value);
watch(()=>props.work.selectedWorld,()=>{chosen.value=[];query.value='';});
const roles=computed(()=>props.work.conversations.filter(r=>r.world===props.work.selectedWorld && r.kind==='role').sort((a,b)=>a.name.localeCompare(b.name,'zh-Hans-CN')));
const matches=computed(()=>roles.value.filter(r=>r.name.toLowerCase().includes(query.value.trim().toLowerCase())));
const selected=computed(()=>roles.value.filter(r=>chosen.value.includes(r.id)));
const plan=computed(()=>selected.value.map(role=>({role,batches:historyBatches(role,scopeLimit.value,scopeSource.value).length})));
const estimate=computed(()=>plan.value.reduce((sum,r)=>sum+r.batches,0));
const missingQuick=computed(()=>plan.value.filter(({role,batches})=>batches>0 && !props.work.providers.find(p=>p.id===(role.provider||props.work.defaultProvider))?.intentModel?.trim()).map(item=>item.role));
const previewId=ref(''),page=ref(0);
const previewRole=computed(()=>roles.value.find(r=>r.id===previewId.value));
const previewBatches=computed(()=>previewRole.value?historyBatches(previewRole.value,scopeLimit.value,scopeSource.value):[]);
const index=computed(()=>Math.min(page.value,Math.max(0,previewBatches.value.length-1)));
watch([previewId,scopeSource,scopeLimit],()=>{page.value=0;});
watch(()=>props.work.selectedWorld,()=>{previewId.value='';});
const results=computed(()=>props.progress.filter(row=>row.world===props.work.selectedWorld));
const unfinished=computed(()=>results.value.filter(row=>row.status.startsWith('未完成') || row.status==='已停止').map(row=>row.id));
</script>
<template>
  <section class="content-card memory-batch">
    <h3>AI 重新整理角色记忆</h3>
    <p>分批阅读所选角色的手机对话与剧情，按原话补记。冲突项进入待审核。整批无法核对时会额外请求一次，每批结束即保存。</p>
    <label class="role-check"><input type="checkbox" :checked="running?runFlash:flash" :disabled="running" @change="flash=($event.target as HTMLInputElement).checked">整理使用快速模型</label>
    <small v-if="flash && missingQuick.length">请先为 {{missingQuick.map(r=>r.name).join('、')}} 配置快速模型，或调整选择。</small>
    <div class="batch-actions"><label>原文来源 <select :value="scopeSource" :disabled="running" @change="source=($event.target as HTMLSelectElement).value as HistorySource"><option v-for="(label,key) in sourceLabels" :key="key" :value="key">{{label}}</option></select></label><label>读取范围 <select :value="scopeLimit" :disabled="running" @change="limit=Number(($event.target as HTMLSelectElement).value)"><option v-for="n in historyLimits" :key="n" :value="n">{{n===Infinity?'全部历史':'最近 '+n+' 条'}}</option></select></label>
      <span>已选 {{selected.length}} 位 · 预计 {{estimate}} 次模型请求</span>
      <button v-if="running" class="button" @click="emit('stop')">停止整理</button>
      <button v-else class="button primary" :disabled="!estimate || (flash && !!missingQuick.length)" @click="emit('start',selected.map(r=>r.id),limit,flash,source)">开始整理</button>
    </div>
    <template v-if="results.length"><h4>本次结果</h4>
      <div v-for="row in results" :key="row.id" class="batch-result"><div><b>{{row.name}} · {{row.status}}</b><small>已检查 {{row.done}}/{{row.batches}} 批 · 已存 {{row.saved}} · 待审 {{row.pending}} · 跳过 {{row.skipped}}<template v-if="row.unverified">（含无法核对 {{row.unverified}}）</template></small><small v-if="row.detail">{{row.detail}}</small></div>
        <button v-if="roles.some(r=>r.id===row.id)" class="button" @click="emit('inspect',row.id)">查看记忆</button></div>
      <button v-if="!running && unfinished.length" class="button" @click="emit('resume')">继续未完成的批次</button>
    </template>
    <label class="search"><input type="search" v-model="query" placeholder="搜索角色" aria-label="搜索角色"></label>
    <div class="batch-actions"><button class="button" :disabled="running" @click="chosen=[...new Set([...chosen,...matches.map(r=>r.id)])]">全选当前列表</button>
      <button class="button" :disabled="running" @click="chosen=matches.filter(r=>!roleMemories(r).length).map(r=>r.id)">只选零记忆</button>
      <button class="button" :disabled="running" @click="chosen=[]">清空选择</button></div>
    <p v-if="!matches.length">{{roles.length?'没有匹配的角色。':'当前世界线还没有单聊角色。'}}</p>
    <div v-for="r in matches" :key="r.id" class="role-options"><label class="role-check"><input type="checkbox" :disabled="running" v-model="chosen" :value="r.id"><b>{{r.name}}</b><small>已存 {{roleMemories(r).length}} · 待审核 {{(r.reviews??[]).filter(i=>i.kind==='memory').length}}</small></label><button class="button" @click="previewId=previewId===r.id?'':r.id">预览原文</button>
      <section v-if="previewId===r.id" class="source-preview">
        <b>{{r.name}} · 整理原文 · {{sourceLabels[scopeSource]}}</b>
        <p v-if="!previewBatches.length">当前范围没有可整理的原文</p>
        <template v-else><nav class="batch-actions"><button class="button" :disabled="!index" @click="page=index-1">上一批</button>
          第 {{index+1}} / {{previewBatches.length}} 批 <button class="button" :disabled="index+1>=previewBatches.length" @click="page=index+1">下一批</button></nav>
          <div class="originals" :key="index"><article v-for="(row,n) in previewBatches[index]" :key="n">
            <b>{{n+1}} · {{row.mine?'我':r.name}} · {{row.mode==='story'?'剧情':'手机对话'}}</b>
            <p v-for="(part,s) in historyPassages(row.text)" :key="s">[{{s+1}}] {{part}}</p></article></div>
        </template><button class="button" @click="previewId=''">关闭预览</button>
      </section></div>
  </section>
</template>
<style scoped>
.memory-batch{display:grid;gap:14px}.memory-batch p,.memory-batch h4{margin:0}.batch-actions,.role-check,.batch-result{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.batch-actions select{font:inherit;padding:6px}.role-check{cursor:pointer;padding:6px 0}.batch-result{justify-content:space-between}.batch-result div{display:grid;gap:4px}
.role-options{display:flex;gap:10px;align-items:center;flex-wrap:wrap}.role-options .role-check{flex:1}.source-preview{flex-basis:100%;display:grid;gap:8px}.originals{max-height:320px;overflow:auto}.originals article{padding:8px 0}.originals p{white-space:pre-wrap;overflow-wrap:anywhere}
</style>
