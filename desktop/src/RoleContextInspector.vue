<script setup lang="ts">
import ActorPicker from "./ActorPicker.vue";
import {computed,ref,watch} from 'vue';
import type {RecallRow} from './memoryRecall';
import {promptMatches,promptHitPage,promptExcerpt} from './promptSearch';
import {promptUsage} from './promptUsage';
import {messagePrompt,roleMemories,type Workspace,type Mode} from './model';

const emit=defineEmits<{reset:[NonNullable<Workspace['conversations'][number]>]}>();
const props=defineProps<{work:Workspace;initial?:string;snapshots:Record<string,{role:string;content:string}[]>}>();
const roles=computed(()=>props.work.conversations.filter(r=>r.world===props.work.selectedWorld && r.kind==='role').sort((a,b)=>a.name.localeCompare(b.name,'zh-Hans-CN')));
const owner=ref(props.initial??''), mode=ref<Mode>('dialogue'), tab=ref(0), draft=ref(''), applied=ref(''), page=ref(0);
watch(roles,list=>{if(!list.some(r=>r.id===owner.value))owner.value='';},{immediate:true});
watch([owner,mode],()=>{draft.value='';applied.value='';page.value=0;});
const room=computed(()=>roles.value.find(r=>r.id===owner.value));
const transcript=(messages:{role:string;content:string}[])=>messages.map(m=>(m.role==='system'?'系统':m.role==='user'?'用户':'角色')+'\n'+m.content).join('\n\n');
const preview=computed(()=>{
    if(!room.value || (tab.value>1 && tab.value!==5))return;
    const role=room.value, input=applied.value.trim();
    const last=input?{id:'inspector-preview',mode:mode.value,mine:true,text:input,at:Date.now()}:undefined;
    const preview=last?{...role,messages:[...role.messages,last]}:role;
    let memories='';let rows:RecallRow[]=[];
    const messages=messagePrompt(props.work,preview,mode.value,last?.id,false,undefined,false,(text,decisions)=>{memories=text;rows=decisions;});
    return {memories,messages,rows};
});
const snapshot=computed(()=>room.value?props.snapshots[JSON.stringify([room.value.world,room.value.id,tab.value===3?'stage':mode.value])]:undefined);
const usage=computed(()=>{
    const input=tab.value===1?preview.value?.messages:tab.value===2||tab.value===3?snapshot.value:undefined;
    return input?promptUsage(input):undefined;
});
const labels:Record<string,string>={system:'系统',assistant:'角色',user:'用户'};
const body=computed(()=>{
    if(!room.value)return '';
    if(tab.value===5)return preview.value?.rows.map(row=>(row.selected?'已选 · ':'未选 · ')+String(row.memory.topic??'记忆')+' · '+row.reason+'\n'+row.memory.text).join('\n\n') || '这位角色还没有已保存的记忆。';
    if(tab.value===4) return roleMemories(room.value).map(m=>String(m.topic??'记忆')+'\n'+m.text).join('\n\n') || '这位角色还没有已保存的记忆。';
    if(tab.value>=2)return snapshot.value?transcript(snapshot.value):'本次打开应用后，暂无这位角色的对应请求记录。';
    return tab.value===0?preview.value?.memories||'（无相关记忆）':transcript(preview.value?.messages??[]);
});
const pages=computed(()=>{
    const chunks=body.value.match(/[\s\S]{1,1000}/gu);
    return chunks?.length?chunks:[''];
});
const searching=ref(false), query=ref(''), match=ref(0), copyStatus=ref('');
const hits=computed(()=>promptMatches(body.value,query.value));
const offset=computed(()=>hits.value[match.value]);
const term=computed(()=>query.value.trim());
const excerpt=computed(()=>offset.value===undefined?null:promptExcerpt(body.value,offset.value,term.value.length));
const markedPage=computed(()=>{
  const content=pages.value[page.value]??'';
  if(offset.value===undefined)return {before:content,match:'',after:''};
  const start=pages.value.slice(0,page.value).reduce((n,s)=>n+s.length,0);
  const from=Math.max(0,offset.value-start), to=Math.min(content.length,offset.value+term.value.length-start);
  return from<to?{before:content.slice(0,from),match:content.slice(from,to),after:content.slice(to)}:{before:content,match:'',after:''};
});
function move(delta:number){if(hits.value.length)match.value=(match.value+delta+hits.value.length)%hits.value.length;}
function showHit(){if(offset.value!==undefined){page.value=promptHitPage(pages.value,offset.value);searching.value=false;}}
async function copyPage(){
  try{await navigator.clipboard.writeText(pages.value[page.value]??'');copyStatus.value='已复制本页';}
  catch{copyStatus.value='剪贴板不可用，可选中正文复制';}
}
watch([owner,mode,tab,applied],()=>{query.value='';searching.value=false;});
watch([body,query],()=>{match.value=0;});
watch([owner,mode,tab,applied,body],()=>{page.value=0;});
watch([page,body,tab],()=>{copyStatus.value='';});
</script>

