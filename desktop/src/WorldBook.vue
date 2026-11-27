<script setup lang="ts">
import { ref, watch } from 'vue';
import { makeId } from './model';
import { readLoreBook, type LoreEntry } from './conversationReview';
const props = defineProps<{world:{id:string;lore?:LoreEntry[]};local?:boolean; referencing?:boolean}>();
const emit = defineEmits<{save:[entries:LoreEntry[]]}>();
const form = ref<LoreEntry>(), original = ref(''), error = ref('');
const picker=ref<HTMLInputElement>();
watch(()=>props.world.id,()=>{form.value=undefined;error.value='';});
function edit(row?:LoreEntry) {
  form.value=row?{...row}:{id:makeId(),title:'',keys:'',text:'',enabled:true};
  original.value=JSON.stringify(row)??'';error.value='';
}
function save(remove=false) {
  const entry=form.value;
  if(!entry)return;
  const entries=props.world.lore??[];
  if((JSON.stringify(entries.find(e=>e.id===entry.id))??'')!==original.value){error.value='条目已改变，请重新打开。';return;}
  const rest=entries.filter(e=>e.id!==entry.id);
  if(!remove)rest.push({...entry,title:entry.title.trim(),text:entry.text.trim()});
  emit('save',rest);form.value=undefined;
}
async function importBook(event:Event) {
  const input=event.target as HTMLInputElement, file=input.files?.[0], target=props.world.id;
  input.value='';if(!file)return;
  try{
    if(file.size>1024*1024)throw new Error('请选择 1 MiB 以内的 JSON 文件。');
    const rows=readLoreBook(JSON.parse(await file.text()));
    if(target!==props.world.id)return;
    const merged=[...(props.world.lore??[])];
    for(const row of rows) if(!merged.some(old=>old.id===row.id || old.text===row.text))merged.push(row);
    if(merged.length>400)throw new Error('合并后超过 400 条。');
    emit('save',merged);error.value='';
  }catch(e){if(target===props.world.id)error.value=String(e);}
}
</script>
<template>
  <section class="content-card"><div class="section-heading"><h3>{{local?'本会话专属条目':'本世界线共享条目'}}</h3>
    <input ref="picker" type="file" hidden accept=".json" @change="importBook"><button class="quiet" @click="picker?.click()">导入 JSON</button>
    <button class="quiet" :disabled="(world.lore?.length??0)>=400" @click="edit()">添加条目</button></div>
    <p v-if="!world.lore?.length" class="hint">{{local?'还没有专属条目。':'这里导入或添加的设定可供本世界线所有会话引用。'}}</p>
    <button v-if="world.lore?.length && world.lore.every(row=>!row.enabled)" class="quiet" @click="emit('save',world.lore.map(row=>({...row,enabled:true})))">启用这本书的全部条目</button>
    <button v-for="row in world.lore" :key="row.id" class="detail-row" @click="edit(row)">{{row.title}}<span>{{!row.enabled?'条目已停用':referencing===false?'已启用 · 本会话暂停引用':row.keys?'按关键词引用':'常驻引用'}}</span></button>
    <form v-if="form" class="lore-form" @submit.prevent="save()">
      <label>标题<input v-model="form.title" required maxlength="80"></label>
      <label>关键词<input v-model="form.keys" maxlength="250" placeholder="用逗号分隔，留空始终引用"></label>
      <details><summary>触发条件</summary>
        <label>次关键词<input v-model="form.secondary" maxlength="250"></label>
        <label class="toggle-line"><input type="checkbox" v-model="form.selective">同时匹配次关键词</label>
        <label class="toggle-line"><input type="checkbox" v-model="form.caseSensitive">区分大小写</label>
        <label>优先级<input type="number" v-model.number="form.priority" min="0" max="1000" placeholder="100"></label>
        <label>适用模式<select v-model="form.scope"><option value="both">全部</option><option value="dialogue">手机对话</option><option value="story">现场剧情</option></select></label>
      </details>
      <label>设定<textarea v-model="form.text" rows="3" required maxlength="2400"></textarea></label>
      <label class="toggle-line"><input type="checkbox" v-model="form.enabled">启用</label>
      <div class="history-filters"><button class="button" type="button" @click="form=undefined">取消</button><button class="button" v-if="original" type="button" @click="save(true)">删除条目</button><button class="button primary" :disabled="!form.title.trim()||!form.text.trim()">保存</button></div>
    </form>
    <p v-if="error" role="alert">{{error}}</p>
  </section>
</template>
<style scoped>
.lore-form,.lore-form label:not(.toggle-line){display:grid;gap:.5rem}.lore-form{margin-top:1rem;gap:1rem}.lore-form input:not([type=checkbox]),.lore-form textarea{width:100%;padding:.65rem;border:1px solid var(--line);border-radius:.5rem;color:inherit;background:transparent;font:inherit}
</style>
