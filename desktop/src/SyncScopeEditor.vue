<script setup lang="ts">
import {computed,ref} from 'vue';
import {scopeLabels,type Scope,type Side,type PeerRole} from './syncScope';
const props=defineProps<{initial:Scope; phone:PeerRole[]; desktop:PeerRole[]}>();
const emit=defineEmits<{close:[];apply:[Scope]}>();
const plan=ref<Scope>(JSON.parse(JSON.stringify(props.initial)));
const side=ref<Side>(props.initial.source==='desktop'?'desktop':'phone'),search=ref('');
const tab=computed(()=>plan.value[side.value]);
const items=computed(()=>props[side.value].filter(r=>r.name.toLowerCase().includes(search.value.trim().toLowerCase())));
function chooseSide(s:Side){side.value=s;search.value='';}
function chooseSource(source:Scope['source']){
  if(plan.value.source==='merge'&&source!=='merge')plan.value.mirror=true;
  plan.value.source=source;
  if(source!=='merge')chooseSide(source);
}
function submit(){
  const changed=plan.value.source!=='merge'||JSON.stringify(plan.value)!==JSON.stringify(props.initial);
  emit('apply',{...plan.value,rev:changed?String(Math.max(Date.now(),Number(props.initial.rev.slice(0,13)||0)+1))+'-'+crypto.randomUUID():props.initial.rev});
}
</script>
<template>
<div class="scope-shade" @click.self="emit('close')" @keydown.esc.stop="emit('close')">
<section class="scope-sheet" role="dialog" aria-modal="true" aria-label="本次同步设置">
<h2>本次同步设置</h2>
<label>数据方向 <select :value="plan.source" @change="chooseSource(($event.target as HTMLSelectElement).value as Scope['source'])"><option value="merge">双向合并</option><option value="phone">手机覆盖电脑的同 ID 记录</option><option value="desktop">电脑覆盖手机的同 ID 记录</option></select></label>
<p v-if="plan.source==='merge'">两端各自新增的消息都会保留。同一条记录都被编辑时，采用同步版本较新的内容。</p>
<label v-if="plan.source!=='merge'"><input type="checkbox" v-model="plan.mirror"> 清理目标端独有的所选记录</label>
<p v-if="plan.source!=='merge'">{{plan.mirror?'核对全部记录后，将删除目标端在所选范围内独有的消息、记忆、关系、动态和资料。角色、世界线和文件原件会保留。':'同 ID 记录采用来源端的内容，目标端独有的记录会保留。'}}</p>
<nav><button class="button" v-for="s in (['phone','desktop'] as const)" :key="s" :aria-pressed="side===s" @click="chooseSide(s)">{{s==='phone'?'手机端':'电脑端'}}</button></nav>
<div v-if="plan.source==='merge'||plan.source===side">
<h3>{{side==='phone'?'手机发往电脑':'电脑发往手机'}} <small>{{tab.groups.length}} / {{Object.keys(scopeLabels).length}} 类</small></h3>
<div class="scope-check"><label v-show="key!=='addons'" v-for="(label,key) in scopeLabels" :key="key"><input type="checkbox" :value="key" v-model="tab.groups"> {{label}}</label></div>
<h3>角色与会话 <small>{{tab.roles===null?'全部':tab.roles.length+' 项'}}</small></h3>
<label><input type="checkbox" :checked="tab.roles===null" @change="tab.roles=tab.roles===null?[]:null"> 全部角色（包括以后添加的角色）</label>
<template v-if="tab.roles!==null"><input v-model="search" type="search" placeholder="搜索角色或会话"><div class="scope-list"><label v-for="r in items" :key="r.id"><input type="checkbox" v-model="tab.roles" :value="r.id"> {{r.name}}</label></div><small v-if="!items.length">暂无匹配角色。首次连接后会读取对端目录。</small></template>
</div><p v-else>这台设备本次只接收数据。</p>
<footer><button class="quiet" @click="emit('close')">取消</button><button class="button primary" @click="submit">{{plan.mirror&&plan.source!=='merge'?'确认覆盖并清理':'按此范围同步'}}</button></footer>
</section></div>
</template>
<style scoped>
.scope-shade{position:fixed;inset:0;background:#101d3655;z-index:90;display:grid;place-items:center;padding:18px}
.scope-sheet{background:var(--panel,#fff);color:var(--ink,#20324b);border-radius:16px;padding:24px;max-height:85vh;overflow:auto;width:min(550px,100%);box-shadow:0 16px 68px #09132730}
.scope-sheet nav,.scope-sheet footer,.scope-check{display:flex;flex-wrap:wrap;gap:12px}.scope-sheet footer{justify-content:flex-end;margin-top:18px}.scope-sheet nav button[aria-pressed=true]{background:#335da2;color:white}.scope-sheet nav button,.scope-sheet select{padding:8px;border-radius:8px}.scope-check label,.scope-sheet label{display:inline-flex;align-items:center;gap:6px}.scope-sheet label input[type=checkbox]{width:auto}.scope-list{max-height:175px;overflow:auto;display:grid;gap:6px}.scope-sheet h3{margin:16px 0 7px}.scope-sheet p{font-size:.9em}.scope-sheet input[type=search]{margin:10px 0;width:100%}
.scope-check{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:5px}
.scope-check label{padding:8px;background:var(--surface);border-radius:7px}.scope-sheet h3 small{font-weight:400;margin-left:6px;color:var(--muted)}.scope-sheet nav{margin-top:12px}
</style>
