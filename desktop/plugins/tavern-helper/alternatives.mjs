// Only the selected alternative is a native chat message. Keep the remaining pages by immutable native message ID.
export function installAlternatives(host,api,observe) {
  const native={read:api.getChatMessages,set:api.setChatMessages,append:api.createChatMessages,remove:api.deleteChatMessages};
  const key={bucket:'message-pages',name:host.current.room},signal='kivotos:tavern-helper:pages';
  let cache=[],queue=Promise.resolve();
  const read=()=>host.request('storage',{...key,action:'read'});
  function serialize(fn){const task=queue.then(fn);queue=task.catch(()=>{});return task}
  const reload=()=>serialize(async()=>{cache=(await read())?.value??[]});
  observe(signal,reload);
  function object(v){return !!v&&typeof v==='object'&&!Array.isArray(v)}
  const current=(row,items=cache)=>{
    const old=items.find(e=>e.id===row.id);
    if(old&&old.swipes[old.swipe_id]===row.text)return structuredClone(old);
    return {id:row.id,swipe_id:0,swipes:[row.text],swipes_data:[{}],swipes_info:[{}],extra:{}};
  };
  api.getChatMessages=(range,options={})=>native.read(range,options).map(m=>{
    const row=host.current.rows[m.message_id],page=current(row),index=page.swipe_id;
    page.swipes_data[index]=structuredClone(m.data);
    m.extra=m.role==='system'?{...page.extra,type:'narrator'}:page.extra;
    if(options.include_swipes)Object.assign(m,{swipe_id:index,swipes:page.swipes,swipes_data:page.swipes_data,swipes_info:page.swipes_info});
    return m;
  });
  const hasPage=v=>['swipes','swipe_id','swipes_data','swipes_info','extra'].some(k=>k in v);
  async function persist(before,values){
    await host.request('storage',{...key,action:'write',revision:before?.revision??null,value:values});
    cache=values;host.post('event',{name:signal,args:[]});
  }
  api.setChatMessages=items=>serialize(async()=>{
    if(!items.some(hasPage)&&!items.some(v=>cache.some(p=>p.id===host.current.rows.at(v.message_id)?.id)))return native.set(items);
    const before=await read(),values=structuredClone(before?.value??[]),scope=host.current.rows.slice(),requests=[],switched=[];
    for(const item of items){
      const row=scope.at(item.message_id);
      if(!Number.isInteger(item.message_id)||!row)throw Error('楼层不存在');
      if(item.expectedNative&&(row.id!==item.expectedNative.id||row.text!==item.expectedNative.text))throw Error('原楼层已更改，请重新读取');
      const page=current(row,values),first=page.swipe_id;
      page.swipes_data[first]=api.getVariables({type:'message',message_id:item.message_id});
      if(item.swipes!==undefined)page.swipes=structuredClone(item.swipes);
      const count=page.swipes.length,index=item.swipe_id??first;
      if(!Array.isArray(page.swipes)||count<1||count>256||page.swipes.some(s=>typeof s!=='string'||!s.trim()||s.length>24000&&s!==row.text)||!Number.isInteger(index)||index<0||index>=count)throw Error('候选回复或当前页无效');
      if(first!==index)switched.push(row.id);
      page.swipe_id=index;
      for(const k of ['swipes_data','swipes_info']){
        if(item[k]!==undefined&&(!Array.isArray(item[k])||item[k].length!==count||!item[k].every(object)))throw Error('候选页数据与正文数量不一致');
        page[k]=Array.from({length:count},(_,i)=>structuredClone((item[k]??page[k])[i]??{}));
      }
      if(item.message!==undefined)page.swipes[index]=item.message;
      if(item.data!==undefined)page.swipes_data[index]=item.data;
      if(item.extra!==undefined){if(!object(item.extra))throw Error('楼层 extra 应为对象');page.extra=structuredClone(item.extra)}
      const visible={...item,message:page.swipes[index],data:page.swipes_data[index]};
      for(const k of ['swipes','swipe_id','swipes_data','swipes_info','extra'])delete visible[k];
      requests.push(visible);
      const i=values.findIndex(p=>p.id===row.id);if(i<0)values.push(page);else values[i]=page;
    }
    // Check native ID and original text before making a stored alternative visible.
    if(scope.some((row,i)=>host.current.rows[i]?.id!==row.id||host.current.rows[i]?.text!==row.text))throw Error('楼层已变化，请重读后保存');
    const previous=before?.value?structuredClone(before.value):[];
    const revision=await host.request('storage',{...key,action:'write',revision:before?.revision??null,value:values});
    try{await native.set(requests)}catch(error){
      // Release only our own reservation. A newer save is already authoritative.
      try{await host.request('storage',{...key,action:'write',revision:revision.revision,value:previous})}
      finally{cache=(await read())?.value??[];host.post('event',{name:signal,args:[]})}
      throw error;
    }
    cache=(await read())?.value??[];host.post('event',{name:signal,args:[]});
    return switched;
  }).then(async switched=>{
    // A swipe listener may edit this message again. Release the write queue before calling it.
    for(const id of switched??[]){const index=host.current.rows.findIndex(r=>r.id===id);if(index>=0)await api.eventEmit('message_swiped',index)}
  });
  api.createChatMessages=async (items,options)=>{
    const fields=items.map(v=>({data:v.data,extra:v.extra}));
    if(!fields.some(v=>v.data||v.extra))return native.append(items,options);
    for(const f of fields)if((f.data!==undefined&&!object(f.data))||(f.extra!==undefined&&!object(f.extra)))throw Error('楼层数据应为对象');
    await native.append(items.map(({data,extra,...message})=>message),options);
    const at=options?.insert_before??options?.insert_at;
    const first=Number.isInteger(at)?at:host.current.rows.length-items.length;
    await api.setChatMessages(fields.map((v,i)=>({message_id:first+i,...Object.fromEntries(Object.entries(v).filter(([,x])=>x!==undefined))})));
  };
  api.deleteChatMessages=ids=>serialize(async()=>{
    const remove=new Set(ids.map(i=>host.current.rows.at(i)?.id));
    await native.remove(ids);
    if(!cache.some(p=>remove.has(p.id)))return;
    const before=await read();await persist(before,(before?.value??[]).filter(p=>!remove.has(p.id)));
  });
  return reload;
}
