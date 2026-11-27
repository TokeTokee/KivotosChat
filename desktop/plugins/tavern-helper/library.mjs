// Plugin books live in the extension vault. The existing role book continues to use the native editor.
export function installLibrary(host, api, observe, personas) {
  const native={...api}, room=host.current.room, owner=room.slice(0,room.lastIndexOf(':'));
  const original=native.getChatWorldbookName('current');
  const key={bucket:'worldbooks',name:'catalog'}, signals='kivotos:tavern-helper:books-changed';
  const blank=()=>({books:[],global:[],characters:[],chats:[]});
  let state=blank(), notifyHooks=()=>{},onTemplateChange;
  function changed(){
    notifyHooks();
    if(onTemplateChange)Promise.resolve().then(onTemplateChange).catch(error=>{
      const out=document.querySelector('output');if(out)out.textContent=String(error.message??error);
    });
  }
  async function read() {
    const record=await host.request('storage',{action:'read',...key});
    return {value:record?.value??blank(),revision:record?.revision??null};
  }
  let epoch=0;
  async function reload(){const version=++epoch;const row=await read();if(version===epoch){state=row.value;changed()}}
  async function change(update) {
    const {value,revision}=await read();
    const result=await update(value);
    await host.request('storage',{action:'write',...key,value,revision});
    epoch++;state=value;changed();host.post("event",{name:signals,args:[]});
    return structuredClone(result);
  }
  observe(signals,reload);
  function validateName(s){if(typeof s!=='string'||!s.trim()||s.length>160)throw Error('世界书名称无效');return s}
  const book=(data,name)=>{const row=data.books.find(b=>b.name===name);if(!row)throw Error('找不到世界书 '+name);return row};
  const has=(d,n)=>n===original||d.books.some(b=>b.name===n);
  function checkRefs(d,values){if(!Array.isArray(values)||values.some(n=>!has(d,n)))throw Error('绑定的世界书不存在');return [...new Set(values)]}
  const mapping=(list,id,fallback)=>list.find(r=>r.id===id)?.value??fallback;
  function assign(list,id,value){const row=list.find(r=>r.id===id);if(row)row.value=value;else list.push({id,value})}
  const settingsDefaults={scan_depth:8,max_recursion_steps:0,recursive:true,case_sensitive:false,match_whole_words:false,
    insertion_strategy:'evenly',context_percentage:25,budget_cap:0,min_activations:0,max_depth:0,
    include_names:false,use_group_scoring:false,overflow_alert:false};
  const settings=()=>({...settingsDefaults,...state.settings,selected_global_lorebooks:[...state.global]});
  api.getLorebookSettings=settings;
  api.setLorebookSettings=patch=>change(d=>{
    for(const [key,value] of Object.entries(patch)){
      if(key==='selected_global_lorebooks'){d.global=checkRefs(d,value);continue}
      if(!Object.hasOwn(settingsDefaults,key))throw Error('本机书库不支持设置 '+key);
      if(typeof settingsDefaults[key]==='number'&&(!Number.isSafeInteger(value)||value<0||value>(key==='context_percentage'?100:key==='budget_cap'?2000000:1000))||
        typeof value!==typeof settingsDefaults[key]||key==='insertion_strategy'&&!['evenly','character_first','global_first'].includes(value))throw Error('世界书设置无效 '+key);
      (d.settings??={})[key]=value;
    }
  });
  const charRef=()=>mapping(state.characters,owner,{primary:original,additional:[]});
  const chatRef=()=>{const r=state.chats.find(r=>r.id===room);return r?r.value:original};
  const bound=()=>[...new Set([...state.global,charRef().primary,...charRef().additional,chatRef(),personas.book()])].filter(n=>n&&n!==original);
  function character(name){if(!['current',owner,owner+'.png',host.current.name,host.current.name+'.png'].includes(name))throw Error('请打开目标角色会话')}
  const chat=name=>{if(name!=='current')throw Error('请打开目标聊天')};
  api.getWorldbookNames=()=>[original,...state.books.map(b=>b.name)];
  api.getGlobalWorldbookNames=()=>[...state.global];
  api.getCharWorldbookNames=name=>{character(name);return structuredClone(charRef())};
  api.getChatWorldbookName=name=>{chat(name);return chatRef()};
  api.rebindGlobalWorldbooks=names=>change(d=>{d.global=checkRefs(d,names)});
  api.rebindCharWorldbooks=(name,refs)=>{character(name);return change(d=>{
    if(refs.primary!==null)checkRefs(d,[refs.primary]);
    assign(d.characters,owner,{primary:refs.primary,additional:checkRefs(d,refs.additional)});
  })};
  api.rebindChatWorldbook=(name,ref)=>{chat(name);return change(d=>{if(ref!==null)checkRefs(d,[ref]);assign(d.chats,room,ref)})};
  api.getOrCreateChatWorldbook=async(name,preferred)=>{
    chat(name);await reload();if(chatRef())return chatRef();
    const target=validateName(preferred??(host.current.name+'-'+room));
    return change(d=>{if(!has(d,target))d.books.push({name:target,entries:[]});assign(d.chats,room,target);return target});
  };
  function entries(items,used=new Set()) {
    if(!Array.isArray(items)||items.length>1000)throw Error('每本世界书最多 1000 条');
    for(const item of items)if(item.uid!==undefined){
      if(!Number.isSafeInteger(item.uid)||item.uid<0||used.has(item.uid))throw Error('世界书 UID 无效或重复');
      used.add(item.uid);
    }
    let next=0;
    return items.map(item=>{
      if(!item||typeof item!=='object')throw Error('世界书条目无效');
      while(used.has(next))next++;
      const uid=item.uid??next++;used.add(uid);
      const strategy={type:'selective',keys:[],scan_depth:'same_as_global',...item.strategy,
        keys_secondary:{logic:'and_any',keys:[],...item.strategy?.keys_secondary}};
      const position={type:'after_character_definition',role:'system',depth:4,order:100,...item.position};
      if(!['constant','selective','vectorized'].includes(strategy.type))throw Error('未知世界书激活模式');
      if(!['and_any','and_all','not_all','not_any'].includes(strategy.keys_secondary.logic))throw Error('未知关键词逻辑');
      if(![strategy.keys,strategy.keys_secondary.keys].every(a=>Array.isArray(a)&&a.every(k=>typeof k==='string'||k instanceof RegExp)))throw Error('世界书关键词无效');
      if(!['system','user','assistant'].includes(position.role)||!Number.isSafeInteger(position.depth)||position.depth<0)throw Error('世界书位置无效');
      if(typeof (item.content??'')!=='string'||typeof (item.name??'')!=='string')throw Error('世界书正文或名称无效');
      // Stored worldbooks are JSON; persist native RegExp keys as SillyTavern slash literals.
      strategy.keys=strategy.keys.map(k=>k instanceof RegExp?k.toString():k);
      strategy.keys_secondary.keys=strategy.keys_secondary.keys.map(k=>k instanceof RegExp?k.toString():k);
      const probability=item.probability??100;
      if(!Number.isFinite(probability)||probability<0||probability>100)throw Error('激活概率应为 0–100');
      return {...item,uid,name:item.name??'',content:item.content??'',enabled:item.enabled??true,strategy,position,probability,
       recursion:{prevent_incoming:false,prevent_outgoing:false,delay_until:null,...item.recursion},effect:{sticky:null,cooldown:null,delay:null,...item.effect}};
    });
  }
  api.getWorldbook=async name=>name===original?native.getWorldbook(name):structuredClone(book((await read()).value,name).entries);
  function create(name,items,replace){validateName(name);if(name===original){if(!replace)return Promise.resolve(false);return native.replaceWorldbook(name,items).then(()=>false)}
    return change(d=>{const b=d.books.find(x=>x.name===name);if(b){if(replace)b.entries=entries(items);return false}d.books.push({name,entries:entries(items)});return true});
  }
  // A raw book's header and its entries share a revision. Other scripts editing the
  // normalized entries retain the header and any extension-specific entry fields.
  api[Symbol.for('kivotos.book-file')]={
    header:name=>structuredClone(state.books.find(b=>b.name===name)?.header??{}),
    async read(name){
      if(name===original)return {entries:await native.getWorldbook(name),header:{}};
      const row=(await read()).value.books.find(b=>b.name===name);
      return row?{entries:row.entries,header:row.header??{}}:null;
    },
    async write(name,items,header){
      validateName(name);
      if(name===original){
        const compatible=items.map(e=>{const extra={...e.extra};delete extra.displayIndex;if(extra.selective===(e.strategy?.type!=='constant'))delete extra.selective;return {...e,extra}});
        if(Object.keys(header).some(k=>k!=='name'&&(k!=='extensions'||Object.keys(header[k]??{}).length))||compatible.some(e=>Object.keys(e.extra).length))throw Error('角色自带世界书不能保存扩展字段，请另存为命名世界书');
        return native.replaceWorldbook(name,compatible);
      }
      return change(d=>{
        const next={name,entries:entries(items),header};
        const i=d.books.findIndex(b=>b.name===name);
        if(i<0)d.books.push(next);else d.books[i]=next;
      });
    }
  };
  api.createWorldbook=(n,items=[])=>create(n,items,false);
  api.createOrReplaceWorldbook=(n,items=[])=>create(n,items,true);
  api.deleteWorldbook=n=>n===original?Promise.resolve(false):change(d=>{
    const index=d.books.findIndex(b=>b.name===n);if(index<0)return false;d.books.splice(index,1);
    d.global=d.global.filter(x=>x!==n);
    for(const c of d.characters){if(c.value.primary===n)c.value.primary=null;c.value.additional=c.value.additional.filter(x=>x!==n)}
    for(const c of d.chats)if(c.value===n)c.value=null;
    return true;
  });
  api.replaceWorldbook=(n,items)=>n===original?native.replaceWorldbook(n,items):change(d=>{book(d,n).entries=entries(items)});
  api.updateWorldbookWith=(n,fn)=>n===original?native.updateWorldbookWith(n,fn):change(async d=>{const b=book(d,n);b.entries=entries(await fn(b.entries));return b.entries});
  api.createWorldbookEntries=(n,items)=>n===original?native.createWorldbookEntries(n,items):change(d=>{
    const b=book(d,n),add=entries(items,new Set(b.entries.map(e=>e.uid)));
    if(b.entries.length+add.length>1000)throw Error('每本世界书最多 1000 条');
    b.entries.push(...add);return {worldbook:b.entries,new_entries:add};
  });
  api.deleteWorldbookEntries=(n,fn)=>n===original?native.deleteWorldbookEntries(n,fn):change(d=>{
    const b=book(d,n),removed=[];b.entries=b.entries.filter(e=>{if(!fn(e))return true;removed.push(e);return false});
    return {worldbook:b.entries,deleted_entries:removed};
  });
  api.setCurrentCharLorebooks=refs=>api.rebindCharWorldbooks('current',{...charRef(),...refs});
  api.setChatLorebook=n=>api.rebindChatWorldbook('current',n);
  api.createLorebook=api.createWorldbook;api.deleteLorebook=api.deleteWorldbook;
  function hash(value){
    let n=2166136261;for(const c of value)n=Math.imul(n^c.charCodeAt(0),16777619);
    return n>>>0;
  }
  function matches(key,text,e,options){
    const slash=typeof key==='string'&&/^\/(.+)\/([dgimsuvy]*)$/s.exec(key);
    if(key instanceof RegExp||slash){
      try{return (slash?new RegExp(slash[1],slash[2]):new RegExp(key.source,key.flags)).test(text)}catch{return false}
    }
    if(!key)return false;
    if(!(e.extra?.caseSensitive??options.case_sensitive)){key=key.toLowerCase();text=text.toLowerCase()}
    if(!(e.extra?.matchWholeWords??options.match_whole_words))return text.includes(key);
    const word=ch=>!!ch&&/[\p{L}\p{N}_]/u.test(ch);
    for(let start=0;start<text.length;){
      const at=text.indexOf(key,start);if(at<0)break;
      const end=at+key.length;
      if((!word(key[0])||!word(text[at-1]))&&(!word(key.at(-1))||!word(text[end])))return true;
      start=at+1;
    }
    return false;
  }
  // A local sparse vector index also works on hosts without an embeddings endpoint.
  // Use words for alphabetic text and overlapping pairs for CJK, where words have no spaces.
  function vectorTerms(text){
    const terms=new Map();
    for(const token of text.toLowerCase().match(/[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}]+|[\p{L}\p{N}]+/gu)??[]){
      const parts=/^[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}]/u.test(token)&&token.length>1?
        Array.from({length:token.length-1},(_,i)=>token.slice(i,i+2)):[token];
      for(const part of parts)terms.set(part,1+(terms.get(part)??0));
    }
    return terms;
  }
  function vectorHits(rows,query){
    const vectors=rows.filter(x=>x.e.enabled&&x.e.strategy.type==='vectorized').map(x=>[x.id,vectorTerms(x.e.content)]);
    if(!vectors.length)return new Set();
    const q=vectorTerms(query),df=new Map();
    for(const [,v] of vectors)for(const term of v.keys())df.set(term,1+(df.get(term)??0));
    const weight=(t,n)=>(1+Math.log(n))*(1+Math.log((1+vectors.length)/(1+(df.get(t)??0))));
    let qq=0;for(const [t,n] of q)qq+=weight(t,n)**2;
    const scored=vectors.map(([id,v])=>{
      let dot=0,size=0;
      for(const [t,n] of v){const w=weight(t,n);size+=w*w;if(q.has(t))dot+=w*weight(t,q.get(t))}
      return [id,qq&&size?dot/Math.sqrt(qq*size):0];
    });
    return new Set(scored.filter(([,score])=>score>=0.12).sort((a,b)=>b[1]-a[1]).slice(0,3).map(([id])=>id));
  }
  function boundEntries(){
    return bound().flatMap(name=>(state.books.find(b=>b.name===name)?.entries??[]).map(e=>({name,e,id:JSON.stringify([name,e.uid])})));
  }
  // Special entries are enabled by the EJS add-on's inverted switch. Decorators
  // must form a contiguous header; @@ inside a story paragraph is just text.
  function templateMeta(e){
    const tags=new Map();let text=e.content;
    while(text.startsWith('@@')){
      if(text.startsWith('@@@')){text=text.slice(1);break}
      const match=/^@@([^\s]+)(?:[ \t]+([^\r\n]*))?(?:\r?\n|$)/.exec(text);if(!match)break;
      const values=tags.get(match[1])??[];values.push(match[2]?.trim()??'');tags.set(match[1],values);
      text=text.slice(match[0].length);
    }
    const findStage=(phase,side)=>tags.has(phase+'_'+side)||e.name.toLowerCase().includes('['+phase+':'+side+']');
    let stage='';
    if(/^@INJECT\b/i.test(e.name))stage='inject';
    else if(tags.has('initial_variables')||e.name.includes('[InitialVariables]'))stage='initial';
    else if(tags.has('only_preload'))stage='preload';
    else for(const phase of ['render','generate'])for(const side of ['before','after'])if(findStage(phase,side))stage=phase+'_'+side;
    return {tags,text,stage,enabled:!tags.has('dont_activate')&&(stage?!e.enabled||tags.has('always_enabled'):e.enabled)};
  }
  const overlays=new Map();
  async function renderFloor(index){
    const row=host.current.rows[index];if(!row||row.mine||row.hidden||row.system||row.role==='system')return;
    const raw=row.text,active=boundEntries().some(({e})=>templateMeta(e).stage.startsWith('render_'));
    if(!active&&!overlays.has(row.id))return;
    const ticket={};overlays.set(row.id,ticket);
    const parts=active?await selected(host.current.rows.slice(Math.max(0,index-23),index+1).map(r=>r.text),{phase:'render',floor:index}):[];
    if(overlays.get(row.id)!==ticket||host.current.rows[index]?.id!==row.id||host.current.rows[index]?.text!==raw)return;
    const frames=parts.filter(p=>p.frame).map(p=>p.frame);
    const plain=parts.filter(p=>!p.frame);
    const value=parts.length?[...plain.filter(p=>p.stage==='render_before').map(p=>p.content),raw,...plain.filter(p=>p.stage==='render_after').map(p=>p.content)].join('\n'):null;
    await host.request('records',{kind:'display',row:row.id,before:raw,text:value,...(frames.length?{frames}:{})});
    if(value===null)overlays.delete(row.id);
    for(const id of overlays.keys())if(!host.current.rows.some(r=>r.id===id))overlays.delete(id);
  }
  api[Symbol.for('kivotos.book-templates')]={
    renderFloor,onChange(fn){onTemplateChange=fn},
    inputs(){return boundEntries().map(({e,name})=>({...templateMeta(e),e,name})).filter(m=>m.enabled&&!m.tags.has('dont_preload')&&
      (m.stage==='initial'||m.stage==='preload'||m.tags.has('preload')))}
  };
  // The active retrieval script reads the same catalog in its own realm. Only
  // the current query and the indexed results have to cross the frame boundary.
  api[Symbol.for('kivotos.worldbook-index')]=()=>boundEntries().filter(({e})=>e.enabled).map(({id,e})=>({
    id,text:e.content,vector:e.strategy.type==='vectorized',stamp:hash(e.content)
  }));
  const estimateTokens=text=>{
    let ascii=0,other=0;for(const c of text){if(c.codePointAt(0)<128)ascii++;else other++}
    return Math.ceil(ascii/4)+other;
  };
  async function selected(history,{localGeneration=false,preset='in_use',phase='generate',floor=null}={}) {
    const options=settings(),turns=host.current.rows.length,clockKey={bucket:'worldbook-timing',name:room};
    const rows=phase==='render'?boundEntries().filter(({e})=>templateMeta(e).stage.startsWith('render_')):boundEntries();
    const timed=phase!=='render'&&rows.some(({e})=>e.effect.sticky>0||e.effect.cooldown>0);
    const clock=timed?await host.request('storage',{...clockKey,action:'read'}):null;
    const times=new Map(clock?.value??[]),changed=new Map(),chosen=new Set(),groupUsed=new Set(),result=[];
    const context=api.getPreset?.(preset)?.settings?.max_context;
    let remaining=Math.max(1,Math.round((context>0?context:8192)*options.context_percentage/100));
    if(options.budget_cap>0)remaining=Math.min(remaining,options.budget_cap);
    const named=new Map();
    if(options.include_names)for(const row of host.current.rows)named.set(row.text,(row.name??(row.mine?host.current.user:host.current.name))+': '+row.text);
    const scanHistory=history.map(text=>named.get(text)??text), activationSeed=JSON.stringify([room,turns,history.at(-1)]);
    const query=history.slice(-Math.max(options.scan_depth,1)).join('\n');
    const services=api[Symbol.for('kivotos.services')],templates=services?.lookup('EjsTemplate');
    const retrieval=services?.lookup('KivotosLoreRetrieval');
    let remote;
    if(phase!=='render'&&rows.length&&retrieval){
      let timer;
      try{
        remote=await Promise.race([retrieval.analyze(query.slice(-3000)),new Promise(r=>{timer=setTimeout(()=>r(null),800)})]);
      }catch{ /* Offline matching also covers disconnected or rejected endpoints. */ }
      finally{clearTimeout(timer)}
    }
    const vectorMatch=Array.isArray(remote?.hits)?new Set(remote.hits):vectorHits(rows,query);
    const tokenCounts=new Map(Array.isArray(remote?.counts)?remote.counts:[]);
    const templateOwner=services?.owns?.('EjsTemplate')||localGeneration;
    let extra='',widen=0,recursion=0,overflow=false;
    const maxDepth=options.max_depth?Math.min(options.max_depth,history.length):history.length;
    const sortPriority=(a,b)=>Number(b.held)-Number(a.held)||Number(b.e.strategy.type==='constant')-Number(a.e.strategy.type==='constant')||b.e.position.order-a.e.position.order||a.id.localeCompare(b.id);
    for(;;){
      const candidates=[];
      for(const row of rows){
        const {e,id}=row;
        const meta=templates?templateMeta(e):null;
        if(meta&&(phase==='render'? !meta.stage.startsWith('render_') : meta.stage.startsWith('render_')||meta.stage==='initial'||meta.stage==='preload'))continue;
        const enabled=meta?meta.enabled:e.enabled;
        if(chosen.has(id)||!enabled||!e.content||(e.effect.delay??0)>turns||(e.recursion.delay_until??0)>recursion)continue;
        const groups=String(e.extra?.group??'').split(',').map(x=>x.trim()).filter(Boolean);
        if(groups.some(g=>groupUsed.has(g)))continue;
        const depth=Number.isInteger(e.strategy.scan_depth)?e.strategy.scan_depth:options.scan_depth+widen;
        const text=(depth>0?scanHistory.slice(-depth).join('\n'):'')+(e.recursion.prevent_incoming?'':extra);
        const hits=e.strategy.keys.filter(k=>matches(k,text,e,options)).length;
        const sec=e.strategy.keys_secondary,subs=e.extra?.selective===false?[]:sec.keys.map(k=>matches(k,text,e,options));
        const age=turns-times.get(id),sticky=e.effect.sticky??0,cooldown=e.effect.cooldown??0;
        const held=age===0||age>=0&&age<sticky;
        if(!held){
          if(age>0&&age<Math.max(1,sticky)+cooldown)continue;
          if(meta?.stage!=='inject'&&!meta?.tags.has('activate')&&e.strategy.type!=='constant'&&(!(hits||vectorMatch.has(id))||(subs.length&&!({and_any:subs.some(Boolean),and_all:subs.every(Boolean),not_any:!subs.some(Boolean),not_all:!subs.every(Boolean)}[sec.logic]))))continue;
          if(hash(activationSeed+id)%10000>=e.probability*100)continue;
        }
        candidates.push({...row,meta,groups,held,score:hits+subs.filter(Boolean).length});
      }
      const excluded=new Set();
      for(const group of new Set(candidates.flatMap(c=>c.groups))){
        let pool=candidates.filter(c=>c.groups.includes(group)&&!excluded.has(c.id));
        if(pool.length<2)continue;
        const members=pool;
        if(pool.some(c=>c.held))pool=pool.filter(c=>c.held);
        if(pool.some(c=>c.e.extra?.useGroupScoring??options.use_group_scoring)){
          const score=Math.max(...pool.map(c=>(c.e.extra?.useGroupScoring??options.use_group_scoring)?c.score:0));
          pool=pool.filter(c=>!(c.e.extra?.useGroupScoring??options.use_group_scoring)||c.score===score);
        }
        const priority=pool.filter(c=>c.e.extra?.groupOverride).sort(sortPriority);
        let winner=priority[0];
        if(!winner){
          const weights=pool.map(c=>Math.max(0,Number(c.e.extra?.groupWeight??100)||0));
          let roll=hash(activationSeed+group)/4294967296*weights.reduce((a,b)=>a+b,0);
          winner=pool.find((_,i)=>(roll-=weights[i])<0)??pool[0];
        }
        for(const item of members)if(item!==winner)excluded.add(item.id);
      }
      const more=[];
      for(const row of candidates.sort(sortPriority)){
        const {e,id,name,groups,held}=row;if(excluded.has(id))continue;
        const {meta}=row;
        let content=api.substituteMacros(meta?.text??e.content);
        const isTemplate=meta?.stage||meta?.tags.size||content.includes('<%');
        if(templates&&isTemplate){
          if(!templateOwner)continue;
          const needsEnv=content.includes('<%')||meta.tags.has('if');
          if(needsEnv){
            const message=floor==null?null:host.current.rows[floor];
            const context=await templates.prepareContext({
              world_info:{...e,world:name,comment:e.name},runType:phase,
              ...(message?{message_id:floor,message:message.text,is_user:!!message.mine,is_system:!!message.system||message.role==='system'}:{})
            },floor??undefined);
            let allowed=true;
            for(const cond of meta.tags.get('if')??[]){
              if((await templates.evalTemplate('<%= Boolean(await ('+cond+')) %>',context))!=='true'){allowed=false;break}
            }
            if(!allowed)continue;
            if(content.includes('<%'))content=await templates.evalTemplate(content,context);
          }
        }
        if(!content.trim())continue;
        const exact=tokenCounts.get(id);
        const cost=content===e.content&&Array.isArray(exact)&&exact[0]===hash(content)&&Number.isSafeInteger(exact[1])&&exact[1]>=0?exact[1]:estimateTokens(content);
        if(!e.extra?.ignoreBudget&&cost>remaining){overflow=true;continue}
        if(!e.extra?.ignoreBudget)remaining-=cost;
        chosen.add(id);for(const group of groups)groupUsed.add(group);
        if(phase!=='render'&&!held&&(e.effect.sticky||e.effect.cooldown)){times.set(id,turns);changed.set(id,turns)}
        if(!e.recursion.prevent_outgoing)more.push(content);
        const pos=e.position,part={key:JSON.stringify(['book',name,e.uid]),depth:pos.type==='at_depth'?pos.depth:100000,
          role:pos.type==='at_depth'?pos.role:'system',content,order:pos.order,global:state.global.includes(name),position:pos.type};
        if(pos.type==='outlet')part.outlet=e.extra?.outletName??'';
        if(templates&&/^@INJECT\b/i.test(e.name)){
          const take=k=>new RegExp('\\b'+k+'=(?:"([^"]*)"|\\x27([^\\x27]*)\\x27|([^\\s\\]]+))','i').exec(e.name)?.slice(1).find(x=>x!==undefined);
          const pos=take('pos'),target=take('target'),regex=take('regex'),role=take('role');
          if(['system','user','assistant'].includes(role))part.role=role;
          if(pos!==undefined&&/^\d+$/.test(pos))part.anchor={index:Number(pos)};
          else if(['system','user','assistant'].includes(target))part.anchor={target,occurrence:Math.max(1,parseInt(take('index'))||1),after:take('at')==='after'};
          else if(regex){
            let pattern;try{pattern=new RegExp(regex)}catch{continue}
            const targetText=history.find(s=>pattern.test(s));if(!targetText)continue;
            part.anchor={suffix:targetText.slice(-1200),after:take('at')==='after'};
          }
          else continue;
        }else if(meta?.stage==='generate_before')part.anchor={index:0};
        else if(meta?.stage==='generate_after')part.anchor={index:Number.MAX_SAFE_INTEGER};
        if(phase==='render'){
          part.stage=meta.stage;
          if(meta.tags.has('iframe'))part.frame={id,html:content,title:meta.tags.get('iframe')[0]??'',side:meta.stage};
        }
        result.push(part);
      }
      if(options.recursive&&more.length&&recursion<(options.max_recursion_steps||rows.length)){
        extra+='\n'+more.join('\n');recursion++;continue;
      }
      if(options.min_activations>chosen.size&&options.scan_depth+widen<maxDepth){
        widen++;continue;
      }
      break;
    }
    if(overflow&&options.overflow_alert&&typeof document!=='undefined'){
      const out=document.querySelector('output');if(out)out.textContent='世界书条目已达到本次提示词预算。';
    }
    if(changed.size){
      const write=(revision,data)=>host.request('storage',{...clockKey,action:'write',revision,value:[...data]});
      try{await write(clock?.revision??null,times)}catch(error){
        const newer=await host.request('storage',{...clockKey,action:'read'});
        if(newer?.revision===clock?.revision)throw error;
        const merged=new Map(newer?.value??[]);
        let diff=false;for(const [id,time] of changed)if((merged.get(id)??-1)<time){merged.set(id,time);diff=true}
        if(diff)await write(newer?.revision??null,merged);
      }
    }
    const direction=options.insertion_strategy==='global_first'?-1:options.insertion_strategy==='character_first'?1:0;
    return result.sort((a,b)=>direction*(Number(a.global)-Number(b.global))||a.order-b.order).map(({global,...part})=>part);
  }
  return {ready:reload,changed:fn=>{notifyHooks=fn},active:()=>bound().length>0,selected};
}
