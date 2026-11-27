// Each enabled script or HTML floor has its own realm. Published services travel over
// the same room-scoped event bus as TavernHelper custom events.
export function installShared(host, api, register) {
  const channel = 'kivotos:tavern-helper:services:1';
  const me = host.script.id;
  const providers = new Map(), imported = new Map(), waiting = new Map(), calls = new Map();
  let sequence = 0;
  const owners=new Map(),notices=new Map();
  const addOns=new Map([['Mvu','MVU-0.100.0.json'],['EjsTemplate','EJS-模板接口.json']]);
  function showWaiting(name){
    if(!addOns.has(name)||notices.has(name)||typeof document==='undefined')return;
    const notice={node:null,timer:setTimeout(()=>{
      const node=document.createElement('p');node.setAttribute('role','status');
      node.textContent='正在等待 '+name+'。请在设置的「会话扩展」中启用对应脚本；首次使用可导入随包的 '+addOns.get(name)+'。';
      document.body.append(node);notice.node=node;
    },3000)};
    notices.set(name,notice);
  }
  function clearWaiting(name){
    const notice=notices.get(name);if(!notice)return;
    clearTimeout(notice.timer);notice.node?.remove();notices.delete(name);
  }
  const keyAllowed = key => typeof key==='string' && key.length>0 && key.length<=128 && !['__proto__','constructor','prototype'].includes(key);
  function describe(value, path=[], ancestors=new Set()) {
    if (typeof value==='function') return {method:path};
    if (!value || typeof value!=='object') return {value};
    if (ancestors.has(value)) throw Error('共享接口包含循环引用');
    ancestors.add(value);
    const fields = Object.entries(value).filter(([key])=>keyAllowed(key)).map(([key,item])=>[key,describe(item,[...path,key],ancestors)]);
    ancestors.delete(value);
    return {fields,array:Array.isArray(value)};
  }
  function send(message) {
    if (JSON.stringify(message).length>48000) throw Error('共享接口消息超过 48,000 字符');
    return api.eventEmit(channel,{...message,from:me,...(host.script.cardGroup?{cardGroup:host.script.cardGroup}:{})});
  }
  function invokeRemote(owner,name,packet,args,functions=[]){
    return new Promise((resolve,reject)=>{
      const id=String(++sequence);
      const timer=setTimeout(()=>{calls.delete(id);reject(Error('共享接口调用超时'))},30000);
      calls.set(id,{owner,name,resolve,reject,timer,functions});
      Promise.resolve().then(()=>send({...packet,to:owner,name,id,args})).catch(e=>{
        clearTimeout(timer);calls.delete(id);reject(e);
      });
    });
  }
  function remote(owner,name,node) {
    if (Array.isArray(node.method)) return (...args)=>{
      // Store functions only for the lifetime of this invocation. Paths travel separately
      // so ordinary JSON objects can never be mistaken for a callback.
      const functions=[],paths=[],ancestors=new Set();
      function encode(value,path,parent){
        if(typeof value==='function'){
          paths.push(path);functions.push((...values)=>value.apply(parent,values));return null;
        }
        if(value===null||typeof value!=='object')return value;
        if(ancestors.has(value))throw Error('回调参数包含循环引用');
        ancestors.add(value);
        const copy=Array.isArray(value)?[]:Object.create(null);
        for(const [key,item] of Object.entries(value)){
          if(!keyAllowed(key))throw Error('无效回调参数名');
          copy[key]=encode(item,[...path,key],value);
        }
        ancestors.delete(value);return copy;
      }
      return invokeRemote(owner,name,{op:'call',path:node.method,callbacks:paths},encode(args,[],null),functions);
    };
    if (Array.isArray(node.fields)) {
      const value=node.array?[]:{};
      for (const [key,item] of node.fields) if(keyAllowed(key)) value[key]=remote(owner,name,item);
      return value;
    }
    return node.value;
  }
  function accept(name,value) {
    if (!(name in globalThis) || imported.has(name)) {
      Object.defineProperty(globalThis,name,{value,writable:true,configurable:true});
    }
    imported.set(name,value);
    for(const resolve of waiting.get(name)??[])resolve(value);
    waiting.delete(name);
  }
  register(async packet=>{
    if(!packet || packet.cardGroup && host.script.cardGroup && packet.cardGroup!==host.script.cardGroup || packet.from===me || packet.to && packet.to!==me) return;
    const {name,from,id}=packet;
    if(packet.op==='return') {
      const call=calls.get(id);
      if(call?.owner!==from)return;
      calls.delete(id);clearTimeout(call.timer);
      if(packet.error)call.reject(Error(packet.error));else call.resolve(packet.value);
    } else if(packet.op==='callback'){
      const call=calls.get(packet.parent);
      try{
        if(call?.owner!==from || call?.name!==name || !Number.isInteger(packet.slot) ||
            typeof call.functions?.[packet.slot]!=='function' || !Array.isArray(packet.args))throw Error('回调已结束');
        const value=await call.functions[packet.slot](...packet.args);
        await send({op:'return',to:from,id,value});
      }catch(e){await send({op:'return',to:from,id,error:String(e?.message??e)})}
    } else if(packet.op==='leave'||packet.op==='withdraw'){
      for(const [key,owner] of owners)if(owner===from&&(packet.op==='leave'||key===name)){
        if(globalThis[key]===imported.get(key)&&Object.getOwnPropertyDescriptor(globalThis,key)?.configurable)delete globalThis[key];
        imported.delete(key);owners.delete(key);
      }
      for(const [seq,call] of calls)if(call.owner===from&&(packet.op==='leave'||call.name===name)){
        clearTimeout(call.timer);calls.delete(seq);call.reject(Error('提供服务的脚本已关闭'));
      }
    } else if(keyAllowed(name)) {
      if (packet.op==='lookup' && providers.get(name)?.shape) {
        await send({op:'publish',to:from,name,shape:providers.get(name).shape});
      } else if(packet.op==='publish' && packet.shape && !providers.has(name)) {
        const service=remote(from,name,packet.shape);
        // These MVU getters refer to the calling floor. RPC would resolve them in the provider script.
        if(name==='Mvu'&&service&&typeof service==='object'){
          if(typeof service.getMvuData==='function')service.getMvuData=options=>api.getVariables(options);
          if(typeof service.getCurrentMvuData==='function')service.getCurrentMvuData=()=>api.getVariables({type:'message',message_id:api.getCurrentMessageId()});
          if(typeof service.replaceMvuData==='function')service.replaceMvuData=async(value,options)=>api.replaceVariables(value,options);
          if(typeof service.replaceCurrentMvuData==='function')service.replaceCurrentMvuData=async value=>api.replaceVariables(value,{type:'message',message_id:api.getCurrentMessageId()});
          if(typeof service.getMvuVariable==='function')service.getMvuVariable=(data,path,{category='stat',default_value:fallback}={})=>{
            const value=_.get(data[category+'_data'],path,fallback);return Array.isArray(value)&&value.length===2&&typeof value[1]==='string'?value[0]:value;
          };
          if(typeof service.getRecordFromMvuData==='function')service.getRecordFromMvuData=(data,category)=>data[category+'_data'];
        }
        if(name==='EjsTemplate'&&service.nativeTemplateVersion===1)Object.assign(service,api[Symbol.for('kivotos.template-service')]());
        owners.set(name,from);accept(name,service);
      } else if(packet.op==='call' && providers.has(name)) {
        try {
          const entry=providers.get(name);
          let parent=null,fn=entry.value,shape=entry.shape;
          if(!Array.isArray(packet.path)||!Array.isArray(packet.args))throw Error('共享方法参数无效');
          for(const key of packet.path){
            const child=shape.fields?.find(([k])=>k===key);
            if(!child||!keyAllowed(key))throw Error('未知共享方法');
            parent=fn;fn=fn[key];shape=child[1];
          }
          if(!shape.method||typeof fn!=='function')throw Error('未知共享方法');
          for(const [slot,path] of (packet.callbacks??[]).entries()){
            if(!Array.isArray(path)||!path.length||!path.every(keyAllowed))throw Error('无效回调位置');
            let target=packet.args;
            for(const key of path.slice(0,-1)){
              if(!target||!Object.hasOwn(target,key))throw Error('回调参数不存在');
              target=target[key];
            }
            const key=path.at(-1);
            if(!target||!Object.hasOwn(target,key)||target[key]!==null)throw Error('无效回调参数');
            target[key]=(...values)=>invokeRemote(from,name,{op:'callback',parent:id,slot},values);
          }
          const value=await fn.apply(parent,packet.args);
          await send({op:'return',to:from,id,value});
        } catch(e){await send({op:'return',to:from,id,error:String(e?.message??e)})}
      }
    }
  });
  api.initializeGlobal=(name,value)=>{
    if(!keyAllowed(name))throw Error('全局接口名称无效');
    let shape;
    try{shape=describe(value)}catch(e){if(!host.script.cardGroup)throw e;providers.set(name,{value});accept(name,value);return Promise.resolve()}
    providers.set(name,{shape,value});accept(name,value);
    return send({op:'publish',name,shape});
  };
  api.waitGlobalInitialized=(name,timeout)=>{
    if(!keyAllowed(name))return Promise.reject(Error('全局接口名称无效'));
    if(imported.has(name))return Promise.resolve(imported.get(name));
    return new Promise((resolve,reject)=>{
      const queue=waiting.get(name)??new Set();
      let timer;
      const clear=()=>{queue.delete(done);if(!queue.size&&waiting.get(name)===queue){waiting.delete(name);clearWaiting(name)}clearTimeout(timer)};
      const done=value=>{clear();resolve(value)};
      queue.add(done);waiting.set(name,queue);showWaiting(name);
      if(Number.isFinite(timeout))timer=setTimeout(()=>{clear();reject(Error('共享接口未就绪 '+name))},timeout);
      send({op:'lookup',name}).catch(e=>{clear();reject(e)});
    });
  };
  const remove=name=>{
    if(!providers.has(name))return;
    const current=providers.get(name).value;providers.delete(name);imported.delete(name);
    if(globalThis[name]===current&&Object.getOwnPropertyDescriptor(globalThis,name)?.configurable)delete globalThis[name];
    host.post('event',{name:channel,args:[{op:'withdraw',name,from:me}]});
  };
  api[Symbol.for('kivotos.services')]={
    has:name=>imported.has(name),owns:name=>providers.has(name),lookup:name=>imported.get(name),remove,
    publish(name,value){api.initializeGlobal(name,value).catch(e=>{document.querySelector('output').textContent=String(e)})}
  };
  if(typeof window!=='undefined'&&window.addEventListener)window.addEventListener('pagehide',()=>{
    if(providers.size)host.post('event',{name:channel,args:[{op:'leave',from:me}]});
    for(const call of calls.values()){clearTimeout(call.timer);call.reject(Error('会话界面已关闭'))}
    calls.clear();
  },{once:true});

}
