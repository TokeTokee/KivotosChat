<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { activeTier, offlineRole } from './remoteBackend';
import type { Role, Workspace } from './model';
const props=defineProps<{role:Role;workspace:Workspace;save:()=>unknown}>();
const opened=ref(false);
watch(()=>props.role.id,()=>opened.value=false);
const bridges=computed(()=>props.workspace.providers.filter(p=>p.model==='openclaw/main' && p.hasKey && /^https:\/\//i.test(p.base)));
function select(kind:string) {
  if(kind==='hermes' || kind==='wifi-hermes' || kind==='wifi-openclaw') props.role.remoteBackend={kind};
  else if(kind==='api') delete props.role.remoteBackend;
  else props.role.remoteBackend={kind:'openclaw',provider:kind};
  
  opened.value=false; void props.save();
}
function backendLabel() {
  if (props.role.remoteBackend?.fallback) return '普通 API · 临时';
  switch (props.role.remoteBackend?.kind) {
    case 'hermes': return 'Hermes（服务器）';
    case 'openclaw': return 'OpenClaw（服务器）';
    case 'wifi-hermes': return 'Wi-Fi 版 Hermes';
    case 'wifi-openclaw': return 'Wi-Fi 版 OpenClaw';
    default: return '聊天后端';
  }
}
function fallback(value:boolean) {
  if(!props.role.remoteBackend)return;
  props.role.remoteBackend.fallback=value; props.role.remoteBackend.hidden=false;
   void props.save();
}
function hide(value:boolean) { if(props.role.remoteBackend){props.role.remoteBackend.hidden=value; void props.save();} }
</script>
<template>
  <div class="remote-backend">
    <button type="button" class="quiet" :aria-expanded="opened" @click="opened=!opened">{{backendLabel()}}</button>
    <div v-if="opened" class="remote-menu">
      <button type="button" class="quiet" @click="select('api')">普通聊天 API</button>
      <button type="button" class="quiet" @click="select('wifi-openclaw')">Wi-Fi 版 OpenClaw（局域网直连）</button>
      <button type="button" class="quiet" @click="select('wifi-hermes')">Wi-Fi 版 Hermes（局域网直连）</button>
      <template v-if="activeTier===3">
        <button type="button" class="quiet" @click="select('hermes')">Hermes（服务器转发）</button>
        <button type="button" v-for="p in bridges" :key="p.id" class="quiet" @click="select(p.id)">OpenClaw（服务器）· {{p.name}}</button>
        <small v-if="!bridges.length">使用 OpenClaw（服务器）可在模型设置中添加 HTTPS 的 openclaw/main 网关。</small>
      </template>
    </div>
    <div v-if="role.remoteBackend && offlineRole[role.id] && !role.remoteBackend.fallback" class="remote-menu">
      <p>后端暂时离线。切换后可重试这条消息。</p><button type="button" class="button" @click="fallback(true)">临时使用普通 API</button>
    </div>
    <div v-else-if="role.remoteBackend?.fallback" class="fallback-actions">
      <button type="button" v-if="role.remoteBackend.hidden" class="quiet" @click="hide(false)">展开</button>
      <template v-else><button type="button" class="quiet" @click="fallback(false)">恢复原后端</button><button type="button" class="quiet" @click="hide(true)">收起</button></template>
    </div>
  </div>
</template>
<style scoped>
.remote-backend{position:relative}.remote-menu{position:absolute;right:0;top:100%;width:min(260px,65vw);padding:12px;display:grid;gap:5px;background:var(--surface,#fff);color:var(--text,#19243a);border:1px solid var(--line,#ccd3dc);border-radius:12px;z-index:6}.remote-menu .quiet{text-align:left}.fallback-actions{display:flex;flex-wrap:wrap}
</style>
