// The native channel clones arguments between frames. Carry listener changes back to
// the caller before dispatching to the next frame, as MVU validators expect.
export function installEventDelivery(host,api,observe,handlers,emit){
  const channel='kivotos:tavern-helper:listener-delivery',instance=crypto.randomUUID();
  const peers=new Map(),pending=new Map();
  const protocol=(op,fields={})=>{
    const packet={op,from:instance,script:host.script.id,...fields};
    if(JSON.stringify(packet).length>63000)throw Error('跨脚本事件超过宿主单次传输容量');
    host.post('event',{name:channel,args:[packet]});
  };
  const names=()=>[...handlers].filter(([,map])=>map.size).map(([name])=>name).filter(n=>typeof n==='string');
  let last=null;
  const update=()=>{
    const list=names(),signature=JSON.stringify(list);if(last===signature)return;
    last=signature;protocol('state',{names:list});
  };
  function patch(target,value){
    if(!target||!value||typeof target!=='object'||typeof value!=='object')return;
    if(Array.isArray(target)!==Array.isArray(value))return;
    if(!Array.isArray(target)&&![Object.prototype,null].includes(Object.getPrototypeOf(target)))return;
    for(const key of Object.keys(target))if(!Object.hasOwn(value,key))delete target[key];
    if(Array.isArray(target))target.length=value.length;
    for(const [key,item] of Object.entries(value)){
      if(['__proto__','prototype','constructor'].includes(key))continue;
      const old=target[key];
      if(old&&item&&typeof old==='object'&&typeof item==='object'&&Array.isArray(old)===Array.isArray(item)&&
          (Array.isArray(old)||[Object.prototype,null].includes(Object.getPrototypeOf(old))))patch(old,item);
      else target[key]=item;
    }
  }
  function forget(peer){
    peers.delete(peer);
    for(const call of pending.values())if(call.peer===peer)call.finish(Error('监听事件的脚本已退出'));
  }
  observe(channel,async packet=>{
    if(!packet||packet.from===instance||packet.to&&packet.to!==instance)return;
    const {from,op,id}=packet;
    if(op==='join'||op==='state'){
      if(!Array.isArray(packet.names))return;
      for(const [old,entry] of peers)if(old!==from&&entry.script===packet.script)forget(old);
      peers.set(from,{script:packet.script,names:new Set(packet.names)});
      if(op==='join')protocol('state',{to:from,names:names()});
    }else if(op==='leave')forget(from);
    else if(op==='call'&&Array.isArray(packet.args)&&typeof packet.name==='string'){
      try{
        protocol('received',{id,to:from});
        await emit(packet.name,...packet.args);update();
        protocol('done',{id,to:from,args:packet.args});
      }catch(e){protocol('done',{id,to:from,error:String(e?.message??e).slice(0,500)})}
    }else if(op==='received'||op==='done'){
      const call=pending.get(id);if(call?.peer!==from)return;
      if(op==='received')call.extend();else call.finish(packet.error?Error(packet.error):null,packet.args);
    }
  });
  function dispatch(peer,name,args){
    return new Promise((resolve,reject)=>{
      const id=crypto.randomUUID();let timer;
      const finish=(problem,received)=>{clearTimeout(timer);pending.delete(id);if(problem)reject(problem);else resolve(received)};
      const extend=()=>{clearTimeout(timer);timer=setTimeout(()=>finish(Error('跨脚本监听器执行超时')),200000)};
      pending.set(id,{peer,extend,finish});
      timer=setTimeout(()=>{forget(peer)},5000);
      try{protocol('call',{id,to:peer,name,args})}catch(e){finish(e)}
    });
  }
  const broadcast=api.eventEmit;
  api.eventEmitAndWait=async(name,...args)=>{
    const targets=[...peers].filter(([,p])=>p.names.has(name)).map(([key])=>key);
    await emit(name,...args);update();
    for(const peer of targets){
      const changed=await dispatch(peer,name,args);
      changed.forEach((value,i)=>patch(args[i],value));
    }
  };
  api.eventEmit=(name,...args)=>typeof name==='string'&&!name.startsWith('kivotos:')&&
      ([...peers.values()].some(p=>p.names.has(name))||name.startsWith('mag_'))?
    api.eventEmitAndWait(name,...args):broadcast(name,...args);
  protocol('join',{names:names()});
  globalThis.addEventListener?.('pagehide',()=>{protocol('leave');for(const peer of [...peers.keys()])forget(peer)},{once:true});
  return update;
}
