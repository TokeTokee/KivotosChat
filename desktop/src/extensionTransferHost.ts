import {addons,save} from './chatExtensions';
import {createExtensionVault} from './chatExtensionVault.js';
import {storeLayerOffer} from './extensionOffer';
import {runManualExtensionTransfer} from './extensionTransfer.js';
import type {Workspace} from './model';
function storedPreferences(){
  const result:Record<string,string>={};
  for(const key of Object.keys(localStorage)){
    if(/^\["chat-extension-(vars|shared)","tavern-helper",/.test(key)){
      const value=localStorage.getItem(key);
      if(value!==null)result[key]=value;
    }
  }
  return result;
}
let lastStamp='',lastWire:Workspace['addonWire'],lastBase:Workspace['addonBaseline'];
export async function prepareExtensionSync(current:()=>Workspace,commit:(s:Workspace,before?:string)=>Promise<void>,active:()=>boolean,publish:boolean){
  if(!active())return;
  const s=current(),lib=addons.value,prefs=storedPreferences();
  const stamp=JSON.stringify([publish,lib.epoch,prefs,localStorage.getItem('chat-extension-vault-clock')]);
  if(stamp===lastStamp&&lastWire===s.addonWire&&lastBase===s.addonBaseline)return;
  const plan=await runManualExtensionTransfer(lib,prefs,s.addonBaseline??{},s.addonWire??{},publish,createExtensionVault);
  if(!plan||!active())return;
  if(addons.value!==lib||JSON.stringify(storedPreferences())!==JSON.stringify(prefs))throw Error('插件资料刚刚更新，稍后继续同步');
  const c=current();
  if(JSON.stringify(c.addonWire)!==JSON.stringify(s.addonWire)||JSON.stringify(c.addonBaseline)!==JSON.stringify(s.addonBaseline))throw Error('插件同步资料已更新，稍后继续');
  for(const [key,raw] of Object.entries(plan.prefs)){if(raw===null)localStorage.removeItem(key);else localStorage.setItem(key,raw)}
  if(plan.offer){
    await storeLayerOffer(plan.offer);
    if(!lib.extension && !localStorage.getItem('detached-extension-owner'))localStorage.setItem('detached-extension-owner',plan.offer.id);
  }
  if(plan.library)save({...lib,...plan.library});
  if(Object.keys(plan.prefs).length)window.dispatchEvent(new Event('chat-extension-shared'));
  if(Object.keys(plan.outgoing).length||JSON.stringify(plan.baseline)!==JSON.stringify(c.addonBaseline??{})){
    const before=JSON.stringify(c), next:Workspace=JSON.parse(before);
    next.addonBaseline=plan.baseline;
    const records=next.addonWire??={};
    for(const [key,row] of Object.entries(plan.outgoing)){if(row)records[key]=row;else delete records[key]}
    await commit(next,before);
  }
  lastStamp=stamp;lastWire=current().addonWire;lastBase=current().addonBaseline;
}

