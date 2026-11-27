import {createExtensionVault} from './chatExtensionVault.js';
import {ref} from 'vue';
export type Extension={schema:string;version?:string;id:string;name:string;runtime:string;components?:{id:string;name:string}[]};
export type ScriptRow={id:string;name:string;content:string;enabled:boolean;consoleMode?:boolean;buttons?:{name:string;visible?:boolean}[];messageId?:string;sourceId?:string;cardOwner?:string;cardGroup?:string;presetOwner?:string;folderOff?:boolean;treeFolder?:{type:string;id:string;name:string;enabled:boolean};button?:{enabled?:boolean;buttons?:{name:string;visible?:boolean}[]};data?:Record<string,unknown>};
export function consoleButton(s:ScriptRow){
  return (s.button?.enabled!==false&&(s.button?.buttons??s.buttons)?.find(b=>b.visible!==false&&b.name)?.name)||s.name;
}
type Store={extension?:Extension;scripts:ScriptRow[];registry?:Record<string,unknown>;epoch?:string};
const key='kivotos-chat-extension-v1';
export const treeSchema='kivotos.script-tree.v1';
export function exportScriptTree(){
  const {extension,scripts,registry}=addons.value;
  if(!extension)throw Error('请先安装会话扩展');
  return {schema:treeSchema,extension,scripts,registry:registry??{}};
}
export function restoreScriptTree(input:any){
  const extension=input?.extension, scripts=input?.scripts,registry=input?.registry;
  if(input?.schema!==treeSchema||extension?.schema!=='kivotos.chat-extension.v1'||
    ![extension.id,extension.name,extension.runtime].every(s=>typeof s==='string'&&s.trim())||
    !registry||typeof registry!=='object'||Array.isArray(registry)||!Array.isArray(scripts))
    throw Error('脚本树备份格式无效');
  const ids=new Set<string>();
  for(const row of scripts){
    if(!row||typeof row.id!=='string'||!row.id||ids.has(row.id)||typeof row.name!=='string'||
      typeof row.content!=='string'||typeof row.enabled!=='boolean'||'messageId' in row||'companions' in row)
      throw Error('脚本树条目无效');
    ids.add(row.id);
  }
  save({extension,scripts,registry});
}
export const hookWaitMs=ref(Math.max(1000,Math.min(15000,Number(globalThis.localStorage?.getItem('kivotos.hook-wait-ms'))||4500)));
export function saveHookWait(n:number){
  hookWaitMs.value=Number.isFinite(n)?Math.max(1000,Math.min(15000,Math.round(n))):4500;
  localStorage.setItem('kivotos.hook-wait-ms',String(hookWaitMs.value));
}
export function panelHeightLimit(n:number){return Number.isFinite(n)?Math.min(720,Math.max(260,Math.round(n))):260}
export const panelMaxHeight=ref(panelHeightLimit(Number(globalThis.localStorage?.getItem('kivotos.panel-max-height')??260)));
export function savePanelHeight(value:number){
  panelMaxHeight.value=panelHeightLimit(value);localStorage.setItem('kivotos.panel-max-height',String(panelMaxHeight.value));
}
const OVERFLOW_SENTINEL='{"__overflow":true}';
let extDb:Promise<IDBDatabase>|undefined;
function openExtDb(){
  if(typeof indexedDB==='undefined')return Promise.resolve(null as unknown as IDBDatabase);
  return extDb??=new Promise<IDBDatabase>((resolve,reject)=>{
    const req=indexedDB.open('kivotos-chat-extension-store-v1',1);
    req.onupgradeneeded=()=>req.result.createObjectStore('state');
    req.onerror=()=>{extDb=undefined;reject(req.error)};
    req.onsuccess=()=>resolve(req.result);
  });
}
async function writeOverflow(raw:string|null){
  const db=await openExtDb().catch(()=>null);
  if(!db)return;
  await new Promise<void>((resolve,reject)=>{
    const tx=db.transaction('state','readwrite');
    tx.oncomplete=()=>resolve();tx.onerror=tx.onabort=()=>reject(tx.error);
    const store=tx.objectStore('state');
    if(raw===null)store.delete(key);else store.put(raw,key);
  });
}
async function readOverflow():Promise<Store|null>{
  const db=await openExtDb().catch(()=>null);
  if(!db)return null;
  return new Promise((resolve)=>{
    const tx=db.transaction('state','readonly');
    const req=tx.objectStore('state').get(key);
    req.onsuccess=()=>{try{resolve(typeof req.result==='string'?JSON.parse(req.result):null)}catch{resolve(null)}};
    req.onerror=()=>resolve(null);
  });
}
function read():Store{
  try{
    const raw=globalThis.localStorage?.getItem(key);
    if(!raw||raw===OVERFLOW_SENTINEL)return {scripts:[]};
    return JSON.parse(raw);
  }catch{return {scripts:[]}}
}
export const addons=ref<Store>(read());
if(globalThis.localStorage?.getItem(key)===OVERFLOW_SENTINEL){
  void readOverflow().then(loaded=>{if(loaded&&Array.isArray(loaded.scripts))addons.value=loaded;});
}
export function changesScriptTree(scripts:unknown, registry:Record<string,unknown> | undefined){
  const current=addons.value;
  return JSON.stringify(scripts)!==JSON.stringify(current.scripts) ||
    Array.from(new Set([...Object.keys(registry??{}),...Object.keys(current.registry??{})])).filter(k=>k!=='preset').some(field=>JSON.stringify(registry?.[field])!==JSON.stringify(current.registry?.[field]));
}
export async function cleanExtensionData(extension:string,scope:'extension'|'script'|'role',id='',keepSource=false){
  for(const raw of Object.keys(localStorage)){
    if(raw[0]!=='[')continue;
    let key;try{key=JSON.parse(raw)}catch{continue}
    if(!Array.isArray(key)||key[1]!==extension)continue;
    if(key[0]==='chat-extension-vars'&&(scope==='extension'||scope==='script'&&key[2]===id)||
      key[0]==='chat-extension-shared'&&(scope==='extension'||scope==='role'&&[id,id+':dialogue',id+':story'].includes(key[3])))localStorage.removeItem(raw);
  }
  const db=createExtensionVault(extension);try{await db.purge(scope,id,keepSource)}finally{db.close()}
}
const noticeKey='chat-extension-grant-notice';
function pendingGrants():string[]{
  const raw=globalThis.localStorage?.getItem(noticeKey);
  if(raw==='1')return ['*'];
  try{const items=JSON.parse(raw??'[]');return Array.isArray(items)?items.filter(v=>typeof v==='string'):[]}catch{return []}
}
export const grantNotice=ref(pendingGrants().length>0);
function setPending(items:string[]){
  if(items.length)localStorage.setItem(noticeKey,JSON.stringify([...new Set(items)]));
  else localStorage.removeItem(noticeKey);
  grantNotice.value=items.length>0;
}
export function acknowledgeGrants(){setPending([])}
export function acknowledgeGrant(id:string,right:string){
  const token=JSON.stringify([id,right]);setPending(pendingGrants().filter(k=>k!=='*'&&k!==token));
}
export function save(next:Store,cleanup=true){
  let finishing=Promise.resolve();
  const old=addons.value;
  const owner=old.extension?.id??globalThis.localStorage?.getItem('detached-extension-owner')??undefined;
  const fullClear=!next.extension&&!next.scripts.length;
  const value={...next,registry:fullClear?undefined:next.registry,epoch:crypto.randomUUID()};
  const serialized=JSON.stringify(value);
  let overflowed=serialized.length>2*1024*1024;
  if(!overflowed){
    try{localStorage.setItem(key,serialized);void writeOverflow(null).catch(()=>{});}
    catch{overflowed=true;}
  }
  if(overflowed){
    try{localStorage.setItem(key,OVERFLOW_SENTINEL);}catch{}
    void writeOverflow(serialized).catch(e=>console.error('扩展持久化失败',e));
  }
  if(owner && cleanup){
    const removed=old.scripts.filter(s=>!next.scripts.some(n=>n.id===s.id));
    const replaced=next.extension?owner!==next.extension.id:fullClear;
    const jobs=replaced?[cleanExtensionData(owner,'extension')]:removed.map(r=>cleanExtensionData(owner,'script',r.id,next.scripts.some(s=>(s.sourceId??s.id)===(r.sourceId??r.id))));
    finishing=Promise.all(jobs).then(()=>{});void finishing.catch(e=>console.error('扩展存储清理失败',e));
  }
  if(next.extension||fullClear)localStorage.removeItem('detached-extension-owner');
  if(old.extension?.id!==next.extension?.id)localStorage.removeItem('chat-extension-tree-backup');
  const installed=new Set(next.scripts.map(row=>row.id));
  const pending=pendingGrants().filter(k=>k==='*'||next.scripts.some(row=>['request','switch','update'].some(r=>JSON.stringify([row.id,r])===k)));
  for(const row of old.scripts)if(!next.extension||old.extension?.id!==next.extension.id||old.extension?.runtime!==next.extension.runtime||!next.scripts.some(s=>s.id===row.id&&s.content===row.content)){
    const key='kivotos.extension.grant.'+row.id;let rights:Record<string,unknown>|null=null;
    try{rights=JSON.parse(localStorage.getItem(key)??'null')}catch{}
    if(installed.has(row.id))for(const k of ['request','switch','update'])if(rights?.[k]===true)pending.push(JSON.stringify([row.id,k]));
    localStorage.removeItem(key);
  }
  setPending(next.extension?pending:[]);
  addons.value=value
  return finishing;
}
export function importDiagnostics(input:any):string[] {
 const notes=new Set<string>();
 function scan(node:any){if(!node||typeof node!=='object')return;
   if(Array.isArray(node)){node.forEach(scan);return}
   if(node.custom_css || node.customCSS || node.theme?.custom_css)notes.add('已忽略酒馆整站皮肤，仅保留角色卡内样式');
   const src=typeof node.content==='string'?node.content:'';
   if(/(?:[\w.-]+\.exe\b|node:child_process)/i.test(src))notes.add('依赖桌面程序，当前原生脚本宿主无法启动该程序');
   if(/\bfetch\s*\(\s*["\x27\x60]https?:/i.test(src))notes.add('脚本含外部网络请求，服务地址或密钥需按脚本说明配置');
   for(const key of ['scripts','data','extensions','tavern_helper','TavernHelper_scripts'])scan(node[key])
 }
 scan(input);return [...notes];
}
export function install(input:any){
 if((input?.custom_css || input?.customCSS || input?.theme?.custom_css) && !input?.data && !input?.content && !input?.runtime)return;

 if(input?.schema==='kivotos.chat-extension.v1'){
  if(typeof input.runtime!=='string'||!input.runtime.trim()||typeof input.name!=='string'||typeof input.id!=='string')throw Error('扩展清单无效');
  save({extension:input,registry:(addons.value.extension?.id??localStorage.getItem('detached-extension-owner'))===input.id?addons.value.registry:{},scripts:(addons.value.extension?.id??localStorage.getItem('detached-extension-owner'))===input.id?addons.value.scripts.map(s=>({...s,enabled:false})):[]});return;
 }
 if(!addons.value.extension)throw Error('请先导入酒馆助手兼容层');
 const extensionFields=input?.data?.extensions;
 const card=extensionFields?.tavern_helper ?? (Array.isArray(extensionFields?.TavernHelper_scripts)?{scripts:extensionFields.TavernHelper_scripts}:undefined);
 const owner=card ? input.data.name : '';
 if(card && (typeof owner!=='string'||!owner.trim()||!Array.isArray(card.scripts)))throw Error('角色卡中的脚本字段无效');
 const identity=card?JSON.stringify([owner,input.data.creator??'',input.data.extensions?.card_id??input.data.description??'']):'';
 let hash=2166136261;for(let i=0;i<identity.length;i++)hash=Math.imul(hash^identity.charCodeAt(i),16777619);
 const cardGroup=owner+':'+(hash>>>0).toString(16);
 const batch:ScriptRow[]=[];
 function add(s:any,folder?:ScriptRow['treeFolder']){if(Array.isArray(s)){s.forEach(item=>add(item,folder));return}
  if(s?.type==='folder'&&Array.isArray(s.scripts)){
    const group={type:'folder',id:String(s.id||crypto.randomUUID()),name:String(s.name||'脚本文件夹'),enabled:s.enabled!==false,icon:s.icon??'',color:s.color??''};
    s.scripts.forEach((item:unknown)=>add(item,group));return
  }
  if(typeof s?.content!=='string'||typeof s.name!=='string'||!s.name.trim())throw Error('需要酒馆助手导出的脚本 JSON');
  const id=typeof s.id==='string'&&s.id?s.id:crypto.randomUUID();
  const row={...s,id,enabled:false};
  for(const key of ['messageId','cardOwner','cardGroup','companions','sourceId','presetOwner','treeFolder','folderOff','originPackage'])delete row[key];
  if(folder){row.treeFolder=folder;row.folderOff=!folder.enabled}
  if(owner){row.sourceId=id;row.cardOwner=owner;row.id='card:'+JSON.stringify([cardGroup,id]);row.cardGroup=cardGroup;}
  batch.push(row);
 }
 add(card?card.scripts:input);if(!batch.length)throw Error('没有可导入的脚本');

 const rows=new Map(addons.value.scripts.map(s=>[s.id,s]));batch.forEach(s=>{
   const oldKey=owner?'card:'+JSON.stringify([owner,(s as ScriptRow & {sourceId?:string}).sourceId]):s.id;
   const previous=rows.get(s.id)??rows.get(oldKey);
   if(previous && owner)s.enabled=previous.enabled;
   if(previous?.consoleMode!==undefined&&s.consoleMode===undefined)s.consoleMode=previous.consoleMode;
   if(oldKey!==s.id)rows.delete(oldKey);
   rows.set(s.id,s);
 });
 save({...addons.value,scripts:[...rows.values()]});
}

export function messageViewScript(id:string): ScriptRow {
  return {id:'message-view-'+id,messageId:id,name:'楼层界面',enabled:true,content:'await TavernHelper.openMessageView()'};
}
export function hasMessageView(text:string):boolean {
  return /^(?:\s*<!doctype\s+html|\s*<html\b)|^\s*```(?:html|htm)\s*$/im.test(text);
}

export function installedFloor(text:string,card?:Record<string,unknown>){
  if(!card||!text)return false;
  return card.first_mes===text||Array.isArray(card.alternate_greetings)&&card.alternate_greetings.includes(text);
}
