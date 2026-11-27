<script setup lang="ts">
import {computed,ref} from 'vue';
import {makeId,type Role,type Message} from './model';
import {memorySourceVersion} from './memoryRecall';
import {planLabels,planTracks,readPlanMark,type PlanMark,type PlanState} from './storyPlans';

const props=defineProps<{room:Role;message:Message;rooms:Role[];commit:(mark:PlanMark|undefined,version:string,previous:unknown)=>Promise<void>}>();
const emit=defineEmits<{close:[]}>();
const source=props.message.text;
const version=memorySourceVersion(source);
const previous=props.message.syncDetails?.planMark;
const saved=readPlanMark(previous), start=planTracks([props.room],props.room.world,undefined).flatMap(t=>t.steps).find(s=>s.message.id===props.message.id)?.mark??saved;
const thread=ref(start?.thread??''), title=ref(start?.title??''), state=ref<PlanState>(start?.state??'proposed');
const quote=ref(start?.quote && source.includes(start.quote)?start.quote:(props.message.stage?.event?.quote??props.message.stage?.line??source).slice(0,200));
const told=ref<string[]>(saved?.told.slice()??[]),search=ref(''),status=ref(''),saving=ref(false);
const tracks=computed(()=>planTracks(props.rooms,props.room.world,undefined));
const choices=computed(()=>tracks.value.filter(t=>t.id===thread.value||t.last.mark.title.includes(search.value.trim())));
const people=computed(()=>props.rooms.filter(r=>r.world===props.room.world && r.kind==='role' && !r.freeWorld && (props.message.stage || r.id!==props.room.id)));
function choose(){title.value=tracks.value.find(t=>t.id===thread.value)?.last.mark.title??'';}
async function save(remove=false){
  if(saving.value)return;
  saving.value=true;status.value='';
  try{await props.commit(remove?undefined:{thread:thread.value||makeId(),title:title.value.trim(),state:state.value,
    quote:quote.value.trim(),version,told:told.value},version,previous);emit('close');}
  catch(e){status.value=e instanceof Error?e.message:String(e);}
  finally{saving.value=false;}
}
</script>
<template><form @submit.prevent="save()"><h2>记录约定进展</h2>
<label v-if="tracks.length">查找已有约定<input v-model="search" type="search" placeholder="输入约定名称"/></label>
<label>归入约定<select v-model="thread" @change="choose"><option value="">新建约定</option><option v-for="t in choices" :key="t.id" :value="t.id">{{t.last.mark.title}} · {{t.last.room.name}} · {{planLabels[t.last.mark.state]}}</option><option v-if="thread && !tracks.some(t=>t.id===thread)" :value="thread">{{title}}</option></select></label>
<label>约定名称<input v-model="title" maxlength="60" required/></label>
<label>这条原话代表<select v-model="state"><option v-for="(label,id) in planLabels" :value="id" :key="id">{{label}}</option></select></label>
<label>引用原话<textarea v-model="quote" maxlength="200" rows="3" required/></label>
<details v-if="people.length"><summary>额外告知角色 · {{told.length}}</summary>
<label v-for="r in people" :key="r.id" class="toggle-line"><input v-model="told" type="checkbox" :value="r.id"/>{{r.name}}</label></details>
<p v-if="status" role="alert">{{status}}</p>
<footer><button v-if="saved" type="button" class="quiet" :disabled="saving" @click="save(true)">移除此条标记</button><button class="button" type="button" :disabled="saving" @click="emit('close')">取消</button><button class="button primary" :disabled="saving || !title.trim() || !quote.trim() || !source.includes(quote.trim())">保存</button></footer>
</form></template>
