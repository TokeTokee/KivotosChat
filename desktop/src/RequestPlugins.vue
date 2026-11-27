<script setup lang="ts">
import {onMounted,ref} from 'vue';
import {invoke} from '@tauri-apps/api/core';
import PluginConfirmation from './PluginConfirmation.vue';
const confirmation=ref<InstanceType<typeof PluginConfirmation>>();
import guide from './plugin-guide.txt?raw';
const guideDialog=ref<HTMLDialogElement>();
const copyStatus=ref(''),failed=ref(false);
async function remove(id:string){if(await confirmation.value?.ask('卸载这个请求插件？'))void change('remove',{id})}
async function copyGuide(){
  try{await navigator.clipboard.writeText(guide);copyStatus.value='已复制';}
  catch{copyStatus.value='请选中文档文字复制';}
}
type Manifest={schema:string;id:string;version:string;name:string;hooks?:{beforeRequest?:string;afterResponse?:string};effects:{toolPatch?:boolean;headerPatch?:boolean;nativeThinkingMode?:string;maxTokens?:number;traceFinish?:boolean}};
type Row={manifest:Manifest;enabled:boolean};
const items=ref<Row[]>([]),last=ref(''),note=ref(''),hookError=ref(''),busy=ref(false),picker=ref<HTMLInputElement>();
async function change(action:string,args:Record<string,unknown>={}){
  if(busy.value)return;
  busy.value=true;failed.value=false;note.value='';
  try{const result=await invoke<{items:Row[];last?:string;hookError?:string}>('request_plugins',{action,...args});items.value=result.items;last.value=result.last??'';hookError.value=result.hookError??'';}
  catch(e){failed.value=true;note.value=String(e);}
  finally{busy.value=false;}
}
async function imported(e:Event){const el=e.target as HTMLInputElement,file=el.files?.[0];el.value='';if(!file)return;
  try{
    if(file.size>16384)throw Error('插件清单上限为 16 KiB。');
    const manifest=JSON.parse((await file.text()).replace(/^\uFEFF/,''));
    await change('install',{manifest});
  }catch(err){failed.value=true;note.value=String(err);}
}
async function exportFile(manifest:Manifest){
  if(busy.value)return;busy.value=true;
  try{failed.value=false;if(await invoke<boolean>('export_request_plugin',{manifest}))note.value='已导出插件清单。';}
  catch(err){failed.value=true;note.value=String(err);}finally{busy.value=false;}
}
onMounted(()=>change('list'));
</script>
<template><section class="content-card plugins"><PluginConfirmation ref="confirmation"/><div class="theme-buttons"><h3>插件助手</h3><button class="button" @click="copyStatus='';guideDialog?.showModal()">插件接入说明</button></div>
<dialog class="dialog" @close="copyStatus=''" ref="guideDialog" aria-label="插件接入说明"><header><h3>插件接入说明</h3><button class="quiet" @click="copyGuide">{{copyStatus || "复制全文"}}</button><button class="button" autofocus @click="guideDialog?.close()">关闭</button></header><pre>{{guide}}</pre></dialog>
<p>导入请求插件清单后，勾选名称即可启用。下一次角色聊天请求会按安装顺序应用已启用的插件。</p>
<div class="theme-buttons"><button class="button" :disabled="busy" @click="picker?.click()">导入插件</button><input ref="picker" type="file" hidden accept=".json" @change="imported"></div>
<p v-if="!items.length&&!busy" class="hint">尚未安装请求插件。导入 JSON 清单后可在这里启用。</p>
<article v-for="r in items" :key="r.manifest.id"><label><input type="checkbox" :checked="r.enabled" :disabled="busy" @change="change('toggle',{id:r.manifest.id,enabled:!r.enabled})"> {{r.manifest.name}} · {{r.manifest.version}}</label><small class="status-pill" :class="{active:r.enabled}">{{r.enabled?"已启用":"待启用"}}</small>
<small v-if="r.manifest.hooks">{{[r.manifest.hooks.beforeRequest && '请求发送前',r.manifest.hooks.afterResponse && '回复解析前'].filter(Boolean).join(' · ')}}</small>
<label v-if="r.manifest.effects.nativeThinkingMode">DeepSeek 原生思考 <select :disabled="busy" :value="r.manifest.effects.nativeThinkingMode" @change="change('install',{manifest:{...r.manifest,effects:{...r.manifest.effects,nativeThinkingMode:($event.target as HTMLSelectElement).value}}})"><option value="preset">跟随模型预设</option><option value="allow">开启</option><option value="forbid">关闭</option></select></label>
<small v-if="r.manifest.effects.maxTokens">输出上限 · {{r.manifest.effects.maxTokens}} tokens</small><small v-if="r.manifest.effects.traceFinish">记录结束原因</small><p v-if="r.manifest.effects.toolPatch">可修改模型工具定义</p><p v-if="r.manifest.effects.headerPatch">可写入插件请求头</p>
<div class="theme-buttons"><button class="quiet" @click="exportFile(r.manifest)">导出清单</button><button class="quiet danger" :disabled="busy" @click="remove(r.manifest.id)">卸载</button></div></article>
<p v-if="items.some(r=>r.enabled&&r.manifest.effects.traceFinish)">最近请求 · {{last||'尚无记录'}}</p>
<p v-if="items.some(r=>r.manifest.hooks)">脚本诊断 · {{hookError || '尚无错误'}}</p><button class="quiet" :disabled="busy" @click="change('list')">刷新</button><p v-if="note" :class="{'inline-error':failed}" role="status">{{note}}</p></section></template>
<style scoped>.plugins{display:grid;gap:.85rem}.plugins p,.plugins h3{margin:0}.plugins article{display:grid;gap:.7rem;border-top:1px solid var(--line);padding-top:.8rem}.status-pill{justify-self:start;border-radius:20px;padding:3px 9px;background:var(--input);color:var(--muted)}.status-pill.active{color:var(--blue);background:var(--blue-soft)}.plugins select{font:inherit;padding:8px;color:var(--ink);background:var(--input);border:1px solid var(--line);border-radius:8px}.plugins dialog{max-width:min(42rem,90vw);max-height:80vh;padding:1rem}.plugins dialog header{position:sticky;top:0;background:var(--surface,Canvas);display:flex;align-items:center;justify-content:space-between}.plugins pre{white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.6}</style>
