export function installQuickReplies(host,api) {
  const address={bucket:'quick-replies',name:'sets'};
  const fresh=()=>({sets:[],global:[],rooms:{}});
  const valid=name=>typeof name==='string' && !!name.trim() && name.length<=256;
  const flag=v=>v===true || v==='true' || v==='on';
  const read=()=>host.request('storage',{...address,action:'read'});
  async function mutate(edit){
    const saved=await read(),data=saved?.value??fresh(),result=edit(data);
    await host.request('storage',{...address,action:'write',revision:saved?.revision??null,value:data});
    return result;
  }
  function save(data,value){
    if(!valid(value?.name))throw Error('需要快捷回复集名称');
    const replies=value.qrList??value.quickReplySlots;
    if(!Array.isArray(replies)||replies.some(r=>!r||typeof r.label!=='string'||typeof (r.message??r.mes)!=='string'))throw Error('快捷回复集格式无效');
    const set={...value,qrList:replies.map((r,i)=>({...r,id:r.id??i+1,message:r.message??r.mes}))};
    delete set.quickReplySlots;
    const i=data.sets.findIndex(s=>s.name===set.name);
    if(i>=0)data.sets[i]=set;else data.sets.push(set);
  }
  function remove(data,name){
    data.sets=data.sets.filter(s=>s.name!==name);data.global=data.global.filter(n=>n!==name);
    for(const list of Object.values(data.rooms)){const index=list.indexOf(name);if(index>=0)list.splice(index,1)}
  }
  const need=(data,name)=>{const s=data.sets.find(s=>s.name===name);if(!s)throw Error('找不到快捷回复集 '+name);return s};
  const active=d=>[...new Set([...d.global,...(d.rooms[host.current.room]??[])])];
  const get=(s,args,label)=>s.qrList.find(q=>args.id!=null?String(q.id)===String(args.id):q.label===(args.label??label));
  async function command(op,args,text){
    if(op==='qr-set-list'||op==='qr-list'||op==='qr-get'){
      const data=(await read())?.value??fresh();
      if(op==='qr-set-list')return text==='global'?data.global:text==='chat'?(data.rooms[host.current.room]??[]):data.sets.map(s=>s.name);
      const s=need(data,op==='qr-list'?text:args.set);
      return op==='qr-list'?s.qrList.map(q=>q.label):get(s,args,text)??'';
    }
    return mutate(data=>{
      if(op==='qr-set-delete'){remove(data,text);return ''}
      if(op==='qr-set-create'){save(data,{name:text,disableSend:flag(args.nosend),qrList:[]});return ''}
      if(/^qr-(chat-)?set(-on|-off)?$/.test(op)){
        need(data,text);
        const names=op.includes('-chat-')?(data.rooms[host.current.room]??=[]):data.global;
        const i=names.indexOf(text);
        if(i>=0&&!op.endsWith('-on'))names.splice(i,1);
        else if(i<0&&!op.endsWith('-off'))names.push(text);
        return '';
      }
      if(!['qr-create','qr-update','qr-delete'].includes(op))throw Error('未支持的快捷回复命令 /'+op);
      const set=need(data,args.set),row=get(set,args,text);
      if(op==='qr-create'){
        if(!valid(args.label))throw Error('需要按钮标签');
        const id=set.qrList.reduce((max,q)=>Math.max(max,Number(q.id)||0),Number(set.idIndex)||0)+1;
        set.idIndex=id;set.qrList.push({id,label:args.label,message:text,title:args.title??'',isHidden:flag(args.hidden)});
      }else if(!row)throw Error('找不到快捷回复');
      else if(op==='qr-delete')set.qrList.splice(set.qrList.indexOf(row),1);
      else{if(text)row.message=text;if(args.newlabel)row.label=args.newlabel;if(args.title!=null)row.title=args.title;if(args.hidden!=null)row.isHidden=flag(args.hidden)}
      return '';
    });
  }
  async function resolve(label,byIndex=false){
    const data=(await read())?.value??fresh(),setNames=active(data);
    const rows=setNames.flatMap(n=>need(data,n).qrList.map(row=>({set:need(data,n),row})));
    if(byIndex)return rows[Number(label)];
    for(const name of data.sets.map(s=>s.name).sort((a,b)=>b.length-a.length)){
      if(label.startsWith(name+'.'))return {set:need(data,name),row:get(need(data,name),{},label.slice(name.length+1))};
    }
    return rows.find(e=>e.row.label===label);
  }
  api[Symbol.for('kivotos.quick-replies')]={command,resolve,save:set=>mutate(d=>save(d,set)),remove:name=>mutate(d=>remove(d,name))};
}
