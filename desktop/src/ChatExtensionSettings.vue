<script setup lang="ts">
import {onMounted} from 'vue';
import {offeredLayer,loadLayerOffer,clearLayerOffer} from './extensionOffer';
onMounted(()=>{void loadLayerOffer().catch(e=>{failed.value=true;message.value=String(e)})});
async function acceptLayer(){const layer=offeredLayer.value;if(!layer||!await confirmation.value?.ask('安装来自配对设备的 '+layer.name+'？'))return;
  try{install(layer);await clearLayerOffer();failed.value=false;message.value='已安装，请核对并启用所需脚本。'}catch(e){failed.value=true;message.value=String(e)}}
import {invoke} from '@tauri-apps/api/core';
import {cleanExtensionData,exportScriptTree,hookWaitMs,saveHookWait,panelMaxHeight,restoreScriptTree,savePanelHeight} from './chatExtensions';
import PluginConfirmation from './PluginConfirmation.vue';
const confirmation=ref<InstanceType<typeof PluginConfirmation>>();
import NativeScriptSlots from "./NativeScriptSlots.vue";
import {diagnosticExport,requestDiagnostics} from "./chatRequest";
import {granted,grant,saveRetries,retryLimit} from './chatRequest';
import {computed,ref,watch} from 'vue';import {characterCardText} from './cardContainer';import {acknowledgeGrants,addons,grantNotice,install,save,importDiagnostics} from './chatExtensions';
const picker=ref<HTMLInputElement>(),message=ref(''),failed=ref(false);
const groups=computed(()=>{const map=new Map<string,typeof addons.value.scripts>();for(const row of addons.value.scripts){const key=JSON.stringify([row.cardOwner,row.presetOwner,row.treeFolder?.id]);const group=map.get(key)??[];group.push(row);map.set(key,group)}return [...map].map(([key,rows])=>({key,rows,first:rows[0]!}))});
const folded=ref<Record<string,boolean>>({});
const uninstallBox=ref<HTMLDialogElement>(),selectedIds=ref<string[]>([]),dropLayer=ref(false),purge=ref(true),removing=ref(false);
function uninstall(){selectedIds.value=[];dropLayer.value=false;purge.value=true;uninstallBox.value?.showModal()}
async function confirmUninstall(){
  removing.value=true;
  try{
    const old=addons.value,remaining=old.scripts.filter(s=>!selectedIds.value.includes(s.id));
    const owner=old.extension?.id??localStorage.getItem('detached-extension-owner');
    const nextExt=dropLayer.value?undefined:old.extension;
    const fullClear=!nextExt&&!remaining.length;
    if(dropLayer.value && owner && remaining.length)localStorage.setItem('detached-extension-owner',owner);
    await save({...old,extension:nextExt,registry:fullClear?undefined:old.registry,scripts:remaining},false);
    if(owner && purge.value){
      if(fullClear)await cleanExtensionData(owner,'extension');
      else for(const row of old.scripts.filter(s=>selectedIds.value.includes(s.id)))await cleanExtensionData(owner,'script',row.id,remaining.some(s=>(s.sourceId??s.id)===(row.sourceId??row.id)));
    }
    if(fullClear)localStorage.removeItem('detached-extension-owner');
    failed.value=false;message.value='已完成所选项目的卸载。'
  }catch(e){failed.value=true;message.value=String(e)}finally{removing.value=false;uninstallBox.value?.close()}
}
async function remove(id:string){if(await confirmation.value?.ask('移除此脚本及其存储？'))save({...addons.value,scripts:addons.value.scripts.filter(s=>s.id!==id)})}
async function load(e:Event){const el=e.target as HTMLInputElement;const f=el.files?.[0];el.value='';if(!f)return;try{const header=new Uint8Array(await f.slice(0,8).arrayBuffer());
const png=[137,80,78,71,13,10,26,10].every((v,i)=>header[i]===v);
if(!png&&f.size>1024*1024*1024)throw Error('脚本 JSON 上限 1 GiB');const raw=png?await characterCardText(f):await f.text();
failed.value=false;const parsed=JSON.parse(raw.replace(/^\uFEFF/,''));install(parsed);message.value=[...importDiagnostics(parsed),...((parsed.custom_css||parsed.customCSS||parsed.theme?.custom_css)&&!parsed.content&&!parsed.data&&!parsed.runtime?[]:['已导入，请启用要运行的脚本。'])].join(' · ')}catch(e){failed.value=true;message.value=String(e)}}
function toggleFolder(r:typeof addons.value.scripts[number]){
  const folder=r.treeFolder;if(!folder)return;
  save({...addons.value,scripts:addons.value.scripts.map(s=>s.treeFolder?.id===folder.id&&s.cardOwner===r.cardOwner&&s.presetOwner===r.presetOwner
    ?{...s,treeFolder:{...folder,enabled:!folder.enabled},folderOff:folder.enabled}:s)})
}
const treeInput=ref<HTMLInputElement>();
async function exportJson(kind:'script-tree'|'request-diagnostics'){
 try{
   failed.value=false;const data=kind==='script-tree'?exportScriptTree():diagnosticExport();
   if(await invoke<boolean>('save_local_output',{kind,text:JSON.stringify(data)}))message.value='导出完成。';
 }catch(e){failed.value=true;message.value=String(e)}
}
async function restoreFile(event:Event){
 const el=event.target as HTMLInputElement,f=el.files?.[0];el.value='';if(!f)return;
 try{
   if(f.size>1024*1024*1024)throw Error('脚本树超过 1 GiB');
   failed.value=false;const tree=JSON.parse((await f.text()).replace(/^\uFEFF/,''));
   if(await confirmation.value?.ask('用备份替换本机的会话扩展和全部脚本？')){restoreScriptTree(tree);message.value='已恢复脚本树。'}
 }catch(e){failed.value=true;message.value=String(e)}
}
type Installed={id:string;url?:string;hash?:string;version?:string;license?:string;warnings?:string[]};
const installed=computed(()=>Array.isArray(addons.value.registry?.packages)?addons.value.registry.packages as Installed[]:[]);
const hasBackup=ref(!!localStorage.getItem('chat-extension-tree-backup'));
watch(()=>addons.value.epoch,()=>{hasBackup.value=!!localStorage.getItem('chat-extension-tree-backup')});
async function restore(){if(!await confirmation.value?.ask("用上次备份替换当前脚本树？"))return;failed.value=false;const raw=localStorage.getItem('chat-extension-tree-backup');if(!raw)return;const old=JSON.parse(raw);if(old.extension!==addons.value.extension?.id){failed.value=true;message.value='回滚副本属于另一个扩展';return}save({...addons.value,scripts:old.scripts,registry:old.registry});localStorage.removeItem('chat-extension-tree-backup');hasBackup.value=false}
function disabled(){return (addons.value.registry?.disabledComponents??[]) as string[]}
function toggleComponent(id:string){save({...addons.value,registry:{...addons.value.registry,disabledComponents:disabled().includes(id)?disabled().filter(x=>x!==id):[...disabled(),id]}})}
</script>
<template><div class="extension-settings"><PluginConfirmation ref="confirmation"/>
<section class="content-card"><h3>会话扩展</h3>
<p>{{addons.extension?'导入脚本或角色卡，然后开启要在聊天中运行的脚本。':'先导入 tavern-helper.json，再导入脚本或角色卡。'}}</p>
<div v-if="addons.extension" class="actions"><strong>{{addons.extension.name}}</strong><small v-if="addons.extension.version" class="pill">{{addons.extension.version}}</small><small>已启用 {{addons.scripts.filter(r=>r.enabled&&!r.folderOff).length}} / {{addons.scripts.length}}</small></div>
<div class="actions"><button class="button primary" @click="picker?.click()">导入扩展或酒馆脚本</button><button v-if="addons.extension||addons.scripts.length" class="quiet danger" @click="uninstall">选择卸载…</button><dialog class="dialog" ref="uninstallBox"><div class="dialog-content"><header><h3>选择卸载项目</h3></header><div class="action-row"><button class="button" @click="selectedIds=addons.scripts.map(s=>s.id)">全选脚本</button><button class="button" @click="selectedIds=addons.scripts.filter(s=>!selectedIds.includes(s.id)).map(s=>s.id)">反选</button></div><label class="check-item" v-for="s in addons.scripts" :key="s.id"><input type="checkbox" v-model="selectedIds" :value="s.id"/>{{s.name}} · {{s.treeFolder?.name||s.cardOwner||s.presetOwner||'全局'}} · {{s.enabled?'开启':'关闭'}}</label><label class="check-item" v-if="addons.extension"><input type="checkbox" v-model="dropLayer"/>卸载兼容层，未勾选的脚本保留</label><label class="check-item"><input type="checkbox" v-model="purge"/>清理所选项目的本地数据</label><footer><p>已选 {{selectedIds.length}} 个脚本{{dropLayer?'及兼容层':''}}</p><button class="quiet" :disabled="removing" @click="uninstallBox?.close()">取消</button><button class="button danger" :disabled="removing||(!selectedIds.length&&!dropLayer)" @click="confirmUninstall">确认卸载</button></footer></div></dialog></div>
<input hidden ref="picker" type="file" accept=".json,.png,application/json,image/png" @change="load">
<p v-if="offeredLayer" class="notice">配对设备发来了扩展 {{offeredLayer.name}} {{offeredLayer.version}} <button class="quiet" @click="acceptLayer">查看并安装</button></p>
<p v-if="grantNotice" class="notice">脚本内容已更新，请核对并重新授予所需权限。 <button class="quiet" @click="acknowledgeGrants">知道了</button></p>
<p v-if="message" :class="failed?'inline-error':'notice'" role="status">{{message}}</p><NativeScriptSlots slot-name="settings"/></section>
<section class="content-card"><h3>已安装脚本</h3><p v-if="!groups.length" class="empty">脚本列表为空。导入脚本或带脚本的角色卡后，可在这里设置运行方式和权限。</p>
<div v-for="g in groups" :key="g.key"><div v-if="g.first.treeFolder" class="actions"><button class="quiet" :aria-expanded="!folded[g.key]" @click="folded[g.key]=!folded[g.key]">{{folded[g.key]?'▸':'▾'}} {{g.first.treeFolder.name}}</button><button class="quiet" @click="toggleFolder(g.first)">{{g.first.folderOff?'启用分组':'暂停分组'}}</button></div>
<template v-if="!folded[g.key]"><article v-for="r in g.rows" :key="r.id"><div class="actions"><label><input type="checkbox" :checked="r.enabled" @change="save({...addons,scripts:addons.scripts.map(s=>s.id===r.id?{...s,enabled:!s.enabled}:s)})"><strong>{{r.name}}</strong></label><small>{{r.cardOwner||r.presetOwner||'全局'}}</small><small class="pill" :class="{active:r.enabled&&!r.folderOff}">{{r.folderOff?'分组已暂停':r.enabled?'已启用':'待启用'}}</small><button class="quiet danger remove" @click="remove(r.id)">移除</button></div>
<div class="sub"><small>运行方式</small><label><input type="checkbox" :checked="!!r.consoleMode" @change="save({...addons,scripts:addons.scripts.map(s=>s.id===r.id?{...s,consoleMode:!s.consoleMode}:s)})">控制台模式</label>
<small>权限授权</small><div class="actions"><label v-for="item in (['request','switch','update'] as const)" :key="item"><input type="checkbox" :checked="granted(r,item)" @change="grant(r,item,($event.target as HTMLInputElement).checked)">{{{request:'允许参与模型请求',switch:'允许切换渠道',update:'允许更新脚本树'}[item]}}</label></div></div></article></template></div></section>
<section class="content-card"><h3>运行参数与备份</h3><div class="fields"><label>原生请求钩子等待时间 <span><input type="number" min="1000" max="15000" :value="hookWaitMs" @change="(e:Event)=>{const el=e.target as HTMLInputElement;saveHookWait(el.valueAsNumber);el.value=String(hookWaitMs)}"> ms</span></label>
<label>内联面板高度上限 <span><input type="number" min="260" max="720" :value="panelMaxHeight" @change="(e:Event)=>{const el=e.target as HTMLInputElement;savePanelHeight(el.valueAsNumber);el.value=String(panelMaxHeight)}"> px</span></label>
<label>截断续写次数 <select :value="retryLimit" @change="saveRetries(Number(($event.target as HTMLSelectElement).value))"><option v-for="n in [0,1,2,3]" :key="n">{{n}}</option></select></label></div><div class="actions backup"><button v-if="addons.extension" class="button" @click="exportJson('script-tree')">导出脚本树</button><button class="button" @click="treeInput?.click()">从文件恢复脚本树</button><input hidden type="file" ref="treeInput" accept="application/json,.json" @change="restoreFile">
<button v-if="hasBackup" class="button" @click="restore">恢复上次脚本树</button></div></section>
<section class="content-card"><h3>高级设置</h3><details><summary>请求钩子诊断</summary><div class="log"><p v-if="!requestDiagnostics.length">暂无请求记录</p><p v-for="(r,i) in requestDiagnostics" :key="i">{{r.room}} · {{r.summary}}</p></div><div class="actions"><button class="quiet" @click="exportJson('request-diagnostics')">导出请求诊断</button><button class="quiet" @click="requestDiagnostics.splice(0)">清空显示</button></div></details>
<details v-if="addons.extension?.components?.length"><summary>原生接口组件</summary><div class="fields"><label v-for="c in addons.extension.components" :key="c.id"><input type="checkbox" :checked="!disabled().includes(c.id)" @change="toggleComponent(c.id)">{{c.name}}</label></div></details>
<details v-if="installed.length"><summary>来源与许可</summary><article v-for="pkg in installed" :key="pkg.id"><strong>{{pkg.id}}</strong> · {{pkg.version||pkg.hash?.slice(0,10)}} <small class="pill">{{pkg.license||'上游未声明'}}</small><p>{{pkg.url}}</p><p class="inline-error" v-for="n in pkg.warnings" :key="n">{{n}}</p></article></details></section></div></template>
<style scoped>
.extension-settings,.content-card,.sub{display:grid;gap:12px}.extension-settings :is(p,h3){margin:0}.actions,label{display:flex;align-items:center;gap:7px}.actions{flex-wrap:wrap;gap:8px 14px}
article,details,.empty{padding:12px;border:1px solid var(--line);border-radius:12px;overflow-wrap:anywhere}article+article{margin-top:8px}.remove{margin-left:auto}.sub{margin-top:10px;padding:10px;background:var(--input);border-radius:9px}
input[type=checkbox]{accent-color:var(--blue)}.pill{background:var(--input);color:var(--muted);padding:3px 8px;border-radius:20px}.active,.notice{background:var(--blue-soft);color:var(--blue)}.notice{padding:10px;border-inline-start:3px solid var(--blue);border-radius:6px}
.fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr));gap:12px 16px}.fields>label:has(select),.fields>label:has(input[type=number]){align-items:start;flex-direction:column}.fields :is(select,input[type=number]){background:var(--input);color:var(--ink);border:1px solid var(--line);border-radius:9px;padding:8px 10px}.log{max-height:240px;overflow:auto;font-family:monospace;overflow-wrap:anywhere}.log p{padding-block:4px}summary{cursor:pointer;padding:4px}summary:hover{color:var(--blue)}details[open]>summary{margin-bottom:8px}
</style>
