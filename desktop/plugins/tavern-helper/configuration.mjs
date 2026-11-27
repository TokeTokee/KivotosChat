// This catalog belongs to the installed adapter. The user's application model settings stay independent.
export function installConfiguration(host,api,observe) {
  const slots={worldInfoBefore:'world_info_before',personaDescription:'persona_description',charDescription:'char_description',
    charPersonality:'char_personality',scenario:'scenario',worldInfoAfter:'world_info_after',dialogueExamples:'dialogue_examples',chatHistory:'chat_history'};
  const base={settings:{should_stream:false},extensions:{},prompts_unused:[],prompts:Object.keys(slots).map(id=>({id,name:id,enabled:true,role:'system',position:{type:'relative'}}))};
  const initial=()=>({loaded:'KivotosChat',working:structuredClone(base),presets:[{name:'KivotosChat',value:structuredClone(base)}],regexes:[]});
  const address={bucket:'script-configuration',name:'catalog'},signal='kivotos:tavern-helper:configuration';
  let catalog=initial(),queue=Promise.resolve();
  const read=()=>host.request('storage',{...address,action:'read'});
  function schedule(fn){const task=queue.then(fn);queue=task.catch(()=>{});return task}
  const reload=()=>schedule(async()=>{catalog=(await read())?.value??initial()});
  function change(fn){
    return schedule(async()=>{
      const before=await read(),data=before?.value??initial();
      const result=await fn(data);
      await host.request('storage',{...address,action:'write',value:data,revision:before?.revision??null});
      catalog=data;host.post('event',{name:signal,args:[]});return structuredClone(result);
    });
  }
  observe(signal,reload);
  const report=e=>{const out=document.querySelector('output');if(out)out.textContent=String(e?.message??e)};
  const pick=(data,name)=>name==='in_use'?data.working:data.presets.find(p=>p.name===name)?.value;
  function requirePreset(data,name){const p=pick(data,name);if(!p)throw Error('没有这个预设 '+name);return p}
  const validName=name=>{if(typeof name!=='string'||!name.trim()||name.length>160)throw Error('预设名无效');return name};
  api.default_preset=structuredClone(base);
  api.isPresetSystemPrompt=p=>['main','nsfw','jailbreak','enhanceDefinitions'].includes(p.id);
  api.isPresetPlaceholderPrompt=p=>Object.hasOwn(slots,p.id);
  api.isPresetNormalPrompt=p=>!api.isPresetSystemPrompt(p)&&!api.isPresetPlaceholderPrompt(p);
  function normalize(p){
    if(!p||!Array.isArray(p.prompts)||p.prompts.length>500)throw Error('预设提示词无效');
    const ids=new Set();
    for(const x of p.prompts){
      if(typeof x.id!=='string'||ids.has(x.id)||!['system','user','assistant'].includes(x.role))throw Error('预设条目重复或角色无效');
      ids.add(x.id);
    }
    return structuredClone({...base,...p});
  }
  api.getPresetNames=()=>catalog.presets.map(p=>p.name);
  api.getLoadedPresetName=()=>catalog.loaded;
  api.getPreset=name=>structuredClone(requirePreset(catalog,name));
  function put(d,name,p){const value=normalize(p);if(name==='in_use'){d.working=value;return false}
    validName(name);const row=d.presets.find(x=>x.name===name);
    if(row)row.value=value;else d.presets.push({name,value});return !row}
  api.createPreset=(name,p=base)=>change(d=>name==='in_use'||pick(d,name)?false:put(d,name,p));
  api.createOrReplacePreset=(name,p=base)=>change(d=>put(d,name,p));
  api.replacePreset=(name,p)=>change(d=>{requirePreset(d,name);put(d,name,p)});
  api.deletePreset=name=>change(d=>{if(name==='in_use'||name==='KivotosChat')return false;
    const index=d.presets.findIndex(x=>x.name===name);if(index<0)return false;d.presets.splice(index,1);
    if(d.loaded===name){d.loaded='KivotosChat';d.working=structuredClone(requirePreset(d,d.loaded))}return true});
  api.renamePreset=(name,next)=>change(d=>{validName(next);const row=d.presets.find(x=>x.name===name);
    if(!row||name==='KivotosChat'||pick(d,next))return false;row.name=next;if(d.loaded===name)d.loaded=next;return true});
  api.updatePresetWith=(name,fn)=>change(async d=>{const p=await fn(structuredClone(requirePreset(d,name)));put(d,name,p);return p});
  api.setPreset=(name,p)=>api.updatePresetWith(name,old=>({...old,...p,settings:{...old.settings,...p.settings},extensions:{...old.extensions,...p.extensions}}));
  api.loadPreset=name=>{
    if(name==='in_use'||!pick(catalog,name))return false;
    catalog.loaded=name;catalog.working=structuredClone(pick(catalog,name));
    change(d=>{d.loaded=name;d.working=structuredClone(requirePreset(d,name))}).catch(report);return true;
  };
  api.importRawPreset=async(filename,raw)=>{
    const data=JSON.parse(raw),name=filename.replace(/\.json$/i,'');
    if(!Array.isArray(data.prompts))throw Error('预设缺少 prompts');
    if(data.prompts.every(x=>x.id))return api.createOrReplacePreset(name,data);
    const order=data.prompt_order?.at(-1)?.order??data.prompts;
    const convert=x=>{
      const row=data.prompts.find(p=>p.identifier===x.identifier)??x;
      return {id:row.identifier,name:row.name??row.identifier,role:row.role??'system',enabled:x.enabled??row.enabled??true,content:row.content,
        position:row.injection_position===1?{type:'in_chat',depth:row.injection_depth??4,order:row.injection_order??100}:{type:'relative'}};
    };
    return api.createOrReplacePreset(name,{settings:{should_stream:data.stream_openai??false,temperature:data.temp_openai,max_completion_tokens:data.openai_max_tokens,max_context:data.openai_max_context},
      prompts:order.map(convert),prompts_unused:data.prompts.filter(p=>!order.some(o=>o.identifier===p.identifier)).map(convert),extensions:data.extensions??{}});
  };
  const character=()=>host.current.room.slice(0,host.current.room.lastIndexOf(':'));
  function scope(o){
    const type=o?.type??o?.scope??'global';
    if(type==='global')return 'global';
    if(type==='character')return 'c:'+(!o.name||o.name==='current'||[host.current.name,host.current.name+'.png'].includes(o.name)?character():o.name);
    if(type==='preset')return 'p:'+(!o.name||o.name==='in_use'?catalog.loaded:o.name);
    throw Error('未知正则作用域');
  }
  const items=(d,id)=>d.regexes.find(x=>x.id===id)?.items??[];
  const compile=s=>{const m=/^\/([\s\S]*)\/([a-z]*)$/.exec(s);return m?new RegExp(m[1],m[2]):new RegExp(s)};
  const validate=rows=>{if(!Array.isArray(rows)||rows.length>500)throw Error('正则列表无效');
    for(const r of rows){if(!r||typeof r.find_regex!=='string'||typeof r.replace_string!=='string')throw Error('正则格式不完整');compile(r.find_regex)}return rows};
  function set(d,id,rows){const row=d.regexes.find(x=>x.id===id);if(row)row.items=validate(rows);else d.regexes.push({id,items:validate(rows)});}
  api.getTavernRegexes=o=>structuredClone(items(catalog,scope(o)));
  api.replaceTavernRegexes=(rows,o)=>change(d=>set(d,scope(o),rows));
  api.updateTavernRegexesWith=(fn,o)=>change(async d=>{const id=scope(o),rows=await fn(structuredClone(items(d,id)));set(d,id,rows);return rows});
  api.isCharacterTavernRegexesEnabled=()=>true;
  api.importRawTavernRegex=(filename,raw)=>{
    const r=JSON.parse(raw),pos=r.placement??[];
    const row=r.find_regex?r:{id:r.id??crypto.getRandomValues(new Uint32Array(4)).join('-'),script_name:r.scriptName??filename,enabled:!r.disabled,
      find_regex:r.findRegex,replace_string:r.replaceString??'',trim_strings:r.trimStrings??[],source:{user_input:pos.includes(1),ai_output:pos.includes(2),slash_command:pos.includes(3),world_info:pos.includes(5),reasoning:pos.includes(6)},
      destination:{display:!!r.markdownOnly||!r.promptOnly,prompt:!!r.promptOnly||!r.markdownOnly},min_depth:r.minDepth??null,max_depth:r.maxDepth??null,run_on_edit:!!r.runOnEdit};
    validate([row]);
    const append=d=>set(d,'global',[...items(d,'global').filter(x=>x.id!==row.id),row]);append(catalog);change(append).catch(report);return true;
  };
  api.formatAsTavernRegexedString=(text,source,dest,o={})=>{
    for(const key of ['global',scope({type:'preset'}),scope({type:'character',name:o.character_name})]){
      for(const r of items(catalog,key)){
        if(!r.enabled||!r.source?.[source]||!r.destination?.[dest]||o.depth!=null&&(r.min_depth!=null&&o.depth<r.min_depth||r.max_depth!=null&&o.depth>r.max_depth))continue;
        const trim=value=>(r.trim_strings??[]).reduce((s,t)=>t?s.split(t).join(''):s,value??'');
        text=text.replace(compile(r.find_regex),(...args)=>{
          const groups=typeof args.at(-1)==='object'?args.at(-1):{},end=args.length-(typeof args.at(-1)==='object'?3:2);
          return r.replace_string.replace(/{{match}}|\$\$|\$&|\$(\d{1,2})|\$<([^>]+)>/gi,(token,num,named)=>{
            if(token==='$$')return '$';if(num)return +num<end?trim(args[+num]):token;if(named)return trim(groups[named]);return trim(args[0]);
          });
        });
      }
    }
    return text;
  };
  function generation(name){
    const preset=requirePreset(catalog,name??'in_use'),order=[],injects=[];
    for(const x of preset.prompts){if(!x.enabled)continue;
      if(api.isPresetPlaceholderPrompt(x)){order.push(slots[x.id]);continue}
      if(!x.content)continue;
      if(x.position?.type==='in_chat')injects.push({role:x.role,content:x.content,position:'in_chat',depth:x.position.depth,order:x.position.order});
      else order.push({role:x.role,content:x.content});
    }
    order.push('user_input');return {order,injects:injects.sort((a,b)=>(a.order??0)-(b.order??0)),settings:preset.settings};
  }
  return {ready:reload,generation};
}
