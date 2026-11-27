export function installResources(host,api,library,life,personas) {
  const macros=new Map(),builtin=api.substituteMacros;
  api.registerMacroLike=(regex,replace)=>{
    if(!(regex instanceof RegExp)||typeof replace!=='function')throw Error('助手宏需要正则和处理函数');
    const token={regex,replace};macros.set(regex.toString(),token);
    return {unregister:()=>{if(macros.get(regex.toString())===token)macros.delete(regex.toString())}};
  };
  api.unregisterMacroLike=regex=>macros.delete(regex.toString());
  api.substitudeMacros=api.substituteMacros=(text,context={})=>{
    let value=builtin(text);
    for(const {regex,replace} of macros.values())value=value.replace(regex,(...args)=>replace(context,...args));
    return value;
  };
  api.errorCatched=fn=>function(...args){
    function report(e){document.querySelector('output').textContent=String(e?.message??e);throw e}
    try{const value=fn.apply(this,args);return value?.then?value.catch(report):value}catch(e){return report(e)}
  };
  let info=host.script.info??'';
  const infoKey={bucket:'script-info',name:host.script.sourceId??host.script.id};
  api.getScriptInfo=()=>info;
  let writes=Promise.resolve();
  api.replaceScriptInfo=value=>{info=String(value);const text=info;writes=writes.then(()=>host.request('storage',{...infoKey,action:'write',value:text})).catch(e=>{document.querySelector('output').textContent=String(e)})};
  const rules=new Map();
  let listening=false;
  function sync(){
    const on=rules.size>0||library.active()||life.active()||personas.active();
    if(on!==listening){listening=on;host.post('promptHooks',on)}
  }
  library.changed(sync);life.listen(sync);personas.changed(sync);
  api.injectPrompts=(items,{once=false}={})=>{
    if(!Array.isArray(items))throw Error('注入提示词必须是数组');
    const batch=items.map(item=>{
      if(!item||typeof item.id!=='string'||!item.id||!['in_chat','none'].includes(item.position)||!['system','assistant','user'].includes(item.role)
        ||!Number.isSafeInteger(item.depth)||item.depth<0||typeof item.content!=='string'||item.content.length>20000)throw Error('注入提示词字段无效');
      return {...item,once};
    });
    for(const item of batch)rules.set(item.id,item);
    sync();
    return {uninject(){for(const item of batch)if(rules.get(item.id)===item)rules.delete(item.id);sync()}};
  };
  api.uninjectPrompts=ids=>{for(const id of ids)rules.delete(id);sync()};
  async function collect(history,options){
    await life.before();
    const scan=[...history],out=personas.prompts();
    for(const item of [...rules.values()]){
      if(item.filter && !await item.filter())continue;
      if(rules.get(item.id)!==item)continue;
      const content=api.substituteMacros(item.content);
      if(item.should_scan!==false)scan.push(content);
      if(item.position==='in_chat')out.push({role:item.role,depth:item.depth,content,key:JSON.stringify(['prompt',host.script.id,item.id])});
      if(item.once)rules.delete(item.id);
    }
    sync();return out.concat(await library.selected(scan,options));
  }
  host.onPrepare(collect);

  function file(name) {
    if(typeof name!=='string'||!name.trim()||name.length>240||/[\\/\x00-\x1f]/.test(name)||name==='.'||name==='..')throw Error('文件名无效');
    return {bucket:'files',name};
  }
  api.uploadTavernFile=async(name,base64)=>{
    const key=file(name);
    if(typeof base64!=='string'||base64.length>15*1024*1024)throw Error('文件超过本机扩展存储上限');
    const bytes=Uint8Array.from(atob(base64),c=>c.charCodeAt(0));
    await host.request('storage',{...key,action:'write',value:{base64,size:bytes.length}});
    return name;
  };
  api.getTavernFile=async name=>{
    const result=await host.request('storage',{...file(name),action:'read'});
    if(!result)return new Response(null,{status:404});
    const bytes=Uint8Array.from(atob(result.value.base64),c=>c.charCodeAt(0));
    return new Response(bytes,{headers:{'Content-Length':String(bytes.length)}});
  };
  api.deleteTavernFile=name=>host.request('storage',{...file(name),action:'remove'});

  api.importRawWorldbook=async(filename,text)=>{
    const data=JSON.parse(text),raw=data.entries??data;
    const rows=Array.isArray(raw)?raw:Object.values(raw);
    const name=filename.replace(/\.json$/i,'');
    await api.createOrReplaceWorldbook(name,rows.map(row=>row.strategy?row:{
      uid:row.uid??row.id,name:row.comment??row.name,content:row.content,enabled:row.enabled??!row.disable,
      strategy:{type:row.constant?'constant':'selective',keys:row.key??row.keys??[],
        keys_secondary:{logic:['and_any','not_all','not_any','and_all'][row.selectiveLogic??0],keys:row.keysecondary??row.secondary_keys??[]}},
      probability:row.useProbability===false?100:row.probability??100,position:{order:row.order??100,type:row.position===4?'at_depth':'after_character_definition',depth:row.depth??4,role:['system','user','assistant'][row.role??0]}
    }));
    return new Response(JSON.stringify({name}),{headers:{"Content-Type":"application/json"}});
  };
  api.importRawChat=async(filename,text)=>{
    const rows=text.trim().split(/\r?\n/).filter(Boolean).map(line=>JSON.parse(line)).filter(r=>typeof r.mes==='string');
    if(!rows.length)throw Error('聊天文件没有可导入的楼层');
    await api.createChatMessages(rows.map(r=>({name:r.name,role:r.is_user?'user':'assistant',message:r.mes})));
    return new Response(JSON.stringify({file_name:filename,count:rows.length}),{headers:{"Content-Type":"application/json"}});
  };
  api.getTavernHelperVersion=()=>'4.12.2';
  api.getTavernHelperExtensionId=()=>'tavern-helper';
  api.getExtensionType=id=>['tavern-helper','JS-Slash-Runner','third-party/JS-Slash-Runner'].includes(id)?'local':null;
  api.isInstalledExtension=id=>api.getExtensionType(id)!==null;
  return {collect,ready:host.request('storage',{...infoKey,action:'read'}).then(saved=>{if(saved)info=saved.value})};
}
