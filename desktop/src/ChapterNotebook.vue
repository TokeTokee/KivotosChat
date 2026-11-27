<script setup lang="ts">
import { computed, nextTick, ref } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { BookOpen, ChevronRight, Plus, Search } from '@lucide/vue';
import { chapterLines, chapterMarkdown } from './chapters';
import { makeId, modeLabel, snapshot, type Chapter, type Message, type Mode, type Role, type Workspace } from './model';

const props = defineProps<{workspace: Workspace; commit: (chapter: Chapter, remove: boolean) => Promise<void>}>();
defineEmits<{original: [role: Role, message: Message]}>();
const world = computed(() => props.workspace.worlds.find(w => w.id === props.workspace.selectedWorld)!);
const list = computed(() => (props.workspace.chapters ?? []).filter(c => c.world === world.value.id).sort((a,b) => b.updated-a.updated));
const lines = computed(() => chapterLines(props.workspace));
const selected = ref('');
const chapter = computed(() => list.value.find(c => c.id === selected.value));
const libraryQuery = ref('');
const shelf = computed(() => list.value.filter(c => (c.title+' '+c.note).toLowerCase().includes(libraryQuery.value.trim().toLowerCase())));
const aroundKey = ref('');
const around = computed(() => {
  const row = lines.value.find(r => r.key === aroundKey.value);
  if (!row) return [];
  const laneRows = lines.value.filter(r => r.role.id === row.role.id && r.message.mode === row.message.mode);
  const at = laneRows.indexOf(row);
  return laneRows.slice(Math.max(0, at-1), at+2).filter(r => r.key !== row.key);
});
const reading = computed(() => {
  const keys = new Set(chapter.value?.refs);
  return lines.value.filter(row => keys.has(row.key));
});
const form = ref<Chapter>();
const dialog = ref<HTMLDialogElement>();
const deleting = ref(false);
const working = ref(false);
const status = ref('');
const query = ref('');
const day = ref('');
const dayKey = (at: number) => {
  const date = new Date(at);
  return [date.getFullYear(), String(date.getMonth()+1).padStart(2,'0'), String(date.getDate()).padStart(2,'0')].join('-');
};
const dates = computed(() => [...new Set(lines.value.map(line => dayKey(line.message.at)))].reverse());
const lane = ref<Mode | ''>('');
const onlyStars = ref(false);
const onlyChosen = ref(false);
const limit = ref(40);
const referenceSet = computed(() => new Set(form.value?.refs));
const matches = computed(() => {
  const words = query.value.trim().toLowerCase().split(/\s+/).filter(Boolean);
  return lines.value.filter(row => (!lane.value || row.message.mode === lane.value)
    && (!day.value || dayKey(row.message.at) === day.value) && (!onlyStars.value || row.message.favorite) && (!onlyChosen.value || referenceSet.value.has(row.key))
    && words.every(w => (row.author+' '+row.role.name+' '+row.message.text).toLowerCase().includes(w))).reverse();
});
async function edit(current?: Chapter) {
  form.value = current ? snapshot(current) : {id:makeId(), world:world.value.id, title:'', note:'', refs:[], updated:0};
  status.value = ''; lane.value = ''; day.value = ''; query.value = ''; onlyStars.value = false; onlyChosen.value = false; limit.value = 40;
  await nextTick(); dialog.value?.showModal();
}
function includeMatches() {
  if (!form.value) return;
  const combined = new Set([...form.value.refs, ...matches.value.map(line => line.key)]);
  if (combined.size > 200) { status.value = '每章最多 200 条，请先缩小范围。'; return; }
  form.value.refs = [...combined]; status.value = '';
}
function toggle(key: string) {
  const c = form.value;
  if (!c) return;
  if (referenceSet.value.has(key)) c.refs = c.refs.filter(id => id !== key);
  else if (c.refs.length < 200) c.refs.push(key);
  else status.value = '每章最多收录 200 条。';
}
async function store(remove = false) {
  const c = remove ? chapter.value : form.value;
  if (!c || c.world !== world.value.id || working.value || (!remove && (!c.title.trim() || !c.refs.length))) return;
  working.value = true;
  try {
    await props.commit({...snapshot(c), title:c.title.trim(), updated:Date.now()}, remove);
    selected.value = remove ? '' : c.id; dialog.value?.close(); form.value = undefined; deleting.value = false;
    status.value = remove ? '已删除手记' : '已保存手记';
  } catch (error) {status.value = String(error);}
  finally {working.value = false;}
}
async function exportChapter() {
  if (!chapter.value) return;
  try {
    const text = chapterMarkdown(chapter.value, world.value.name, reading.value);
    if (await invoke('save_local_output', {text, kind:'chapter'})) status.value = '已导出 Markdown';
  } catch (error) {status.value = String(error);}
}
</script>
<template>
  <div class="section-wrap chapters">
    <header class="page-head"><div><h1>章节手记</h1><p>{{ world.name }} · {{ list.length }} 章</p></div>
      <button class="button primary" @click="edit()"><Plus :size="16"/>新建手记</button></header>
    <template v-if="!chapter">
      <label v-if="list.length" class="search"><Search :size="16"/><input v-model="libraryQuery" placeholder="搜索标题或手记" /></label>
      <section class="content-card">
        <p v-if="!shelf.length" class="hint">{{ list.length ? '没有匹配的章节' : '选几条手机消息或剧情原话，写成你的第一章。' }}</p>
        <button v-for="item in shelf" :key="item.id" class="detail-row" @click="selected=item.id; deleting=false; status=''">
          <BookOpen :size="18"/><span>{{ item.title }}<small>{{ item.refs.length }} 条 · {{ new Date(item.updated).toLocaleDateString() }}</small></span><ChevronRight :size="16"/></button>
      </section>
    </template>
    <section v-else class="content-card">
      <button class="quiet" @click="selected=''; deleting=false">返回书架</button>
      <h2>{{ chapter.title }}</h2><p v-if="chapter.note" class="multiline">{{ chapter.note }}</p>
      <div class="history-filters"><button class="button" @click="edit(chapter)">编辑</button><button class="button" @click="exportChapter">导出 Markdown</button>
        <button class="quiet" @click="deleting=true">删除手记</button></div>
      <div v-if="deleting" class="history-filters">删除这一章？原聊天会保留。<button class="button" :disabled="working" @click="store(true)">确认删除</button><button class="quiet" @click="deleting=false">取消</button></div>
      <p v-if="reading.length < chapter.refs.length" class="hint">{{ chapter.refs.length-reading.length }} 条原文已不可用</p>
      <article v-for="row in reading" :key="row.key" class="chapter-line">
        <small>{{ new Date(row.message.at).toLocaleString() }} · {{ row.role.name }} · {{ modeLabel[row.message.mode] }}</small>
        <strong>{{ row.author }}</strong><p class="multiline">{{ row.message.text }}</p><button class="quiet" @click="$emit('original', row.role,row.message)">查看原话</button>
        <button class="quiet" @click="aroundKey = aroundKey === row.key ? '' : row.key">{{ aroundKey === row.key ? '收起前后文' : '看前后文' }}</button>
        <div v-if="aroundKey === row.key" class="chapter-context"><small v-if="!around.length">同一会话与模式下没有相邻消息</small>
          <p v-for="line in around" :key="line.key" class="multiline">{{ new Date(line.message.at).toLocaleTimeString() }} · {{ line.author }}<br/>{{line.message.text}}</p></div>
      </article>
    </section>
    <p v-if="status && !form" role="status">{{ status }}</p>
    <dialog v-if="form" ref="dialog" class="dialog chapter-edit" @cancel="working && $event.preventDefault()" @close="form=undefined">
      <form @submit.prevent="store()">
        <h2>{{ form.updated ? '编辑手记' : '新建手记' }}</h2>
        <label>章节标题<input v-model="form.title" maxlength="80" required /></label>
        <label>手记<textarea v-model="form.note" maxlength="2000" rows="2"/></label>
        <label>收录原话<input v-model="query" @input="limit=40" placeholder="搜索会话、发言人或原文" /></label>
        <div class="history-filters"><select v-model="day" aria-label="消息日期"><option value="">所有日期</option>
          <option v-for="date in dates" :key="date">{{ date }}</option></select><select v-model="lane" aria-label="筛选模式"><option value="">全部模式</option><option value="dialogue">手机对话</option><option value="story">剧情</option></select>
          <button type="button" class="button" :aria-pressed="onlyStars" @click="onlyStars=!onlyStars">只看收藏</button>
          <button type="button" class="button" :aria-pressed="onlyChosen" @click="onlyChosen=!onlyChosen">已选 {{ form.refs.length }}</button></div>
        <button v-if="!onlyChosen && matches.length" class="quiet" type="button" @click="includeMatches">收录筛选结果（{{ matches.length }} 条）</button>
        <div class="chapter-results"><p v-if="!matches.length" class="hint">没有匹配的原话</p>
          <label v-for="row in matches.slice(0,limit)" :key="row.key" class="chapter-choice">
            <input type="checkbox" :checked="referenceSet.has(row.key)" @change="toggle(row.key)"/>
            <span><small>{{ row.author }} · {{ row.role.name }} · {{ modeLabel[row.message.mode] }} · {{ new Date(row.message.at).toLocaleString() }}</small>{{ row.message.text }}</span></label>
          <button v-if="matches.length>limit" type="button" class="quiet" @click="limit+=40">显示更多</button></div>
        <p v-if="status" role="status">{{status}}</p>
        <footer><button class="button" type="button" :disabled="working" @click="dialog?.close()">取消</button>
          <button class="button primary" :disabled="working || !form.title.trim() || !form.refs.length">保存手记</button></footer>
      </form>
    </dialog>
  </div>
</template>
<style scoped>
.chapter-edit {width:min(620px,94vw);max-height:90vh;overflow:auto}
.chapter-edit form {display:grid;gap:12px;padding:20px}
.chapter-context {padding:0 12px;border-left:2px solid var(--line)}
.chapter-results {max-height:34vh;overflow:auto}
.dialog .chapter-choice:not(.file-label) {display:flex;flex-direction:row;align-items:flex-start;gap:10px;padding:9px 0;cursor:pointer}
.chapter-choice input {width:auto;flex:none}
.chapter-choice span {display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere}
.chapter-choice small,.chapter-line small,.chapter-line strong,.chapters .detail-row small {display:block}
.chapter-line {padding:14px 0;border-top:1px solid var(--line);overflow-wrap:anywhere}
.chapter-line p {white-space:pre-wrap}
.chapter-edit footer {display:flex;justify-content:flex-end;gap:10px}
</style>
