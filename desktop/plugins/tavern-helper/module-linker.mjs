import {parse} from './lexer.asm.mjs';

// Resolve imports as if the entry lives in SillyTavern's third-party extension directory.
// Only the known frontend modules below are provided by the native adapter.
const virtualEntry='https://tavern.invalid/scripts/extensions/third-party/package/index.js';
const frontendModules={
  '/script.js':{getRequestHeaders:'getRequestHeaders',getContext:'getContext',eventSource:'eventSource',event_types:'eventTypes',name1:'name1',name2:'name2',
    chat:'chat',characters:'characters',getCurrentChatId:'getCurrentChatId',saveSettingsDebounced:'saveSettingsDebounced',
    saveMetadata:'saveMetadata',saveChatConditional:'saveChatConditional',saveChat:'saveChat',substituteParams:'substituteParams',substituteParamsExtended:'substituteParamsExtended',
    messageFormatting:'messageFormatting',setExtensionPrompt:'setExtensionPrompt',generateQuietPrompt:'generateQuietPrompt',Generate:'generate'},
  '/scripts/extensions.js':{loadExtensionSettings:'loadExtensionSettings',getContext:'getContext',extension_settings:'extensionSettings',writeExtensionField:'writeExtensionField'},
  '/scripts/st-context.js':{getContext:'getContext'},
  '/scripts/world-info.js':{loadWorldInfo:'loadWorldInfo'},
  '/scripts/popup.js':{Popup:'Popup',POPUP_TYPE:'POPUP_TYPE',POPUP_RESULT:'POPUP_RESULT',callGenericPopup:'callGenericPopup'},
  '/scripts/i18n.js':{t:'t',translate:'translate',getCurrentLocale:'getCurrentLocale',addLocaleData:'addLocaleData'},
  '/scripts/slash-commands.js':{executeSlashCommandsWithOptions:'executeSlashCommandsWithOptions'},
  '/scripts/slash-commands/SlashCommand.js':{SlashCommand:'SlashCommand'},
  '/scripts/slash-commands/SlashCommandParser.js':{SlashCommandParser:'SlashCommandParser'},
  '/scripts/slash-commands/SlashCommandArgument.js':{SlashCommandArgument:'SlashCommandArgument',SlashCommandNamedArgument:'SlashCommandNamedArgument',ARGUMENT_TYPE:'ARGUMENT_TYPE'},
  '/scripts/slash-commands/SlashCommandNamedArgument.js':{SlashCommandNamedArgument:'SlashCommandNamedArgument'}
};
// A precompiled Vue component and its store must share the same reactive runtime.
const browserLibraries={
  ejs:['ejs','3.1.10'],vue:['Vue','3.5.45'], 'vue-router':['VueRouter','4.6.4'], pinia:['Pinia','3.0.4'],
  'async-wait-until':['asyncWaitUntil','2.0.31'], lodash:['_','4.17.21'], jquery:['jQuery','3.7.1'],
  zod:['z','4.4.3'],yaml:['YAML','2.9.1']
};
function bundledLibrary(spec){
  if(Object.hasOwn(browserLibraries,spec))return spec;
  const match=/^https:\/\/(?:cdn|testingcf|fastly|gcore)\.jsdelivr\.net\/npm\/([a-z-]+)(?:@([^/]+))?\/\+esm$/.exec(spec);
  if(!match||!Object.hasOwn(browserLibraries,match[1]))return;
  if(!match[2]||match[2]===browserLibraries[match[1]][1])return match[1];
}
function knownModule(path,virtual=virtualEntry){
  if(!/^(?:\.{1,2}\/|\/(?!\/))/.test(path))return;
  const url=new URL(path,virtual);
  return url.origin==='https://tavern.invalid'&&Object.hasOwn(frontendModules,url.pathname)?url.pathname:undefined;
}
function applyImports(source,fn,base){
  if(!/\b(?:import|export)\b/.test(source))return source;
  const edits=[];
  for(const spec of parse(source)[0]){
    if(spec.d===-2){
      if(base&&source.slice(spec.e,spec.e+4)==='.url')edits.push([spec.s,spec.e+4,JSON.stringify(base)]);
      continue;
    }
    if(typeof spec.n!=='string')continue;
    const next=fn(spec.n);
    if(next&&next!==spec.n)edits.push([spec.d<0?spec.s-1:spec.s,spec.d<0?spec.e+1:spec.e,JSON.stringify(next)]);
  }
  for(const [a,b,value] of edits.reverse())source=source.slice(0,a)+value+source.slice(b);
  return source;
}
export async function packageModules(entry,source,fetchText,root=new URL('.',entry).href){
  const base=new URL(root),files=new Map([[entry,source]]);let size=source.length;
  const virtual=url=>new URL(url.slice(base.href.length),virtualEntry).href;
  for(const [url,code] of files){
    if(!/\b(?:import|export)\b/.test(code))continue;
    for(const ref of parse(code)[0]){
      if(typeof ref.n!=='string'||!(/^(?:\.{1,2}\/|\/|https?:\/\/)/.test(ref.n))||knownModule(ref.n,virtual(url)))continue;
      const target=new URL(ref.n,url);
      if(!target.href.startsWith(base.href)||files.has(target.href))continue;
      if(files.size>=128||size>=1200000)throw Error('扩展的本地模块超过脚本库容量');
      const dep=await fetchText(target.href,1200000-size);size+=dep.length;files.set(target.href,dep);
    }
  }
  return {entry,root:base.href,files:[...files]};
}
export function installModuleLinker(){
  const bridges=new Map(),urls=new Set();
  const blob=source=>{const url=URL.createObjectURL(new Blob([source],{type:'text/javascript'}));urls.add(url);return url};
  function bridge(path){
    if(bridges.has(path))return bridges.get(path);
    let source='const ctx=globalThis.SillyTavern;\n';
    for(const [name,key] of Object.entries(frontendModules[path])){
      // Modules retain these exports when messages arrive. Bind iteration to one snapshot.
      source+=['chat','characters'].includes(key)?'export const '+name+'=new Proxy([],{get(_,k){const a=ctx.'+key+',v=a[k];return typeof v==="function"?v.bind(a):v},has(_,k){return k in ctx.'+key+'},ownKeys(){return Reflect.ownKeys(ctx.'+key+')},getOwnPropertyDescriptor(_,k){return k==="length"?Reflect.getOwnPropertyDescriptor(_,k):Reflect.getOwnPropertyDescriptor(ctx.'+key+',k)}});\n':
        'export const '+name+'=ctx.'+key+';\n';
    }
    const url=blob(source);bridges.set(path,url);return url;
  }
  function library(name){
    const key='library:'+name;if(bridges.has(key))return bridges.get(key);
    const global=browserLibraries[name][0],value=globalThis[global];
    const source=['const lib=globalThis['+JSON.stringify(global)+'];'];
    let i=0;
    for(const k of Object.keys(value)){
      if(!/^[a-zA-Z_$][a-zA-Z0-9_$]*$/.test(k)||k==='default'||k==='__esModule')continue;
      source.push('const m'+i+'=lib['+JSON.stringify(k)+'];export {m'+i+' as '+k+'};');i++;
    }
    source.push('export default lib.default??lib;');
    const url=blob(source.join('\n'));bridges.set(key,url);return url;
  }
  function builtin(spec,virtual){const name=bundledLibrary(spec);if(name)return library(name);const path=knownModule(spec,virtual);return path?bridge(path):null}
  const link=source=>applyImports(source,s=>builtin(s));
  async function run({entry,files,root},css){
    const base=new URL(root??'.',entry),names=new Map(),imports=Object.create(null),prefix='th-addon-'+crypto.randomUUID()+'/';
    files.forEach(([url],i)=>names.set(url,prefix+i));
    const modules=new Map(files),built=new Map(),active=new Set();let needsMap=false;
    function build(url){
      if(built.has(url))return built.get(url);
      if(active.has(url)){needsMap=true;return names.get(url)}
      active.add(url);
      const virtual=new URL(url.slice(base.href.length),virtualEntry).href;
      const code=modules.get(url);
      const result=applyImports(code,s=>{
        const local=builtin(s,virtual);if(local)return local;
        if(!s.startsWith('.')&&!s.startsWith('/')&&!/^https?:/.test(s))return null;
        const absolute=new URL(s,url).href;return modules.has(absolute)?build(absolute):absolute;
      },url);
      const out=blob(result);built.set(url,out);active.delete(url);imports[names.get(url)]=out;return out;
    }
    const main=build(entry);
    if(needsMap){
      const map=document.createElement('script');map.type='importmap';map.textContent=JSON.stringify({imports});document.head.append(map);
    }
    if(css&&typeof css==='object'){
      const sheet=document.createElement('style');sheet.textContent=css.text;document.head.append(sheet);
    }else if(css){const sheet=document.createElement('link');sheet.rel='stylesheet';sheet.href=css;document.head.append(sheet)}
    return import(main);
  }
  if(typeof window!=='undefined')window.addEventListener('pagehide',()=>{for(const url of urls)URL.revokeObjectURL(url);urls.clear()},{once:true});
  return {link,run};
}
