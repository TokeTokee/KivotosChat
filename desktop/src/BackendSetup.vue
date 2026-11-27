<script setup lang="ts">
import {ref,onMounted} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import {activeTier} from './remoteBackend';
type Kind='hermes'|'openclaw';
type State={kind:Kind;port:number;model:string;models?:string[];enabled:boolean;hasToken:boolean;installedHint:boolean;issue?:string};
const props=defineProps<{initial:Kind}>();
const emit=defineEmits<{use:[Kind];selected:[Kind]}>();
const kind=ref<Kind>('hermes'),panel=ref<State>(),port=ref(8642),token=ref(''),model=ref(''),models=ref<string[]>([]),busy=ref(false),note=ref('');
async function command(action:string){
  if(busy.value)return;
  if(activeTier.value<2 && ['enable','start'].includes(action)){note.value='启用本机后端需要 Plus 或 Pro 档。';return;}
  if(['detect','enable','start'].includes(action)&&(!Number.isInteger(port.value)||port.value<1||port.value>65535)){
    note.value='请输入 1 到 65535 之间的本机端口。';return;
  }
  busy.value=true;note.value='';
  try{
    if(action==='detect')models.value=[];
    const r=await invoke<State>('assistant_adapter',{kind:kind.value,action,port:port.value||null,token:token.value||null,model:model.value||null});
    panel.value=r;port.value=r.port;
    if(action==='status'||action==='disable'){model.value=r.model;models.value=r.model?[r.model]:[];}
    if(r.models){models.value=r.models;model.value=r.models.includes(model.value)?model.value:r.models.includes(r.model)?r.model:r.models[0]!;}
    if(action==='detect')note.value=r.issue??'网关可达，已取得可用模型。';
    if(action==='start')note.value='已提交网关启动。服务就绪后点击检测。';
    if(action==='enable'){token.value='';note.value='本机连接组件已启用。可设为默认，或在指定会话选择此后端。';}
    if(action==='disable'){token.value='';note.value='本机连接组件已关闭。';}
  }catch(e){note.value=String(e);}finally{busy.value=false;}
}
async function select(v:Kind){kind.value=v;token.value='';panel.value=undefined;models.value=[];model.value='';port.value=v==='hermes'?8642:18789;await command('status');}
async function navigatorCopy(installation=false){try{await navigator.clipboard.writeText(installation?(kind.value==='hermes'?'https://hermes-agent.nousresearch.com/docs/getting-started/installation':'https://docs.openclaw.ai/platforms/windows'):kind.value==='hermes'?'https://hermes-agent.nousresearch.com/docs/user-guide/features/api-server':'https://docs.openclaw.ai/gateway/openai-http-api');note.value='已复制教程地址';}catch{note.value='请手动复制下方地址';}}
onMounted(()=>select(props.initial));
</script>
<template><section class="content-card adapter"><h3>本机文件助手连接组件</h3>
<nav class="theme-buttons"><button v-for="v in (['hermes','openclaw'] as const)" :key="v" :disabled="busy" :aria-pressed="kind===v" :class="['button',{primary:kind===v}]" @click="emit('selected',v)">{{v==='hermes'?'Hermes':'OpenClaw'}}</button></nav>
<p>在 Plus 或 Pro 档启用组件后，已开启文件助手的会话可以选择对应的本机后端。</p>
<p v-if="panel">{{panel.enabled?'本机组件已启用':'本机组件未启用'}} · {{panel.installedHint?'发现 Windows 安装痕迹':'尚未发现 Windows 安装痕迹'}}</p>
<label>本机 API 端口<input :disabled="busy||!panel" type="number" min="1" max="65535" v-model.number="port" @input="models=[];model=''"></label>
<label>网关令牌<input :disabled="busy||!panel" type="password" autocomplete="off" v-model="token" :placeholder="panel?.hasToken?'已保存，留空沿用当前端口的令牌':'输入此网关的访问令牌'" @input="models=[];model=''"></label>
<div class="theme-buttons"><button class="button" :disabled="busy" @click="command('detect')">检测安装与连接</button><button v-if="panel?.installedHint" class="button" :disabled="busy||activeTier<2" @click="command('start')">启动本机网关</button></div>
<label v-if="models.length">网关模型<select v-model="model"><option v-for="m in models" :key="m">{{m}}</option></select></label>
<div class="theme-buttons"><button v-if="models.length" class="button primary" :disabled="busy||activeTier<2" @click="command('enable')">验证并启用连接组件</button><button v-if="panel?.enabled" class="button" :disabled="busy" @click="command('disable')">关闭组件</button><button v-if="panel?.enabled" class="button" :disabled="busy||activeTier<2" @click="emit('use',kind)">设为默认文件助手</button></div>
<p role="status">{{busy?'正在处理…':note}}</p>
<details :open="!!panel&&!panel.installedHint||!!panel?.issue"><summary>安装与接入教程</summary>
<ol v-if="kind==='hermes'"><li>从 Hermes 官方安装页安装并配置模型。WSL 安装请在对应发行版内操作。</li><li>在当前 Hermes 配置的 .env 设置 API_SERVER_ENABLED=true、API_SERVER_HOST=127.0.0.1 和 API_SERVER_KEY，然后启动或重启 hermes gateway run。</li><li>在这里填写相同的端口与令牌，检测成功后启用组件。</li></ol>
<ol v-else><li>通过 OpenClaw Windows Hub 安装网关并完成模型配置。</li><li>在网关配置中开启 gateway.http.endpoints.chatCompletions.enabled，将绑定范围设置为 loopback，启动或重启网关。</li><li>填入网关令牌，检测后选取公布的模型并启用。WSL 或 Hub 托管的网关从其原环境启动。</li></ol>
<p class="manual-url">{{kind==='hermes'?'https://hermes-agent.nousresearch.com/docs/user-guide/features/api-server':'https://docs.openclaw.ai/gateway/openai-http-api'}}</p><div class="theme-buttons"><button class="button" @click="navigatorCopy(true)">复制官方安装教程</button><button class="button" @click="navigatorCopy(false)">复制网关配置教程</button></div></details></section></template>
<style scoped>.adapter{display:grid;gap:.8rem}.adapter h3,.adapter p{margin:0}.adapter label{display:grid;gap:.3rem}.adapter input,.adapter select{max-width:34rem;padding:.6rem;font:inherit}.manual-url{overflow-wrap:anywhere}.adapter li{margin:.4rem 0}</style>
