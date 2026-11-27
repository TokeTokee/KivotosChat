export function installVariableEditor(host,api,observe){
  const baseGet=api.getVariables,baseSet=api.replaceVariables;
  const key={bucket:'variables',name:'additional-scopes'},signal='kivotos:tavern-helper:variables';
  const read=()=>host.request('storage',{...key,action:'read'});
  const report=e=>{document.querySelector('output').textContent=String(e?.message??e)};
  let values=new Map(),tail=Promise.resolve();
  function enqueue(f){const r=tail.then(f);tail=r.catch(report);return r}
  const reload=()=>enqueue(async()=>{values=new Map((await read())?.value??[])});
  observe(signal,reload);
  function address(opts){
    if(opts?.type==='preset')return JSON.stringify(['preset',api.getLoadedPresetName()]);
    if(opts?.type==='extension'&&opts.extension_id)return JSON.stringify(['extension',opts.extension_id]);
  }
  api.getVariables=opts=>{const k=address(opts);return k?structuredClone(values.get(k)??{}):baseGet(opts)};
  api.replaceVariables=(value,opts)=>{
    const k=address(opts);if(!k)return baseSet(value,opts);
    if(!value||typeof value!=='object'||Array.isArray(value))throw Error('变量必须是对象');
    const copy=structuredClone(value);values.set(k,copy);
    enqueue(async()=>{
      const rec=await read(),map=new Map(rec?.value??[]);map.set(k,copy);
      await host.request('storage',{...key,action:'write',revision:rec?.revision??null,value:[...map]});
      host.post('event',{name:signal,args:[]});
    }).catch(reload);
  };
  api.getAllVariables=()=>{
    const scopes=['global','character',...(host.script.messageId?[]:['script']),'chat'];
    const merged={};
    for(const type of scopes)_.merge(merged,api.getVariables({type}));
    const end=host.script.messageId?api.getCurrentMessageId():api.getLastMessageId();
    const all=host.current.shared?.message??{};
    for(const row of host.current.rows.slice(0,end+1))if(all[row.id])_.merge(merged,all[row.id]);
    return merged;
  };
  const editors=new Map();
  api.registerVariableSchema=(schema,opts)=>{
    if(!schema||typeof schema.safeParse!=='function'||!['message','character','chat','global','preset'].includes(opts?.type))throw Error('变量结构或作用域无效');
    const scope=opts.type;
    if(editors.has(scope)){editors.get(scope).schema=schema;return}
    const detail=document.createElement('details'),heading=document.createElement('summary'),box=document.createElement('textarea'),save=document.createElement('button'),notice=document.createElement('output');
    heading.textContent=({message:'当前楼层',character:'角色',global:'全局',chat:'聊天',preset:'预设'})[scope]+'变量';
    box.setAttribute('aria-label',heading.textContent);box.style.cssText='display:block;box-sizing:border-box;width:100%;min-height:6em';
    save.textContent='保存变量';const entry={schema};editors.set(scope,entry);
    detail.ontoggle=()=>{if(detail.open){try{box.value=JSON.stringify(api.getVariables(opts),null,2);notice.textContent=''}catch(e){notice.textContent=String(e)}}};
    save.onclick=async()=>{try{const result=await entry.schema.safeParseAsync(JSON.parse(box.value));
      if(!result.success){notice.textContent=result.error.issues.map(i=>[i.path.join('.'),i.message].filter(Boolean).join(' · ')).join('\n');return}
      api.replaceVariables(result.data,opts);notice.textContent='已保存';
    }catch(e){notice.textContent=String(e)}};
    detail.append(heading,box,save,notice);document.querySelector('main').after(detail);
  };
  return reload;
}
