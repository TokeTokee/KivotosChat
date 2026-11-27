import {installModuleLinker} from './module-linker.mjs';
import {installQuickReplies} from './quick-replies.mjs';
import {installCardScripts} from './card-scripts.mjs';
import {installBuiltins} from './host-builtins.mjs';
import {installSlash} from './slash.mjs';
import {installPopup} from './popup.mjs';
import {installEventDelivery} from './event-delivery.mjs';
import {installFrontendApi} from './frontend-api.mjs';
import {installWebStorage} from './web-storage.mjs';
import {installContext} from './context.mjs';
import {installDisplay} from './display.mjs';
import {installCharacters} from './characters.mjs';
import {installRegistry} from './registry.mjs';
import {installMedia} from './media.mjs';
import {installCustomModel} from './custom-model.mjs';
import {installConfiguration} from './configuration.mjs';
import {installPersonas} from './personas.mjs';
import {installButtons} from './buttons.mjs';
import {installVariableEditor} from './variable-editor.mjs';
import {installAlternatives} from './alternatives.mjs';
import {installLibrary} from './library.mjs';
import {installResources} from './resources.mjs';
import {installLorebook} from './lorebook.mjs';
import {templateService} from './template-service.mjs';
import {installShared} from './shared.mjs';
import {installFetchFacade} from './compat-fetch.mjs';
import {installGeneration} from './generation.mjs';
import {installInterface} from './interface.mjs';
import {installRecordApi} from './records.mjs';

