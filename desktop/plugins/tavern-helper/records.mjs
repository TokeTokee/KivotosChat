export function installRecordApi(host, api) {
  const request = (kind, properties = {}) => host.request('records', {kind, ...properties});
  const rowAt = index => {
    if (!Number.isInteger(index)) throw Error('楼层号无效');
    const row = host.current.rows.at(index);
    if (!row) throw Error('楼层不存在');
    return row;
  };
  async function write(op, changes, extra={}) {
    if (!changes.length) return;
    const result = await request('messages', {op, changes,...extra});
    host.acceptRows(result.rows);
  }
  api.setChatMessages = async items => {
    const changes = [], variables = [], seen = new Set();
    for (const item of items) {
      const row = rowAt(item.message_id);
      if (item.expectedNative && (row.id !== item.expectedNative.id || row.text !== item.expectedNative.text)) throw Error('原楼层已更改，请重新读取');
      if (seen.has(row.id)) throw Error('重复的楼层');
      seen.add(row.id);
      const role=row.system?'system':row.mine?'user':'assistant';
      const hiddenChanged=item.is_hidden!==undefined && item.is_hidden!==!!row.hidden;
      const roleChanged=item.role!==undefined && item.role!==role;
      if(item.is_hidden!==undefined && typeof item.is_hidden!=='boolean' || item.role!==undefined && !['system','assistant','user'].includes(item.role))throw Error('楼层属性无效');
      if ((hiddenChanged||roleChanged) && !host.features?.nativeMessageRoles)throw Error('请更新客户端以修改楼层身份或隐藏状态');
      if (item.name !== undefined && item.name !== row.name ||
          item.swipes !== undefined || item.swipe_id !== undefined || item.extra && Object.keys(item.extra).length) {
        throw Error('此楼层修改需要酒馆的身份、候选回复或隐藏状态接口');
      }
      const textChanged=item.message!==undefined && item.message!==row.text;
      if(textChanged||hiddenChanged||roleChanged)changes.push({id:row.id,before:row.text,
        ...(textChanged?{text:item.message}:{}),...(hiddenChanged?{beforeHidden:!!row.hidden,hidden:item.is_hidden}:{}),
        ...(roleChanged?{beforeRole:role,role:item.role}:{})});
      if (item.data !== undefined) {
        if (!item.data || typeof item.data !== 'object' || Array.isArray(item.data)) throw Error('楼层变量必须是对象');
        variables.push([row.id,item.data]);
      }
    }
    await write('replace', changes);
    for (const [id,data] of variables) {
      const index = host.current.rows.findIndex(row=>row.id===id);
      if (index < 0) throw Error('楼层已被移除');
      api.replaceVariables(data,{type:'message',message_id:index});
    }
  };
  api.createChatMessages = async (items, options={}) => {
    const at = options.insert_before ?? options.insert_at ?? 'end';
    if(at!=='end'&&(!Number.isSafeInteger(at)||at<0||at>host.current.rows.length))throw Error('插入楼层不存在');
    const before=at==='end'?undefined:host.current.rows[at]?.id;
    if(before&&!host.features?.nativeLibrary)throw Error('请更新客户端以在指定楼层插入');
    const changes = items.map(item=>{
      if ((item.is_hidden || item.role==='system') && !host.features?.nativeMessageRoles)throw Error('请更新客户端以新增隐藏或系统楼层');
      if (item.is_hidden!==undefined && typeof item.is_hidden!=='boolean' || !['user','assistant','system'].includes(item.role) || item.data && Object.keys(item.data).length || item.extra && Object.keys(item.extra).length) throw Error('此楼层创建选项尚未适配');
      return {role:item.role,...(item.is_hidden?{hidden:true}:{}),name:item.name??(item.role==='system'?'旁白':item.role==='user'?host.current.user:host.current.name),text:item.message};
    });
    await write('append',changes,before?{before}:{});
  };
  api.deleteChatMessages = ids => write('delete', ids.map(i=>{const row=rowAt(i);return {id:row.id,before:row.text}}));

  const bookName = () => host.current.room.slice(0,host.current.room.lastIndexOf(':'))+'-worldbook';
  function character(name) {
    if (!['current',host.current.name,host.current.room.slice(0,host.current.room.lastIndexOf(':'))].includes(name)) throw Error('脚本只能访问当前角色世界书');
  }
  api.getWorldbookNames=()=>[bookName()];
  api.getCharWorldbookNames=name=>{character(name);return {primary:bookName(),additional:[]}};
  api.getChatWorldbookName=name=>{if(name!=='current')throw Error('仅支持当前聊天');return bookName()};
  api.getOrCreateChatWorldbook=async name=>api.getChatWorldbookName(name);

  // Upstream identifies entries by integer UID. Existing Kivotos IDs survive edits and reordering.
  function indexBook(snapshot) {
    const assigned=new Map(), used=new Set();
    const ids = snapshot.entries.map(e=>e.id).sort();
    for (const id of ids) {
      const match=/^th_uid_(\d+)$/.exec(id);
      if(match && Number.isSafeInteger(Number(match[1]))){const uid=Number(match[1]);assigned.set(id,uid);used.add(uid)}
    }
    for (const id of ids) {
      if(assigned.has(id))continue;
      let hash=2166136261;
      for(const c of id)hash=Math.imul(hash^c.charCodeAt(0),16777619);
      let uid=hash>>>0;
      while(used.has(uid))uid=(uid+1)>>>0;
      assigned.set(id,uid);used.add(uid);
    }
    const idsByUid=new Map([...assigned].map(([id,uid])=>[uid,id]));
    const entries=snapshot.entries.map(e=>({
      uid:assigned.get(e.id),name:e.name,enabled:e.enabled,content:e.content,
      strategy:{type:e.constant?'constant':'selective',keys:e.keys,keys_secondary:{logic:'and_any',keys:e.secondary},scan_depth:'same_as_global'},
      position:{type:'after_character_definition',role:'system',depth:4,order:e.order},probability:100,
      recursion:{prevent_incoming:false,prevent_outgoing:false,delay_until:null},effect:{sticky:null,cooldown:null,delay:null}
    }));
    return {snapshot,idsByUid,entries};
  }
  async function readBook(name) {
    if(name!==bookName())throw Error('找不到世界书 '+name);
    return indexBook(await request('book.read'));
  }
  function toNative(entry,index){
    const strategy=entry.strategy??{}, position=entry.position??{};
    if(!Number.isSafeInteger(entry.uid) || entry.uid<0)throw Error('世界书 UID 无效');
    if(!['constant','selective'].includes(strategy.type??'constant') ||
       (strategy.keys_secondary?.logic??'and_any')!=='and_any' ||
       (strategy.scan_depth??'same_as_global')!=='same_as_global' ||
       (entry.probability??100)!==100 || (position.type??'after_character_definition')!=='after_character_definition' ||
       (position.role??'system')!=='system' ||
       Object.values(entry.effect??{}).some(v=>v!=null) ||
       Object.values(entry.recursion??{}).some(Boolean) || Object.keys(entry.extra??{}).length)
      throw Error('此条目需要原版酒馆的激活、位置或额外字段');
    const secondary=strategy.keys_secondary?.keys??[];
    const id=index.idsByUid.get(entry.uid)??('th_uid_'+entry.uid);
    const original=index.snapshot.entries.find(e=>e.id===id);
    const sameSecondary=original && JSON.stringify(original.secondary)===JSON.stringify(secondary);
    return {id,name:entry.name,content:entry.content,enabled:entry.enabled??true,keys:strategy.keys??[],
      secondary,selective:sameSecondary?original.selective:secondary.length>0,constant:(strategy.type??'constant')==='constant',order:position.order??100};
  }
  async function commit(index,entries){
    if(!Array.isArray(entries))throw Error('世界书条目必须是数组');
    const next=entries.map(e=>toNative(e,index));
    return indexBook(await request('book.write',{revision:index.snapshot.revision,entries:next})).entries;
  }
  api.getWorldbook=async name=>(await readBook(name)).entries;
  api.replaceWorldbook=async (name,entries)=>{await commit(await readBook(name),entries)};
  api.updateWorldbookWith=async(name,updater)=>{const index=await readBook(name);return commit(index,await updater(index.entries))};
  api.createWorldbookEntries=async(name,items)=>{
    const index=await readBook(name),used=new Set(index.entries.map(e=>e.uid));
    let uid=0;
    const additions=items.map(item=>{while(used.has(uid))uid++;used.add(uid);return {...item,uid:uid++}});
    const worldbook=await commit(index,[...index.entries,...additions]);
    return {worldbook,new_entries:worldbook.slice(index.entries.length)};
  };
  api.deleteWorldbookEntries=async(name,predicate)=>{
    const index=await readBook(name),deleted=[],retained=[];
    for(const entry of index.entries)(predicate(entry)?deleted:retained).push(entry);
    return {worldbook:await commit(index,retained),deleted_entries:deleted};
  };
}