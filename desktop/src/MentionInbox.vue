<script setup lang="ts">
import {computed,nextTick,ref} from 'vue';
import type {Workspace,Role,Message} from './model';
import {mentionsInWorld} from './groupConversations';
const props=defineProps<{work:Workspace}>();
const emit=defineEmits<{read:[string[]];open:[Role,Message]}>();
const rows=computed(()=>mentionsInWorld(props.work)),unread=computed(()=>rows.value.filter(r=>r.unread));
const onlyUnread=ref(true),limit=ref(40),dialog=ref<HTMLDialogElement>();
const shown=computed(()=>onlyUnread.value?unread.value:rows.value);
const open=ref(false);
async function show(){limit.value=40;open.value=true;await nextTick();dialog.value?.showModal();}
function visit(row:typeof rows.value[number]){emit('read',[row.key]);dialog.value?.close();emit('open',row.room,row.message);}
</script>
<template>
  <button class="quiet" aria-label="提到我的消息" @click="show">@我<template v-if="unread.length"> · {{unread.length}}</template></button>
  <dialog v-if="open" class="dialog" ref="dialog" aria-label="提到我的消息" @close="open=false"><section class="dialog-content"><header><h2>提到我的消息</h2><button class="quiet" @click="dialog?.close()">关闭</button></header>
    <div class="history-filters"><label class="toggle-line"><input type="checkbox" v-model="onlyUnread">只看未读</label>
      <button class="quiet" :disabled="!unread.length" @click="emit('read',unread.map(r=>r.key))">全部标为已读</button></div>
    <p v-if="!shown.length" class="hint">当前世界线没有{{onlyUnread?'未读':''}}提醒。</p>
    <button v-for="row in shown.slice(0,limit)" :key="row.key" class="detail-row" @click="visit(row)">{{row.room.name}} · {{row.message.speaker||row.room.name}}<span>{{row.message.text.slice(0,100)}}</span></button>
    <button v-if="shown.length>limit" class="quiet" @click="limit+=40">显示更多</button>
  </section></dialog>
</template>