export function activate(host){
  let onListeners=()=>{},onSubscriptions=()=>{};
  let promptRegistration;
  const listenersChanged=()=>{onListeners();onSubscriptions();
    host.observeGeneration?.(!!(handlers.get(events.GENERATION_ENDED)?.size||handlers.get(events.GENERATION_STOPPED)?.size));
    const active=handlers.get(events.CHAT_COMPLETION_PROMPT_READY)?.size;
    if(host.features?.requestHooks && active && !promptRegistration)promptRegistration=host.registerRequestHook({before:async req=>{
      const data=structuredClone(req);data.chat=data.messages;const before=data.messages;await emit(events.CHAT_COMPLETION_PROMPT_READY,data,false);if(data.messages===before&&data.chat!==before)data.messages=data.chat;
      const patch={};if(JSON.stringify(data.messages)!==JSON.stringify(req.messages))patch.messages=data.messages;
      for(const k of Object.keys(data.options??{}))if(JSON.stringify(req.options[k])!==JSON.stringify(data.options[k]))patch[k]=data.options[k];
      if(JSON.stringify(data.headers)!==JSON.stringify(req.headers))patch.headers=data.headers;return patch}});
    if(!active && promptRegistration){promptRegistration();promptRegistration=null}
  };
  const handlers=new Map(), script=host.script;
  const events={CHAT_COMPLETION_PROMPT_READY:'chat_completion_prompt_ready',GENERATION_ENDED:'generation_ended',GENERATION_STOPPED:'generation_stopped',MODEL_CHANGED:'model_changed',APP_READY:'app_ready',MESSAGE_SENT:'message_sent',MESSAGE_RECEIVED:'message_received',MESSAGE_UPDATED:'message_updated',MESSAGE_EDITED:'message_edited',MESSAGE_SWIPED:'message_swiped',USER_MESSAGE_RENDERED:'user_message_rendered',CHARACTER_MESSAGE_RENDERED:'character_message_rendered',MESSAGE_DELETED:'message_deleted',CHAT_CHANGED:'chat_id_changed',CHAT_COMPLETION_SETTINGS_READY:'chat_completion_settings_ready',GENERATION_STARTED:'generation_started',GENERATION_AFTER_COMMANDS:'GENERATION_AFTER_COMMANDS',GENERATE_AFTER_DATA:'generate_after_data'};
  const listen=(type,fn,once=false)=>{
    if(!handlers.has(type))handlers.set(type,new Map());
    handlers.get(type).set(fn,once);
    listenersChanged();return {stop:()=>{handlers.get(type)?.delete(fn);listenersChanged()}};
  };
  async function emit(type,...args){
    if(typeof type==='string' && type.startsWith('button:'))host.post('buttonAck',{name:type,handled:(handlers.get(type)?.size??0)>0});
    for(const [fn,once] of [...(handlers.get(type)??[])]){if(once){handlers.get(type).delete(fn);listenersChanged()}await fn(...args)}
  }
  function messages(range,options={}){
    const rows=host.current.rows,last=rows.length-1;
    const m=String(range).replaceAll('{{lastMessageId}}',String(last)).match(/^(-?\d+)(?:-(-?\d+))?$/);
    if(!m)throw Error('不支持的楼层范围 '+range);
    const index=n=>Number(n)<0?rows.length+Number(n):Number(n);
    const lo=Math.max(0,index(m[1])),hi=Math.min(last,index(m[2]??m[1]));
    if(hi<lo)return [];
    return rows.slice(lo,hi+1).map((r,i)=>({message_id:lo+i,name:r.name,role:r.system?'system':r.mine?'user':'assistant',message:r.text,is_hidden:r.hidden===true,data:structuredClone(host.current.shared?.message?.[r.id]??{}),extra:{},...(options.include_swipes?{swipe_id:0,swipes:[r.text],swipes_data:[{}],swipes_info:[{}]}:{})})).filter(r=>(!options.role||options.role==='all'||options.role===r.role)&&(!options.hide_state||options.hide_state==='all'||(options.hide_state==='hidden')===r.is_hidden))
  }
  let buttons=script.button?.enabled===false?[]:[...(script.button?.buttons??script.buttons??[])];
  const buttonEvent=n=>'button:'+script.id+':'+n;
  const draw=()=>{host.post('consoleButtons',buttons.filter(b=>b.visible!==false&&typeof b.name==='string'&&b.name).map(b=>b.name));const root=document.querySelector('main');root.replaceChildren(...Array.from(root.children??[]).filter(c=>c.hasAttribute('data-card-controls')));for(const item of buttons){if(item.visible===false)continue;const b=document.createElement('button');b.textContent=item.name;b.onclick=()=>api.eventEmit(buttonEvent(item.name)).catch(e=>document.querySelector('output').textContent=String(e));root.append(b)}};
  let vars=structuredClone(host.current.vars??script.data??{});
  function scopeOf(o){
    const scope=o?.type??'chat';
    if(['global','chat','character','message'].includes(scope)||(scope==='script'&&(!o.script_id||o.script_id===(script.sourceId??script.id))))return scope;
    throw Error('当前支持 script、chat、global、character、message 变量作用域');
  }
  const rowId=o=>{const index=o.message_id??'latest';const row=host.current.rows.at(index==='latest'?-1:index);
    if(!row||(index!=='latest'&&!Number.isInteger(index)))throw Error('楼层不存在');return row.id};
  const api={
    registerRequestHook:h=>host.features?.requestHooks?host.registerRequestHook(h):()=>{},
    setPanel:(open,title)=>host.features?.overlayPanel&&host.post('panel',{open:!!open,title}),
    getEventListenerCounts:()=>Object.freeze(Object.fromEntries([...handlers].map(([k,v])=>[k,v.size]))),
   getChatMessages:messages,getLastMessageId:()=>host.current.rows.length-1,getCurrentChatId:()=>host.current.room,
   getScriptId:()=>script.sourceId??script.id,getScriptName:()=>script.name,getButtonEvent:buttonEvent,getScriptButtons:()=>structuredClone(buttons),
   replaceScriptButtons:b=>{buttons=structuredClone(b);draw()},appendInexistentScriptButtons:b=>{for(const item of b)if(!buttons.some(x=>x.name===item.name))buttons.push(item);draw()},
   getVariables:o=>{const scope=scopeOf(o);return structuredClone(scope==='script'?vars:(scope==='message'?host.current.shared?.message?.[rowId(o)]:host.current.shared?.[scope])??{})},
   replaceVariables:(v,o)=>{const scope=scopeOf(o);if(!v||typeof v!=='object'||Array.isArray(v))throw Error('变量必须是对象');
     if(scope==='script'){vars=structuredClone(v);host.post('vars',vars)}else if(scope==='message'){
       const row=rowId(o);((host.current.shared??={}).message??={})[row]=structuredClone(v);host.post('shared',{scope,row,data:v});void api.eventEmit('kivotos:tavern-helper:variables-updated',scope,host.current.rows.findIndex(r=>r.id===row));
     }else{(host.current.shared??={})[scope]=structuredClone(v);host.post('shared',{scope,data:v});void api.eventEmit('kivotos:tavern-helper:variables-updated',scope,-1)}},
   eventOn:(e,f)=>listen(e,f),eventOnce:(e,f)=>listen(e,f,true),eventEmit:emit,eventRemoveListener:(e,f)=>{handlers.get(e)?.delete(f);listenersChanged()},

  };
  api.updateVariablesWith=(fn,o)=>{
    const save=value=>{api.replaceVariables(value,o);return value};
    const result=fn(api.getVariables(o));return result?.then?result.then(save):save(result);
  };
  api.eventClearEvent=e=>{handlers.delete(e);listenersChanged()};
  api.eventClearListener=fn=>{for(const map of handlers.values())map.delete(fn);listenersChanged()};
  api.eventClearAll=()=>{handlers.clear();listenersChanged()};
  api.eventMakeFirst=(e,f)=>{handlers.get(e)?.delete(f);handlers.set(e,new Map([[f,false],...(handlers.get(e)??[])]));listenersChanged();return {stop:()=>{handlers.get(e)?.delete(f);listenersChanged()}}};
  api.eventMakeLast=(e,f)=>{handlers.get(e)?.delete(f);return listen(e,f)};
  
  api.insertOrAssignVariables=(values,o)=>api.updateVariablesWith(old=>_.merge(old,values),o);
  api.insertVariables=(values,o)=>api.updateVariablesWith(old=>_.defaultsDeep(old,values),o);
  api.deleteVariable=(path,o)=>{const vars=api.getVariables(o);const found=_.has(vars,path);if(found){_.unset(vars,path);api.replaceVariables(vars,o)}return {variables:vars,delete_occurred:found}};
  api.substitudeMacros=text=>String(text).replace(/{{(user|char|lastMessageId|lastMessage)}}/gi,(_,key)=>({user:api.getCurrentPersonaName?.()??host.current.user,char:host.current.name,lastmessageid:String(api.getLastMessageId()),lastmessage:host.current.rows.at(-1)?.text??''})[key.toLowerCase()]);
  api.substituteMacros=api.substitudeMacros;
  const observers=new Map();
  const observe=(name,fn)=>observers.set(name,fn);
  let internal=()=>{};
  host.onEvent?.((name,...args)=>name==='kivotos:tavern-helper:services:1'?internal(...args):observers.has(name)?observers.get(name)(...args):emit(name,...args));
  host.onReady?.(async()=>{await emit(events.APP_READY);await emit(events.CHAT_CHANGED,host.current.room)});
  api.eventEmit=async(name,...args)=>{host.post('event',{name,args});await emit(name,...args)};
  api.eventEmitAndWait=api.eventEmit;
  installRecordApi(host,api);
  const personas=host.features?.storage?installPersonas(host,api,observe):null;
  const library=personas?installLibrary(host,api,observe,personas):null;
  installLorebook(api);
  installInterface(host,api);
  Object.defineProperty(api,Symbol.for('kivotos.template-service'),{value:()=>templateService(host,api)});
  installShared(host,api,listener=>{internal=listener});
  const config=library?installConfiguration(host,api,observe):null;
  const media=library?installMedia(host,api,observe):null;
  const life={active:()=>[events.GENERATION_STARTED,events.GENERATION_AFTER_COMMANDS].some(e=>handlers.get(e)?.size),
    listen:fn=>{onListeners=fn},before:async()=>{await emit(events.GENERATION_STARTED,'normal',{},false);await emit(events.GENERATION_AFTER_COMMANDS,'normal',{},false)}};
  const loadButtons=library?installButtons(host,api,observe):null;
  const variables=library?installVariableEditor(host,api,observe):null;
  const pages=library?installAlternatives(host,api,observe):null;
  const resources=library?installResources(host,api,library,life,personas):null;
  installGeneration(host,api,emit,config,installCustomModel(api),resources?.collect);
  const native=!!host.features?.nativeLibrary;
  if(native)onSubscriptions=installEventDelivery(host,api,observe,handlers,emit);
  const contacts=native?installCharacters(host,api,observe):null;
  const registry=native?installRegistry(host,api,observe):null;
  const reflect=native?installDisplay(host,api,observe):null;
  if(native)observe('kivotos:tavern-helper:reload-room',()=>api.reloadIframe());
  const browserStorage=native?installWebStorage(host,observe):null;
  const st=installContext(host,api,events,observe);
  const modules=installModuleLinker();
  globalThis[Symbol.for('kivotos.tavern.modules')]=modules;
  // The native bootstrap executes this same script object once activation resolves.
  if(host.script.content&&!host.script.originPackage)host.script.content=modules.link(host.script.content);
  if(library)installQuickReplies(host,api);
  if(native)installFrontendApi(host,api,st.context);
  installPopup(st.context);
  installSlash(host,api,st.context,observe);
  installBuiltins(api,st.context);
  if(host.script.cardOwner && host.script.cardGroup && Array.isArray(host.script.companions))installCardScripts(host,api,modules);
  api.getProviderList=()=>Array.from(host.current.models??[],({id,model,baseHost,displayName})=>({id,displayName:displayName||model,model,baseHost}));
  if(host.features?.uiSlots && !host.script.messageId){
    const controls=new Map(),push=()=>host.post('uiSlots',[...controls.values()].map(({click,...item})=>item));
    api.mountControl=(slot,spec,click)=>{
      if(!spec||typeof click!=='function'||(!controls.has(spec.id)&&controls.size>=32))throw Error('控件参数无效');
      const id=String(spec.id);controls.set(id,{slot,id,label:String(spec.label).slice(0,80),row:spec.row,disabled:!!spec.disabled,click});push();
      return ()=>{controls.delete(id);push()};
    };
    observe('kivotos:slot',(id,row)=>controls.get(id)?.click(row));
    observe('kivotos:panel-closed',()=>window.dispatchEvent(new Event('resize')));
    for(const [target,slot] of Object.entries({extensions_settings:'settings',extensions_settings2:'settings',extensionsMenu:'composer',topBar:'header',mes_buttons:'message'})){
      if(document.getElementById(target))continue;
      const mount=document.createElement('div');mount.id=target;mount.hidden=true;document.body.append(mount);
      const buttons=new Map();new MutationObserver(()=>{
        const current=new Set(mount.querySelectorAll('button,[role="button"],input[type="button"],a'));
        for(const [el,item] of buttons)if(!current.has(el)){item.off();buttons.delete(el)}
        for(const el of current){
          const label=[el.title,el.getAttribute('aria-label'),el.textContent,el.value,target].map(v=>String(v??'').trim()).find(Boolean);
          const disabled=!!el.disabled||el.getAttribute('aria-disabled')==='true',prev=buttons.get(el);
          if(prev?.label===label&&prev.disabled===disabled)continue;
          if(!prev&&controls.size>=32)continue;
          const id=prev?.id??crypto.randomUUID();
          const off=api.mountControl(slot,{id,label,disabled},()=>el.click());
          buttons.set(el,{id,off,label,disabled});
        }
      }).observe(mount,{childList:true,subtree:true,characterData:true,attributes:true});
    }
  }
  installFetchFacade(host,api);
  const listModels=api.getModelList;
  api.getModelList=cfg=>cfg?listModels(cfg):Promise.resolve([...new Set((host.current.models??[]).map(r=>r.model))]);
  Object.assign(globalThis,api,{TavernHelper:api,tavern_events:events,SillyTavern:st.context});
  draw();
  host.onChange(async(prev,next)=>{reflect?.();const old=new Map(prev.rows.map(r=>[r.id,r]));for(const [i,r] of next.rows.entries()){const p=old.get(r.id);if(!p){await emit(r.mine?events.MESSAGE_SENT:events.MESSAGE_RECEIVED,i);await emit(r.mine?events.USER_MESSAGE_RENDERED:events.CHARACTER_MESSAGE_RENDERED,i,...(r.mine?[]:['normal']))}else if(p.text!==r.text||p.hidden!==r.hidden||p.system!==r.system||p.mine!==r.mine){await emit(events.MESSAGE_EDITED,i);await emit(events.MESSAGE_UPDATED,i)}old.delete(r.id)}if(old.size)await emit(events.MESSAGE_DELETED,next.rows.length)});
  if(library)return Promise.all([library.ready(),config.ready(),media(),resources.ready,pages(),variables(),loadButtons(),personas.ready(),contacts?.(),registry?.(),st.ready(),browserStorage?.ready()]);
}