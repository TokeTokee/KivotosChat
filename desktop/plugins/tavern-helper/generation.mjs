export function installGeneration(host, api, emit, config, custom, collect) {
  const events = {
    MESSAGE_IFRAME_RENDER_STARTED:'message_iframe_render_started',
    MESSAGE_IFRAME_RENDER_ENDED:'message_iframe_render_ended',
    GENERATION_REQUESTED: 'js_generation_requested',
    GENERATION_STARTED: 'js_generation_started',
    STREAM_TOKEN_RECEIVED_FULLY: 'js_stream_token_received_fully',
    STREAM_TOKEN_RECEIVED_INCREMENTALLY: 'js_stream_token_received_incrementally',
    GENERATION_ENDED: 'js_generation_ended',
  };
  globalThis.iframe_events = events;
  const pending = new Map();
  api[Symbol.for('kivotos.generating')] = () => pending.size > 0;
  function progress({id, delta}) {
    const entry = pending.get(id);
    if (!entry || entry.cancelled || typeof delta !== 'string' || !delta) return;
    entry.text += delta;
    const full = entry.text;
    entry.events = entry.events.then(async () => {
      await emit(events.STREAM_TOKEN_RECEIVED_INCREMENTALLY, delta, id);
      await emit(events.STREAM_TOKEN_RECEIVED_FULLY, full, id);
    });
    return entry.events;
  }
  host.onProgress?.(progress);
  api.stopGenerationById = id => {
    const entry = pending.get(id);
    if(!entry){if(host.features?.requestHooks){host.post('cancelTurn',id);return true}return false}
    if(entry.cancelled)return false;
    entry.cancelled = true;
    if(entry.controller)entry.controller.abort();else host.post('cancel',id);
    return true;
  };
  api.stopAllGeneration = () => {const stopped=[...pending.keys()].map(api.stopGenerationById).some(Boolean);if(host.features?.requestHooks)host.post('cancelTurn','*');return stopped||!!host.features?.requestHooks};
  const slots = ['world_info_before','persona_description','char_description','char_personality','scenario','world_info_after','dialogue_examples'];
  function message(prompt) {
    if (!prompt || !['system','user','assistant'].includes(prompt.role) || typeof prompt.content !== 'string')throw Error('提示词格式无效');
    return {role:prompt.role, content:api.substituteMacros(prompt.content),...(prompt.image?{image:prompt.image}:{})};
  }
  async function prompts(cfg, raw) {
    const allowed = ['user_input','overrides','injects','max_chat_history','should_stream','should_silence','generation_id','ordered_prompts','should_return_reasoning','preset_name','custom_api','tools','json_schema','tool_choice','image'];
    for (const key of Object.keys(cfg)) if (!allowed.includes(key) || !cfg.custom_api && !host.features?.structuredModel && cfg[key] && ['should_return_reasoning','tools','tool_choice','json_schema','image'].includes(key) || key==='preset_name' && !config && cfg[key]!=='in_use') throw Error('此生成选项尚未适配 '+key);
    const plan=config?.generation(cfg.preset_name);
    const overrides = cfg.overrides ?? {};
    const limit = cfg.max_chat_history ?? 'all';
    if (limit!=='all' && (!Number.isInteger(limit) || limit<0)) throw Error('历史楼层数量无效');
    const rows = host.current.rows;
    const chat = overrides.chat_history;
    const transform=(text,source,depth)=>api.formatAsTavernRegexedString?.(text,source,'prompt',{depth})??text;
    const history = (chat?.prompts ?? rows.flatMap((r,i)=>r.hidden?[]:[{role:r.system?'system':r.mine?'user':'assistant',content:transform(r.text,r.mine?'user_input':'ai_output',rows.length-1-i)}])).map(message);
    const tail = limit==='all' ? history : history.slice(Math.max(0,history.length-limit));
    const byIndex = new Map();
    const scan=[...tail.slice(-8).map(row=>row.content),cfg.user_input??''];
    for (const prompt of [...(!raw?plan?.injects??[]:[]),...(cfg.injects??[])]) {
      if (prompt.filter && !await prompt.filter()) continue;
      if (prompt.should_scan!==false) scan.push(prompt.content);
      if (prompt.position==='none') continue;
      if (prompt.position!=='in_chat' || !Number.isInteger(prompt.depth) || prompt.depth<0) throw Error('注入提示词的位置或深度无效');
      const at = Math.max(0,tail.length-prompt.depth);
      if (!byIndex.has(at)) byIndex.set(at,[]);
      byIndex.get(at).push(message(prompt));
    }
    const order=(raw?cfg.ordered_prompts:plan?.order)??[...slots,'chat_history','user_input'];
    const worldSlot=['world_info_before','world_info_after'].find(s=>order.includes(s) && overrides[s]===undefined);
    let matched='';
    if (worldSlot) matched=(await host.request('records',{kind:'book.prompt',query:scan.join('\n').slice(-3000)})).text??'';
    const section = Object.fromEntries(slots.map(k=>{
      const value = overrides[k] ?? (k==='char_description'?host.current.persona:k===worldSlot?matched:'');
      return [k,value?[message({role:'system',content:value})]:[]];
    }));
    section.chat_history = tail.flatMap((line,i)=>[...(byIndex.get(i)??[]),line]).concat(byIndex.get(tail.length)??[]);
    if (chat?.author_note) section.chat_history.push(message({role:'system',content:chat.author_note}));
    section.user_input = (cfg.user_input||cfg.image)?[message({role:'user',content:transform(cfg.user_input??'','user_input',0),image:cfg.image})]:[];
    const sequence=[],layout={};
    for(const slot of order){
      if(typeof slot!=='string'){sequence.push(message(slot));continue}
      if(!Object.hasOwn(section,slot))throw Error('未知提示词占位符 '+slot);
      const start=sequence.length;
      sequence.push(...section[slot]);
      if(slot==='world_info_before')layout.before_character_definition=start;
      if(slot==='world_info_after')layout.after_character_definition=sequence.length;
      if(slot==='dialogue_examples'){layout.before_example_messages=start;layout.after_example_messages=sequence.length}
      if(slot==='chat_history'&&chat?.author_note){
        layout.before_author_note=sequence.length-1;layout.after_author_note=sequence.length;
      }
    }
    if(!cfg.custom_api&&!host.features?.structuredModel&&sequence.some(p=>p.image))throw Error('图片提示词需要自选多模态模型');
    return {sequence,layout};
  }
  async function run(cfg = {}, raw = false) {
    const id = cfg.generation_id ?? [...crypto.getRandomValues(new Uint32Array(4))].join('-');
    if (typeof id!=='string' || !id || pending.has(id)) throw Error('生成编号无效或正在使用');
    const entry = {text:'', events:Promise.resolve(), cancelled:false, controller:cfg.custom_api?new AbortController():null};
    pending.set(id,entry);
    try {
      await emit(events.GENERATION_REQUESTED,id,raw?'generateRaw':'generate',cfg);
      const {sequence,layout}=await prompts(cfg,raw);
      let messages=sequence;
      if(cfg.custom_api && collect){
        const history=messages.filter(m=>m.role!=='system').map(m=>m.content);
        const parts=await collect(history,{localGeneration:true,preset:cfg.preset_name}),at=new Map(),outlets=new Map();
        const first=messages.findIndex(m=>m.role!=='system'),floor=first<0?messages.length:first;
        for(const p of parts){
          if(p.position==='outlet'){
            if(p.outlet){const rows=outlets.get(p.outlet)??[];rows.push(p.content);outlets.set(p.outlet,rows)}
            continue;
          }
          let i=layout[p.position]??(p.position==='before_character_definition'?0:Math.max(floor,messages.length-p.depth));
          if(p.anchor){
            if(Number.isSafeInteger(p.anchor.index))i=Math.max(0,Math.min(messages.length,p.anchor.index-1));
            else{
              let remaining=p.anchor.occurrence??1;
              const match=messages.findIndex(m=>p.anchor.target?m.role===p.anchor.target&&--remaining===0:!!p.anchor.suffix&&m.content.endsWith(p.anchor.suffix));
              if(match<0)continue;
              i=match+Number(!!p.anchor.after);
            }
          }
          if(!at.has(i))at.set(i,[]);at.get(i).push({role:p.role,content:p.content});
        }
        messages=messages.flatMap((m,i)=>[...(at.get(i)??[]),m]).concat(at.get(messages.length)??[]);
        if(outlets.size)messages=messages.map(m=>{
          let available=20000;
          return {...m,content:m.content.replace(/\{\{\s*outlet::([^{}]+?)\s*\}\}/gi,(token,name)=>{
            const text=outlets.get(name)?.join('\n');if(text===undefined||text.length>available)return token;
            available-=text.length;return text;
          })};
        });
      }
      const packet={prompt:messages};
      if(host.features?.nativeLibrary)await api.eventEmitAndWait('generate_after_data',packet,false);
      messages=packet.prompt;
      api[Symbol.for('kivotos.last-script-prompts')]=messages.map(({role,content})=>({role,content}));
      await emit(events.GENERATION_STARTED,id);
      if(entry.cancelled) throw Error('生成已取消');
      if(cfg.should_stream===undefined&&config)cfg={...cfg,should_stream:config.generation(cfg.preset_name).settings.should_stream??false};
      const settings=config?.generation(cfg.preset_name).settings??{};
      const advanced=cfg.custom_api||cfg.tools?.length||cfg.json_schema||cfg.should_return_reasoning||messages.some(m=>m.image)||
        Object.keys(settings).some(k=>['temperature','max_completion_tokens','top_p','frequency_penalty','presence_penalty'].includes(k)&&Number.isFinite(settings[k]));
      const result=advanced?await custom(cfg,messages,entry.controller?.signal,delta=>progress({id,delta}),settings,
        body=>host.request('generate',{messages:body.messages,layout,options:Object.fromEntries(Object.entries(body).filter(([k])=>!['model','messages','stream'].includes(k))),generationId:id})
      ):await host.request('generate',{messages,layout,stream:!!cfg.should_stream,generationId:id});
      if(entry.cancelled) throw Error('生成已取消');
      const visible=typeof result==='string'?result:result?.content;
      if (cfg.should_stream && !entry.text && visible)progress({id,delta:visible});
      await entry.events;
      await emit(events.GENERATION_ENDED,result,id);
      return result;
    } finally { pending.delete(id);if(entry.cancelled)await emit('generation_stopped',id); }
  }
  api.generate = config => run(config);
  api.generateRaw = config => run(config,true);
}
