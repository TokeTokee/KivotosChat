<script setup lang="ts">
import {assistantReadable,type DeviceFile} from './deviceSync';
import {prettySize} from './syncExperience';
defineProps<{file:DeviceFile;tools?:boolean;transfer?:boolean;separateAnswer?:boolean;offer?:boolean;fileTask?:boolean;autoFiles?:boolean;feedback?:string;analyzing?:boolean}>();
const emit=defineEmits<{action:[name:'open'|'folder'|'original'|'cardOnly'|'read'|'file'|'pause'|'remove'|'ask'|'discuss']}>();
const act=(name:Parameters<typeof emit>[1])=>emit('action',name);
</script>
<template>    <div class="sync-file-card">
      <strong>{{ file.name }}</strong>
      <p v-if="file.instruction && !separateAnswer" class="instruction">{{ file.instruction }}</p>
      <span v-if="file.stagePack" class="hint">演出素材包 · 版本 {{file.edition}} · {{file.stageInstalled?'素材库已就绪':file.stageIssue||'按设备同步设置传输'}}</span>
      <span v-if="file.workspaceIssue" class="hint">保存工作区副本时遇到问题 · {{file.workspaceIssue}}</span>
      <span v-if="file.workspaceSaved" class="hint">已保存到电脑会话工作区</span>
      <span class="hint">{{ file.artifact ? '文件助手工作区' : file.owner === 'desktop' ? '此电脑分享' : '手机分享' }} · {{ prettySize(file.size) }} · {{ file.ready ? '本机原件可用' : file.paused ? '下载已暂停' : file.wanted ? '等待原件或正在接收' : '仅有卡片' }}</span>
      <div v-if="offer" class="original-choice" role="group" aria-label="同步已发送文件的原件">
        <span>也将原件发到手机吗？</span><div class="sync-actions"><button class="button" :class="{primary:autoFiles}" :disabled="fileTask" @click="act('original')">同步原件</button>
        <button class="button" :class="{primary:!autoFiles}" @click="act('cardOnly')">仅发卡片</button></div>
      </div>
      <template v-if="!file.ready && (file.wanted || file.paused)">
        <progress :value="file.offset ?? 0" :max="Math.max(1, file.size)" :aria-label="file.name + ' 下载进度'"></progress>
        <small>{{ prettySize(file.offset ?? 0) }} / {{ prettySize(file.size) }} · 已下载部分会保留</small>
      </template>
      <small v-if="file.owner === 'desktop' && file.sentBytes">对端已接收 {{ prettySize(file.sentBytes) }} / {{ prettySize(file.size) }}</small>
      <p v-if="file.answer && !separateAnswer" class="file-answer"><b>{{file.actorName || "文件助手"}}</b>{{file.answer}}</p>
      <small v-if="feedback" role="status">{{ feedback }}</small>
      <div class="sync-actions">
        <button v-if="file.ready || file.workspaceSaved" :class="file.artifact ? 'button primary' : 'button'" :disabled="fileTask" @click="act('open')">打开文件</button>
        <button v-if="file.artifact && file.owner==='desktop' && file.room" class="quiet" @click="act('folder')">打开所在文件夹</button>
        <button v-if="!tools && separateAnswer && assistantReadable(file)" class="quiet" @click="act('discuss')">让角色阅读并回复</button>
        <button v-if="tools && file.ready && !file.answer && assistantReadable(file)" class="quiet" :disabled="analyzing" @click="act('ask')">{{analyzing?'正在处理…':file.instruction?'处理文件要求':'介绍文件'}}</button>
        <button class="quiet" :disabled="fileTask" @click="act('remove')">从本机移除卡片</button>
        <button v-if="!file.stagePack && transfer!==false && file.ready && file.owner==='desktop' && !file.sendOriginal && !offer" class="quiet" :disabled="fileTask" @click="act('original')">发送原件到手机</button>
        <button v-if="assistantReadable(file)" class="quiet" @click="act('read')">{{tools?'用文件助手阅读':'阅读正文'}}</button>
        <button v-if="file.ready || transfer!==false && !file.wanted" class="quiet" :disabled="fileTask" @click="act('file')">
          {{ file.ready ? '另存文件' : file.paused ? '继续下载' : '下载原件' }}
        </button>
        <button v-if="file.wanted && !file.ready" class="quiet" :disabled="fileTask" @click="act('pause')">暂停下载</button>
      </div>
    </div>
</template>
<style scoped>
.sync-file-card{display:grid;gap:9px;padding:14px 17px;background:var(--surface,#fff);border:1px solid var(--line);border-radius:14px;overflow-wrap:anywhere;min-width:0;max-width:min(570px,100%);color:var(--ink,#20273a)}
.sync-actions{display:flex;gap:5px;flex-wrap:wrap;align-items:center}.sync-file-card progress{width:100%;height:6px}.instruction,.file-answer{white-space:pre-wrap;margin:0}.file-answer{border-top:1px solid var(--line);padding-top:8px}.file-answer b{display:block;margin-bottom:4px}
</style>
