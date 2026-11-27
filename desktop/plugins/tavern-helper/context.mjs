export function installContext(host,api,events,observe){
  const room=host.current.room,owner=room.slice(0,room.lastIndexOf(':'));
  const signal='kivotos:tavern-helper:context-storage';
  const stores=[];
  function localObject(bucket,name){
    const value={},key={bucket,name};let base={},queue=Promise.resolve();
    const storage=(op,args={})=>host.request('storage',{...key,action:op,...args});
    const same=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
    const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v);
    // Keep disjoint edits made by different script frames. Arrays are replaced as one value.
    function merge(old,edited,remote,strict){
      if(same(old,edited))return remote;
      if(same(old,remote)||same(edited,remote))return edited;
      if(plain(edited)&&plain(remote)&&(old===undefined||plain(old))){
        const result={...remote};
        for(const k of new Set([...Object.keys(old??{}),...Object.keys(edited)])){
          const v=merge(old&&Object.hasOwn(old,k)?old[k]:undefined,Object.hasOwn(edited,k)?edited[k]:undefined,Object.hasOwn(remote,k)?remote[k]:undefined,strict);
          if(v===undefined)delete result[k];else Object.defineProperty(result,k,{value:v,enumerable:true,writable:true,configurable:true});
        }
        return result;
      }
      if(strict)throw Error('插件设置已被另一脚本修改，请重新读取');
      return edited;
    }
    const copy=v=>structuredClone(v??{});
    function accept(before,saved){
      const next=merge(before,value,saved,false);
      for(const k of Object.keys(value))if(!Object.hasOwn(next,k))delete value[k];
      for(const k of Object.keys(next))if(!same(Object.hasOwn(value,k)?value[k]:undefined,next[k]))Object.defineProperty(value,k,{value:copyValue(next[k]),enumerable:true,writable:true,configurable:true});
      base=copy(saved);
    }
    function copyValue(v){return structuredClone(v)}
    function serial(fn){const task=queue.then(fn);queue=task.catch(()=>{});return task}
    const reload=()=>serial(async()=>{const record=await storage('read');accept(base,record?.value??{})});
    const save=()=>serial(async()=>{
      const changed=copy(value),old=copy(base);if(same(old,changed))return;
      for(let retry=0;;retry++){
        const record=await storage('read'),next=merge(old,changed,record?.value??{},true);
        try{await storage('write',{revision:record?.revision??null,value:next})}
        catch(e){if(retry===0&&(await storage('read'))?.revision!==record?.revision)continue;throw e}
        accept(changed,next);host.post('event',{name:signal,args:[bucket,name]});return;
      }
    });
    stores.push({bucket,name,reload});return {value,save,reload};
  }
  const settings=localObject('st-context','extension-settings'),meta=localObject('st-chat',room);
  observe(signal,(bucket,name)=>stores.find(s=>s.bucket===bucket&&s.name===name)?.reload());
  const edits=new Map(),fieldEdits=new Map(),views=new WeakMap();
  const jsonValue=v=>v===undefined?undefined:JSON.parse(JSON.stringify(v));
  function fieldView(row,key,current){
    const id=row.id;
    const pending=fieldEdits.get(id)?.get(key),base=current();
    const existing=views.get(row)??new Map(),snapshot=pending?pending.value:base;
    const old=existing.get(key);
    if(old&&JSON.stringify(old.value)===JSON.stringify(snapshot))return old;
    let value=jsonValue(snapshot);
    function stage(next){
      const fields=fieldEdits.get(id)??new Map();
      fields.set(key,{before:fields.get(key)?.before??base,value:jsonValue(next)});
      fieldEdits.set(id,fields);
    }
    const wrap=obj=>!obj||typeof obj!=='object'?obj:new Proxy(obj,{
      get:(t,k)=>wrap(Reflect.get(t,k)),
      set(t,k,v){Reflect.set(t,k,v);stage(value);return true},
      deleteProperty(t,k){Reflect.deleteProperty(t,k);stage(value);return true}
    });
    const view={get value(){return value},read:()=>wrap(value),write:next=>{value=jsonValue(next);stage(value)}};
    existing.set(key,view);views.set(row,existing);return view;
  }
  let saving=Promise.resolve();
  function messageAt(index){
    const row=host.current.rows[index];if(!row)return;
    const id=row.id;let original=row.text;
    function currentIndex(){return host.current.rows[index]?.id===id?index:host.current.rows.findIndex(r=>r.id===id)}
    function detail(key){const i=currentIndex();return i<0?undefined:api.getChatMessages(i,{include_swipes:true})[0]?.[key]}
    const field=k=>fieldView(row,k,()=>detail(k));
    return {
      name:row.name,is_user:!!row.mine,
      get is_system(){return field('is_hidden').read()},set is_system(v){field('is_hidden').write(v)},
      get mes(){
        if(edits.has(id))return edits.get(id).text;
        const live=host.current.rows[currentIndex()];if(live)original=live.text;
        return original;
      },
      set mes(text){if(typeof text!=='string')throw Error('楼层正文应为文本');edits.set(id,{text,before:original,accepted:next=>{original=next}})},
      get extra(){return field('extra').read()},set extra(v){field('extra').write(v)},
      get swipes(){return field('swipes').read()},set swipes(v){field('swipes').write(v)},
      get swipe_id(){return field('swipe_id').read()},set swipe_id(v){field('swipe_id').write(v)},
      get swipe_info(){return field('swipes_info').read()},set swipe_info(v){field('swipes_info').write(v)},
      get variables(){return field('swipes_data').read()},set variables(v){field('swipes_data').write(v)}
    };
  }
  const numeric=k=>typeof k==='string'&&/^(0|[1-9][0-9]*)$/.test(k);
  const readOnly=()=>{throw Error('请使用 createChatMessages 或 deleteChatMessages 增删楼层')};
  // Scripts often keep this array after their first import. Resolve only the entries they read.
  const chat=new Proxy([],{
    get(target,k,r){if(k==='length')return host.current.rows.length;if(numeric(k))return messageAt(Number(k));return Reflect.get(target,k,r)},
    has(target,k){return numeric(k)?Number(k)<host.current.rows.length:Reflect.has(target,k)},
    ownKeys(){return [...host.current.rows.keys()].map(String).concat('length')},
    getOwnPropertyDescriptor(target,k){return numeric(k)&&Number(k)<host.current.rows.length?{value:messageAt(Number(k)),writable:false,configurable:true,enumerable:true}:Reflect.getOwnPropertyDescriptor(target,k)},
    set:readOnly,deleteProperty:readOnly,defineProperty:readOnly,preventExtensions:readOnly
  });
  function saveChat(){
    const task=saving.then(async()=>{
      if(!edits.size&&!fieldEdits.size)return;
      const batch=[...edits],changed=[...fieldEdits].map(([id,fields])=>[id,new Map(fields)]);
      const indexes=new Map(host.current.rows.map((r,i)=>[r.id,i]));
      const patches=batch.map(([id,e])=>{
        const i=indexes.get(id);
        if(i===undefined||host.current.rows[i].text!==e.before){if(edits.get(id)===e)edits.delete(id);throw Error('原楼层已更改，请重新读取')}
        return {message_id:i,message:e.text,expectedNative:{id,text:e.before}};
      });
      const byId=new Map(patches.map(p=>[p.expectedNative.id,p]));
      for(const [id,fields] of changed){
        const i=indexes.get(id),live=i===undefined?null:api.getChatMessages(i,{include_swipes:true})[0];
        if(!live)throw Error('原楼层已移除');
        const patch=byId.get(id)??{message_id:i,expectedNative:{id,text:host.current.rows[i].text}};
        for(const [key,edit] of fields){
          if(JSON.stringify(live[key])!==JSON.stringify(edit.before)){
            if(fieldEdits.get(id)?.get(key)===edit)fieldEdits.get(id).delete(key);
            throw Error('楼层属性已更改，请重新读取');
          }
          patch[key]=edit.value;
        }
        byId.set(id,patch);
      }
      await api.setChatMessages([...byId.values()]);
      for(const [id,fields] of changed){
        const current=fieldEdits.get(id);
        for(const [key,edit] of fields){
          const next=current?.get(key);
          if(next===edit)current.delete(key);else if(next)next.before=edit.value;
        }
        if(!current?.size)fieldEdits.delete(id);
      }
      for(const [id,committed] of batch){
        committed.accepted(committed.text);
        const latest=edits.get(id);
        if(latest===committed)edits.delete(id);
        else if(latest)latest.before=committed.text;
      }
    });saving=task.catch(()=>{});return task;
  }
  const context={
    getContext:()=>context,
    get chatId(){return room},getCurrentChatId:()=>room,
    get name1(){return api.getCurrentPersonaName?.()??host.current.user},get name2(){return host.current.name},
    get characters(){return (api.getCharacterIds?.()??[]).map(id=>api.getCharData(id))},
    get characterId(){const id=api.getCurrentCharacterId?.();return id?api.getCharacterIds?.().indexOf(id):undefined},
    get groupId(){return api.getCurrentCharacterId?.()===null?owner:null},
    get chat(){return chat},saveChat,saveChatConditional:saveChat,
    get chatCompletionSettings(){
      // SillyTavern scripts read the active model from provider-specific keys; map the single native provider onto them.
      const p=host.current.provider||{},model=p.model||'';
      return {chat_completion_source:'custom',custom_model:model,openai_model:model,google_model:model,vertexai_model:model,openrouter_model:model,claude_model:model,...p};
    },
    eventTypes:events,eventSource:{get events(){return api.getEventListenerCounts()},on:api.eventOn,once:api.eventOnce,makeFirst:api.eventMakeFirst,makeLast:api.eventMakeLast,emit:api.eventEmit,emitAndWait:api.eventEmitAndWait,removeListener:api.eventRemoveListener},
    loadExtensionSettings:()=>settings.reload(),extensionSettings:settings.value,chatMetadata:meta.value,saveSettingsDebounced:settings.save,saveMetadata:meta.save,
    updateChatMetadata(v,reset=false){if(reset)for(const k of Object.keys(meta.value))delete meta.value[k];for(const k of Object.keys(v))Object.defineProperty(meta.value,k,{value:structuredClone(v[k]),configurable:true,writable:true,enumerable:true});return meta.save()},
    reloadCurrentChat:async()=>{await api.eventEmit('kivotos:tavern-helper:reload-room');api.reloadIframe()},
    deleteLastMessage:async()=>{const id=api.getLastMessageId();if(id>=0)await api.deleteChatMessages([id])},
    generateQuietPrompt:async(input,quietToLoud=false)=>api.generate(typeof input==='string'?{user_input:input}:{user_input:input.quietPrompt??'',should_stream:!!input.stream}),
    generate:async(type='normal',options={})=>{if(type==='normal')return host.request('records',{kind:'trigger'});if(type==='quiet')return context.generateQuietPrompt(options.quiet_prompt??'');throw Error('当前未支持生成类型 '+type)},
    stopGeneration:()=>api.stopAllGeneration(),
    uuidv4:()=>crypto.randomUUID(),getCurrentLocale:()=>navigator.language,isMobile:()=>/android|iphone|ipad/i.test(navigator.userAgent),
    messageFormatting:(s,_name,_system,_user,id)=>api.formatAsDisplayedMessage(s,{message_id:id??'last'}),
    substituteParamsExtended:(s,extra={},post)=>{const out=api.substituteMacros(String(s).replace(/\{\{([^{}]+)\}\}/g,(m,k)=>Object.hasOwn(extra,k)?typeof extra[k]==='function'?extra[k]():extra[k]:m));return post?post(out):out},
    getThumbnailUrl:(type,id)=>type==='avatar'?api.getCharAvatarPath(id):null,
    writeExtensionField:async(index,k,value)=>{const id=api.getCharacterIds()[index];if(!id)throw Error('角色已移除');await api.updateCharacterWith(id,c=>({...c,extensions:{...c.extensions,[k]:value}}))},
    getCharacterCardFields:({chid=context.characterId}={})=>{const id=api.getCharacterIds()?.[chid];return id?api.getCharData(id)?.data:null}
  };
  context.substituteParams=(s,name1=context.name1,name2=context.name2,original='',group='',_replace=true,extra={},post)=>context.substituteParamsExtended(s,{user:name1,char:name2,original,group,...extra},post);
  const prompts=Object.create(null);
  context.extensionPrompts=prompts;
  context.setExtensionPrompt=async(id,value,position,depth,scan=false,role=0,filter)=>{
    const key='st:'+id;if(!value){api.uninjectPrompts([key]);delete prompts[id];return}
    if(![-1,1].includes(position))throw Error('该提示词位置未适配');
    api.injectPrompts([{id:key,content:value,position:position===1?'in_chat':'none',depth,should_scan:scan,role:['system','user','assistant'][role],filter}]);
    prompts[id]={value,position,depth,scan,role,filter};
  };
  const locales=new Map();
  context.addLocaleData=(locale,data)=>locales.set(locale,{...locales.get(locale),...data});
  context.translate=(text,key=text)=>locales.get(context.getCurrentLocale())?.[key??text]??text;
  context.t=(strings,...values)=>context.translate(strings.reduce((s,t,i)=>s+t+(values[i]??''),''));
  return {context,ready:()=>host.features?.storage?Promise.all(stores.map(s=>s.reload())):Promise.resolve()};
}