<template>
  <section class="content-card prompt-inspector">
    <h3>角色记忆与上下文</h3>
    <p v-if="!roles.length">当前世界线还没有单聊角色。</p>
    <ActorPicker v-else label="选择角色" :value="owner" :people="roles" @pick="r=>owner=r.id"/><button v-if="room" class="quiet" @click="emit('reset',room)">清除本角色上下文与记忆</button>
    <template v-if="room">
      <div class="inspect-controls">
        <label>模式 <select v-model="mode"><option value="dialogue">手机对话</option><option value="story">现场剧情</option></select></label>
        <span>已存 {{roleMemories(room).length}} 条 · 待审核 {{(room.reviews??[]).filter(r=>r.kind==='memory').length}} 条</span>
      </div>
      <div class="inspect-controls"><button v-for="(name,i) in ['选中记忆','上下文','上次发送','演出请求','全部记忆','召回明细']" :key="name" :class="['button',{primary:tab===i}]" @click="tab=i">{{name}}</button></div>
      <template v-if="tab<2||tab===5"><form class="inspect-controls" @submit.prevent="applied=draft"><label>试写下一句 <input v-model="draft" maxlength="4000"></label><button class="button" type="submit">预览</button></form>
        <small>按现有记录和试写内容预览。发送时还会加入本轮格式要求。</small></template>
      <details v-if="usage" :key="owner+mode+tab" class="prompt-usage"><summary>查看用量 · {{usage.characters}} 字符 · 约 {{usage.estimatedTokens}} token</summary>
        <p>{{usage.messages}} 条输入 · {{Object.entries(usage.byRole).map(([r,n])=>(labels[r]??r)+' '+n+' 字符').join(' · ')}}</p>
        <small>按正文估算：每 4 个 ASCII 字符约 1 token，其余每字符约 1 token。实际以模型账单为准。</small>
      </details>
      <nav class="inspect-controls" aria-label="内容分页"><button class="button" :disabled="!page" @click="page--">上一页</button><span>{{page+1}} / {{pages.length}}</span><button class="button" :disabled="page>=pages.length-1" @click="page++">下一页</button>
        <button class="button" :aria-expanded="searching" @click="searching=!searching">查找</button><button class="button" @click="copyPage">复制本页</button><small role="status">{{copyStatus}}</small></nav>
      <section v-if="searching" class="find-panel">
        <label>查找原文 <input v-model="query" type="search" maxlength="160" placeholder="关键词" @keydown.enter.prevent="move(1)"></label>
        <template v-if="term"><small role="status">{{hits.length?'第 '+(match+1)+' / '+hits.length+' 处':'没有匹配的原文'}}</small>
          <div v-if="excerpt" class="find-excerpt">{{excerpt.before}}<mark>{{excerpt.match}}</mark>{{excerpt.after}}</div>
          <div v-if="hits.length" class="inspect-controls"><button class="button" :disabled="hits.length<2" @click="move(-1)">上一处</button><button class="button" :disabled="hits.length<2" @click="move(1)">下一处</button><button class="button" @click="showHit">查看所在页</button></div>
        </template></section>
      <pre :key="page">{{markedPage.before}}<mark v-if="markedPage.match">{{markedPage.match}}</mark>{{markedPage.after}}</pre>
    </template>
  </section>
</template>

<style scoped>
.prompt-inspector{display:grid;gap:14px}.inspect-controls{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.inspect-controls label{display:inline-flex;align-items:center;gap:8px}
.inspect-controls input,.inspect-controls select{color:inherit;background:transparent;border:1px solid currentColor;border-radius:8px;padding:7px;max-width:100%}
.find-panel{display:grid;gap:8px}.find-excerpt{white-space:pre-wrap;overflow-wrap:anywhere}.prompt-inspector mark{background:#ffe585;color:#342d10}.prompt-inspector pre{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.65;user-select:text}
</style>
