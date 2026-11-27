// Translate the older flat entry contract used by scripts published before WorldbookEntry.
export function installLorebook(api) {
  api.getLorebooks=api.getWorldbookNames;
  api.getCurrentCharPrimaryLorebook=()=>api.getCharWorldbookNames('current').primary;
  api.getCharLorebooks=({name='current',type='all'}={})=>{
    const books=api.getCharWorldbookNames(name);
    return {primary:type==='additional'?null:books.primary,additional:type==='primary'?[]:books.additional};
  };
  api.getChatLorebook=()=>api.getChatWorldbookName('current');
  api.getOrCreateChatLorebook=async name=>{
    if(api.getOrCreateChatWorldbook)return api.getOrCreateChatWorldbook('current',name);
    const current=api.getChatLorebook();
    if(name && name!==current)throw Error('当前会话使用绑定的世界书');
    return current;
  };
  const flat=(entry,index)=>({
    uid:entry.uid,display_index:index,comment:entry.name,enabled:entry.enabled,type:entry.strategy.type,
    position:entry.position.type==='at_depth'?'at_depth_as_'+entry.position.role:entry.position.type,depth:entry.position.type==='at_depth'?entry.position.depth:null,order:entry.position.order,probability:entry.probability,
    keys:entry.strategy.keys,logic:entry.strategy.keys_secondary.logic,filters:entry.strategy.keys_secondary.keys,
    scan_depth:entry.strategy.scan_depth,case_sensitive:entry.extra?.caseSensitive??'same_as_global',match_whole_words:entry.extra?.matchWholeWords??'same_as_global',use_group_scoring:entry.extra?.useGroupScoring??'same_as_global',
    automation_id:entry.extra?.automationId??null,exclude_recursion:entry.recursion?.prevent_incoming??false,prevent_recursion:entry.recursion?.prevent_outgoing??false,delay_until_recursion:entry.recursion?.delay_until??false,content:entry.content,
    group:entry.extra?.group??'',group_prioritized:entry.extra?.groupOverride??false,group_weight:entry.extra?.groupWeight??100,sticky:entry.effect?.sticky??null,cooldown:entry.effect?.cooldown??null,delay:entry.effect?.delay??null
  });
  function modern(e){
    const atDepth=/^at_depth_as_(system|assistant|user)$/.exec(e.position);
    const extra={};
    for(const [from,to] of Object.entries({automation_id:'automationId',group:'group',group_prioritized:'groupOverride',group_weight:'groupWeight',case_sensitive:'caseSensitive',match_whole_words:'matchWholeWords',use_group_scoring:'useGroupScoring'})){
      const v=e[from];
      if(v!=null && v!=='same_as_global' && v!=='' && !(from==='group_weight'&&v===100) && !(from==='group_prioritized'&&!v))extra[to]=v;
    }
    return {uid:e.uid,name:e.comment,enabled:e.enabled??true,content:e.content,
      strategy:{type:e.type??(e.keys?.length?'selective':'constant'),keys:e.keys??[],keys_secondary:{keys:e.filters??[],logic:e.logic??'and_any'},scan_depth:e.scan_depth},
      ...(Object.keys(extra).length?{extra}:{}),position:{role:atDepth?.[1]??'system',type:atDepth?'at_depth':e.position??'after_character_definition',order:e.order??100,depth:e.depth??4},recursion:{prevent_incoming:!!e.exclude_recursion,prevent_outgoing:!!e.prevent_recursion,delay_until:e.delay_until_recursion===true?1:e.delay_until_recursion||null},probability:e.probability,effect:{sticky:e.sticky,cooldown:e.cooldown,delay:e.delay}};
  }
  api.getLorebookEntries=async(name,{filter='none'}={})=>(await api.getWorldbook(name)).map(flat).filter(e=>filter==='none'||Object.entries(filter).every(([k,v])=>JSON.stringify(e[k])===JSON.stringify(v)));
  api.replaceLorebookEntries=(name,entries)=>api.replaceWorldbook(name,entries.map(modern));
  api.updateLorebookEntriesWith=async(name,update)=>(await api.updateWorldbookWith(name,async rows=>(await update(rows.map(flat))).map(modern))).map(flat);
  api.setLorebookEntries=async(name,patches)=>(await api.updateWorldbookWith(name,rows=>{
    const changes=new Map(patches.map(p=>[p.uid,p]));
    const next=rows.map(e=>{const patch=changes.get(e.uid);changes.delete(e.uid);if(!patch)return e;const converted=modern({...flat(e,0),...patch});return {...e,...converted,extra:{...e.extra,...converted.extra},position:{...e.position,...converted.position},strategy:{...e.strategy,...converted.strategy}}});
    if(changes.size)throw Error('世界书条目不存在');
    return next;
  })).map(flat);
  api.createLorebookEntries=async(name,entries)=>{
    const result=await api.createWorldbookEntries(name,entries.map(modern));
    return {entries:result.worldbook.map(flat),new_uids:result.new_entries.map(e=>e.uid)};
  };
  api.deleteLorebookEntries=async(name,uids)=>{
    const remove=new Set(uids);
    const result=await api.deleteWorldbookEntries(name,e=>remove.has(e.uid));
    return {entries:result.worldbook.map(flat),delete_occurred:result.deleted_entries.length>0};
  };
}
